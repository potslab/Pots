package com.pusios.pots.ui.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.pusios.pots.media.AudioFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Plan §6.2 / W4 / criterion 4: the top capsule follows the width matrix —
 * the default capsule has no chevron, keeps Import / Models / Projects /
 * overflow, moves the rest into the «…» menu on a narrow screen, names the
 * model with `modelDisplayName`, and every control is at least 44 dp.
 */
@OptIn(ExperimentalTestApi::class)
class MediaStudioTopBarUiTest {

    private val calls = mutableListOf<String>()

    private fun record(name: String): () -> Unit = { calls += name }

    @Composable
    private fun Bar(
        widthDp: Int,
        showSequence: Boolean = false,
        historyBadge: Int = 0,
        modelLabel: String? = "GPT Image 2",
        mode: MediaMode = MediaMode.Image,
    ) {
        CompositionLocalProvider(LocalDensity provides Density(1f)) {
            MaterialTheme {
                Box(Modifier.requiredSize(widthDp.dp, 320.dp)) {
                    MediaStudioTopBar(
                        onImport = record("import"),
                        onOpenModels = { record("models")() },
                        onOpenHistory = { record("history")() },
                        onOpenProjects = { record("projects")() },
                        onDraw = record("draw"),
                        onAddText = record("text"),
                        historyBadge = historyBadge,
                        aspectRatioLabel = null,
                        onOpenAspectRatio = { record("aspect")() },
                        paramChips = emptyList(),
                        onOpenParam = { _, _ -> },
                        mode = mode,
                        onSelectMode = { record("mode:${it.name}")() },
                        currentModelLabel = modelLabel,
                        audioFlow = AudioFlow.Tts,
                        onSelectAudioFlow = {},
                        showSequence = showSequence,
                        onOpenSequence = { record("sequence")() },
                    )
                }
            }
        }
    }

    private fun ComposeUiTest.assertMinTouch(name: String) {
        val bounds = onNodeWithContentDescription(name).fetchSemanticsNode().boundsInRoot
        assertTrue(bounds.width >= 44f, "$name width ${bounds.width}")
        assertTrue(bounds.height >= 44f, "$name height ${bounds.height}")
    }

    @Test
    fun `the default capsule has no chevron and keeps import models projects and overflow`() = runComposeUiTest {
        setContent { Bar(widthDp = 393) }
        waitForIdle()

        assertMinTouch("Импортировать файл")
        assertMinTouch("Выбрать модель")
        assertMinTouch("Проекты медиа-студии")
        assertMinTouch("Другие действия")
        // 393 dp is narrow: the journal moves into the overflow (matrix §6.2).
        onAllNodesWithContentDescription("Журнал генераций").fetchSemanticsNodes().let {
            assertTrue(it.isEmpty(), "history lives in the overflow below 420 dp")
        }
        // No chevron/expand affordance in the capsule any more.
        onAllNodesWithContentDescription("Развернуть промпт").fetchSemanticsNodes().let { assertTrue(it.isEmpty()) }
    }

    @Test
    fun `wide capsule shows the sequence builder and the narrow one hides it in the overflow`() = runComposeUiTest {
        val width = androidx.compose.runtime.mutableIntStateOf(600)
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                MaterialTheme {
                    Box(Modifier.requiredSize(width.intValue.dp, 320.dp)) {
                        MediaStudioTopBar(
                            onImport = {},
                            onOpenModels = {},
                            onOpenHistory = {},
                            onOpenProjects = {},
                            onDraw = {},
                            historyBadge = 0,
                            aspectRatioLabel = null,
                            onOpenAspectRatio = {},
                            paramChips = emptyList(),
                            onOpenParam = { _, _ -> },
                            mode = MediaMode.Image,
                            onSelectMode = {},
                            currentModelLabel = "GPT Image 2",
                            showSequence = true,
                        )
                    }
                }
            }
        }
        waitForIdle()
        onNodeWithContentDescription("Собрать видео из последовательности").assertExists()
        onNodeWithContentDescription("Журнал генераций").assertExists()

        width.intValue = 320
        waitForIdle()
        onAllNodesWithContentDescription("Собрать видео из последовательности").fetchSemanticsNodes().let {
            assertTrue(it.isEmpty(), "the sequence builder moves into the overflow on a narrow screen")
        }
        onNodeWithContentDescription("Другие действия").performClick()
        waitForIdle()
        onNodeWithText("Собрать видео из последовательности").assertExists()
    }

    @Test
    fun `narrow screen moves journal draw and text into the overflow and they fire`() = runComposeUiTest {
        setContent { Bar(widthDp = 320, historyBadge = 3) }
        waitForIdle()

        assertTrue(onAllNodesWithContentDescription("Журнал генераций").fetchSemanticsNodes().isEmpty())
        onNodeWithContentDescription("Другие действия").performClick()
        waitForIdle()

        onNodeWithText("Рисовать на канвасе").assertExists().performClick()
        waitForIdle()
        assertEquals(listOf("draw"), calls)

        onNodeWithContentDescription("Другие действия").performClick()
        waitForIdle()
        onNodeWithText("Добавить текст").performClick()
        waitForIdle()
        assertEquals(listOf("draw", "text"), calls)

        onNodeWithContentDescription("Другие действия").performClick()
        waitForIdle()
        onNodeWithText("Журнал генераций").performClick()
        waitForIdle()
        assertEquals(listOf("draw", "text", "history"), calls)
    }

    @Test
    fun `capsule buttons fire their callbacks`() = runComposeUiTest {
        setContent { Bar(widthDp = 500) }
        waitForIdle()

        onNodeWithContentDescription("Импортировать файл").performClick()
        onNodeWithContentDescription("Выбрать модель").performClick()
        onNodeWithContentDescription("Проекты медиа-студии").performClick()
        onNodeWithContentDescription("Журнал генераций").performClick()
        waitForIdle()

        assertEquals(listOf("import", "models", "projects", "history"), calls)
    }

    @Test
    fun `the model chip shows the human model name and opens the models`() = runComposeUiTest {
        setContent { Bar(widthDp = 393, modelLabel = "GPT Image 2") }
        waitForIdle()

        val chip = onNodeWithContentDescription("Модель: GPT Image 2")
        chip.assertExists()
        val bounds = chip.fetchSemanticsNode().boundsInRoot
        assertTrue(bounds.height >= 44f, "model chip height ${bounds.height}")
        chip.performClick()
        waitForIdle()
        assertEquals(listOf("models"), calls)
    }

    @Test
    fun `chips and mode segments meet the touch floor`() = runComposeUiTest {
        setContent { Bar(widthDp = 393) }
        waitForIdle()

        assertMinTouch("Модель: GPT Image 2")
        assertMinTouch("Режим изображений")
        assertMinTouch("Режим видео")
        assertMinTouch("Режим аудио")
        val segment = onNodeWithContentDescription("Режим изображений").fetchSemanticsNode().boundsInRoot
        assertTrue(segment.width >= 44f)
    }

    @Test
    fun `a mode segment reports its selected state and fires the switch`() = runComposeUiTest {
        setContent { Bar(widthDp = 393, mode = MediaMode.Image) }
        waitForIdle()

        onNodeWithContentDescription("Режим изображений")
            .assert(
                androidx.compose.ui.test.SemanticsMatcher.expectValue(
                    androidx.compose.ui.semantics.SemanticsProperties.StateDescription,
                    "выбрано",
                ),
            )
        onNodeWithContentDescription("Режим видео").performClick()
        waitForIdle()
        assertEquals(listOf("mode:Video"), calls)
    }
}
