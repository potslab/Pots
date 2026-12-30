package com.pusios.pots.ui.media

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Plan §6.1 / W1 / criterion 1: on desktop Escape is Back — it closes only the
 * top frame of [MediaOverlayStack], keeps the nested Export → CanvasPrompt
 * frame order, commits the text editor on its way out, and with an empty
 * stack it leaves the studio.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class MediaStudioOverlayBackTest {

    private val fixture = MediaStudioVmFixture()
    private var exits = 0

    @BeforeTest
    fun setUp() = fixture.setUp()

    @AfterTest
    fun tearDown() = fixture.tearDown()

    /**
     * A sheet or dialog lives in its own popup root: Escape is only seen where
     * the focus is, so the test focuses a control inside the top surface first.
     */
    private fun ComposeUiTest.escapeOn(node: SemanticsNodeInteraction) {
        node.performSemanticsAction(SemanticsActions.RequestFocus)
        waitForIdle()
        node.performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
    }

    /** The export preview renders on a worker thread: wait in real time for its node. */
    private fun ComposeUiTest.awaitRealNode(description: String, timeoutMs: Long = 5_000) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline &&
            onAllNodesWithContentDescription(description).fetchSemanticsNodes().isEmpty()
        ) {
            Thread.sleep(20)
            waitForIdle()
        }
    }

    @Test
    fun `escape closes the projects sheet and leaves the studio up`() = runComposeUiTest {
        val vm = fixture.newViewModel()
        fixture.testDispatcher.scheduler.runCurrent()
        setContent { StudioScreenBox(vm, onExitStudio = { exits += 1 }) }
        waitForIdle()

        onNodeWithContentDescription("Проекты медиа-студии").performClick()
        waitForIdle()
        onNodeWithText("Сохранить копию").assertExists()

        escapeOn(onNodeWithText("Сохранить копию"))

        onNodeWithText("Сохранить копию").assertDoesNotExist()
        assertEquals(0, exits, "an empty stack is the only place Escape leaves the studio")
        onNodeWithContentDescription("Проекты медиа-студии").assertExists()
    }

    @Test
    fun `escape closes the nested prompt of the export dialog first and the dialog second`() = runComposeUiTest {
        val vm = fixture.newViewModel()
        fixture.testDispatcher.scheduler.runCurrent()
        vm.importFromGallery(fixture.writeSampleImage(), isVideo = false)
        fixture.testDispatcher.scheduler.runCurrent()
        setContent { StudioScreenBox(vm) }
        waitForIdle()

        onNodeWithContentDescription("Сохранить канвас в галерею").performClick()
        waitForIdle()
        onNodeWithText("Сохранить в галерею").assertExists()
        awaitRealNode("Превью экспорта")
        assertTrue(
            onAllNodesWithContentDescription("Превью экспорта").fetchSemanticsNodes().isNotEmpty(),
            "the export preview must render before «Спросить модель» is enabled",
        )

        onNodeWithText("Спросить модель по канвасу").performClick()
        waitForIdle()
        onNodeWithText("Нарисуйте на канвасе, что менять, и опишите правку словами — модель получит картинку с разметкой.").assertExists()
        onNodeWithText("Сохранить в галерею").assertDoesNotExist()

        // The nested prompt is the top frame: Escape closes it only.
        escapeOn(onNode(hasSetTextAction() and hasText("Что сделать?", substring = true)))

        onNodeWithText("Сохранить в галерею").assertExists()
        onNodeWithText("Нарисуйте на канвасе, что менять, и опишите правку словами — модель получит картинку с разметкой.").assertDoesNotExist()

        escapeOn(onNodeWithText("Сохранить в галерею"))
        assertTrue(
            onAllNodesWithText("Сохранить в галерею").fetchSemanticsNodes().isEmpty(),
            "the second Escape closes the export dialog itself",
        )
    }

    @Test
    fun `escape commits the text editor instead of dropping the typed text`() = runComposeUiTest {
        val vm = fixture.newViewModel()
        fixture.testDispatcher.scheduler.runCurrent()
        setContent { StudioScreenBox(vm) }
        waitForIdle()

        // 393 dp is narrow: «Добавить текст» lives in the overflow menu.
        onNodeWithContentDescription("Другие действия").performClick()
        waitForIdle()
        onNodeWithText("Добавить текст").performClick()
        waitForIdle()
        fixture.testDispatcher.scheduler.runCurrent()
        waitForIdle()

        val field = onNode(hasSetTextAction())
        field.performTextInput("Привет")
        waitForIdle()

        onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        fixture.testDispatcher.scheduler.runCurrent()

        val layer = vm.elements.value.filterIsInstance<TextLayer>().singleOrNull()
        assertTrue(layer != null && layer.text == "Привет", "the typed text survives Escape: ${layer?.text}")
        onNodeWithContentDescription("Готово").assertDoesNotExist()
    }

    @Test
    fun `escape on the empty stack leaves the studio`() = runComposeUiTest {
        val vm = fixture.newViewModel()
        fixture.testDispatcher.scheduler.runCurrent()
        setContent { StudioScreenBox(vm, onExitStudio = { exits += 1 }) }
        waitForIdle()

        escapeOn(onNodeWithContentDescription("Создать"))

        assertEquals(1, exits)
    }
}
