package com.pusios.pots.ui.media

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Plan §6.8 / W10 / criterion 16: the desktop undo shortcuts on the studio
 * root — Ctrl+Z undoes, Ctrl+Shift+Z and Ctrl+Y redo — while a text field
 * keeps its own undo.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class MediaUndoShortcutTest {

    private val fixture = MediaStudioVmFixture()

    @BeforeTest
    fun setUp() = fixture.setUp()

    @AfterTest
    fun tearDown() = fixture.tearDown()

    private fun SemanticsNodeInteraction.pressWith(
        modifier: Key,
        shift: Boolean = false,
        key: Key,
    ) {
        performKeyInput {
            keyDown(modifier)
            if (shift) keyDown(Key.ShiftLeft)
            pressKey(key)
            if (shift) keyUp(Key.ShiftLeft)
            keyUp(modifier)
        }
    }

    @Test
    fun `ctrl z undoes and ctrl shift z and ctrl y redo`() = runComposeUiTest {
        val vm = fixture.newViewModel()
        fixture.testDispatcher.scheduler.runCurrent()
        vm.importFromGallery("media/imports/pic.png", isVideo = false)
        fixture.testDispatcher.scheduler.runCurrent()

        setContent { StudioScreenBox(vm) }
        waitForIdle()
        assertEquals(1, vm.elements.value.size)

        val focus = onNodeWithContentDescription("Создать")
        focus.performSemanticsAction(SemanticsActions.RequestFocus)
        waitForIdle()

        focus.pressWith(Key.CtrlLeft, key = Key.Z)
        waitForIdle()
        assertEquals(0, vm.elements.value.size, "Ctrl+Z undoes the import")

        focus.pressWith(Key.CtrlLeft, shift = true, key = Key.Z)
        waitForIdle()
        assertEquals(1, vm.elements.value.size, "Ctrl+Shift+Z redoes it")

        focus.pressWith(Key.CtrlLeft, key = Key.Z)
        waitForIdle()
        assertEquals(0, vm.elements.value.size)

        focus.pressWith(Key.CtrlLeft, key = Key.Y)
        waitForIdle()
        assertEquals(1, vm.elements.value.size, "Ctrl+Y redoes it too")
    }
}
