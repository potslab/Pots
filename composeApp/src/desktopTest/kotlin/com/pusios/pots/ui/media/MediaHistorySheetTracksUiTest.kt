package com.pusios.pots.ui.media

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import com.pusios.pots.media.MediaHistoryEntry
import com.pusios.pots.media.MediaHistoryStatus
import kotlin.test.Test

/**
 * Two Suno tracks render as two journal cards with per-version meta lines.
 * The ModalBottomSheet host is an AWT dialog on desktop and cannot run headless,
 * so the test drives the extracted body composable.
 */
@OptIn(ExperimentalTestApi::class)
class MediaHistorySheetTracksUiTest {

    private val twoTrackEntry = MediaHistoryEntry(
        localId = "local-two-12345678",
        createdAtMs = 1L,
        isVideo = false,
        isAudio = true,
        model = "suno",
        prompt = "бит",
        status = MediaHistoryStatus.Success,
        jobId = "job-1",
        priceRub = 10.0,
        resultUrl = "https://x/0",
        localPath = "media/jobs/job-1/0.mp3",
        resultUrls = listOf("https://x/0", "https://x/1"),
        localPaths = listOf("media/jobs/job-1/0.mp3", "media/jobs/job-1/1.mp3"),
    )

    @Test
    fun twoTrackEntryShowsTwoCardsWithVersionMetaLine() = runComposeUiTest {
        setContent {
            MaterialTheme {
                MediaHistorySheetContent(
                    entries = listOf(twoTrackEntry),
                    onOpen = { _, _ -> },
                    onSave = { _, _ -> },
                    onRepeat = {},
                    onPlaceOnCanvas = { _, _ -> },
                    onDelete = {},
                    onRequestClear = {},
                )
            }
        }
        waitForIdle()

        onAllNodesWithText("бит").assertCountEquals(2)
        onNodeWithText("suno · PlusVibeAPI · 10.0 ₽ (списано) · версия 1 из 2").assertExists()
        onNodeWithText("suno · PlusVibeAPI · 10.0 ₽ (списано) · версия 2 из 2").assertExists()
    }
}
