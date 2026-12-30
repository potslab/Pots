package com.pusios.pots.ui.media

import com.pusios.pots.data.AppSettings
import com.pusios.pots.media.MediaGenerationRepository
import com.pusios.pots.media.MediaHistoryStore
import com.pusios.pots.media.MediaJobRequest
import com.pusios.pots.media.MediaJobState
import com.pusios.pots.media.MediaJobStatus
import com.pusios.pots.media.MediaModel
import com.pusios.pots.media.MediaPriceQuote
import com.pusios.pots.media.MediaProvider
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import java.io.File
import kotlin.io.path.createTempDirectory

/**
 * The shared harness of the studio view-model tests (plan «Тестовый харнесс»):
 * a view model wired to a scripted offline provider, a test dispatcher and a
 * throwaway app home, so no test reaches the network or the real storage.
 *
 * Usage: `fixture.setUp()` in `@BeforeTest`, `fixture.tearDown()` in
 * `@AfterTest`, then `runTest(fixture.testDispatcher) { val vm =
 * fixture.newViewModel(); runCurrent(); … }`.
 *
 * [ScriptedMediaProvider] never talks to the network: every provider method
 * returns what the test configured, or throws when the test forbids it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class MediaStudioVmFixture {

    val testDispatcher = StandardTestDispatcher()
    lateinit var home: File
        private set
    private lateinit var originalHome: String

    /** Everything the [fileSaver] seam was asked to write, in call order. */
    val savedFiles = mutableListOf<SavedFile>()

    /** True when the file saver should throw: a refused device write. */
    var fileSaverFails = false

    /** Runs before every save; a test can suspend inside it to observe the busy flag. */
    var beforeSave: suspend () -> Unit = {}

    /** The catalog the provider answers with; set before [newViewModel]. */
    var catalog: List<MediaModel> = emptyList()

    /** What `submitJob` answers (a running job by default, one id per submit). */
    var onSubmit: (MediaJobRequest) -> MediaJobState = { request ->
        MediaJobState(
            jobId = "job-${request.model}-${submitted.size}",
            status = MediaJobStatus.Processing,
            model = request.model,
        )
    }

    /** What `pollJob` answers (a finished job by default). */
    var onPoll: (String) -> MediaJobState = { jobId ->
        MediaJobState(jobId = jobId, status = MediaJobStatus.Success)
    }

    val submitted = mutableListOf<MediaJobRequest>()
    var downloadCalls = 0

    /** The repository and journal of the last [newViewModel] call. */
    lateinit var repository: MediaGenerationRepository
        private set
    lateinit var history: MediaHistoryStore
        private set

    data class SavedFile(val name: String, val extension: String, val bytes: ByteArray)

    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        home = createTempDirectory("pots-studio-vm").toFile()
        originalHome = System.getProperty("user.home")
        System.setProperty("user.home", home.absolutePath)
    }

    fun tearDown() {
        Dispatchers.resetMain()
        System.setProperty("user.home", originalHome)
        home.deleteRecursively()
        savedFiles.clear()
        submitted.clear()
        downloadCalls = 0
        fileSaverFails = false
        catalog = emptyList()
    }

    /** The active autosave snapshot file under the throwaway home. */
    fun activeSnapshotFile(): File = File(home, ".pots/media/projects/active.potsproj")

    /**
     * Writes a tiny opaque PNG into the throwaway app storage and returns its
     * path, so canvas and export renders see real picture bytes.
     */
    fun writeSampleImage(path: String = "media/imports/pic.png"): String {
        val png = com.pusios.pots.media.encodeGridToPng(
            com.pusios.pots.media.PixelGrid(8, 8, IntArray(64) { 0xFFFF0000.toInt() }),
        )
        com.pusios.pots.writeAppStorageBytes(path, png)
        return path
    }

    private val provider = object : MediaProvider {
        override suspend fun listModels(key: String): List<MediaModel> = catalog

        override suspend fun quotePrice(key: String, request: MediaJobRequest): MediaPriceQuote = MediaPriceQuote(priceRub = 0.0)

        override suspend fun submitJob(key: String, request: MediaJobRequest): MediaJobState {
            submitted += request
            return onSubmit(request)
        }

        override suspend fun pollJob(key: String, jobId: String): MediaJobState = onPoll(jobId)

        override suspend fun downloadResult(key: String, url: String): ByteArray {
            downloadCalls += 1
            error("offline test provider: no downloads")
        }
    }

    fun newViewModel(
        apiKey: String = "",
        enhancer: suspend (String) -> String = { it },
    ): MediaStudioViewModel {
        val scope = CoroutineScope(SupervisorJob() + testDispatcher)
        val repository = MediaGenerationRepository(provider, scope)
        val history = MediaHistoryStore(repository, scope, persistDispatcher = testDispatcher) { "" }
        this.repository = repository
        this.history = history
        return MediaStudioViewModel(
            appSettings = AppSettings(MapSettings()),
            apiKeyProvider = { apiKey },
            instanceIdProvider = { "vm-fixture" },
            repository = repository,
            history = history,
            enhancer = enhancer,
            pixelDispatcher = testDispatcher,
            fileSaver = { bytes, name, extension ->
                beforeSave()
                if (fileSaverFails) error("refused by the test")
                savedFiles += SavedFile(name, extension, bytes)
            },
        )
    }
}
