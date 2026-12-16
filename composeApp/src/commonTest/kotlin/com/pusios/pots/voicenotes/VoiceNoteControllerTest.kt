// Сценарий голосовой заметки целиком: запись PCM через ManualDictationController,
// потоковое распознавание и стоп-команда, сохранение пары Markdown+WAV,
// автосинк с Obsidian vault и черновик при ошибке, CRUD и явный перевод.

package com.pusios.pots.voicenotes

import com.pusios.pots.handsfree.ManualPhase
import com.pusios.pots.handsfree.PcmChunkRecorder
import com.pusios.pots.handsfree.RecognitionProfile
import com.pusios.pots.handsfree.SpeechToText
import com.pusios.pots.handsfree.SpeechToTextError
import com.pusios.pots.handsfree.SpeechToTextListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class ControllerFakeFiles : VoiceNoteFiles {
    val files = linkedMapOf<String, ByteArray>()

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

    override fun delete(path: String): Boolean = files.remove(path) != null

    override fun list(dir: String): List<String> = files.keys
        .filter { it.startsWith("$dir/") && '/' !in it.removePrefix("$dir/") }
        .sorted()
}

private class ControllerVault : VoiceNoteSink {
    val markdown = linkedMapOf<String, String>()
    val audio = linkedMapOf<String, ByteArray>()
    var failOnMarkdown = false

    override suspend fun putMarkdown(path: String, content: String) {
        if (failOnMarkdown) error("vault markdown failed")
        markdown[path] = content
    }

    override suspend fun putAudio(fileName: String, bytes: ByteArray) {
        audio[fileName] = bytes.copyOf()
    }

    override suspend fun delete(path: String) {
        markdown.remove(path)
    }
}

private class ControllerModel(var answer: String? = null) : VoiceNoteModel {
    var calls = 0
    var lastInstanceId: String? = null
    var lastModelId: String? = null
    var lastUser: String? = null

    override suspend fun complete(request: VoiceNoteModelRequest): String? {
        calls++
        lastInstanceId = request.instanceId
        lastModelId = request.modelIdOverride
        lastUser = request.user
        return answer
    }
}

private class ControllerFakeStt : SpeechToText {
    override val isAvailable: Boolean = true
    var starts = 0
    var stops = 0
    var cancels = 0
    var lastListener: SpeechToTextListener? = null
    var lastProfile: RecognitionProfile? = null
    var stopResult: String? = null
    var releaseCalls = 0

    override fun start(listener: SpeechToTextListener, profile: RecognitionProfile) {
        starts++
        lastListener = listener
        lastProfile = profile
    }

    override fun stop() {
        stops++
        stopResult?.let { lastListener?.onResult(it) }
    }

    override fun cancel() {
        cancels++
    }

    override fun release() {
        releaseCalls++
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceNoteControllerTest {

    private val clock = { 1_760_000_000_000L }

    private fun controller(
        scope: CoroutineScope,
        stt: ControllerFakeStt,
        files: ControllerFakeFiles,
        store: VoiceNoteStore,
    ): VoiceNoteController = VoiceNoteController(
        scope = scope,
        speechToText = stt,
        recorder = VoiceNoteRecorder(files),
        store = store,
        clock = clock,
        uuid = { "abcd1234" },
    )

    private fun store(
        files: ControllerFakeFiles,
        model: VoiceNoteModel = ControllerModel(),
        vault: VoiceNoteSink? = null,
        vaultConfigured: () -> Boolean = { true },
    ): VoiceNoteStore = VoiceNoteStore(
        files = files,
        model = model,
        clock = clock,
        uuid = { "note-1" },
        vault = vault,
        vaultConfigured = vaultConfigured,
    )

    private fun ControllerFakeStt.emitPcm(bytes: ByteArray, offset: Long) {
        lastListener?.onPcmChunk(bytes, bytes.size, offset)
    }

    @Test
    fun `start streams wav through pcm recorder and transcribes into state`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val stt = ControllerFakeStt()
        val files = ControllerFakeFiles()
        val controller = controller(scope, stt, files, store(files))

        controller.start()
        runCurrent()

        assertTrue(controller.state.value.active)
        assertEquals(1, stt.starts)
        assertEquals(RecognitionProfile.ManualDictation, stt.lastProfile)

        val pcm = byteArrayOf(1, 0, 2, 0)
        stt.emitPcm(pcm, 0)
        val wavPath = files.files.keys.single { it.startsWith("voice-notes/") && it.endsWith(".wav") }
        // Потоковый WAV: заголовок уже закрыт фактической длиной до finish.
        assertEquals(44 + 4, files.read(wavPath)!!.size)
        assertTrue(files.exists(wavPath))

        stt.lastListener?.onPartial("привет")
        runCurrent()
        assertEquals("привет", controller.state.value.transcript)
        assertEquals(ManualPhase.SpeechDetected, controller.state.value.phase)
    }

    @Test
    fun `text only session without pcm stores no empty wav`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val stt = ControllerFakeStt().apply { stopResult = "только текст" }
        val files = ControllerFakeFiles()
        val store = store(files)
        val controller = controller(scope, stt, files, store)

        controller.start()
        runCurrent()
        stt.lastListener?.onPartial("только текст")
        runCurrent()
        controller.stop()
        advanceUntilIdle()

        val note = store.list().single()
        assertEquals("только текст", note.text)
        assertNull(note.audioFileName, "без PCM пустой WAV не привязывается к заметке")
        assertTrue(files.files.keys.none { it.endsWith(".wav") }, "пустой WAV удалён с диска")
        assertTrue(controller.state.value.notice is VoiceNoteNotice.Saved)
    }

