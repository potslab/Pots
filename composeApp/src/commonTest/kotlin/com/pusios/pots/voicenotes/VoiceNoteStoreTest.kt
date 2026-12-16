// Диктофонные заметки: хранилище, перевод и распознавание стоп-суффикса.
// Тесты гоняются на desktopTest; файловое хранилище подменяемо фейком,
// поэтому все правила проверяются без реального диска и провайдеров.

package com.pusios.pots.voicenotes

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** In-memory хранилище файлов: путь -> байты. */
private class FakeFiles : VoiceNoteFiles {
    val files = linkedMapOf<String, ByteArray>()
    var failDeletes = false

    override fun atomicWrite(path: String, bytes: ByteArray) {
        files[path] = bytes.copyOf()
    }

    override fun append(path: String, bytes: ByteArray) {
        files[path] = (files[path]?.copyOf() ?: ByteArray(0)) + bytes
    }

    override fun writeAt(path: String, offset: Int, bytes: ByteArray) {
        val current = files[path]?.copyOf() ?: ByteArray(0)
        val needed = offset + bytes.size
        val grown = if (current.size >= needed) current else current.copyOf(needed)
        bytes.copyInto(grown, destinationOffset = offset)
        files[path] = grown
    }

    override fun read(path: String): ByteArray? = files[path]?.copyOf()

    override fun exists(path: String): Boolean = path in files

    override fun delete(path: String): Boolean = if (failDeletes) false else files.remove(path) != null

    override fun list(dir: String): List<String> = files.keys.filter { it.startsWith("$dir/") && '/' !in it.removePrefix("$dir/") }.sorted()
}

/** Vault-приёмник в памяти с управляемым сбоем записи. */
private class MemoryVault : VoiceNoteSink {
    val markdown = linkedMapOf<String, String>()
    val audio = linkedMapOf<String, ByteArray>()
    val deleted = mutableListOf<String>()
    var failOnMarkdown = false
    var failOnAudio = false

    override suspend fun putMarkdown(path: String, content: String) {
        if (failOnMarkdown) error("vault markdown failed")
        markdown[path] = content
    }

    override suspend fun putAudio(fileName: String, bytes: ByteArray) {
        if (failOnAudio) error("vault audio failed")
        audio[fileName] = bytes.copyOf()
    }

    override suspend fun delete(path: String) {
        deleted += path
    }
}

/** Модель-переводчик, записывающая вызовы; по умолчанию возвращает null (ошибка). */
private class RecordingModel(var answer: String? = null) : VoiceNoteModel {
    var calls = 0
    var lastSystem: String? = null
    var lastUser: String? = null

    override suspend fun complete(request: VoiceNoteModelRequest): String? {
        calls++
        lastSystem = request.system
        lastUser = request.user
        return answer
    }
}

private fun store(
    files: FakeFiles = FakeFiles(),
    model: VoiceNoteModel = RecordingModel(),
    clock: () -> Long = { 1_760_000_000_000L },
    uuid: () -> String = { "uuid-1" },
    vault: VoiceNoteSink? = null,
): VoiceNoteStore = VoiceNoteStore(files, model, clock, uuid, vault)

class VoiceNoteStoreTest {

    // --- Стоп-суффикс -------------------------------------------------------

    @Test
    fun stopSuffixStripsCommandFromTranscript() {
        val hit = detectStopSuffix("Купить молоко стоп запись")
        assertTrue(hit.stopped)
        assertEquals("Купить молоко", hit.text)
    }

    @Test
    fun stopSuffixNoteVariantCaseAndPunctuation() {
        val hit = detectStopSuffix("Идея для стартапа. Стоп заметка!")
        assertTrue(hit.stopped)
        assertEquals("Идея для стартапа.", hit.text)
    }

    @Test
    fun middleCommandIsNotAStop() {
        // «стоп запись» как часть фразы в середине текста — не команда.
        val hit = detectStopSuffix("стоп запись началась внезапно")
        assertFalse(hit.stopped)
        assertEquals("стоп запись началась внезапно", hit.text)
    }

