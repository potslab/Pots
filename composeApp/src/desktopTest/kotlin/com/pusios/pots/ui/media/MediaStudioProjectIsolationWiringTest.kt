package com.pusios.pots.ui.media

import com.pusios.pots.data.AppSettings
import com.pusios.pots.media.MEDIA_PROJECT_SCHEMA_VERSION
import com.pusios.pots.media.MediaGenerationRepository
import com.pusios.pots.media.MediaHistoryStatus
import com.pusios.pots.media.MediaHistoryStore
import com.pusios.pots.media.MediaJobRequest
import com.pusios.pots.media.MediaJobState
import com.pusios.pots.media.MediaJobStatus
import com.pusios.pots.media.MediaKind
import com.pusios.pots.media.MediaModel
import com.pusios.pots.media.MediaPriceQuote
import com.pusios.pots.media.MediaProjectElement
import com.pusios.pots.media.MediaProjectFile
import com.pusios.pots.media.MediaProvider
import com.pusios.pots.media.encodeMediaProject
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A new/other project must not inherit the results of the previous one: the
 * canvas shows the project's own elements plus results of requests sent in
 * it. `repository.jobs` keeps the whole queue (and the journal keeps every
 * generation), so the auto-place side of the jobs collector is scoped to the
 * project session the job was submitted in.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MediaStudioProjectIsolationWiringTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var fakeHome: File
    private lateinit var originalHome: String

    private val urlA = "https://plusvibeapi.ru/api/media/file/aaa/0?sig=a"
    private val urlB = "https://plusvibeapi.ru/api/media/file/bbb/0?sig=b"
    private val urlC = "https://plusvibeapi.ru/api/media/file/ccc/0?sig=c"

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fakeHome = kotlin.io.path.createTempDirectory("pots-project-isolation").toFile()
        originalHome = System.getProperty("user.home")
        System.setProperty("user.home", fakeHome.absolutePath)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
        System.setProperty("user.home", originalHome)
        fakeHome.deleteRecursively()
    }

    /** Scripted queue: `polls[jobId]` answers successive polls, job ids are `job-1`, `job-2`, … */
    private class ScriptedJobsProvider(private val catalog: List<MediaModel>) : MediaProvider {
        val polls = mutableMapOf<String, ArrayDeque<MediaJobState>>()
        private var nextJob = 1

        override suspend fun listModels(apiKey: String): List<MediaModel> = catalog
        override suspend fun quotePrice(apiKey: String, request: MediaJobRequest) = MediaPriceQuote(priceRub = 1.0, quoteId = "q")
        override suspend fun submitJob(apiKey: String, request: MediaJobRequest) = MediaJobState(jobId = "job-${nextJob++}", status = MediaJobStatus.Submitting)

        override suspend fun pollJob(apiKey: String, jobId: String): MediaJobState = polls[jobId]?.removeFirstOrNull() ?: MediaJobState(jobId = jobId, status = MediaJobStatus.Fail)

        override suspend fun downloadResult(apiKey: String, url: String): ByteArray = "bytes:$url".encodeToByteArray()
    }

    private fun imageCatalog() = listOf(MediaModel(id = "img", kind = MediaKind.Image))

    private fun success(jobId: String, url: String) = MediaJobState(
        jobId = jobId,
        status = MediaJobStatus.Success,
        resultUrls = listOf(url),
    )

    private fun processing(jobId: String) = MediaJobState(jobId = jobId, status = MediaJobStatus.Processing)

    private class Harness(
        val viewModel: MediaStudioViewModel,
        val repository: MediaGenerationRepository,
        val provider: ScriptedJobsProvider,
    )

    private fun TestScope.harness(provider: ScriptedJobsProvider): Harness {
        val scope = CoroutineScope(SupervisorJob() + testDispatcher)
        val repository = MediaGenerationRepository(provider, scope)
        val history = MediaHistoryStore(repository, scope, persistDispatcher = testDispatcher) { "key" }
        val viewModel = MediaStudioViewModel(
            appSettings = AppSettings(MapSettings()),
            apiKeyProvider = { "key" },
            instanceIdProvider = { "isolation-test" },
            repository = repository,
            history = history,
            enhancer = { it },
            videoAspectProber = { null },
        )
        return Harness(viewModel, repository, provider)
    }

    private fun TestScope.advance(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    private fun MediaStudioViewModel.canvasUrls(): List<String?> = elements.value.filterIsInstance<MediaLayer>().map { it.url }

    /** Criterion 1: after «Новый проект» the canvas stays empty even when old jobs finish. */
    @Test
    fun newProjectStaysEmptyWhenOldJobFinishes() = runTest(testDispatcher) {
        val provider = ScriptedJobsProvider(imageCatalog())
        provider.polls["job-1"] = ArrayDeque(listOf(success("job-1", urlA)))
        provider.polls["job-2"] = ArrayDeque(listOf(processing("job-2"), success("job-2", urlB)))
        val h = harness(provider)
        runCurrent()

        h.viewModel.generateImage("кот")
        runCurrent()
        advance(3_000)
        assertEquals(listOf(urlA), h.viewModel.canvasUrls())

        // A second request is still running in P1 when «Новый проект» is pressed.
        h.viewModel.generateImage("пёс")
        runCurrent()
        h.viewModel.newProject()
        runCurrent()
        assertTrue(h.viewModel.elements.value.isEmpty(), "canvas must be empty after «Новый проект»")

        // The old in-flight job completes: repository.jobs re-emits with both old successes.
        advance(3_000)
        assertTrue(h.viewModel.elements.value.isEmpty(), "nothing from P1 may appear in the new project")
        advance(6_000)
        assertTrue(h.viewModel.elements.value.isEmpty(), "finished P1 results must not land on the new canvas")

        assertEquals(
            2,
            h.viewModel.historyEntries.value.count { it.status == MediaHistoryStatus.Success },
            "the journal keeps both generations",
        )
    }

    /** Criterion 2: the first request in P2 is not blocked by the old job and only its result lands. */
    @Test
    fun newProjectRequestOnlyShowsItsOwnResult() = runTest(testDispatcher) {
        val provider = ScriptedJobsProvider(imageCatalog())
        provider.polls["job-1"] = ArrayDeque(listOf(success("job-1", urlA)))
        provider.polls["job-2"] = ArrayDeque(listOf(processing("job-2"), success("job-2", urlB)))
        provider.polls["job-3"] = ArrayDeque(listOf(success("job-3", urlC)))
        val h = harness(provider)
        runCurrent()

        h.viewModel.generateImage("A")
        runCurrent()
        advance(3_000)
        assertEquals(listOf(urlA), h.viewModel.canvasUrls())

        h.viewModel.generateImage("B")
        runCurrent()
        h.viewModel.newProject()
        runCurrent()

        advance(3_000) // job-2 → Processing
        assertTrue(h.viewModel.elements.value.isEmpty())

        // The old job is still running, but P2 gets its own request through.
        h.viewModel.generateImage("C")
        runCurrent()
        assertEquals(MediaJobStatus.Submitting, h.viewModel.jobs.value["job-3"]?.status, "P2 request must not be blocked by the P1 job")
        advance(3_000) // job-3 → Success
        assertEquals(listOf(urlC), h.viewModel.canvasUrls())

        advance(3_000) // job-2 → Success (P1 result)
        assertEquals(listOf(urlC), h.viewModel.canvasUrls(), "only the P2 result belongs on the P2 canvas")

        assertEquals(
            3,
            h.viewModel.historyEntries.value.count { it.status == MediaHistoryStatus.Success },
            "the journal keeps all three generations",
        )
    }

    /** Criterion 3 (open): opening a saved project shows exactly its elements. */
    @Test
    fun openProjectShowsOnlyItsElementsNotOtherSuccessJobs() = runTest(testDispatcher) {
        val provider = ScriptedJobsProvider(imageCatalog())
        provider.polls["job-1"] = ArrayDeque(listOf(success("job-1", urlA)))
        provider.polls["job-2"] = ArrayDeque(listOf(success("job-2", urlB)))
        val h = harness(provider)
        runCurrent()

        h.viewModel.generateImage("A")
        runCurrent()
        advance(3_000)
        assertTrue(h.viewModel.saveProjectNow())
        val saved = h.viewModel.projects.value.single()

        h.viewModel.newProject()
        runCurrent()
        h.viewModel.generateImage("B")
        runCurrent()
        advance(3_000)
        assertEquals(listOf(urlB), h.viewModel.canvasUrls())

        h.viewModel.openProject(saved.id)
        assertEquals(listOf(urlA), h.viewModel.canvasUrls())

        // A jobs re-emission carrying both old successes must not append the foreign one.
        provider.polls["job-1"] = ArrayDeque(listOf(success("job-1", urlA).copy(progress = 0.8f)))
        h.repository.resume("key", "job-1", kind = MediaKind.Image)
        runCurrent()
        assertEquals(listOf(urlA), h.viewModel.canvasUrls(), "old Success jobs outside the project must not be appended")
    }

    /** Criterion 3 (import): an imported project shows only its own elements. */
    @Test
    fun importedProjectShowsOnlyItsElementsNotOldSuccessJobs() = runTest(testDispatcher) {
        val provider = ScriptedJobsProvider(imageCatalog())
        provider.polls["job-1"] = ArrayDeque(listOf(success("job-1", urlA)))
        val h = harness(provider)
        runCurrent()

        h.viewModel.generateImage("A")
        runCurrent()
        advance(3_000)
        assertEquals(listOf(urlA), h.viewModel.canvasUrls())

        val incoming = MediaProjectFile(
            schemaVersion = MEDIA_PROJECT_SCHEMA_VERSION,
            name = "Импорт",
            createdAtMs = 1,
            updatedAtMs = 2,
            elements = listOf(
                MediaProjectElement(
                    id = "imported-1",
                    kind = "Image",
                    url = "https://example.invalid/imported.png",
                    zIndex = 0,
                ),
            ),
        )
        assertTrue(h.viewModel.importProject(encodeMediaProject(incoming).encodeToByteArray()))
        assertEquals(listOf("https://example.invalid/imported.png"), h.viewModel.canvasUrls())

        provider.polls["job-1"] = ArrayDeque(listOf(success("job-1", urlA).copy(progress = 0.4f)))
        h.repository.resume("key", "job-1", kind = MediaKind.Image)
        runCurrent()
        assertEquals(listOf("https://example.invalid/imported.png"), h.viewModel.canvasUrls())
    }

    /** Criterion 4: a job from P1 finishing while P2 is open does not land in P2; the journal keeps it. */
    @Test
    fun inFlightJobFromOldProjectCompletesIntoJournalNotIntoNewProject() = runTest(testDispatcher) {
        val provider = ScriptedJobsProvider(imageCatalog())
        provider.polls["job-1"] = ArrayDeque(listOf(processing("job-1"), success("job-1", urlA)))
        val h = harness(provider)
        runCurrent()

        h.viewModel.generateImage("A")
        runCurrent()
        advance(3_000)
        assertEquals(MediaJobStatus.Processing, h.viewModel.jobs.value["job-1"]?.status)

        h.viewModel.newProject()
        runCurrent()
        advance(6_000)

        assertTrue(h.viewModel.elements.value.isEmpty())
        assertNull(h.viewModel.justFinished.value, "a foreign job must not announce itself as finished in the new project")
        assertEquals(MediaJobStatus.Success, h.viewModel.jobs.value["job-1"]?.status)
        val entry = h.viewModel.historyEntries.value.single()
        assertEquals(MediaHistoryStatus.Success, entry.status)
        assertEquals(urlA, entry.resultUrl)
    }

    /** Criterion 5: repeated jobs emissions never duplicate a track of the current project. */
    @Test
    fun repeatedEmissionsDoNotDuplicateCurrentProjectLayers() = runTest(testDispatcher) {
        val provider = ScriptedJobsProvider(imageCatalog())
        provider.polls["job-1"] = ArrayDeque(listOf(success("job-1", urlA)))
        val h = harness(provider)
        runCurrent()

        h.viewModel.generateImage("A")
        runCurrent()
        advance(3_000)
        assertEquals(1, h.viewModel.elements.value.size)

        provider.polls["job-1"] = ArrayDeque(listOf(success("job-1", urlA).copy(progress = 0.9f)))
        h.repository.resume("key", "job-1", kind = MediaKind.Image)
        runCurrent()

        provider.polls["job-1"] = ArrayDeque(listOf(success("job-1", urlA).copy(progress = 0.95f, localPaths = listOf("media/jobs/job-1/0.png"))))
        h.repository.resume("key", "job-1", kind = MediaKind.Image)
        runCurrent()

        assertEquals(1, h.viewModel.elements.value.size, "repeated jobs emissions must not duplicate layers")
        assertEquals(listOf(urlA), h.viewModel.canvasUrls())
    }

    /** The explicit «Вставить на канвас» from the journal stays a deliberate user action in any project. */
    @Test
    fun explicitPlaceOnCanvasStillWorksAfterProjectSwitch() = runTest(testDispatcher) {
        val provider = ScriptedJobsProvider(imageCatalog())
        provider.polls["job-1"] = ArrayDeque(listOf(success("job-1", urlA)))
        val h = harness(provider)
        runCurrent()

        h.viewModel.generateImage("A")
        runCurrent()
        advance(3_000)
        val localId = h.viewModel.historyEntries.value.single().localId

        h.viewModel.newProject()
        runCurrent()
        assertTrue(h.viewModel.elements.value.isEmpty())

        h.viewModel.placeOnCanvas(localId)
        assertEquals(listOf(urlA), h.viewModel.canvasUrls())
    }

    /** Restore of the active project keeps working: an in-flight job from the previous run lands once. */
    @Test
    fun restoredActiveProjectStillGetsItsInFlightResultOnce() = runTest(testDispatcher) {
        val projectsDir = File(fakeHome, ".pots/media/projects").apply { mkdirs() }
        val active = MediaProjectFile(
            schemaVersion = MEDIA_PROJECT_SCHEMA_VERSION,
            name = "Активный",
            createdAtMs = 1,
            updatedAtMs = 2,
        )
        File(projectsDir, "active.potsproj").writeText(encodeMediaProject(active))
        val journal = File(fakeHome, ".pots/media/history.json")
        journal.parentFile!!.mkdirs()
        journal.writeText(
            """[{"localId":"local-active-1","createdAtMs":1,"isVideo":false,"isAudio":false,"model":"img",
               "prompt":"в полёте","status":"Processing","jobId":"job-1","priceRub":null}]
            """.trimIndent(),
        )
        val provider = ScriptedJobsProvider(imageCatalog())
        provider.polls["job-1"] = ArrayDeque(listOf(success("job-1", urlA)))
        val h = harness(provider)
        runCurrent()

        assertEquals(listOf(urlA), h.viewModel.canvasUrls())

        provider.polls["job-1"] = ArrayDeque(listOf(success("job-1", urlA).copy(progress = 0.5f)))
        h.repository.resume("key", "job-1", kind = MediaKind.Image)
        runCurrent()
        assertEquals(1, h.viewModel.elements.value.size, "the restored result lands exactly once")
        assertEquals(MediaHistoryStatus.Success, h.viewModel.historyEntries.value.single().status)
    }

    /** A failed generation of the previous project must not show its card in the new one. */
    @Test
    fun failedGenerationOfPreviousProjectDoesNotRaiseACardInNewOne() = runTest(testDispatcher) {
        val provider = ScriptedJobsProvider(imageCatalog())
        provider.polls["job-1"] = ArrayDeque(
            listOf(MediaJobState(jobId = "job-1", status = MediaJobStatus.Fail, failMsg = "сбой провайдера")),
        )
        val h = harness(provider)
        runCurrent()

        h.viewModel.generateImage("кот")
        runCurrent()
        advance(3_000)
        assertTrue(h.viewModel.lastGenerationError.value != null, "the failed request shows its card")

        h.viewModel.newProject()
        runCurrent()
        assertNull(h.viewModel.lastGenerationError.value, "the new project starts without the old failure")

        // A tick of the jobs stream in the new project must not bring the old card back.
        h.viewModel.generateImage("пёс")
        runCurrent()
        assertNull(h.viewModel.lastGenerationError.value)
    }
}
