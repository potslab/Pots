package com.pusios.pots.ui.media

import com.pusios.pots.data.AppSettings
import com.pusios.pots.media.AudioFlow
import com.pusios.pots.media.MediaGenerationRepository
import com.pusios.pots.media.MediaHistoryEntry
import com.pusios.pots.media.MediaHistoryStore
import com.pusios.pots.media.MediaJobRequest
import com.pusios.pots.media.MediaJobState
import com.pusios.pots.media.MediaJobStatus
import com.pusios.pots.media.MediaKind
import com.pusios.pots.media.MediaModel
import com.pusios.pots.media.MediaPriceQuote
import com.pusios.pots.media.MediaProvider
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Suno returns two tracks in `resultUrls`: both must land on the canvas, the
 * journal must remember both, placing a chosen version must not duplicate
 * layers, and a later state update with local paths must not re-place them.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MediaStudioMultiTrackWiringTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var fakeHome: File
    private lateinit var originalHome: String

    private val url0 = "https://plusvibeapi.ru/api/media/file/abc/0?sig=x"
    private val url1 = "https://plusvibeapi.ru/api/media/file/abc/1?sig=y"
    private val path0 = "media/jobs/job-1/0.mp3"
    private val path1 = "media/jobs/job-1/1.mp3"

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fakeHome = kotlin.io.path.createTempDirectory("pots-multi-track-vm").toFile()
        originalHome = System.getProperty("user.home")
        System.setProperty("user.home", fakeHome.absolutePath)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
        System.setProperty("user.home", originalHome)
        fakeHome.deleteRecursively()
    }

    private class ScriptedProvider(
        private val catalog: List<MediaModel>,
        var polls: ArrayDeque<MediaJobState> = ArrayDeque(),
        var failingUrls: Set<String> = emptySet(),
    ) : MediaProvider {
        val downloaded = mutableListOf<String>()

        override suspend fun listModels(key: String): List<MediaModel> = catalog
        override suspend fun quotePrice(key: String, request: MediaJobRequest) = MediaPriceQuote(priceRub = 1.0, quoteId = "q1")
        override suspend fun submitJob(key: String, request: MediaJobRequest) = MediaJobState(jobId = "job-1", status = MediaJobStatus.Submitting)
        override suspend fun pollJob(key: String, jobId: String): MediaJobState = polls.removeFirstOrNull() ?: MediaJobState(jobId = jobId, status = MediaJobStatus.Fail)

        override suspend fun downloadResult(key: String, url: String): ByteArray {
            downloaded += url
            if (url in failingUrls) throw IllegalStateException("download failed: $url")
            return "bytes:$url".encodeToByteArray()
        }
    }

    private fun TestScope.harness(provider: MediaProvider): Pair<MediaStudioViewModel, MediaGenerationRepository> {
        val scope = CoroutineScope(SupervisorJob() + testDispatcher)
        val repository = MediaGenerationRepository(provider, scope)
        val history = MediaHistoryStore(repository, scope, persistDispatcher = testDispatcher) { "key" }
        val viewModel = MediaStudioViewModel(
            appSettings = AppSettings(MapSettings()),
            apiKeyProvider = { "key" },
            instanceIdProvider = { "multi-track-test" },
            repository = repository,
            history = history,
            enhancer = { it },
            videoAspectProber = { null },
        )
        return viewModel to repository
    }

    private fun musicCatalog() = listOf(MediaModel(id = "suno", kind = MediaKind.Music))

    private fun success(jobId: String) = MediaJobState(
        jobId = jobId,
        status = MediaJobStatus.Success,
        resultUrls = listOf(url0, url1),
    )

    @Test
    fun autoPlacePutsBothTracksAndJournalKeepsBoth() = runTest(testDispatcher) {
        val provider = ScriptedProvider(
            catalog = musicCatalog(),
            polls = ArrayDeque(
                listOf(
                    MediaJobState(jobId = "job-1", status = MediaJobStatus.Processing),
                    success("job-1"),
                ),
            ),
        )
        val (viewModel, _) = harness(provider)
        runCurrent()
        viewModel.selectMode(MediaMode.Audio)
        viewModel.selectAudioFlow(AudioFlow.Music)

        viewModel.generateAudio("бит")
        runCurrent()
        advanceTimeBy(3_000)
        runCurrent()
        advanceTimeBy(6_000)
        runCurrent()

        val layers = viewModel.elements.value.filterIsInstance<AudioLayer>()
        assertEquals(2, layers.size, "both Suno tracks must land on the canvas")
        assertEquals(setOf(url0, url1), layers.mapNotNull { it.url }.toSet())
        assertEquals(setOf(path0, path1), layers.map { it.localPath }.toSet())

        val entry = viewModel.historyEntries.value.single()
        assertEquals(2, entry.trackCount)
        assertEquals(listOf(url0, url1), entry.trackUrls)
        assertEquals(listOf(path0, path1), entry.localPaths)
        assertEquals(url1, entry.trackUrl(1))
        assertEquals(path1, entry.trackSource(1))
    }

    @Test
    fun stateUpdateWithLocalPathsDoesNotDuplicateLayers() = runTest(testDispatcher) {
        val provider = ScriptedProvider(
            catalog = musicCatalog(),
            polls = ArrayDeque(listOf(success("job-1"))),
            failingUrls = setOf(url0, url1),
        )
        val (viewModel, repository) = harness(provider)
        runCurrent()
        viewModel.selectMode(MediaMode.Audio)
        viewModel.selectAudioFlow(AudioFlow.Music)

        viewModel.generateAudio("бит")
        runCurrent()
        advanceTimeBy(3_000)
        runCurrent()

        val first = viewModel.elements.value.filterIsInstance<AudioLayer>()
        assertEquals(2, first.size)
        assertEquals(setOf(url0, url1), first.mapNotNull { it.url }.toSet())
        assertTrue(first.all { it.localPath == null })

        // A later state carries the downloaded local paths for the same tracks.
        provider.failingUrls = emptySet()
        provider.polls = ArrayDeque(
            listOf(
                MediaJobState(
                    jobId = "job-1",
                    status = MediaJobStatus.Success,
                    resultUrls = listOf(url0, url1),
                    localPaths = listOf(path0, path1),
                    localPath = path0,
                ),
            ),
        )
        repository.resume("key", "job-1", kind = MediaKind.Music)
        runCurrent()

        val after = viewModel.elements.value.filterIsInstance<AudioLayer>()
        assertEquals(2, after.size, "auto-place must not duplicate layers when localPaths arrive")
        assertEquals(setOf(url0, url1), after.mapNotNull { it.url }.toSet())
        assertEquals(listOf(path0, path1), viewModel.historyEntries.value.single().localPaths)
    }

    @Test
    fun placeOnCanvasAddsSelectedTrackAndDoesNotDuplicate() = runTest(testDispatcher) {
        val localId = "local-two-12345678"
        val journal = File(fakeHome, ".pots/media/history.json")
        journal.parentFile!!.mkdirs()
        journal.writeText(
            """[{"localId":"$localId","createdAtMs":1,"isVideo":false,"isAudio":true,"model":"suno",
               "provider":"PlusVibeAPI","prompt":"бит","status":"Success","jobId":"job-7",
               "resultUrl":"$url0","resultUrls":["$url0","$url1"],
               "localPath":"media/jobs/job-7/0.mp3",
               "localPaths":["media/jobs/job-7/0.mp3","media/jobs/job-7/1.mp3"],"priceRub":10.0}]
            """.trimIndent(),
        )
        val provider = ScriptedProvider(catalog = musicCatalog())
        val (viewModel, _) = harness(provider)
        runCurrent()

        viewModel.placeOnCanvas(localId, 1)
        val layer = assertIs<AudioLayer>(viewModel.elements.value.single())
        assertEquals(url1, layer.url)
        assertEquals("media/jobs/job-7/1.mp3", layer.localPath)

        viewModel.placeOnCanvas(localId, 1)
        assertEquals(1, viewModel.elements.value.size, "the same track must not be added twice")

        viewModel.placeOnCanvas(localId, 0)
        val layers = viewModel.elements.value.filterIsInstance<AudioLayer>()
        assertEquals(2, layers.size)
        assertEquals(setOf(url0, url1), layers.mapNotNull { it.url }.toSet())
    }

    @Test
    fun repeatClearsTrackListsOnTheNewEntry() = runTest(testDispatcher) {
        val localId = "local-two-12345678"
        val journal = File(fakeHome, ".pots/media/history.json")
        journal.parentFile!!.mkdirs()
        journal.writeText(
            """[{"localId":"$localId","createdAtMs":1,"isVideo":false,"isAudio":true,"model":"suno",
               "provider":"PlusVibeAPI","prompt":"бит","status":"Success","jobId":"job-7",
               "resultUrl":"$url0","resultUrls":["$url0","$url1"],
               "localPath":"media/jobs/job-7/0.mp3",
               "localPaths":["media/jobs/job-7/0.mp3","media/jobs/job-7/1.mp3"],"priceRub":10.0}]
            """.trimIndent(),
        )
        val provider = ScriptedProvider(catalog = musicCatalog())
        val (viewModel, _) = harness(provider)
        runCurrent()

        viewModel.repeat(localId)
        runCurrent()
        val repeated = viewModel.historyEntries.value.first { it.localId != localId }
        assertNull(repeated.resultUrl)
        assertTrue(repeated.resultUrls.isEmpty())
        assertNull(repeated.localPath)
        assertTrue(repeated.localPaths.isEmpty())

        // Let the background poll reach its terminal state so runTest does not spin on virtual time.
        advanceTimeBy(3_000)
        runCurrent()
    }
}