    @Test
    fun plainTextIsUnchanged() {
        val hit = detectStopSuffix("просто текст заметки")
        assertFalse(hit.stopped)
        assertEquals("просто текст заметки", hit.text)
    }

    // --- Потоковая запись WAV ----------------------------------------------

    @Test
    fun recorderWritesStreamingWavWithPatchedHeader() = runTest {
        val files = FakeFiles()
        val recorder = VoiceNoteRecorder(files)

        val session = recorder.begin(name = "2026-01-01T00-00-00")
        recorder.writePcm(session, shortArrayOf(1, 2, 3))
        recorder.writePcm(session, shortArrayOf(4, 5))
        val finished = recorder.finish(session)

        assertEquals("2026-01-01T00-00-00.wav", finished.fileName)
        assertEquals(5, finished.sampleCount)
        val bytes = files.read("voice-notes/2026-01-01T00-00-00.wav")!!
        assertEquals(44 + 5 * 2, bytes.size)
        // Заголовок закрыт при finish: размеры сходятся с фактическими данными.
        assertEquals(36 + 10, riffInt(bytes, 4))
        assertEquals(10, riffInt(bytes, 40))
        assertEquals(16_000, riffInt(bytes, 24))
        assertEquals(1, riffShort(bytes, 22))
        // Сами сэмплы на месте, little-endian.
        assertEquals(1, riffShort(bytes, 44))
        assertEquals(5, riffShort(bytes, 52))
    }

    @Test
    fun emptyRecordingStillProducesValidWav() = runTest {
        val recorder = VoiceNoteRecorder(FakeFiles())
        val finished = recorder.finish(recorder.begin(name = "empty"))
        assertEquals(0, finished.sampleCount)
    }

    @Test
    fun partialRecordingIsReadableWavBeforeFinish() = runTest {
        // Процесс убили до finish: заголовок уже должен описывать записанные сэмплы.
        val files = FakeFiles()
        val recorder = VoiceNoteRecorder(files)
        val session = recorder.begin(name = "partial")

        recorder.writePcm(session, shortArrayOf(10, 20, 30))

        val bytes = files.read("voice-notes/partial.wav")!!
        assertEquals(44 + 6, bytes.size)
        assertEquals(42, riffInt(bytes, 4))
        assertEquals(6, riffInt(bytes, 40))
        assertEquals(10, riffShort(bytes, 44))
        assertEquals(30, riffShort(bytes, 48))

        recorder.writePcm(session, shortArrayOf(40, 50))
        val after = files.read("voice-notes/partial.wav")!!
        assertEquals(10, riffInt(after, 40))
        assertEquals(50, riffShort(after, 52))
    }

    // --- Создание заметки ---------------------------------------------------

    @Test
    fun createNoteWritesMarkdownWithEmbedAndLocalDraftWhenNoVault() = runTest {
        val files = FakeFiles()
        val s = store(files)
        val note = s.create(VoiceNoteDraft(text = "Привет, мир", audioFileName = "n.wav"))

        assertEquals("n.wav", note.audioFileName)
        assertTrue(note.isDraft)
        assertNull(note.vaultPath)
        val md = files.read(note.markdownPath)!!.decodeToString()
        assertTrue("![[n.wav]]" in md, md)
        assertTrue("Привет, мир" in md, md)
    }

    @Test
    fun createWithoutTextOrAudioFailsValidation() = runTest {
        val s = store()
        assertFailsWith<IllegalArgumentException> { s.create(VoiceNoteDraft(text = "   ")) }
    }

