package com.pusios.pots.ui.media

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Plan §6.3 / W2 / criterion 2: deleting a layer offers «Отменить» in a
 * snackbar and that action puts the layer back where it was.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class MediaStudioUndoUiTest {

    private val fixture = MediaStudioVmFixture()

    @BeforeTest
    fun setUp() = fixture.setUp()

    @AfterTest
    fun tearDown() = fixture.tearDown()

    @Test
    fun `the delete snackbar puts the deleted layer back`() = runComposeUiTest {
        val vm = fixture.newViewModel()
        fixture.testDispatcher.scheduler.runCurrent()
        vm.importFromGallery("media/imports/pic.png", isVideo = false)
        fixture.testDispatcher.scheduler.runCurrent()
        val id = vm.elements.value.single().id

        setContent { StudioScreenBox(vm) }
        waitForIdle()

        vm.applyAction(id, CanvasAction.Delete)
        fixture.testDispatcher.scheduler.runCurrent()
        waitForIdle()
        assertEquals(0, vm.elements.value.size)

        onNodeWithText("Элемент удалён").assertExists()
        onNodeWithText("Отменить").performClick()
        waitForIdle()
        fixture.testDispatcher.scheduler.runCurrent()

        assertEquals(listOf(id), vm.elements.value.map { it.id }, "«Отменить» restores the layer")
    }
}