    @Test
    fun `stop saves markdown and wav pair as local draft when vault is not configured`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val stt = ControllerFakeStt().apply { stopResult = "привет мир" }
        val files = ControllerFakeFiles()
        val store = store(files)
        val controller = controller(scope, stt, files, store)

        controller.start()
        runCurrent()
        val pcm = ByteArray(8) { it.toByte() }
        stt.emitPcm(pcm, 0)
        stt.lastListener?.onPartial("привет мир")
        runCurrent()

        controller.stop()
        advanceUntilIdle()

        assertFalse(controller.state.value.active)
        val note = store.list().single()
        assertEquals("привет мир", note.text)
        assertTrue(note.isDraft, "без vault заметка остаётся локальным черновиком")
        assertNull(note.vaultPath)
        val wavName = assertNotNull(note.audioFileName)
        assertTrue(wavName.endsWith(".wav"))
        assertTrue(files.exists("voice-notes/$wavName"))
        assertTrue(files.exists(note.markdownPath))
        val md = files.read(note.markdownPath)!!.decodeToString()
        assertTrue("![[$wavName]]" in md, md)
        assertTrue("привет мир" in md, md)
        val wav = files.read("voice-notes/$wavName")!!
        assertEquals(44 + 8, wav.size)
        assertEquals(8, riffDataSize(wav))
        val notice = assertIs<VoiceNoteNotice.Saved>(controller.state.value.notice)
        assertEquals(note.id, notice.noteId)
        assertTrue(notice.isDraft)
        assertEquals(listOf(note.id), controller.state.value.notes.map { it.id })
    }

    @Test
    fun `stop suffix in partial auto stops and strips the command`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val stt = ControllerFakeStt().apply { stopResult = "купить хлеб стоп запись" }
        val files = ControllerFakeFiles()
        val store = store(files)
        val controller = controller(scope, stt, files, store)

        controller.start()
        runCurrent()
        stt.emitPcm(ByteArray(4), 0)
        stt.lastListener?.onPartial("купить хлеб стоп запись")
        runCurrent()
        advanceUntilIdle()

        assertFalse(controller.state.value.active)
        val note = store.list().single()
        assertEquals("купить хлеб", note.text)
        assertEquals("купить хлеб", controller.state.value.transcript)
        assertTrue(controller.state.value.notice is VoiceNoteNotice.Saved)
    }

    @Test
    fun `stop suffix in final result is stripped on explicit stop`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val stt = ControllerFakeStt().apply { stopResult = "идея для стартапа. Стоп заметка!" }
        val files = ControllerFakeFiles()
        val store = store(files)
        val controller = controller(scope, stt, files, store)

        controller.start()
        runCurrent()
        stt.emitPcm(ByteArray(4), 0)
        stt.lastListener?.onPartial("идея для стартапа.")
        runCurrent()

        controller.stop()
        advanceUntilIdle()

        assertEquals("идея для стартапа.", store.list().single().text)
    }

    @Test
    fun `configured vault receives the wav and markdown pair automatically`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val stt = ControllerFakeStt().apply { stopResult = "заметка в vault" }
        val files = ControllerFakeFiles()
        val vault = ControllerVault()
        val store = store(files, vault = vault, vaultConfigured = { true })
        val controller = controller(scope, stt, files, store)

        controller.start()
        runCurrent()
        stt.emitPcm(ByteArray(6), 0)
        controller.stop()
        advanceUntilIdle()

        val note = store.list().single()
        assertFalse(note.isDraft)
        assertEquals("Voice Notes/${note.fileName}.md", note.vaultPath)
        val wavName = assertNotNull(note.audioFileName)
        assertTrue(vault.audio.containsKey(wavName))
        val vaultMd = vault.markdown[note.vaultPath!!] ?: error("markdown не попал в vault")
        assertTrue("заметка в vault" in vaultMd, vaultMd)
        assertTrue("![[$wavName]]" in vaultMd, vaultMd)
        assertTrue(assertIs<VoiceNoteNotice.Saved>(controller.state.value.notice).isDraft.not())
    }

    @Test
    fun `vault failure keeps the local draft and reports the failure`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val stt = ControllerFakeStt().apply { stopResult = "черновик при сбое" }
        val files = ControllerFakeFiles()
        val vault = ControllerVault().apply { failOnMarkdown = true }
        val store = store(files, vault = vault, vaultConfigured = { true })
        val controller = controller(scope, stt, files, store)

        controller.start()
        runCurrent()
        stt.emitPcm(ByteArray(6), 0)
        controller.stop()
        advanceUntilIdle()

        assertFalse(controller.state.value.active)
        assertEquals("черновик при сбое", controller.state.value.transcript)
        assertNotNull(controller.state.value.error)
        val notice = assertIs<VoiceNoteNotice.Failed>(controller.state.value.notice)
        assertTrue(notice.draftKept)
        val draft = store.list().single()
        assertEquals("черновик при сбое", draft.text)
        assertTrue(draft.isDraft)
        assertNotNull(draft.audioFileName)
        val md = files.read(draft.markdownPath)!!.decodeToString()
        assertTrue("черновик при сбое" in md, md)
        assertTrue("draft: true" in md, md)
        assertTrue(vault.markdown.isEmpty())
    }

    @Test
    fun `speech error mid recording saves the spoken draft and reports failure`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val stt = ControllerFakeStt()
        val files = ControllerFakeFiles()
        val store = store(files)
        val controller = controller(scope, stt, files, store)

        controller.start()
        runCurrent()
        stt.emitPcm(ByteArray(4), 0)
        stt.lastListener?.onPartial("частичный текст")
        runCurrent()
        stt.lastListener?.onError(SpeechToTextError.Failed)
        runCurrent()
        advanceUntilIdle()

        assertFalse(controller.state.value.active)
        val notice = assertIs<VoiceNoteNotice.Failed>(controller.state.value.notice)
        assertTrue(notice.draftKept)
        val draft = store.list().single()
        assertEquals("частичный текст", draft.text)
        assertNotNull(draft.audioFileName)
        assertEquals("частичный текст", controller.state.value.transcript)
    }

    @Test
    fun `cancel discards the partial wav and creates no note`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val stt = ControllerFakeStt()
        val files = ControllerFakeFiles()
        val store = store(files)
        val controller = controller(scope, stt, files, store)

        controller.start()
        runCurrent()
        stt.emitPcm(ByteArray(4), 0)
        stt.lastListener?.onPartial("выбросить")
        runCurrent()

        controller.cancel()
        advanceUntilIdle()

        assertFalse(controller.state.value.active)
        assertTrue(store.list().isEmpty())
        assertTrue(files.files.keys.none { it.endsWith(".wav") }, "недописанный WAV удалён")
    }

    @Test
    fun `crud edit delete and explicit model bound translation keep the original`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val stt = ControllerFakeStt()
        val files = ControllerFakeFiles()
        val model = ControllerModel(answer = "nuevo")
        val store = store(files, model = model)
        val controller = controller(scope, stt, files, store)

        val created = store.create(VoiceNoteDraft(text = "старый", audioFileName = null))
        controller.refreshNotes()
        assertEquals(listOf(created.id), controller.state.value.notes.map { it.id })

        // Правка текста.
        controller.saveTextEdit(created.id, "новый текст")
        advanceUntilIdle()
        assertEquals("новый текст", store.get(created.id)!!.text)
        assertIs<VoiceNoteNotice.Updated>(controller.state.value.notice)

        // Перевод не запускался сам по себе.
        assertEquals(0, model.calls)

        controller.translate(
            id = created.id,
            language = "испанский",
            instanceId = "inst-7",
            modelId = "model-x",
        )
        advanceUntilIdle()
        assertEquals(1, model.calls)
        assertEquals("inst-7", model.lastInstanceId)
        assertEquals("model-x", model.lastModelId)
        assertEquals("новый текст", model.lastUser)
        val translated = store.get(created.id)!!
        assertEquals("nuevo", translated.translatedText)
        assertEquals("новый текст", translated.text, "оригинал сохраняется")
        assertIs<VoiceNoteNotice.Translated>(controller.state.value.notice)

        // Удаление убирает и запись, и пару файлов.
        controller.deleteNote(created.id)
        advanceUntilIdle()
        assertNull(store.get(created.id))
        assertTrue(store.list().isEmpty())
        assertIs<VoiceNoteNotice.Deleted>(controller.state.value.notice)
    }

    @Test
    fun `translation refusal keeps the note unchanged and reports it`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val stt = ControllerFakeStt()
        val files = ControllerFakeFiles()
        val model = ControllerModel(answer = null)
        val store = store(files, model = model)
        val controller = controller(scope, stt, files, store)
        val created = store.create(VoiceNoteDraft(text = "оригинал"))
        controller.refreshNotes()

        controller.translate(created.id, "английский")
        advanceUntilIdle()

        assertEquals(1, model.calls)
        val note = store.get(created.id)!!
        assertEquals("оригинал", note.text)
        assertNull(note.translatedText)
        val notice = assertIs<VoiceNoteNotice.Translated>(controller.state.value.notice)
        assertFalse(notice.translated)
    }

    @Test
    fun `edit failure keeps the edited text as draft and reports the error`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val stt = ControllerFakeStt()
        val files = ControllerFakeFiles()
        val vault = ControllerVault()
        val store = store(files, vault = vault, vaultConfigured = { true })
        val controller = controller(scope, stt, files, store)
        val created = store.create(VoiceNoteDraft(text = "исходный"))
        controller.refreshNotes()
        assertFalse(store.get(created.id)!!.isDraft)

        vault.failOnMarkdown = true
        controller.saveTextEdit(created.id, "исправленный")
        advanceUntilIdle()

        val note = store.get(created.id)!!
        assertEquals("исправленный", note.text)
        assertTrue(note.isDraft)
        val notice = assertIs<VoiceNoteNotice.OperationFailed>(controller.state.value.notice)
        assertEquals(created.id, notice.noteId)
        assertNotNull(controller.state.value.error)
    }

    @Test
    fun `sync retry pushes an unsynced draft to the vault`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val stt = ControllerFakeStt()
        val files = ControllerFakeFiles()
        val vault = ControllerVault()
        var configured = false
        val store = store(files, vault = vault, vaultConfigured = { configured })
        val controller = controller(scope, stt, files, store)

        val draft = store.create(VoiceNoteDraft(text = "позже в vault"))
        controller.refreshNotes()
        assertTrue(draft.isDraft)
        assertTrue(vault.markdown.isEmpty())

        configured = true
        controller.syncNote(draft.id)
        advanceUntilIdle()

        val synced = store.get(draft.id)!!
        assertFalse(synced.isDraft)
        assertTrue(vault.markdown.containsKey(synced.vaultPath))
        assertIs<VoiceNoteNotice.Synced>(controller.state.value.notice)
    }

    private fun riffDataSize(bytes: ByteArray): Int = (bytes[40].toInt() and 0xFF) or
        ((bytes[41].toInt() and 0xFF) shl 8) or
        ((bytes[42].toInt() and 0xFF) shl 16) or
        ((bytes[43].toInt() and 0xFF) shl 24)
}