    @Test
    fun createAutoSavesPairToConfiguredVault() = runTest {
        val files = FakeFiles()
        files.atomicWrite("voice-notes/a.wav", byteArrayOf(1, 2, 3))
        val vault = MemoryVault()
        val s = store(files, vault = vault)

        val note = s.create(VoiceNoteDraft(text = "привет", audioFileName = "a.wav"))

        assertFalse(note.isDraft)
        val vaultMdPath = "Voice Notes/${note.fileName}.md"
        assertEquals(vaultMdPath, note.vaultPath)
        val vaultMd = vault.markdown[vaultMdPath] ?: error("markdown не записан в vault")
        assertTrue("![[a.wav]]" in vaultMd, vaultMd)
        assertTrue("привет" in vaultMd, vaultMd)
        assertTrue(vaultMd.contains("draft: false"), vaultMd)
        assertEquals(listOf<Byte>(1, 2, 3), vault.audio["a.wav"]!!.toList())
        assertTrue("draft: false" in files.read(note.markdownPath)!!.decodeToString())
    }

    @Test
    fun unconfiguredVaultKeepsLocalDraftWithoutTouchingTheSink() = runTest {
        val files = FakeFiles()
        files.atomicWrite("voice-notes/a.wav", byteArrayOf(1, 2, 3))
        val vault = MemoryVault()
        val s = VoiceNoteStore(
            files = files,
            model = RecordingModel(),
            clock = { 1_760_000_000_000L },
            uuid = { "note-local" },
            vault = vault,
            vaultConfigured = { false },
        )

        val note = s.create(VoiceNoteDraft(text = "локально", audioFileName = "a.wav"))

        assertTrue(note.isDraft)
        assertNull(note.vaultPath)
        assertTrue(vault.markdown.isEmpty())
        assertTrue(vault.audio.isEmpty())
        assertTrue("draft: true" in files.read(note.markdownPath)!!.decodeToString())
        // Sync is a no-op while no vault is configured.
        val synced = s.syncToVault(note.id)
        assertTrue(synced.isDraft)
        assertTrue(vault.markdown.isEmpty())
    }

    @Test
    fun updatedAndTranslatedSyncedNoteAutoRefreshVaultCopy() = runTest {
        val files = FakeFiles()
        files.atomicWrite("voice-notes/a.wav", byteArrayOf(1, 2))
        val vault = MemoryVault()
        val s = store(files, RecordingModel(answer = "nuevo"), vault = vault)
        val note = s.create(VoiceNoteDraft(text = "старый", audioFileName = "a.wav"))
        val vaultPath = note.vaultPath!!

        s.updateText(note.id, "новый")
        val afterEdit = vault.markdown[vaultPath]!!
        assertTrue("новый" in afterEdit, afterEdit)
        assertFalse("старый" in afterEdit, afterEdit)

        val translated = s.translate(note.id, VoiceNoteTranslation(language = "испанский"))
        assertEquals("nuevo", translated.translatedText)
        val afterTranslate = vault.markdown[vaultPath]!!
        assertTrue("nuevo" in afterTranslate, afterTranslate)
        assertTrue("новый" in afterTranslate, afterTranslate)
        assertFalse(translated.isDraft)
    }

    @Test
    fun createVaultFailureKeepsLocalDraftAndPropagatesError() = runTest {
        val files = FakeFiles()
        files.atomicWrite("voice-notes/a.wav", byteArrayOf(1, 2))
        val vault = MemoryVault().apply { failOnMarkdown = true }
        val s = store(files, uuid = { "note-1" }, vault = vault)

        assertFailsWith<IllegalStateException> { s.create(VoiceNoteDraft(text = "привет", audioFileName = "a.wav")) }

        val local = s.get("note-1") ?: error("черновик потерян при сбое vault")
        assertTrue(local.isDraft)
        assertNull(local.vaultPath)
        assertEquals("привет", local.text)
        val localMd = files.read(local.markdownPath)!!.decodeToString()
        assertTrue("привет" in localMd, localMd)
        assertTrue("draft: true" in localMd, localMd)
        assertTrue(vault.markdown.isEmpty())

        // Ручной повтор после устранения сбоя дописывает пару в vault.
        vault.failOnMarkdown = false
        val synced = s.syncToVault("note-1")
        assertFalse(synced.isDraft)
        val vaultMd = vault.markdown["Voice Notes/${synced.fileName}.md"]!!
        assertTrue("привет" in vaultMd, vaultMd)
    }

