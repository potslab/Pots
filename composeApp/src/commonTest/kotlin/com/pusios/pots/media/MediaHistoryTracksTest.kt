package com.pusios.pots.media

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Journal entries can carry several result tracks (Suno returns up to two). */
class MediaHistoryTracksTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private class NoopProvider : MediaProvider {
        override suspend fun listModels(key: String): List<MediaModel> = emptyList()
        override suspend fun quotePrice(key: String, request: MediaJobRequest) = MediaPriceQuote(priceRub = 0.0)
        override suspend fun submitJob(key: String, request: MediaJobRequest) = MediaJobState(jobId = "j", status = MediaJobStatus.Submitting)
        override suspend fun pollJob(key: String, jobId: String) = MediaJobState(jobId = jobId, status = MediaJobStatus.Fail)
        override suspend fun downloadResult(key: String, url: String): ByteArray = ByteArray(0)
    }

    private fun entry(
        resultUrls: List<String> = emptyList(),
        localPaths: List<String?> = emptyList(),
        resultUrl: String? = resultUrls.firstOrNull(),
        localPath: String? = localPaths.firstOrNull { it != null },
        status: MediaHistoryStatus = MediaHistoryStatus.Success,
    ) = MediaHistoryEntry(
        localId = "local-1",
        createdAtMs = 1L,
        isVideo = false,
        isAudio = true,
        model = "suno",
        prompt = "бит",
        status = status,
        jobId = "job-1",
        resultUrl = resultUrl,
        localPath = localPath,
        resultUrls = resultUrls,
        localPaths = localPaths,
    )

    @Test
    fun applyingKeepsAllTracks() {
        val repository = MediaGenerationRepository(NoopProvider(), CoroutineScope(SupervisorJob()))
        val store = MediaHistoryStore(repository, CoroutineScope(SupervisorJob())) { "" }
        val state = MediaJobState(
            jobId = "job-1",
            status = MediaJobStatus.Success,
            kind = MediaKind.Music,
            resultUrls = listOf("https://x/0", "https://x/1"),
            localPaths = listOf("media/jobs/job-1/0.mp3", "media/jobs/job-1/1.mp3"),
            localPath = "media/jobs/job-1/0.mp3",
        )
        val updated = with(store) { entry(status = MediaHistoryStatus.Processing).applying(state) }

        assertEquals(listOf("https://x/0", "https://x/1"), updated.resultUrls)
        assertEquals(listOf("media/jobs/job-1/0.mp3", "media/jobs/job-1/1.mp3"), updated.localPaths)
        assertEquals("https://x/0", updated.resultUrl)
        assertEquals("media/jobs/job-1/0.mp3", updated.localPath)
        assertEquals(2, updated.trackCount)
        assertEquals("https://x/0", updated.trackUrl(0))
        assertEquals("https://x/1", updated.trackUrl(1))
        assertEquals("media/jobs/job-1/1.mp3", updated.trackLocalPath(1))
        assertEquals("media/jobs/job-1/1.mp3", updated.trackSource(1))
        assertTrue(updated.hasPreview)
    }

    @Test
    fun trackSourceFallsBackToUrlWhenPathMissing() {
        val e = entry(
            resultUrls = listOf("https://x/0", "https://x/1"),
            localPaths = listOf("media/jobs/job-1/0.mp3", null),
        )
        assertEquals("https://x/1", e.trackSource(1))
        assertEquals("media/jobs/job-1/0.mp3", e.trackSource(0))
        assertTrue(e.hasPreview)
    }

    @Test
    fun oldJournalJsonWithoutTrackListsDecodesAsSingleTrack() {
        val old = """
        [{"localId":"x","createdAtMs":1,"isVideo":false,"isAudio":true,"model":"suno","provider":"PlusVibeAPI",
          "prompt":"бит","opts":{},"references":[],"droppedReferences":0,"status":"Success","jobId":"j1",
          "resultUrl":"https://x/0","localPath":"media/jobs/j1/0.mp3"}]
        """.trimIndent()
        val entries = json.decodeFromString<List<MediaHistoryEntry>>(old)
        val decoded = entries.single()
        assertEquals(1, decoded.trackCount)
        assertEquals(listOf("https://x/0"), decoded.trackUrls)
        assertEquals(listOf("media/jobs/j1/0.mp3"), decoded.trackPaths)
        assertEquals("media/jobs/j1/0.mp3", decoded.trackSource(0))
        assertTrue(decoded.hasPreview)
    }

    @Test
    fun oldJsonWithoutAnyResultHasSingleTrackWithoutPreview() {
        val old = """
        [{"localId":"x","createdAtMs":1,"isVideo":false,"model":"suno","provider":"PlusVibeAPI",
          "prompt":"бит","opts":{},"references":[],"droppedReferences":0,"status":"Failed","jobId":"j1"}]
        """.trimIndent()
        val decoded = json.decodeFromString<List<MediaHistoryEntry>>(old).single()
        assertEquals(1, decoded.trackCount)
        assertNull(decoded.trackSource(0))
        assertFalse(decoded.hasPreview)
    }

    @Test
    fun twoTrackEntryRoundTripsThroughJournalJson() {
        val e = entry(
            resultUrls = listOf("https://x/0", "https://x/1"),
            localPaths = listOf("media/jobs/job-1/0.mp3", null),
        )
        val text = json.encodeToString(MediaHistoryEntry.serializer(), e)
        val back = json.decodeFromString(MediaHistoryEntry.serializer(), text)
        assertEquals(e, back)
        assertEquals(2, back.trackCount)
        assertEquals("https://x/1", back.trackSource(1))
    }
}
