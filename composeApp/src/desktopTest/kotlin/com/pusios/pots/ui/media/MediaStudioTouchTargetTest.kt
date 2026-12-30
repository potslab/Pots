package com.pusios.pots.ui.media

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Plan §6.8 / W10 / criterion 4 + 10: no control of the studio is smaller
 * than 44 dp — the capsule, the dock, the layers strip, the draw palette and
 * the sheet buttons.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class MediaStudioTouchTargetTest {

    private val fixture = MediaStudioVmFixture()

    @BeforeTest
    fun setUp() = fixture.setUp()

    @AfterTest
    fun tearDown() = fixture.tearDown()

    private fun ComposeUiTest.assertMinTouch(description: String, min: Float = 44f) {
        val bounds = onNodeWithContentDescription(description).fetchSemanticsNode().boundsInRoot
        assertTrue(bounds.width >= min, "$description width ${bounds.width}")
        assertTrue(bounds.height >= min, "$description height ${bounds.height}")
    }

    private fun ComposeUiTest.assertMinTouchText(text: String, min: Float = 44f) {
        val bounds = onNodeWithText(text).fetchSemanticsNode().boundsInRoot
        assertTrue(bounds.width >= min, "$text width ${bounds.width}")
        assertTrue(bounds.height >= min, "$text height ${bounds.height}")
    }

    @Test
    fun `the capsule and the dock controls are at least 44 dp`() = runComposeUiTest {
        val vm = fixture.newViewModel()
        fixture.testDispatcher.scheduler.runCurrent()
        setContent { StudioScreenBox(vm) }
        waitForIdle()

        for (name in listOf(
            "Импортировать файл",
            "Выбрать модель",
            "Проекты медиа-студии",
            "Другие действия",
            "Отменить действие",
            "Повторить действие",
            "Улучшить промпт",
            "Создать",
            "Сохранить канвас в галерею",
        )) {
            assertMinTouch(name)
        }
        // The layers strip opens the panel and is at least 44 dp tall.
        assertMinTouchText("Слои")
    }

    @Test
    fun `the draw palette and its tools are at least 44 dp`() = runComposeUiTest {
        val vm = fixture.newViewModel()
        fixture.testDispatcher.scheduler.runCurrent()
        setContent { StudioScreenBox(vm) }
        waitForIdle()

        onNodeWithContentDescription("Другие действия").performClick()
        waitForIdle()
        onNodeWithText("Рисовать на канвасе").performClick()
        waitForIdle()

        assertMinTouch("Готово")
        assertMinTouch("Ластик")
        assertMinTouch("Отменить последний штрих")
        assertMinTouch("Цвет: ${inkColorName(DRAW_COLORS.first())}")
        assertMinTouch("Толщина: 6")
    }

    @Test
    fun `the projects sheet buttons are at least 44 dp`() = runComposeUiTest {
        val vm = fixture.newViewModel()
        fixture.testDispatcher.scheduler.runCurrent()
        setContent { StudioScreenBox(vm) }
        waitForIdle()

        onNodeWithContentDescription("Проекты медиа-студии").performClick()
        waitForIdle()

        assertMinTouchText("Сохранить копию")
        assertMinTouchText("Экспорт .potsproj")
        assertMinTouchText("Импорт")
        assertMinTouch("Новый проект")
        assertMinTouch("Закрыть")
    }
}