    @Test
    fun updateVaultFailureKeepsLocalTextAndMarksDraftForRetry() = runTest {
        val files = FakeFiles()
        files.atomicWrite("voice-notes/a.wav", byteArrayOf(1, 2))
        val vault = MemoryVault()
        val s = store(files, RecordingModel(answer = "nuevo"), vault = vault)
        val note = s.create(VoiceNoteDraft(text = "старый", audioFileName = "a.wav"))
        val vaultPath = note.vaultPath!!

        vault.failOnMarkdown = true
        assertFailsWith<IllegalStateException> { s.updateText(note.id, "новый текст") }

        val current = s.get(note.id)!!
        assertEquals("новый текст", current.text)
        assertTrue(current.isDraft)
        assertEquals("a.wav", current.audioFileName)
        val localMd = files.read(current.markdownPath)!!.decodeToString()
        assertTrue("новый текст" in localMd, localMd)
        assertTrue("draft: true" in localMd, localMd)
        // В vault остался старый текст, но черновик не потерян.
        assertTrue("старый" in vault.markdown[vaultPath]!!)

        // Перенос через рестарт: текст, аудио и пометка черновика сохраняются.
        val restarted = store(files, RecordingModel(answer = "nuevo"), vault = vault)
        val restored = restarted.get(note.id)!!
        assertEquals("новый текст", restored.text)
        assertEquals("a.wav", restored.audioFileName)
        assertTrue(restored.isDraft)

        vault.failOnMarkdown = false
        val synced = restarted.syncToVault(note.id)
        assertFalse(synced.isDraft)
        assertTrue("новый текст" in vault.markdown[vaultPath]!!)
    }

    @Test
    fun createWithVaultMissingAudioFailsAndKeepsLocalDraft() = runTest {
        val files = FakeFiles()
        val vault = MemoryVault()
        val s = store(files, uuid = { "note-missing" }, vault = vault)

        assertFailsWith<IllegalStateException> {
            s.create(VoiceNoteDraft(text = "привет", audioFileName = "a.wav"))
        }

        assertTrue(vault.audio.isEmpty())
        assertTrue(vault.markdown.isEmpty())
        val draft = s.get("note-missing") ?: error("черновик потерян")
        assertTrue(draft.isDraft)
        assertNull(draft.vaultPath)
        // Ручной повтор без файла аудио не должен помечать заметку синхронизированной.
        assertFailsWith<IllegalStateException> { s.syncToVault("note-missing") }
        assertTrue(s.get("note-missing")!!.isDraft)

        files.atomicWrite("voice-notes/a.wav", byteArrayOf(1, 2, 3))
        val synced = s.syncToVault("note-missing")
        assertFalse(synced.isDraft)
        assertEquals(listOf<Byte>(1, 2, 3), vault.audio["a.wav"]!!.toList())
        assertTrue("привет" in vault.markdown["Voice Notes/${synced.fileName}.md"]!!)
    }

    @Test
    fun deleteFailureKeepsNoteAndFilesForRetry() = runTest {
        val files = FakeFiles()
        val s = store(files)
        val note = s.create(VoiceNoteDraft(text = "тест", audioFileName = "a.wav"))
        files.atomicWrite("voice-notes/a.wav", byteArrayOf(1, 2))
        files.failDeletes = true

        assertFailsWith<IllegalStateException> { s.delete(note.id) }

        assertEquals(note.id, s.get(note.id)!!.id)
        assertTrue(files.exists(note.markdownPath))
        assertTrue(files.exists("voice-notes/a.wav"))

        files.failDeletes = false
        assertTrue(s.delete(note.id))
        assertNull(s.get(note.id))
        assertFalse(files.exists(note.markdownPath))
        assertFalse(files.exists("voice-notes/a.wav"))
    }

