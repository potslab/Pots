package com.pusios.pots.ui.media

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import com.pusios.pots.media.MEDIA_PROJECT_SCHEMA_VERSION
import com.pusios.pots.media.MediaElementKind
import com.pusios.pots.media.MediaProjectElement
import com.pusios.pots.media.MediaProjectFile
import com.pusios.pots.media.encodeMediaProject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Plan §6.3 / W3 / criterion 3: a tap on a text layer selects it, a second tap
 * (or «Изменить текст») opens the editor, «Готово» keeps the typed text and
 * «Выйти без изменений» puts the snapshot back.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class MediaTextSelectionUiTest {

    private val fixture = MediaStudioVmFixture()

    @BeforeTest
    fun setUp() = fixture.setUp()

    @AfterTest
    fun tearDown() = fixture.tearDown()

    private val layerDescription = "Текст: Текст: Старый"

    /**
     * A text layer is `combinedClickable` (tap selects, double tap edits), so a
     * single tap resolves only after the double-tap window — the test clock has
     * to pass it before the selection is asserted.
     */
    private fun ComposeUiTest.tapLayer() {
        onNodeWithContentDescription(layerDescription).performTouchInput { click(center) }
        mainClock.advanceTimeBy(700)
        waitForIdle()
    }

    private fun MediaStudioViewModel.importTextLayer() {
        val file = MediaProjectFile(
            schemaVersion = MEDIA_PROJECT_SCHEMA_VERSION,
            name = "Текст",
            createdAtMs = 1,
            updatedAtMs = 2,
            elements = listOf(
                MediaProjectElement(
                    id = "t1",
                    kind = MediaElementKind.Text.name,
                    text = "Старый",
                    x = 200f,
                    y = 300f,
                    zIndex = 0,
                ),
            ),
        )
        assertTrue(importProject(encodeMediaProject(file).encodeToByteArray()))
    }

    @Test
    fun `a tap selects the text layer and does not open the editor`() = runComposeUiTest {
        val vm = fixture.newViewModel()
        fixture.testDispatcher.scheduler.runCurrent()
        vm.importTextLayer()
        fixture.testDispatcher.scheduler.runCurrent()

        setContent { StudioScreenBox(vm) }
        waitForIdle()

        tapLayer()

        assertEquals("t1", vm.selectedId.value)
        onNodeWithContentDescription("Готово").assertDoesNotExist()
    }

    @Test
    fun `a second tap opens the editor and the check keeps the typed text`() = runComposeUiTest {
        val vm = fixture.newViewModel()
        fixture.testDispatcher.scheduler.runCurrent()
        vm.importTextLayer()
        fixture.testDispatcher.scheduler.runCurrent()

        setContent { StudioScreenBox(vm) }
        waitForIdle()

        tapLayer()
        tapLayer()
        fixture.testDispatcher.scheduler.runCurrent()

        onNodeWithContentDescription("Готово").assertExists()
        onNode(hasSetTextAction()).performTextReplacement("Старый и новый")
        waitForIdle()
        onNodeWithContentDescription("Готово").performClick()
        waitForIdle()
        fixture.testDispatcher.scheduler.runCurrent()

        val layer = vm.elements.value.filterIsInstance<TextLayer>().single()
        assertEquals("Старый и новый", layer.text)
        onNodeWithContentDescription("Готово").assertDoesNotExist()
    }

    @Test
    fun `the edit text button of the toolbar opens the editor`() = runComposeUiTest {
        val vm = fixture.newViewModel()
        fixture.testDispatcher.scheduler.runCurrent()
        vm.importTextLayer()
        vm.select("t1")
        fixture.testDispatcher.scheduler.runCurrent()

        setContent { StudioScreenBox(vm) }
        waitForIdle()

        onNodeWithContentDescription("Изменить текст").performClick()
        waitForIdle()
        fixture.testDispatcher.scheduler.runCurrent()

        onNodeWithContentDescription("Готово").assertExists()
    }

    @Test
    fun `the cancel button puts the snapshot back`() = runComposeUiTest {
        val vm = fixture.newViewModel()
        fixture.testDispatcher.scheduler.runCurrent()
        vm.importTextLayer()
        vm.select("t1")
        fixture.testDispatcher.scheduler.runCurrent()

        setContent { StudioScreenBox(vm) }
        waitForIdle()

        onNodeWithContentDescription("Изменить текст").performClick()
        waitForIdle()
        fixture.testDispatcher.scheduler.runCurrent()

        onNode(hasSetTextAction()).performTextInput(" и новый")
        waitForIdle()
        onNodeWithContentDescription("Выйти без изменений").performClick()
        waitForIdle()
        fixture.testDispatcher.scheduler.runCurrent()

        val layer = vm.elements.value.filterIsInstance<TextLayer>().single()
        assertEquals("Старый", layer.text)
        onNodeWithContentDescription("Готово").assertDoesNotExist()
    }

    @Test
    fun `an empty new layer is dropped by the check`() = runComposeUiTest {
        val vm = fixture.newViewModel()
        fixture.testDispatcher.scheduler.runCurrent()

        setContent { StudioScreenBox(vm) }
        waitForIdle()

        onNodeWithContentDescription("Другие действия").performClick()
        waitForIdle()
        onNodeWithText("Добавить текст").performClick()
        waitForIdle()
        fixture.testDispatcher.scheduler.runCurrent()
        waitForIdle()

        onNodeWithContentDescription("Готово").performClick()
        waitForIdle()
        fixture.testDispatcher.scheduler.runCurrent()

        assertTrue(vm.elements.value.isEmpty(), "an empty text layer never survives the check")
    }
}
