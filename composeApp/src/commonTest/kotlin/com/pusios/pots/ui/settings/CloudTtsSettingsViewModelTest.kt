package com.pusios.pots.ui.settings

import app.cash.turbine.Event
import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import com.pusios.pots.DaemonController
import com.pusios.pots.data.Service
import com.pusios.pots.data.TaskScheduler
import com.pusios.pots.data.TtsEngine
import com.pusios.pots.media.DEFAULT_CLOUD_TTS_MODEL
import com.pusios.pots.media.MediaCapValue
import com.pusios.pots.media.MediaJobRequest
import com.pusios.pots.media.MediaJobState
import com.pusios.pots.media.MediaJobStatus
import com.pusios.pots.media.MediaKind
import com.pusios.pots.media.MediaModel
import com.pusios.pots.media.MediaParamDef
import com.pusios.pots.media.MediaPriceQuote
import com.pusios.pots.media.MediaProvider
import com.pusios.pots.testutil.FakeDataRepository
import com.pusios.pots.tools.AppPermission
import com.pusios.pots.tools.PermissionController
import com.pusios.pots.ui.media.MediaAudioEngine
import com.pusios.pots.ui.tts.CLOUD_TTS_TEST_PHRASE
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Cloud TTS settings flow: provider list built by capability, model/voice
 * catalogs loaded on demand through a fake provider, and the test-voice button
 * exercising the full synthesis path without network or sound.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CloudTtsSettingsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var repository: FakeDataRepository
    private lateinit var scheduler: TaskScheduler
    private lateinit var provider: FakeTtsProvider
    private lateinit var audio: FakeCloudAudio

    private val daemonController = object : DaemonController {
        override fun start() {}

        override fun stop() {}
    }
    private val notificationPermission = PermissionController(AppPermission.POST_NOTIFICATIONS)

    private fun voice(
        key: String,
        vararg values: String,
        type: String = "select",
        default: String? = null,
    ) = MediaParamDef(
        key = key,
        label = key,
        type = type,
        defaultValue = default,
        options = values.map { MediaCapValue(it) },
    )

    private fun ttsModel(id: String, vararg params: MediaParamDef, task: String = "tts") = MediaModel(
        id = id,
        kind = MediaKind.Audio,
        task = task,
        params = params.toList(),
    )

    // qwen3-tts comes first on purpose: the default model must be picked by
    // id (gpt-4o-mini-tts), not just taken from the top of the list.
    private fun catalog() = listOf(
        ttsModel("qwen3-tts", voice("qwen3_voice", "Cherry", "Ethan", default = "Ethan")),
        ttsModel("gpt-4o-mini-tts", voice("voice", "alloy", "nova", "shimmer")),
        ttsModel("voice-clone-tts", voice("voice_id", type = "text")),
        ttsModel("music", voice("voice", "x"), task = "music"),
    )

    private class FakeTtsProvider : MediaProvider {
        override val supportsTts: Boolean = true
        var catalog: List<MediaModel> = emptyList()
        var listModelsError: Exception? = null
        var submitError: Exception? = null
        val listModelsCalls = mutableListOf<String>()
        val submits = mutableListOf<MediaJobRequest>()
        private val audioBytes = "ID3-fake-cloud-tts".encodeToByteArray()

        override suspend fun listModels(apiKey: String): List<MediaModel> {
            listModelsCalls += apiKey
            listModelsError?.let { throw it }
            return catalog
        }

        override suspend fun quotePrice(apiKey: String, request: MediaJobRequest): MediaPriceQuote = MediaPriceQuote(priceRub = 1.0, quoteId = "mq-1")

        override suspend fun submitJob(apiKey: String, request: MediaJobRequest): MediaJobState {
            submits += request
            submitError?.let { throw it }
            return MediaJobState(jobId = "job-1", status = MediaJobStatus.Submitting)
        }

        override suspend fun pollJob(apiKey: String, jobId: String): MediaJobState = MediaJobState(
            jobId = jobId,
            status = MediaJobStatus.Success,
            resultUrls = listOf("https://cdn.test/tts.mp3"),
        )

        override suspend fun downloadResult(apiKey: String, url: String): ByteArray = audioBytes
    }

    private class FakeCloudAudio : MediaAudioEngine {
        override val isSupported: Boolean = true
        var loadedBytes: ByteArray? = null
        var playCalls = 0
        var releaseCalls = 0
        private var pollsLeft = 0

        override val durationMs: Long = 500L
        override val positionMs: Long = 0L
        override val isPlaying: Boolean
            get() = if (pollsLeft > 0) {
                pollsLeft -= 1
                true
            } else {
                false
            }

        override fun load(bytes: ByteArray) {
            loadedBytes = bytes
        }

        override fun play() {
            playCalls += 1
            pollsLeft = 1
        }

        override fun pause() = Unit

        override fun seek(positionMs: Long) = Unit

        override fun release() {
            releaseCalls += 1
            pollsLeft = 0
        }
    }

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        repository = FakeDataRepository()
        scheduler = TaskScheduler(repository, enabled = false)
        provider = FakeTtsProvider()
        audio = FakeCloudAudio()
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel() = SettingsViewModel(
        dataRepository = repository,
        daemonController = daemonController,
        notificationPermissionController = notificationPermission,
        taskScheduler = scheduler,
        backgroundDispatcher = testDispatcher,
        cloudTtsProviderFor = { provider },
        cloudTtsAudioEngineFactory = { audio },
    )

    private suspend fun ReceiveTurbine<SettingsUiState>.awaitWhere(
        predicate: (SettingsUiState) -> Boolean,
    ): SettingsUiState {
        while (true) {
            val item = awaitItem()
            if (predicate(item)) return item
        }
    }

    @Test
    fun onlyImageProvidersLeaveNoCloudProviderAndNoNetwork() = runTest {
        repository.setConfiguredServices(Service.Polza)
        val vm = viewModel()

        vm.state.test {
            val state = awaitItem()
            assertTrue(state.ttsCloudProviders.isEmpty())
            assertEquals("", state.ttsCloudProviderId)

            vm.actions.onLoadCloudTtsModels()
            testDispatcher.scheduler.advanceUntilIdle()

            assertTrue(provider.listModelsCalls.isEmpty(), "no provider to load from, no network")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun singleProviderIsChosenAutomatically() = runTest {
        repository.setConfiguredServices(Service.PlusVibe)
        val vm = viewModel()

        vm.state.test {
            val state = awaitItem()
            assertEquals(listOf("plusvibe"), state.ttsCloudProviders.map { it.instanceId })
            assertEquals("PlusVibeAPI", state.ttsCloudProviders.single().title)
            assertEquals("plusvibe", state.ttsCloudProviderId)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun multipleProvidersListedAndTheSavedInstanceWins() = runTest {
        repository.setConfiguredServices(Service.PlusVibe, Service.Gptunnel)
        repository.setTtsCloudServiceInstanceId("gptunnel")
        val vm = viewModel()

        vm.state.test {
            val state = awaitItem()
            assertEquals(listOf("plusvibe", "gptunnel"), state.ttsCloudProviders.map { it.instanceId })
            assertEquals("gptunnel", state.ttsCloudProviderId)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun removedSavedInstanceFallsBackToTheFirstProvider() = runTest {
        repository.setConfiguredServices(Service.PlusVibe, Service.Gptunnel)
        repository.setTtsCloudServiceInstanceId("vanished")
        val vm = viewModel()

        vm.state.test {
            val state = awaitItem()
            assertEquals("plusvibe", state.ttsCloudProviderId)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun loadModelsDefaultsToTheCheapestOpenAiTtsModelInsteadOfTheFirstListed() = runTest {
        repository.setConfiguredServices(Service.PlusVibe)
        repository.setInstanceApiKey("plusvibe", "key-plusvibe")
        provider.catalog = catalog()
        val vm = viewModel()

        vm.state.test {
            awaitItem()
            vm.actions.onLoadCloudTtsModels()
            testDispatcher.scheduler.advanceUntilIdle()
            val state = awaitWhere { it.ttsCloudModelsLoaded }

            assertEquals(listOf("qwen3-tts", "gpt-4o-mini-tts"), state.ttsCloudModels)
            assertEquals(DEFAULT_CLOUD_TTS_MODEL, state.ttsCloudModel)
            assertEquals(DEFAULT_CLOUD_TTS_MODEL, repository.getTtsCloudModel())
            assertFalse(state.isLoadingCloudTtsModels)
            assertFalse(state.ttsCloudModelsError)
            assertEquals(listOf("key-plusvibe"), provider.listModelsCalls)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun loadModelsKeepsASavedModelThatIsStillListed() = runTest {
        repository.setConfiguredServices(Service.PlusVibe)
        repository.setTtsCloudModel("qwen3-tts")
        provider.catalog = catalog()
        val vm = viewModel()

        vm.state.test {
            awaitItem()
            vm.actions.onLoadCloudTtsModels()
            testDispatcher.scheduler.advanceUntilIdle()
            val state = awaitWhere { it.ttsCloudModelsLoaded }

            assertEquals("qwen3-tts", state.ttsCloudModel)
            assertEquals("qwen3-tts", repository.getTtsCloudModel())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun loadModelsFallsBackToTheDefaultModelAndClearsAForeignVoice() = runTest {
        repository.setConfiguredServices(Service.PlusVibe)
        repository.setTtsCloudModel("gone-model")
        repository.setTtsCloudVoice("Cherry")
        provider.catalog = catalog()
        val vm = viewModel()

        vm.state.test {
            awaitItem()
            vm.actions.onLoadCloudTtsModels()
            testDispatcher.scheduler.advanceUntilIdle()
            val state = awaitWhere { it.ttsCloudModelsLoaded }

            assertEquals(DEFAULT_CLOUD_TTS_MODEL, state.ttsCloudModel)
            assertEquals("", state.ttsCloudVoice)
            assertEquals("", repository.getTtsCloudVoice())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun loadModelsFallsBackToTheFirstModelWhenTheDefaultIsMissing() = runTest {
        repository.setConfiguredServices(Service.PlusVibe)
        provider.catalog = listOf(
            ttsModel("qwen3-tts", voice("qwen3_voice", "Cherry", "Ethan")),
            ttsModel("kokoro-tts", voice("voice", "af_bella")),
        )
        val vm = viewModel()

        vm.state.test {
            awaitItem()
            vm.actions.onLoadCloudTtsModels()
            testDispatcher.scheduler.advanceUntilIdle()
            val state = awaitWhere { it.ttsCloudModelsLoaded }

            assertEquals(listOf("qwen3-tts", "kokoro-tts"), state.ttsCloudModels)
            assertEquals("qwen3-tts", state.ttsCloudModel)
            assertEquals("qwen3-tts", repository.getTtsCloudModel())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun freshSettingsStartOnTheBundledPiperVoice() = runTest {
        val vm = viewModel()

        vm.state.test {
            val state = awaitItem()
            assertEquals(TtsEngine.Piper, state.ttsEngine)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun loadModelsFailureSetsTheErrorFlag() = runTest {
        repository.setConfiguredServices(Service.PlusVibe)
        provider.listModelsError = IllegalStateException("catalog down")
        val vm = viewModel()

        vm.state.test {
            awaitItem()
            vm.actions.onLoadCloudTtsModels()
            testDispatcher.scheduler.advanceUntilIdle()
            val state = awaitWhere { it.ttsCloudModelsError }

            assertTrue(state.ttsCloudModels.isEmpty())
            assertFalse(state.ttsCloudModelsLoaded)
            assertFalse(state.isLoadingCloudTtsModels)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun loadVoicesRefreshesTheCatalogAndKeepsASavedVoice() = runTest {
        repository.setConfiguredServices(Service.PlusVibe)
        repository.setTtsCloudModel("gpt-4o-mini-tts")
        repository.setTtsCloudVoice("nova")
        provider.catalog = catalog()
        val vm = viewModel()

        vm.state.test {
            awaitItem()
            vm.actions.onLoadCloudTtsVoices()
            testDispatcher.scheduler.advanceUntilIdle()
            val state = awaitWhere { it.ttsCloudVoicesLoaded }

            assertEquals(listOf("alloy", "nova", "shimmer"), state.ttsCloudVoices)
            assertEquals("nova", state.ttsCloudVoice)
            assertEquals("nova", repository.getTtsCloudVoice())
            assertEquals(1, provider.listModelsCalls.size, "voices reload the catalog instead of caching forever")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun loadVoicesFallsBackToTheModelDefaultWhenSavedVoiceIsGone() = runTest {
        repository.setConfiguredServices(Service.PlusVibe)
        repository.setTtsCloudModel("qwen3-tts")
        repository.setTtsCloudVoice("ghost-voice")
        provider.catalog = catalog()
        val vm = viewModel()

        vm.state.test {
            awaitItem()
            vm.actions.onLoadCloudTtsVoices()
            testDispatcher.scheduler.advanceUntilIdle()
            val state = awaitWhere { it.ttsCloudVoicesLoaded }

            assertEquals(listOf("Cherry", "Ethan"), state.ttsCloudVoices)
            assertEquals("Ethan", state.ttsCloudVoice)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun loadVoicesForAModelMissingFromTheCatalogShowsEmptyNotAnError() = runTest {
        repository.setConfiguredServices(Service.PlusVibe)
        repository.setTtsCloudModel("not-in-catalog")
        provider.catalog = catalog()
        val vm = viewModel()

        vm.state.test {
            awaitItem()
            vm.actions.onLoadCloudTtsVoices()
            testDispatcher.scheduler.advanceUntilIdle()
            val state = awaitWhere { it.ttsCloudVoicesLoaded }

            assertTrue(state.ttsCloudVoices.isEmpty())
            assertEquals("", state.ttsCloudVoice)
            assertFalse(state.ttsCloudVoicesError)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun loadVoicesFailureSetsTheErrorFlag() = runTest {
        repository.setConfiguredServices(Service.PlusVibe)
        repository.setTtsCloudModel("gpt-4o-mini-tts")
        provider.listModelsError = IllegalStateException("catalog down")
        val vm = viewModel()

        vm.state.test {
            awaitItem()
            vm.actions.onLoadCloudTtsVoices()
            testDispatcher.scheduler.advanceUntilIdle()
            val state = awaitWhere { it.ttsCloudVoicesError }

            assertFalse(state.ttsCloudVoicesLoaded)
            assertFalse(state.isLoadingCloudTtsVoices)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun changingTheModelPersistsItAndResetsVoices() = runTest {
        repository.setConfiguredServices(Service.PlusVibe)
        repository.setTtsCloudModel("gpt-4o-mini-tts")
        repository.setTtsCloudVoice("nova")
        provider.catalog = catalog()
        val vm = viewModel()

        vm.state.test {
            awaitItem()
            vm.actions.onLoadCloudTtsVoices()
            testDispatcher.scheduler.advanceUntilIdle()
            awaitWhere { it.ttsCloudVoicesLoaded }

            vm.actions.onChangeTtsCloudModel("qwen3-tts")
            testDispatcher.scheduler.advanceUntilIdle()
            val state = awaitWhere { it.ttsCloudModel == "qwen3-tts" }

            assertEquals("qwen3-tts", repository.getTtsCloudModel())
            assertEquals("", repository.getTtsCloudVoice())
            assertTrue(state.ttsCloudVoices.isEmpty())
            assertEquals("", state.ttsCloudVoice)
            assertFalse(state.ttsCloudVoicesLoaded)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun changingTheProviderPersistsItAndResetsModelAndVoice() = runTest {
        repository.setConfiguredServices(Service.PlusVibe, Service.Gptunnel)
        repository.setTtsCloudModel("gpt-4o-mini-tts")
        repository.setTtsCloudVoice("alloy")
        val vm = viewModel()

        vm.state.test {
            awaitItem()
            vm.actions.onChangeTtsCloudProvider("gptunnel")
            testDispatcher.scheduler.advanceUntilIdle()
            val state = awaitWhere { it.ttsCloudProviderId == "gptunnel" }

            assertEquals("gptunnel", repository.getTtsCloudServiceInstanceId())
            assertEquals("", repository.getTtsCloudModel())
            assertEquals("", repository.getTtsCloudVoice())
            assertEquals("", state.ttsCloudModel)
            assertEquals("", state.ttsCloudVoice)
            assertTrue(state.ttsCloudModels.isEmpty())
            assertFalse(state.ttsCloudModelsLoaded)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun chosenVoiceIsPersisted() = runTest {
        repository.setConfiguredServices(Service.PlusVibe)
        repository.setTtsCloudModel("gpt-4o-mini-tts")
        val vm = viewModel()

        vm.state.test {
            awaitItem()
            vm.actions.onChangeTtsCloudVoice("shimmer")
            testDispatcher.scheduler.advanceUntilIdle()
            val state = awaitWhere { it.ttsCloudVoice == "shimmer" }

            assertEquals("shimmer", repository.getTtsCloudVoice())
            assertFalse(state.cloudTtsTestError)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun testVoiceSynthesizesThroughTheConfiguredTarget() = runTest {
        repository.setConfiguredServices(Service.PlusVibe)
        repository.setInstanceApiKey("plusvibe", "key-plusvibe")
        repository.setTtsCloudModel("gpt-4o-mini-tts")
        repository.setTtsCloudVoice("nova")
        provider.catalog = catalog()
        val vm = viewModel()

        vm.state.test {
            awaitItem()
            vm.actions.onTestCloudTtsVoice()
            testDispatcher.scheduler.advanceUntilIdle()
            val state = awaitWhere { !it.isTestingCloudVoice && it.ttsCloudModel.isNotBlank() }

            assertFalse(state.cloudTtsTestError)
            val submit = provider.submits.single()
            assertEquals("gpt-4o-mini-tts", submit.model)
            assertEquals("nova", submit.opts["voice"])
            assertEquals(CLOUD_TTS_TEST_PHRASE, submit.prompt)
            assertEquals(1, audio.playCalls)
            assertEquals("ID3-fake-cloud-tts".encodeToByteArray().toList(), audio.loadedBytes?.toList())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun testVoiceFailureShowsTheErrorAndStopsTesting() = runTest {
        repository.setConfiguredServices(Service.PlusVibe)
        repository.setTtsCloudModel("gpt-4o-mini-tts")
        repository.setTtsCloudVoice("nova")
        provider.catalog = catalog()
        provider.submitError = IllegalStateException("provider down")
        val vm = viewModel()

        vm.state.test {
            awaitItem()
            vm.actions.onTestCloudTtsVoice()
            testDispatcher.scheduler.advanceUntilIdle()
            val state = awaitWhere { it.cloudTtsTestError }

            assertFalse(state.isTestingCloudVoice)
            assertEquals(0, audio.playCalls)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun testVoiceIsIgnoredUntilAModelAndVoiceAreChosen() = runTest {
        repository.setConfiguredServices(Service.PlusVibe)
        provider.catalog = catalog()
        val vm = viewModel()

        vm.state.test {
            awaitItem()
            vm.actions.onTestCloudTtsVoice()
            testDispatcher.scheduler.advanceUntilIdle()

            assertTrue(provider.submits.isEmpty())
            assertTrue(provider.listModelsCalls.isEmpty())
            assertTrue(audio.loadedBytes == null)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun buildingTheViewModelNeverTouchesTheProvider() = runTest {
        repository.setConfiguredServices(Service.PlusVibe)
        provider.catalog = catalog()
        val vm = viewModel()

        vm.state.test {
            val state = awaitItem()
            assertEquals(listOf("plusvibe"), state.ttsCloudProviders.map { it.instanceId })
            assertTrue(provider.listModelsCalls.isEmpty(), "catalogs load only on a button press")
            cancelAndIgnoreRemainingEvents()
        }
    }

    // Same-session service edits (Настройки → Сервисы) must reach the Cloud TTS
    // card without an app restart: the provider list and the effective choice
    // are recomputed on every service-list refresh.

    private suspend fun ReceiveTurbine<SettingsUiState>.lastAfterIdle(): SettingsUiState {
        val last = cancelAndConsumeRemainingEvents()
            .filterIsInstance<Event.Item<SettingsUiState>>()
            .lastOrNull()?.value
        return requireNotNull(last) { "expected at least one state emission" }
    }

    @Test
    fun addingATtsServiceInTheSameSessionPutsItIntoTheProviderList() = runTest {
        val vm = viewModel()

        vm.state.test {
            val initial = awaitItem()
            assertTrue(initial.ttsCloudProviders.isEmpty())
            assertEquals("", initial.ttsCloudProviderId)

            vm.actions.onAddService(Service.PlusVibe)
            testDispatcher.scheduler.advanceUntilIdle()
            val state = lastAfterIdle()

            assertEquals(listOf("plusvibe"), state.ttsCloudProviders.map { it.instanceId })
            assertEquals("PlusVibeAPI", state.ttsCloudProviders.single().title)
            assertEquals("plusvibe", state.ttsCloudProviderId)
        }
    }

    @Test
    fun removingTheChosenProviderInTheSameSessionFallsBackToAnotherTtsService() = runTest {
        repository.setConfiguredServices(Service.PlusVibe, Service.Gptunnel)
        repository.setTtsCloudServiceInstanceId("gptunnel")
        val vm = viewModel()

        vm.state.test {
            val initial = awaitItem()
            assertEquals(listOf("plusvibe", "gptunnel"), initial.ttsCloudProviders.map { it.instanceId })
            assertEquals("gptunnel", initial.ttsCloudProviderId)

            vm.actions.onRemoveService("gptunnel")
            testDispatcher.scheduler.advanceUntilIdle()
            val state = lastAfterIdle()

            assertEquals(listOf("plusvibe"), state.ttsCloudProviders.map { it.instanceId })
            assertEquals("plusvibe", state.ttsCloudProviderId)
        }
    }

    @Test
    fun removingTheLastProviderLeavesNoChoiceAndDropsItsCatalog() = runTest {
        repository.setConfiguredServices(Service.PlusVibe, Service.Gptunnel)
        repository.setTtsCloudServiceInstanceId("gptunnel")
        repository.setTtsCloudModel("gpt-4o-mini-tts")
        repository.setTtsCloudVoice("nova")
        provider.catalog = catalog()
        val vm = viewModel()

        vm.state.test {
            awaitItem()
            vm.actions.onLoadCloudTtsModels()
            testDispatcher.scheduler.advanceUntilIdle()
            awaitWhere { it.ttsCloudModelsLoaded }

            vm.actions.onRemoveService("gptunnel")
            vm.actions.onRemoveService("plusvibe")
            testDispatcher.scheduler.advanceUntilIdle()
            val state = lastAfterIdle()

            assertTrue(state.ttsCloudProviders.isEmpty())
            assertEquals("", state.ttsCloudProviderId)
            assertTrue(state.ttsCloudModels.isEmpty())
            assertFalse(state.ttsCloudModelsLoaded)
            assertEquals("", state.ttsCloudModel)
            assertEquals("", state.ttsCloudVoice)
            assertEquals("", repository.getTtsCloudModel())
            assertEquals("", repository.getTtsCloudVoice())
        }
    }
}
