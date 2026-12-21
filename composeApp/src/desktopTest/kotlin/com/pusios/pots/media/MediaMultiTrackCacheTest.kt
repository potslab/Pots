package com.pusios.pots.media

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Suno returns up to two tracks in `resultUrls`; the repository must cache all
 * of them under indexed paths and keep going when one download fails.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MediaMultiTrackCacheTest {

    private val dispatcher = StandardTestDispatcher()
    private lateinit var fakeHome: File
    private lateinit var originalHome: String

    @BeforeTest
    fun setUp() {
        fakeHome = kotlin.io.path.createTempDirectory("pots-multi-track").toFile()
        originalHome = System.getProperty("user.home")
        System.setProperty("user.home", fakeHome.absolutePath)
    }

    @AfterTest
    fun tearDown() {
        System.setProperty("user.home", originalHome)
        fakeHome.deleteRecursively()
    }

    private class FakeProvider(private val failingUrls: Set<String> = emptySet()) : MediaProvider {
        val downloaded = mutableListOf<String>()
        var polls: ArrayDeque<MediaJobState> = ArrayDeque()

        override suspend fun listModels(key: String): List<MediaModel> = emptyList()
        override suspend fun quotePrice(key: String, request: MediaJobRequest) = MediaPriceQuote(priceRub = 1.0, quoteId = "q1")
        override suspend fun submitJob(key: String, request: MediaJobRequest) = MediaJobState(jobId = "job-1", status = MediaJobStatus.Submitting)
        override suspend fun pollJob(key: String, jobId: String): MediaJobState = polls.removeFirst()

        override suspend fun downloadResult(key: String, url: String): ByteArray {
            downloaded += url
            if (url in failingUrls) throw IllegalStateException("download failed: $url")
            return "bytes:$url".encodeToByteArray()
        }
    }

    private fun success(
        urls: List<String> = listOf("https://x/0", "https://x/1"),
        localPaths: List<String?> = emptyList(),
        localPath: String? = null,
    ) = MediaJobState(
        jobId = "job-1",
        status = MediaJobStatus.Success,
        kind = MediaKind.Music,
        resultUrls = urls,
        localPath = localPath,
        localPaths = localPaths,
    )

    @Test
    fun downloadsBothTracksAndSkipsAlreadyCached() = runTest(dispatcher) {
        val provider = FakeProvider()
        val repository = MediaGenerationRepository(provider, CoroutineScope(SupervisorJob() + dispatcher))
        val updates = mutableListOf<MediaJobState>()

        repository.downloadAndCache("key", success()) { updates += it }

        assertEquals(listOf("https://x/0", "https://x/1"), provider.downloaded)
        val cached = updates.single()
        assertEquals(listOf("media/jobs/job-1/0.mp3", "media/jobs/job-1/1.mp3"), cached.localPaths)
        assertEquals("media/jobs/job-1/0.mp3", cached.localPath)
        assertEquals(listOf("https://x/0", "https://x/1"), cached.resultUrls)
        assertTrue(File(fakeHome, ".pots/media/jobs/job-1/0.mp3").exists())
        assertTrue(File(fakeHome, ".pots/media/jobs/job-1/1.mp3").exists())

        repository.downloadAndCache("key", cached) { updates += it }
        assertEquals(listOf("https://x/0", "https://x/1"), provider.downloaded, "already cached tracks must not be downloaded again")
    }

    @Test
    fun firstTrackFailureStillDownloadsSecond() = runTest(dispatcher) {
        val provider = FakeProvider(failingUrls = setOf("https://x/0"))
        val repository = MediaGenerationRepository(provider, CoroutineScope(SupervisorJob() + dispatcher))
        val updates = mutableListOf<MediaJobState>()

        repository.downloadAndCache("key", success()) { updates += it }

        assertEquals(listOf("https://x/0", "https://x/1"), provider.downloaded)
        val cached = updates.single()
        assertEquals(listOf(null, "media/jobs/job-1/1.mp3"), cached.localPaths)
        assertEquals("media/jobs/job-1/1.mp3", cached.localPath)
        assertEquals(listOf("https://x/0", "https://x/1"), cached.resultUrls)
        assertFalse(File(fakeHome, ".pots/media/jobs/job-1/0.mp3").exists())
        assertTrue(File(fakeHome, ".pots/media/jobs/job-1/1.mp3").exists())
    }

    @Test
    fun secondTrackFailureStillKeepsFirst() = runTest(dispatcher) {
        val provider = FakeProvider(failingUrls = setOf("https://x/1"))
        val repository = MediaGenerationRepository(provider, CoroutineScope(SupervisorJob() + dispatcher))
        val updates = mutableListOf<MediaJobState>()

        repository.downloadAndCache("key", success()) { updates += it }

        val cached = updates.single()
        assertEquals(listOf("media/jobs/job-1/0.mp3", null), cached.localPaths)
        assertEquals("media/jobs/job-1/0.mp3", cached.localPath)
        assertNull(cached.localPaths[1])
        assertTrue(File(fakeHome, ".pots/media/jobs/job-1/0.mp3").exists())
        assertFalse(File(fakeHome, ".pots/media/jobs/job-1/1.mp3").exists())
    }

    @Test
    fun pollingDownloadsMissingTrackIndex() = runTest(dispatcher) {
        val provider = FakeProvider()
        provider.polls = ArrayDeque(
            listOf(
                success(
                    urls = listOf("https://x/0", "https://x/1"),
                    localPaths = listOf("media/jobs/job-1/0.mp3", null),
                    localPath = "media/jobs/job-1/0.mp3",
                ),
            ),
        )
        val repository = MediaGenerationRepository(provider, CoroutineScope(SupervisorJob() + dispatcher))

        repository.startPolling("key", "job-1")
        runCurrent()
        advanceTimeBy(3_000)
        runCurrent()

        assertEquals(listOf("https://x/1"), provider.downloaded)
        val state = repository.jobs.value.getValue("job-1")
        assertEquals(listOf("media/jobs/job-1/0.mp3", "media/jobs/job-1/1.mp3"), state.localPaths)
    }

    @Test
    fun resumeDownloadsMissingTrackIndexAfterPartialCache() = runTest(dispatcher) {
        val provider = FakeProvider()
        provider.polls = ArrayDeque(
            listOf(
                success(
                    urls = listOf("https://x/0", "https://x/1"),
                    localPaths = listOf(null, "media/jobs/job-1/1.mp3"),
                    localPath = "media/jobs/job-1/1.mp3",
                ),
            ),
        )
        val repository = MediaGenerationRepository(provider, CoroutineScope(SupervisorJob() + dispatcher))

        repository.resume("key", "job-1", kind = MediaKind.Music)

        assertEquals(listOf("https://x/0"), provider.downloaded)
        val state = repository.jobs.value.getValue("job-1")
        assertEquals(listOf("media/jobs/job-1/0.mp3", "media/jobs/job-1/1.mp3"), state.localPaths)
        assertEquals("media/jobs/job-1/0.mp3", state.localPath)
    }
}
