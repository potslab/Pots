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

    override fun atomicWrite(path: String, bytes: ByteArray) {
        files[path] = bytes.copyOf()
    }

    override fun append(path: String, bytes: ByteArray) {
        files[path] = (files[path]?.copyOf() ?: ByteArray(0)) + bytes
    }

    override fun read(path: String): ByteArray? = files[path]?.copyOf()

    override fun exists(path: String): Boolean = path in files

    override fun delete(path: String): Boolean = files.remove(path) != null

    override fun list(dir: String): List<String> = files.keys.filter { it.startsWith("$dir/") && '/' !in it.removePrefix("$dir/") }.sorted()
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
        files.atomicWrite("voice-notes/a.wav", byteArrayOf(1, 2, 3))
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
        val note = s.create(VoiceNoteDraft(text = "в vault", audioFileName = "a.wav"))
        files.atomicWrite("voice-notes/a.wav", byteArrayOf(7, 8))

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