    @Test
    fun restartKeepsUserEmbedsAndOwnTranslationSeparator() = runTest {
        val files = FakeFiles()
        val s = store(files, model = RecordingModel(answer = "translated"))
        val text = "Смотри ![[картинка.png]]\n\n---\n\nвторой абзац"
        val note = s.create(VoiceNoteDraft(text = text, audioFileName = "a.wav"))
        s.translate(note.id, VoiceNoteTranslation(language = "английский"))

        val restarted = store(files, model = RecordingModel())
        val restored = restarted.get(note.id)!!

        assertEquals(text, restored.text)
        assertEquals("translated", restored.translatedText)
        assertEquals("a.wav", restored.audioFileName)
    }

    @Test
    fun restartWithoutTranslationKeepsSeparatorAndUserEmbedsIntact() = runTest {
        val files = FakeFiles()
        val s = store(files, uuid = { "plain-note" })
        val text = "первый абзац ![[картинка.png]]\n\n---\n\nвторой абзац"
        val note = s.create(VoiceNoteDraft(text = text, audioFileName = "a.wav"))

        val md = files.read(note.markdownPath)!!.decodeToString()
        assertTrue("translated: false" in md, md)

        val restarted = store(files)
        val restored = restarted.get(note.id)!!

        assertTrue(
            text.encodeToByteArray().contentEquals(restored.text.encodeToByteArray()),
            "тело должно совпасть побайтно, получено: ${restored.text}",
        )
        assertNull(restored.translatedText)
        assertEquals("a.wav", restored.audioFileName)
    }

    @Test
    fun sidecarWithoutTranslatedFlagKeepsBodyWhole() = runTest {
        // Явная позиция по совместимости: sidecar без `translated:` (старый
        // формат, 3.23 не выпущена) не режется — весь body остаётся текстом.
        val files = FakeFiles()
        val raw = "---\n" +
            "potsVoiceNote: old-1\n" +
            "created: 1000\n" +
            "draft: true\n" +
            "---\n\n" +
            "старый текст\n\n---\n\nстарый перевод\n"
        files.atomicWrite("voice-notes/old.md", raw.encodeToByteArray())

        val restored = store(files).get("old-1")!!

        assertEquals("старый текст\n\n---\n\nстарый перевод", restored.text)
        assertNull(restored.translatedText)
    }

    @Test
    fun restartRestoresTranslationContainingSeparator() = runTest {
        val files = FakeFiles()
        val model = RecordingModel(answer = "line1\n\n---\n\nline2")
        val s = store(files, model)
        val note = s.create(VoiceNoteDraft(text = "оригинал"))
        val translated = s.translate(note.id, VoiceNoteTranslation(language = "английский"))
        assertEquals("line1\n\n---\n\nline2", translated.translatedText)

        val md = files.read(note.markdownPath)!!.decodeToString()
        assertTrue("translated: true" in md, md)

        val restarted = store(files)
        val restored = restarted.get(note.id)!!

        assertEquals("оригинал", restored.text)
        assertEquals("line1\n\n---\n\nline2", restored.translatedText)
    }

    @Test
    fun restartThenTranslateAndUpdateTextKeepNotesIntact() = runTest {
        val files = FakeFiles()
        val model = RecordingModel(answer = "перевод\n\n---\n\nхвост")
        val s = store(files, model)
        val text = "тело\n\n---\n\nещё ![[картинка.png]]"
        val note = s.create(VoiceNoteDraft(text = text))

        val restarted = store(files, model)
        restarted.translate(note.id, VoiceNoteTranslation(language = "испанский"))

        val afterTranslate = store(files, model).get(note.id)!!
        assertEquals(text, afterTranslate.text)
        assertEquals("перевод\n\n---\n\nхвост", afterTranslate.translatedText)

        store(files, model).updateText(note.id, "$text правка")

        val afterEdit = store(files, model).get(note.id)!!
        assertEquals("$text правка", afterEdit.text)
        assertEquals("перевод\n\n---\n\nхвост", afterEdit.translatedText)
    }

