package com.pusios.pots.ui.media

import com.pusios.pots.media.MediaHistoryEntry
import com.pusios.pots.media.MediaHistoryStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Helpers that split a multi-track generation into journal cards. */
class MediaHistorySheetTracksTest {

    private fun entry(
        resultUrls: List<String> = listOf("https://x/0", "https://x/1"),
        localPaths: List<String?> = listOf("media/jobs/j/0.mp3", "media/jobs/j/1.mp3"),
        status: MediaHistoryStatus = MediaHistoryStatus.Success,
        priceRub: Double? = 10.0,
    ) = MediaHistoryEntry(
        localId = "local-two-12345678",
        createdAtMs = 1L,
        isVideo = false,
        isAudio = true,
        model = "suno",
        prompt = "бит",
        status = status,
        jobId = "job-1",
        priceRub = priceRub,
        resultUrl = resultUrls.firstOrNull(),
        localPath = localPaths.firstOrNull { it != null },
        resultUrls = resultUrls,
        localPaths = localPaths,
    )

    @Test
    fun twoTrackEntryBecomesTwoCardsWithUniqueKeys() {
        val rows = historyRows(listOf(entry()))
        assertEquals(2, rows.size)
        assertEquals(listOf(0, 1), rows.map { it.trackIndex })
        assertEquals(listOf("local-two-12345678:0", "local-two-12345678:1"), rows.map { it.key })
        assertEquals(2, rows.map { it.key }.toSet().size)
    }

    @Test
    fun singleTrackEntryStaysOneCard() {
        val single = entry(
            resultUrls = listOf("https://x/0"),
            localPaths = listOf("media/jobs/j/0.mp3"),
        )
        val rows = historyRows(listOf(single))
        assertEquals(1, rows.size)
        assertEquals("local-two-12345678:0", rows.single().key)
    }

    @Test
    fun multiTrackMetaLineNamesTheVersion() {
        val e = entry()
        val first = historyMetaLine(e, 0)
        val second = historyMetaLine(e, 1)
        assertTrue(first.contains("suno"))
        assertTrue(first.contains("PlusVibeAPI"))
        assertTrue(first.contains("10.0 ₽"))
        assertTrue(first.endsWith("версия 1 из 2"), first)
        assertTrue(second.endsWith("версия 2 из 2"), second)
    }

    @Test
    fun singleTrackMetaLineHasNoVersionSuffix() {
        val single = entry(
            resultUrls = listOf("https://x/0"),
            localPaths = listOf("media/jobs/j/0.mp3"),
        )
        assertFalse(historyMetaLine(single, 0).contains("версия"))
    }

    @Test
    fun deleteMessageMentionsBothVersionsOnlyForMultiTrack() {
        assertTrue(historyDeleteMessage(entry()).contains("обе версии"))
        val single = entry(resultUrls = listOf("https://x/0"), localPaths = listOf("media/jobs/j/0.mp3"))
        assertFalse(historyDeleteMessage(single).contains("обе версии"))
    }

    @Test
    fun summaryCountsFinishedTracksButOnePricePerGeneration() {
        val active = MediaHistoryEntry(
            localId = "active",
            createdAtMs = 2L,
            isVideo = false,
            model = "suno",
            prompt = "ещё",
            status = MediaHistoryStatus.Processing,
        )
        val summary = historySummary(listOf(active, entry(priceRub = 10.0)))
        assertEquals("в работе: 1 · готово: 2 · списано: 10.0 ₽", summary)
    }

    @Test
    fun galleryNameIsDistinguishableForMultiTrack() {
        assertEquals("pots-12345678", galleryBaseName("12345678-abcd", 0, 1))
        assertEquals("pots-12345678-v1", galleryBaseName("12345678-abcd", 0, 2))
        assertEquals("pots-12345678-v2", galleryBaseName("12345678-abcd", 1, 2))
    }
}
