package com.pusios.pots.ui.media

import com.pusios.pots.data.AppSettings
import com.pusios.pots.media.AudioFlow
import com.pusios.pots.media.MediaGenerationRepository
import com.pusios.pots.media.MediaHistoryStore
import com.pusios.pots.media.MediaProvider
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The dock's «✨» button must read the toolbar mode (and the remembered audio
 * flow) at click time and enhance the prompt for THAT content type — image,
 * video, music or voice-over — instead of always enhancing as an image. The
 * cleaned answer lands in the draft of that mode only; an empty prompt, a
 * blank answer or a failed call never overwrite the draft and surface an error.
 *
 * Lives in desktopTest: the view model wires the real project store, which is
 * redirected into a throwaway home (the established pattern). Fully offline —
 * the fake provider and the fake enhancer never reach a network.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MediaStudioEnhanceWiringTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var fakeHome: File
    private lateinit var originalHome: String

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fakeHome = kotlin.io.path.createTempDirectory("pots-enhance-wiring").toFile()
        originalHome = System.getProperty("user.home")
        System.setProperty("user.home", fakeHome.absolutePath)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
        System.setProperty("user.home", originalHome)
        fakeHome.deleteRecursively()
    }

    private fun newViewModel(enhancer: suspend (String) -> String): MediaStudioViewModel {
        val scope = CoroutineScope(SupervisorJob() + testDispatcher)
        val repository = MediaGenerationRepository(OfflineProvider(), scope)
        val history = MediaHistoryStore(repository, scope, persistDispatcher = testDispatcher) { "" }
        return MediaStudioViewModel(
            appSettings = AppSettings(MapSettings()),
            apiKeyProvider = { "" },
            instanceIdProvider = { "enhance-test" },
            repository = repository,
            history = history,
            enhancer = enhancer,
        )
    }

    /** Enhances [prompt] in [mode]/[flow] and returns the template the enhancer saw. */
    private fun TestScope.enhanceCaptured(mode: MediaMode, flow: AudioFlow?, prompt: String): String {
        var captured = ""
        var result = ""
        val viewModel = newViewModel { text ->
            captured = text
            "улучшенный текст"
        }
        runCurrent()
        viewModel.selectMode(mode)
        if (flow != null) viewModel.selectAudioFlow(flow)
        viewModel.enhancePrompt(prompt) { result = it }
        runCurrent()
        assertEquals("улучшенный текст", result)
        assertTrue(captured.contains("Запрос: $prompt"), captured)
        return captured
    }

    @Test
    fun imageModeEnhancesAsImage() = runTest(testDispatcher) {
        assertTrue(enhanceCaptured(MediaMode.Image, null, "кот").contains("изображения"))
    }

    @Test
    fun videoModeEnhancesAsVideo() = runTest(testDispatcher) {
        val captured = enhanceCaptured(MediaMode.Video, null, "дрон над городом")
        assertTrue(captured.contains("видео"), captured)
        assertTrue(captured.contains("движение"), captured)
        assertTrue(captured.contains("камер"), captured)
        assertTrue(captured.contains("реплик"), captured)
    }

    @Test
    fun audioTtsFlowEnhancesForVoiceover() = runTest(testDispatcher) {
        val captured = enhanceCaptured(MediaMode.Audio, AudioFlow.Tts, "Привет, запятая, мир")
        assertTrue(captured.contains("озвуч"), captured)
        assertTrue(captured.contains("ремарк"), captured)
    }

    @Test
    fun audioMusicFlowEnhancesAsMusicWithLyricsRequest() = runTest(testDispatcher) {
        val captured = enhanceCaptured(MediaMode.Audio, AudioFlow.Music, "лоуфай бит")
        assertTrue(captured.contains("музык"), captured)
        assertTrue(captured.contains("[Verse 1]"), captured)
        assertTrue(captured.contains("ПОЛНЫЙ текст песни"), captured)
    }

    @Test
    fun resultIsWrittenToCurrentModeDraftOnly() = runTest(testDispatcher) {
        val viewModel = newViewModel { "```\n[Verse 1]\nНовая строка песни\n```" }
        runCurrent()
        viewModel.selectMode(MediaMode.Audio)
        viewModel.selectAudioFlow(AudioFlow.Music)
        viewModel.setDraft(MediaMode.Audio, AudioFlow.Music, "трек про любовь")
        viewModel.setDraft(MediaMode.Image, AudioFlow.Music, "кот на крыше")
        runCurrent()

        var result = ""
        viewModel.enhancePrompt("трек про любовь") { result = it }
        runCurrent()

        val musicKey = mediaDraftKey(MediaMode.Audio, AudioFlow.Music)
        val imageKey = mediaDraftKey(MediaMode.Image, AudioFlow.Music)
        assertEquals("[Verse 1]\nНовая строка песни", result)
        assertEquals("[Verse 1]\nНовая строка песни", viewModel.drafts.value[musicKey])
        assertEquals("кот на крыше", viewModel.drafts.value[imageKey])
        assertNull(viewModel.error.value)
        assertTrue(!viewModel.isEnhancing.value)
    }

    @Test
    fun emptyPromptNeverCallsTheEnhancer() = runTest(testDispatcher) {
        var calls = 0
        val viewModel = newViewModel {
            calls++
            "не должно появиться"
        }
        viewModel.setDraft(MediaMode.Image, AudioFlow.Music, "кот")
        runCurrent()

        viewModel.enhancePrompt("   ")
        runCurrent()

        assertEquals(0, calls)
        assertEquals("кот", viewModel.drafts.value[mediaDraftKey(MediaMode.Image, AudioFlow.Music)])
        assertNull(viewModel.error.value)
        assertTrue(!viewModel.isEnhancing.value)
    }

    @Test
    fun enhancerFailureShowsErrorAndKeepsDraft() = runTest(testDispatcher) {
        val viewModel = newViewModel { error("offline test: enhancer failed") }
        runCurrent()
        viewModel.setDraft(MediaMode.Image, AudioFlow.Music, "кот на крыше")
        runCurrent()

        viewModel.enhancePrompt("кот на крыше")
        runCurrent()

        assertNotNull(viewModel.error.value, "enhancer failure must surface an error")
        assertEquals("кот на крыше", viewModel.drafts.value[mediaDraftKey(MediaMode.Image, AudioFlow.Music)])
        assertTrue(!viewModel.isEnhancing.value)
    }

    @Test
    fun blankEnhancerAnswerShowsErrorAndKeepsDraft() = runTest(testDispatcher) {
        val viewModel = newViewModel { "  \n```\n```\n" }
        runCurrent()
        viewModel.setDraft(MediaMode.Image, AudioFlow.Music, "кот на крыше")
        runCurrent()

        var called = false
        viewModel.enhancePrompt("кот на крыше") { called = true }
        runCurrent()

        assertNotNull(viewModel.error.value, "blank answer must surface an error")
        assertTrue(!called)
        assertEquals("кот на крыше", viewModel.drafts.value[mediaDraftKey(MediaMode.Image, AudioFlow.Music)])
        assertTrue(!viewModel.isEnhancing.value)
    }

    @Test
    fun enhancementIsBlockedWhileOneIsAlreadyRunning() = runTest(testDispatcher) {
        val gate = CompletableDeferred<String>()
        var calls = 0
        val viewModel = newViewModel {
            calls++
            gate.await()
        }
        runCurrent()
        viewModel.setDraft(MediaMode.Image, AudioFlow.Music, "кот")

        viewModel.enhancePrompt("кот")
        runCurrent()
        assertTrue(viewModel.isEnhancing.value)

        // A second tap while the first call is in flight is ignored.
        viewModel.enhancePrompt("кот")
        runCurrent()
        assertEquals(1, calls)

        gate.complete("улучшенный кот")
        runCurrent()
        assertEquals(1, calls)
        assertTrue(!viewModel.isEnhancing.value)
        assertEquals("улучшенный кот", viewModel.drafts.value[mediaDraftKey(MediaMode.Image, AudioFlow.Music)])
    }

    /** Every network method refuses: the suite must never reach a provider. */
    private class OfflineProvider : MediaProvider {
        override suspend fun listModels(key: String) = emptyList<com.pusios.pots.media.MediaModel>()
        override suspend fun quotePrice(key: String, request: com.pusios.pots.media.MediaJobRequest) = error("offline test: no provider calls")
        override suspend fun submitJob(key: String, request: com.pusios.pots.media.MediaJobRequest) = error("offline test: no provider calls")
        override suspend fun pollJob(key: String, jobId: String) = error("offline test: no provider calls")
        override suspend fun downloadResult(key: String, url: String) = error("offline test: no provider calls")
    }
}