    @Test
    fun offlineEditsOfSyncedNoteAreMarkedDraft() = runTest {
        val files = FakeFiles()
        files.atomicWrite("voice-notes/a.wav", byteArrayOf(1, 2))
        val vault = MemoryVault()
        val s = store(files, RecordingModel(answer = "nuevo"), vault = vault)
        val note = s.create(VoiceNoteDraft(text = "старый", audioFileName = "a.wav"))
        assertFalse(note.isDraft)
        val vaultPath = note.vaultPath!!

        // Store без vault (как на платформе без настроенного vault): локальная
        // правка делает vault-копию устаревшей, заметка снова черновик.
        val offline = store(files, RecordingModel(answer = "nuevo2"), vault = null)
        val updated = offline.updateText(note.id, "новый")
        assertTrue(updated.isDraft)
        assertEquals(vaultPath, updated.vaultPath)
        assertTrue("новый" in files.read(note.markdownPath)!!.decodeToString())

        val translated = offline.translate(note.id, VoiceNoteTranslation(language = "испанский"))
        assertEquals("nuevo2", translated.translatedText)
        assertTrue(translated.isDraft)

        val restored = store(files, RecordingModel(), vault = null).get(note.id)!!
        assertEquals("новый", restored.text)
        assertEquals("nuevo2", restored.translatedText)
        assertTrue(restored.isDraft)
    }

    @Test
    fun idsAndTimestampsAreUniqueAcrossCreates() = runTest {
        val files = FakeFiles()
        var seq = 0
        val s = store(files, clock = { 1_760_000_000_000L + (seq++) }, uuid = { "u${seq++}" })
        val a = s.create(VoiceNoteDraft(text = "раз"))
        val b = s.create(VoiceNoteDraft(text = "два"))
        assertFalse(a.id == b.id)
        assertFalse(a.markdownPath == b.markdownPath)
        assertFalse(a.fileName == b.fileName)
    }

    // --- Перевод ------------------------------------------------------------

    @Test
    fun translateIsOffByDefaultAndNeverCallsModel() = runTest {
        val model = RecordingModel(answer = "перевод")
        val s = store(model = model)
        val note = s.create(VoiceNoteDraft(text = "hello", audioFileName = "a.wav"))
        assertNull(note.translatedText)
        assertEquals(0, model.calls)
    }

    @Test
    fun translateUsesInjectedModelAndStoresResult() = runTest {
        val model = RecordingModel(answer = "привет")
        val files = FakeFiles()
        val s = store(files, model)
        val note = s.create(VoiceNoteDraft(text = "hello", audioFileName = "a.wav"))

        val translated = s.translate(note.id, VoiceNoteTranslation(language = "русский"))

        assertEquals("привет", translated.translatedText)
        assertEquals(1, model.calls)
        assertTrue(model.lastUser!!.contains("hello"))
        val md = files.read(translated.markdownPath)!!.decodeToString()
        assertTrue("привет" in md, md)
        // Оригинал не потерян.
        assertTrue("hello" in md, md)
    }

    @Test
    fun translateWithLanguagePutsItInPrompt() = runTest {
        val model = RecordingModel(answer = "hola")
        val files = FakeFiles()
        val s = store(files, model)
        val note = s.create(VoiceNoteDraft(text = "привет", audioFileName = "a.wav"))

        val translated = s.translate(note.id, VoiceNoteTranslation(language = "испанский"))

        assertEquals("hola", translated.translatedText)
        assertTrue(model.lastSystem!!.contains("испанский"), model.lastSystem!!)
    }

