package com.pusios.pots.ui.settings

import com.pusios.pots.update.POTS_RELEASES_PAGE
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The «Страница релиза» link under the update button: the notes page of the release the check
 * found, and the channel's live apps page before that — never the dead GitHub repository.
 */
class AppUpdateUiStateTest {

    @Test
    fun beforeAnyCheckTheLinkOpensTheAppsPage() {
        assertEquals("https://pots.guru/apps/", AppUpdateUiState().releasePageUrl)
        assertEquals(POTS_RELEASES_PAGE, AppUpdateUiState().releasePageUrl)
    }

    @Test
    fun aFoundReleasePointsTheLinkAtItsOwnNotes() {
        val state = AppUpdateUiState(
            versionName = "3.21.5",
            pageUrl = "https://pots.guru/apps/notes/3.21.5.md",
        )

        assertEquals("https://pots.guru/apps/notes/3.21.5.md", state.releasePageUrl)
    }
}
