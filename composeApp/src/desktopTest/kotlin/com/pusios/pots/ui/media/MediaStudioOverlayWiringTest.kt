package com.pusios.pots.ui.media

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Plan §6.1 / W1 + W9 / criterion 1: every modal surface of the studio is a
 * frame of the overlay stack — the top bar and the canvas open the right
 * surface, closing pops only that surface, the studio layout behind it never
 * moves, and no modal keeps a local flag of its own (§7 inv. 1).
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class MediaStudioOverlayWiringTest {

    private val fixture = MediaStudioVmFixture()

    @BeforeTest
    fun setUp() = fixture.setUp()

    @AfterTest
    fun tearDown() = fixture.tearDown()

    @Test
    fun `projects button opens the projects sheet over the untouched studio`() = runComposeUiTest {
        val vm = fixture.newViewModel()
        fixture.testDispatcher.scheduler.runCurrent()
        setContent { StudioScreenBox(vm) }
        waitForIdle()

        val topBarBefore = onNodeWithContentDescription("Проекты медиа-студии").fetchSemanticsNode().boundsInRoot
        val canvasBefore = onNodeWithContentDescription("Отменить действие").fetchSemanticsNode().boundsInRoot

        onNodeWithContentDescription("Проекты медиа-студии").performClick()
        waitForIdle()

        onNodeWithText("Сохранить копию").assertExists()
        // The studio behind is not re-laid-out by the sheet.
        val topBarAfter = onNodeWithContentDescription("Проекты медиа-студии").fetchSemanticsNode().boundsInRoot
        val canvasAfter = onNodeWithContentDescription("Отменить действие").fetchSemanticsNode().boundsInRoot
        assertTrue(topBarBefore == topBarAfter, "top bar moved: $topBarBefore -> $topBarAfter")
        assertTrue(canvasBefore == canvasAfter, "canvas moved: $canvasBefore -> $canvasAfter")
    }

    @Test
    fun `every modal surface is a stack frame and only the named exceptions keep a flag`() {
        val source = studioScreenSource()
        // §6.1: the enum is the single list of modal surfaces.
        assertEquals(17, MediaOverlay.entries.size)
        assertTrue(
            source.contains("var stack by rememberSaveable(stateSaver = MediaOverlayStackSaver)"),
            "the overlay stack must be the screen's only modal state",
        )
        // No hand-rolled boolean per sheet.
        val forbidden = listOf(
            "showModels",
            "showProjects",
            "showHistory",
            "showExport",
            "showPrompt",
            "showLightbox",
            "showParamSheet",
            "showAspectSheet",
            "showAudioEditor",
            "showImageEditor",
            "showVideoEditor",
            "showSequence",
        )
        for (flag in forbidden) {
            assertFalse(source.contains("var $flag by"), "$flag: modal surfaces live in the stack, not in a flag")
        }
        // §7 inv. 1: the explicit exceptions.
        assertTrue(source.contains("limitDialogModelId"), "the prompt-limit dialog is the documented exception")
        assertTrue(source.contains("projectDialog"), "the project confirmation dialog is the documented exception")
        assertTrue(source.contains("isTextFieldFocused"), "text-field focus is tracked outside the stack")
    }

    private fun studioScreenSource(): String {
        val relative = "src/commonMain/kotlin/com/pusios/pots/ui/media/MediaStudioScreenFull.kt"
        val candidates = listOf(File(relative), File("composeApp/$relative"))
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("MediaStudioScreenFull.kt not found from ${File(".").absolutePath}")
    }
}