    @Test
    fun translateWithModelSelectionRoutesToThatProvider() = runTest {
        val seen = mutableListOf<Pair<String?, String?>>()
        val model = VoiceNoteModel { req ->
            seen += req.instanceId to req.modelIdOverride
            "ok"
        }
        val files = FakeFiles()
        val s = store(files, model)
        val note = s.create(VoiceNoteDraft(text = "hello", audioFileName = "a.wav"))

        s.translate(note.id, VoiceNoteTranslation(language = "английский", instanceId = "inst-1", modelId = "gpt-x"))

        assertEquals(listOf<Pair<String?, String?>>("inst-1" to "gpt-x"), seen)
    }

    @Test
    fun restartRestoresAudioSyncStateAndPairDelete() = runTest {
        val files = FakeFiles()
        files.atomicWrite("voice-notes/a.wav", byteArrayOf(1, 2, 3))
        val deletedVault = mutableListOf<String>()
        val vault = object : VoiceNoteSink {
            override suspend fun putMarkdown(path: String, content: String) = Unit
            override suspend fun putAudio(fileName: String, bytes: ByteArray) = Unit
            override suspend fun delete(path: String) {
                deletedVault += path
            }
        }
        val first = store(files, RecordingModel(answer = "hola"), vault = vault)
        val note = first.create(VoiceNoteDraft(text = "привет", audioFileName = "a.wav"))
        first.translate(note.id, VoiceNoteTranslation(language = "испанский"))
        first.syncToVault(note.id)

        // «Перезапуск»: новый store поверх тех же файлов.
        val second = store(files, RecordingModel(), vault = vault)
        val restored = second.get(note.id)!!
        assertEquals("a.wav", restored.audioFileName)
        assertEquals("hola", restored.translatedText)
        assertFalse(restored.isDraft)
        assertEquals("Voice Notes/${note.fileName}.md", restored.vaultPath)

        assertTrue(second.delete(note.id))
        assertFalse(files.exists(note.markdownPath))
        assertFalse(files.exists("voice-notes/a.wav"))
        assertTrue("Voice Notes/${note.fileName}.md" in deletedVault, deletedVault.toString())
        assertTrue("Voice Notes/a.wav" in deletedVault, deletedVault.toString())
    }

    @Test
    fun restartIgnoresBodyLinesThatLookLikeFrontmatter() = runTest {
        val files = FakeFiles()
        val s = store(files, uuid = { "note-a" }, clock = { 1_760_000_000_000L })
        val note = s.create(VoiceNoteDraft(text = "привет", audioFileName = "a.wav"))
        files.atomicWrite("voice-notes/a.wav", byteArrayOf(1, 2))
        files.atomicWrite("voice-notes/b.wav", byteArrayOf(3, 4))
        s.updateText(
            note.id,
            "Заметка\n\naudio: b.wav\ndraft: false\nvaultPath: Other/b.md\ncreated: 1",
        )

        val restarted = store(files, uuid = { "note-b" }, clock = { 1_760_000_001_000L })
        val restored = restarted.get(note.id)!!

        assertEquals("a.wav", restored.audioFileName)
        assertEquals(note.createdAtMs, restored.createdAtMs)
        assertTrue(restored.isDraft)
        assertNull(restored.vaultPath)

        assertTrue(restarted.delete(note.id))
        assertFalse(files.exists("voice-notes/a.wav"))
        assertTrue(files.exists("voice-notes/b.wav"))
    }

    @Test
    fun translateFailureKeepsOriginalText() = runTest {
        val model = RecordingModel(answer = null)
        val files = FakeFiles()
        val s = store(files, model)
        val note = s.create(VoiceNoteDraft(text = "hello", audioFileName = "a.wav"))

        val result = s.translate(note.id, VoiceNoteTranslation(language = "русский"))

        assertNull(result.translatedText)
        assertEquals("hello", s.get(note.id)!!.text)
        assertEquals("hello", result.text)
    }

    // --- CRUD и безопасное парное удаление ----------------------------------

    @Test
    fun updateTextRewritesMarkdown() = runTest {
        val files = FakeFiles()
        val s = store(files)
        val note = s.create(VoiceNoteDraft(text = "старый", audioFileName = "a.wav"))

        val updated = s.updateText(note.id, "новый текст")

        assertEquals("новый текст", updated.text)
        val md = files.read(note.markdownPath)!!.decodeToString()
        assertTrue("новый текст" in md, md)
        assertFalse("старый" in md, md)
    }

