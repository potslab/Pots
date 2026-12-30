package com.pusios.pots.ui.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Plan §6.2 / W5 / criterion 5: the layers panel — the top row is the top
 * layer, reorder/visibility/opacity live in the row itself, the row states
 * whether the layer is visible, and every control is at least 44 dp.
 */
@OptIn(ExperimentalTestApi::class)
class MediaLayersPanelUiTest {

    private val selects = mutableListOf<String?>()
    private val orders = mutableListOf<Pair<Int, Int>>()
    private val visibility = mutableListOf<Pair<String, Boolean>>()
    private val opacities = mutableListOf<Pair<String, Float>>()
    private var toggles = 0
    private var exports = 0

    private fun text(id: String, text: String, visible: Boolean = true, opacity: Float = 1f) = TextLayer(
        id = id,
        text = text,
        transform = LayerTransform(visible = visible, opacity = opacity),
    )

    private fun ComposeUiTest.panel(
        layers: List<CanvasLayer>,
        selectedId: String? = null,
        expanded: Boolean = true,
    ) {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                MaterialTheme {
                    Box(Modifier.requiredSize(393.dp, 700.dp)) {
                        MediaLayersPanel(
                            layers = layers,
                            selectedId = selectedId,
                            expanded = expanded,
                            onToggleExpanded = { toggles += 1 },
                            onSelect = { selects += it },
                            onReorder = { from, to -> orders += from to to },
                            onVisibility = { id, visible -> visibility += id to visible },
                            onOpacity = { id, value -> opacities += id to value },
                            onExport = { exports += 1 },
                        )
                    }
                }
            }
        }
        waitForIdle()
    }

    @Test
    fun `the top row of the list is the top layer`() = runComposeUiTest {
        panel(layers = listOf(text("low", "Нижний"), text("high", "Верхний")))

        val high = onNodeWithContentDescription("Слой Текст: Верхний").fetchSemanticsNode().boundsInRoot
        val low = onNodeWithContentDescription("Слой Текст: Нижний").fetchSemanticsNode().boundsInRoot
        assertTrue(high.top < low.top, "top layer must sit above: $high vs $low")
        onNodeWithText("верх списка = поверх всех").assertExists()
        onNodeWithText("2").assertExists()
    }

    @Test
    fun `custom reorder actions move a layer up and down`() = runComposeUiTest {
        panel(layers = listOf(text("low", "Нижний"), text("high", "Верхний")))

        assertTrue(customAction("Слой Текст: Нижний", "Выше"))
        assertEquals(listOf(0 to 1), orders)

        assertFalse(customAction("Слой Текст: Верхний", "Выше"), "the top layer cannot go higher")
        assertTrue(customAction("Слой Текст: Верхний", "Ниже"))
        assertEquals(listOf(0 to 1, 1 to 0), orders)
        assertFalse(customAction("Слой Текст: Нижний", "Ниже"), "the bottom layer cannot go lower")
    }

    @Test
    fun `tapping a row selects it and the selected row says so`() = runComposeUiTest {
        panel(layers = listOf(text("low", "Нижний"), text("high", "Верхний")), selectedId = "high")

        val selected = onNodeWithContentDescription("Слой Текст: Верхний")
            .fetchSemanticsNode().config[SemanticsProperties.Selected]
        assertTrue(selected)

        onNodeWithContentDescription("Слой Текст: Нижний").performClick()
        waitForIdle()
        assertEquals(listOf<String?>("low"), selects)
    }

    @Test
    fun `the eye toggles visibility and states the current one`() = runComposeUiTest {
        panel(layers = listOf(text("visible", "Видимый", visible = true), text("hidden", "Скрытый", visible = false)))

        onNodeWithContentDescription("Слой Текст: Скрытый")
            .assertState("скрыт")
        onNodeWithContentDescription("Слой Текст: Видимый")
            .assertState("видим")

        onNodeWithContentDescription("Скрыть слой Текст: Видимый").performClick()
        onNodeWithContentDescription("Показать слой Текст: Скрытый").performClick()
        waitForIdle()

        assertEquals(listOf("visible" to false, "hidden" to true), visibility)
    }

    @Test
    fun `the opacity rail states its value and steps on tap`() = runComposeUiTest {
        panel(layers = listOf(text("only", "Один", opacity = 0.5f)))

        val rail = onNodeWithContentDescription("Прозрачность 50%", useUnmergedTree = true)
        rail.assertExists()
        rail.performTouchInput { click(center) }
        waitForIdle()
        assertEquals(listOf("only" to 0.6f), opacities)
    }

    @Test
    fun `the opacity custom actions stop at the ends`() = runComposeUiTest {
        panel(layers = listOf(text("down", "Низ", opacity = 0f), text("up", "Верх", opacity = 1f)))

        assertTrue(customAction("Прозрачность 0%", "Увеличить прозрачность"))
        assertEquals(0.1f, opacities.last().second, 0.001f)
        assertTrue(customAction("Прозрачность 100%", "Уменьшить прозрачность"))
        assertEquals(0.9f, opacities.last().second, 0.001f)
    }

    @Test
    fun `every row control is at least 44 dp`() = runComposeUiTest {
        panel(layers = listOf(text("only", "Один")))

        val names = listOf(
            "Слой Текст: Один",
            "Перетащить слой Текст: Один",
            "Скрыть слой Текст: Один",
            "Прозрачность 100%",
            "Сохранить канвас в галерею",
            "Свернуть панель слоёв",
        )
        for (name in names) {
            val b = onNodeWithContentDescription(name).fetchSemanticsNode().boundsInRoot
            assertTrue(b.width >= 44f, "$name width ${b.width}")
            assertTrue(b.height >= 44f, "$name height ${b.height}")
        }
    }

    @Test
    fun `the collapsed strip says the layer count and opens the panel`() = runComposeUiTest {
        panel(layers = listOf(text("a", "Первый"), text("b", "Второй")), expanded = false)

        onNodeWithText("Слои").assertExists()
        onNodeWithText("2").assertExists()
        onNodeWithText("Слои").performClick()
        waitForIdle()
        assertEquals(1, toggles)

        val export = onNodeWithContentDescription("Сохранить канвас в галерею").fetchSemanticsNode().boundsInRoot
        assertTrue(export.width >= 44f && export.height >= 44f, "export $export")
        onNodeWithContentDescription("Сохранить канвас в галерею").performClick()
        waitForIdle()
        assertEquals(1, exports)
    }

    @Test
    fun `an empty panel explains how layers appear`() = runComposeUiTest {
        panel(layers = emptyList())
        onNodeWithText("Слоёв пока нет").assertExists()
        onNodeWithContentDescription("Свернуть панель слоёв").performClick()
        waitForIdle()
        assertEquals(1, toggles)
    }

    private fun ComposeUiTest.customAction(description: String, label: String): Boolean {
        val node = onNodeWithContentDescription(description).fetchSemanticsNode()
        val action = node.config[SemanticsActions.CustomActions].firstOrNull { it.label == label }
            ?: error("no custom action «$label» on «$description»")
        return action.action()
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertState(value: String) {
        val state = fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        assertEquals(value, state)
    }
}
