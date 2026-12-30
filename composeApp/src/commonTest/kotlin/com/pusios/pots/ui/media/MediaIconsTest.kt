package com.pusios.pots.ui.media

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The §9 icon set of the studio's new actions (W0). */
class MediaIconsTest {

    private val setIcons: Map<String, ImageVector> = mapOf(
        "MediaUndoIcon" to MediaUndoIcon,
        "MediaProjectsIcon" to MediaProjectsIcon,
        "MediaProjectSaveIcon" to MediaProjectSaveIcon,
        "MediaErrorIcon" to MediaErrorIcon,
        "MediaWarningIcon" to MediaWarningIcon,
    )

    @Test
    fun `icon set objects are 24 dp vectors with path data`() {
        setIcons.forEach { (name, icon) ->
            assertEquals(24.dp, icon.defaultWidth, "$name defaultWidth")
            assertEquals(24.dp, icon.defaultHeight, "$name defaultHeight")
            assertEquals(24f, icon.viewportWidth, "$name viewportWidth")
            assertEquals(24f, icon.viewportHeight, "$name viewportHeight")
            assertTrue(icon.root.size >= 1, "$name has no path")
        }
    }

    @Test
    fun `material exceptions are real icons`() {
        assertEquals(24.dp, MediaRedoIcon.defaultWidth)
        assertEquals(24.dp, MediaRecenterIcon.defaultWidth)
        assertTrue(MediaRedoIcon.root.size >= 1)
        assertTrue(MediaRecenterIcon.root.size >= 1)
    }
}