    @Test
    fun deleteRemovesMarkdownAndAudioPair() = runTest {
        val files = FakeFiles()
        val s = store(files)
        val note = s.create(VoiceNoteDraft(text = "тест", audioFileName = "a.wav"))
        files.atomicWrite("voice-notes/a.wav", byteArrayOf(1, 2, 3))

        assertTrue(s.delete(note.id))

        assertNull(s.get(note.id))
        assertFalse(files.exists(note.markdownPath))
        assertFalse(files.exists("voice-notes/a.wav"))
    }

    @Test
    fun deleteNonexistentReturnsFalse() = runTest {
        assertFalse(store().delete("nope"))
    }

    @Test
    fun listReturnsNotesNewestFirst() = runTest {
        var tick = 0
        val s = store(clock = { 1_760_000_000_000L + (tick++ * 1000) }, uuid = { "u$tick" })
        s.create(VoiceNoteDraft(text = "первая"))
        s.create(VoiceNoteDraft(text = "вторая"))

        val listed = s.list()
        assertEquals(listOf("вторая", "первая"), listed.map { it.text })
    }

    // --- Синк в Obsidian vault ----------------------------------------------

    @Test
    fun syncToVaultWritesPairAndKeepsLocalDraft() = runTest {
        val files = FakeFiles()
        var vaultPath: String? = null
        var vaultMd: String? = null
        val vault = object : VoiceNoteSink {
            override suspend fun putMarkdown(path: String, content: String) {
                vaultPath = path
                vaultMd = content
            }

            override suspend fun putAudio(fileName: String, bytes: ByteArray) = Unit
            override suspend fun delete(path: String) = Unit
        }
        val s = store(files, vault = vault)
        files.atomicWrite("voice-notes/a.wav", byteArrayOf(7, 8))
        val note = s.create(VoiceNoteDraft(text = "в vault", audioFileName = "a.wav"))

        val synced = s.syncToVault(note.id)

        assertFalse(synced.isDraft)
        assertEquals(vaultPath, synced.vaultPath)
        assertTrue("![[a.wav]]" in vaultMd!!, vaultMd!!)
    }

    @Test
    fun syncWithoutVaultKeepsDraft() = runTest {
        val s = store()
        val note = s.create(VoiceNoteDraft(text = "локально", audioFileName = "a.wav"))
        val synced = s.syncToVault(note.id)
        assertTrue(synced.isDraft)
        assertNull(synced.vaultPath)
    }

    // --- Служебное ----------------------------------------------------------

    @Test
    fun playbackBytesComeFromStore() = runTest {
        val files = FakeFiles()
        val s = store(files)
        val note = s.create(VoiceNoteDraft(text = "x", audioFileName = "a.wav"))
        files.atomicWrite("voice-notes/a.wav", byteArrayOf(9, 9, 9))

        val bytes = s.playbackBytes(note.id)
        assertEquals(listOf<Byte>(9, 9, 9), bytes!!.toList())
    }

    @Test
    fun namesAreFilesystemSafe() {
        val name = voiceNoteBaseName(epochMs = 1_760_000_000_000L, suffix = "ab12")
        assertFalse(name.contains(':'))
        assertFalse(name.contains('/'))
        assertFalse(name.contains('\\'))
        assertTrue(name.endsWith("-ab12"), name)
    }
}

private fun riffInt(bytes: ByteArray, off: Int): Int = (bytes[off].toInt() and 0xFF) or (bytes[off + 1].toInt() shl 8) or
    (bytes[off + 2].toInt() shl 16) or (bytes[off + 3].toInt() shl 24)

private fun riffShort(bytes: ByteArray, off: Int): Int = (bytes[off].toInt() and 0xFF) or (bytes[off + 1].toInt() shl 8)
