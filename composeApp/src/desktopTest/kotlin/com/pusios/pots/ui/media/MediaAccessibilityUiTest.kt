package com.pusios.pots.ui.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Plan §6.8 / W10 / criterion 10: the studio's controls say what they are and
 * what state they hold — palette, thickness, tools, layer rows and the opacity
 * rail — and a desktop sheet gives its focus back to the trigger on close.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class MediaAccessibilityUiTest {

    private val fixture = MediaStudioVmFixture()
    private val picks = mutableListOf<String>()

    @BeforeTest
    fun setUp() = fixture.setUp()

    @AfterTest
    fun tearDown() = fixture.tearDown()

    private fun ComposeUiTest.drawDock(tool: DrawTool = DrawTool.Brush, color: Int = DRAW_COLORS[1], width: Float = 11f, strokes: Int = 0) {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                MaterialTheme {
                    Box(Modifier.requiredSize(393.dp, 300.dp)) {
                        MediaDrawDock(
                            tool = tool,
                            colorArgb = color,
                            widthPx = width,
                            strokeCount = strokes,
                            onTool = { picks += "tool:$it" },
                            onColor = { picks += "color:$it" },
                            onWidth = { picks += "width:$it" },
                            onUndo = { picks += "undo" },
                            onDone = { picks += "done" },
                        )
                    }
                }
            }
        }
        waitForIdle()
    }

    @Test
    fun `the palette names every ink and marks the chosen one`() = runComposeUiTest {
        drawDock(color = DRAW_COLORS[2], tool = DrawTool.Brush)

        val chosen = onNodeWithContentDescription("Цвет: ${inkColorName(DRAW_COLORS[2])}", useUnmergedTree = true)
        chosen.assertExists().assertIsSelected()

        val other = onNodeWithContentDescription("Цвет: ${inkColorName(DRAW_COLORS[1])}", useUnmergedTree = true)
        other.performClick()
        waitForIdle()
        assertEquals(listOf("tool:Brush", "color:${DRAW_COLORS[1]}"), picks)
    }

    @Test
    fun `thickness presets state their width and the current choice`() = runComposeUiTest {
        drawDock(width = 17f)

        val chosen = onNodeWithContentDescription("Толщина: 17", useUnmergedTree = true)
        chosen.assertExists().assertIsSelected()

        onNodeWithContentDescription("Толщина: 6", useUnmergedTree = true).performClick()
        waitForIdle()
        assertEquals(listOf("width:6.0"), picks)
    }

    @Test
    fun `tools say whether they are active and undo waits for a stroke`() = runComposeUiTest {
        drawDock(tool = DrawTool.Brush, strokes = 0)

        onNodeWithContentDescription("Ластик").assertExists()
        val undo = onNodeWithContentDescription("Отменить последний штрих")
        undo.assertExists()
        assertTrue(
            undo.fetchSemanticsNode().config.contains(SemanticsProperties.Disabled),
            "no strokes: undo is disabled",
        )
        onNodeWithContentDescription("Ластик").performClick()
        waitForIdle()
        assertEquals(listOf("tool:Eraser"), picks)
        onNodeWithContentDescription("Готово").performClick()
        waitForIdle()
        assertEquals(listOf("tool:Eraser", "done"), picks)
    }

    @Test
    fun `the layer row states its selection and visibility`() = runComposeUiTest {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                MaterialTheme {
                    Box(Modifier.requiredSize(393.dp, 700.dp)) {
                        MediaLayersPanel(
                            layers = listOf(
                                TextLayer(id = "shown", text = "Привет"),
                                TextLayer(id = "hidden", text = "Скрыт", transform = LayerTransform(visible = false)),
                            ),
                            selectedId = "shown",
                            expanded = true,
                            onToggleExpanded = {},
                            onSelect = {},
                            onReorder = { _, _ -> },
                            onVisibility = { _, _ -> },
                            onOpacity = { _, _ -> },
                        )
                    }
                }
            }
        }
        waitForIdle()

        val shown = onNodeWithContentDescription("Слой Текст: Привет")
        shown.assertIsSelected()
        assertEquals("видим", shown.fetchSemanticsNode().config[SemanticsProperties.StateDescription])

        val hidden = onNodeWithContentDescription("Слой Текст: Скрыт")
        assertEquals("скрыт", hidden.fetchSemanticsNode().config[SemanticsProperties.StateDescription])

        val actions = shown.fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label }.toSet()
        assertTrue(actions.containsAll(setOf("Выше", "Ниже")), "custom reorder actions: $actions")
    }

    @Test
    fun `the opacity rail reports a progress range and steps by ten percent`() = runComposeUiTest {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                MaterialTheme {
                    Box(Modifier.requiredSize(393.dp, 700.dp)) {
                        MediaLayersPanel(
                            layers = listOf(TextLayer(id = "row", text = "Один", transform = LayerTransform(opacity = 0.4f))),
                            selectedId = null,
                            expanded = true,
                            onToggleExpanded = {},
                            onSelect = {},
                            onReorder = { _, _ -> },
                            onVisibility = { _, _ -> },
                            onOpacity = { _, value -> picks += "opacity:$value" },
                        )
                    }
                }
            }
        }
        waitForIdle()

        val rail = onNodeWithContentDescription("Прозрачность 40%", useUnmergedTree = true)
        val config = rail.fetchSemanticsNode().config
        assertEquals("Прозрачность 40%", config[SemanticsProperties.StateDescription])
        val range = config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(0.4f, range.current, 0.001f)
        assertEquals(0f, range.range.start)
        assertEquals(1f, range.range.endInclusive)

        val action = config[SemanticsActions.CustomActions].first { it.label == "Увеличить прозрачность" }
        assertTrue(action.action())
        assertEquals(0.5f, (picks.single().removePrefix("opacity:")).toFloat(), 0.001f)
    }

    @Test
    fun `the model sheet takes focus and gives it back to the trigger on escape`() = runComposeUiTest {
        fixture.catalog = listOf(com.pusios.pots.media.MediaModel(id = "gpt-image-2", kind = com.pusios.pots.media.MediaKind.Image))
        val vm = fixture.newViewModel(apiKey = "test-key")
        fixture.testDispatcher.scheduler.runCurrent()
        setContent { StudioScreenBox(vm) }
        waitForIdle()

        onNodeWithContentDescription("Выбрать модель").performClick()
        waitForIdle()
        val search = onNodeWithContentDescription("Поиск моделей")
        search.assertIsFocused()

        search.performKeyInput { pressKey(Key.Escape) }
        waitForIdle()

        onNodeWithContentDescription("Выбрать модель").assertIsFocused()
    }
}
