package com.pusios.pots.ui.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The selected layer's floating toolbar on the real canvas: fixed button size
 * at any layer scale or canvas zoom, placement inside the visible canvas, the
 * full action set with its callbacks, and no toolbar in draw mode.
 */
@OptIn(ExperimentalTestApi::class)
class MediaCanvasToolbarUiTest {

    private val callbacks = CanvasCallbacks()

    /** Records every callback the toolbar can fire. */
    private class CanvasCallbacks {
        val actions = mutableListOf<Pair<String, CanvasAction>>()
        val moves = mutableListOf<Pair<String, Float>>()
        val rotations = mutableListOf<Pair<String, Float>>()
        val scaled = mutableListOf<Pair<String, Float>>()
        val edited = mutableListOf<String>()
        val widths = mutableListOf<Pair<String, Float>>()
    }

    @Composable
    private fun CanvasHarness(
        layers: List<CanvasLayer>,
        selectedId: String?,
        viewportWidth: Int,
        viewportHeight: Int,
        canvasScale: Float = 1f,
        canvasOffset: Offset = Offset.Zero,
        draw: DrawSurface? = null,
        onAction: (String, CanvasAction) -> Unit = { id, action -> callbacks.actions += id to action },
        onMove: (String, Float, Float) -> Unit = { id, dx, _ -> callbacks.moves += id to dx },
        onRotate: (String, Float) -> Unit = { id, degrees -> callbacks.rotations += id to degrees },
        onScale: (String, Float) -> Unit = { id, factor -> callbacks.scaled += id to factor },
        onEditText: (TextLayer) -> Unit = { callbacks.edited += it.id },
        onTextWidth: (String, Float) -> Unit = { id, factor -> callbacks.widths += id to factor },
    ) {
        CompositionLocalProvider(LocalDensity provides Density(1f)) {
            MaterialTheme {
                Box(Modifier.requiredSize(viewportWidth.dp, viewportHeight.dp)) {
                    MediaCanvas(
                        layers = layers,
                        selectedId = selectedId,
                        pendingJobs = emptyList(),
                        canvasScale = canvasScale,
                        canvasOffset = canvasOffset,
                        onTransform = { _, _ -> },
                        onTapBackground = {},
                        onRecenter = {},
                        onSelect = {},
                        onMove = onMove,
                        onRotate = onRotate,
                        onScale = onScale,
                        onAction = onAction,
                        onExportToGallery = {},
                        onOpenLightbox = {},
                        onEditAudio = {},
                        onMakeClip = {},
                        onEditImage = {},
                        onEditVideo = {},
                        onEditText = onEditText,
                        onTextWidth = onTextWidth,
                        draw = draw,
                    )
                }
            }
        }
    }

    private fun textLayer(
        id: String = "t1",
        x: Float = 240f,
        y: Float = 260f,
        scale: Float = 1f,
        rotation: Float = 0f,
    ): TextLayer = TextLayer(
        id = id,
        transform = LayerTransform(x = x, y = y, scale = scale, rotation = rotation),
        text = "Привет, мир",
    )

    private val textActions = listOf(
        "Повернуть влево",
        "Повернуть вправо",
        "Уменьшить",
        "Увеличить",
        "Изменить текст",
        "Уже",
        "Шире",
        "Дублировать",
        "Выше по слоям",
        "Ниже по слоям",
        "Сохранить в галерею",
        "Использовать как референс",
        "Удалить",
    )

    private fun ComposeUiTest.visibleLabels(): List<String> = textActions.filter { onAllNodesWithContentDescription(it).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun `text layer shows every action button inside the visible canvas`() = runComposeUiTest {
        setContent { CanvasHarness(listOf(textLayer()), "t1", viewportWidth = 800, viewportHeight = 600) }
        waitForIdle()

        textActions.forEach { label ->
            val bounds = onNodeWithContentDescription(label).assertExists().fetchSemanticsNode().boundsInRoot
            assertTrue(bounds.width >= 44f, "$label width ${bounds.width}")
            assertTrue(bounds.height >= 44f, "$label height ${bounds.height}")
            assertTrue(bounds.left >= 0f && bounds.right <= 800f, "$label x ${bounds.left}..${bounds.right}")
            assertTrue(bounds.top >= 0f && bounds.bottom <= 600f, "$label y ${bounds.top}..${bounds.bottom}")
        }
    }

    @Test
    fun `button size does not depend on layer scale or canvas zoom`() = runComposeUiTest {
        var layer by mutableStateOf(textLayer(scale = 0.2f))
        var zoom by mutableStateOf(1f)
        setContent {
            CanvasHarness(
                layers = listOf(layer),
                selectedId = layer.id,
                viewportWidth = 800,
                viewportHeight = 600,
                canvasScale = zoom,
            )
        }
        waitForIdle()

        val small = onNodeWithContentDescription("Повернуть вправо").fetchSemanticsNode().boundsInRoot
        assertEquals(48f, small.width)
        assertEquals(48f, small.height)

        layer = textLayer(scale = 4f)
        zoom = 3f
        waitForIdle()

        val large = onNodeWithContentDescription("Повернуть вправо").fetchSemanticsNode().boundsInRoot
        assertEquals(48f, large.width)
        assertEquals(48f, large.height)
        assertEquals(small.width, large.width)
        assertEquals(small.height, large.height)

        // The cloud is still on screen after the zoom and the fourfold scale.
        textActions.forEach { label ->
            val bounds = onNodeWithContentDescription(label).fetchSemanticsNode().boundsInRoot
            assertTrue(bounds.left >= 0f && bounds.right <= 800f, "$label x ${bounds.left}..${bounds.right}")
            assertTrue(bounds.top >= 0f && bounds.bottom <= 600f, "$label y ${bounds.top}..${bounds.bottom}")
        }
    }

    @Test
    fun `all buttons keep one uniform size`() = runComposeUiTest {
        setContent { CanvasHarness(listOf(textLayer()), "t1", viewportWidth = 800, viewportHeight = 600) }
        waitForIdle()

        val sizes = textActions.map { label ->
            val b = onNodeWithContentDescription(label).fetchSemanticsNode().boundsInRoot
            b.width to b.height
        }
        assertEquals(1, sizes.toSet().size, "sizes: $sizes")
        val (w, h) = sizes.first()
        assertEquals(48f, w)
        assertEquals(48f, h)
    }

    @Test
    fun `rotated layer at the right edge keeps the cloud on screen`() = runComposeUiTest {
        val layer = textLayer(x = 520f, y = 40f, scale = 2f, rotation = 45f)
        setContent { CanvasHarness(listOf(layer), layer.id, viewportWidth = 360, viewportHeight = 640) }
        waitForIdle()

        val labels = visibleLabels()
        assertTrue(labels.isNotEmpty())
        labels.forEach { label ->
            val bounds = onNodeWithContentDescription(label).fetchSemanticsNode().boundsInRoot
            assertTrue(bounds.left >= 0f && bounds.right <= 360f, "$label x ${bounds.left}..${bounds.right}")
            assertTrue(bounds.top >= 0f && bounds.bottom <= 640f, "$label y ${bounds.top}..${bounds.bottom}")
        }
    }

    @Test
    fun `narrow screen overflows the tail actions into the ellipsis menu`() = runComposeUiTest {
        setContent { CanvasHarness(listOf(textLayer(x = 40f, y = 300f)), "t1", viewportWidth = 320, viewportHeight = 640) }
        waitForIdle()

        // Nine of the thirteen actions stay one tap away; the tail moves to «…».
        onNodeWithContentDescription("Повернуть вправо").assertExists()
        onNodeWithContentDescription("Выше по слоям").assertExists()
        onNodeWithContentDescription("Сохранить в галерею").assertDoesNotExist()
        onNodeWithContentDescription("Ещё действия").assertExists().performClick()
        waitForIdle()
        onNodeWithText("Использовать как референс").assertExists().performClick()
        waitForIdle()
        assertEquals(listOf("t1" to CanvasAction.UseAsReference), callbacks.actions)
        // The cloud stays inside the narrow viewport.
        textActions.forEach { label ->
            onAllNodesWithContentDescription(label).fetchSemanticsNodes().forEach { node ->
                val b = node.boundsInRoot
                assertTrue(b.left >= 0f && b.right <= 320f, "$label x ${b.left}..${b.right}")
            }
        }
    }

    @Test
    fun `buttons fire the same callbacks as before`() = runComposeUiTest {
        setContent { CanvasHarness(listOf(textLayer()), "t1", viewportWidth = 800, viewportHeight = 600) }
        waitForIdle()

        onNodeWithContentDescription("Повернуть вправо").performClick()
        onNodeWithContentDescription("Уменьшить").performClick()
        onNodeWithContentDescription("Изменить текст").performClick()
        onNodeWithContentDescription("Шире").performClick()
        onNodeWithContentDescription("Дублировать").performClick()
        onNodeWithContentDescription("Удалить").performClick()
        waitForIdle()

        assertEquals(listOf("t1" to 15f), callbacks.rotations)
        assertEquals(listOf("t1" to 0.85f), callbacks.scaled)
        assertEquals(listOf("t1"), callbacks.edited)
        assertEquals(listOf("t1" to 1.2f), callbacks.widths)
        assertEquals(
            listOf("t1" to CanvasAction.Duplicate, "t1" to CanvasAction.Delete),
            callbacks.actions,
        )
    }

    @Test
    fun `no toolbar without selection`() = runComposeUiTest {
        setContent { CanvasHarness(listOf(textLayer()), selectedId = null, viewportWidth = 800, viewportHeight = 600) }
        waitForIdle()
        onNodeWithContentDescription("Повернуть вправо").assertDoesNotExist()
    }

    @Test
    fun `no toolbar in draw mode`() = runComposeUiTest {
        var drawMode by mutableStateOf<DrawSurface?>(null)
        setContent {
            CanvasHarness(
                layers = listOf(textLayer()),
                selectedId = "t1",
                viewportWidth = 800,
                viewportHeight = 600,
                draw = drawMode,
            )
        }
        waitForIdle()
        assertTrue(visibleLabels().isNotEmpty())
        drawMode = DrawSurface(tool = DrawTool.Brush, colorArgb = 0xFF000000.toInt(), widthPx = 6f, onStroke = { _, _, _ -> }, onErase = {})
        waitForIdle()
        onNodeWithContentDescription("Повернуть вправо").assertDoesNotExist()
    }

    @Test
    fun `dragging the layer itself still moves it`() = runComposeUiTest {
        setContent { CanvasHarness(listOf(textLayer(x = 240f, y = 260f)), "t1", viewportWidth = 800, viewportHeight = 600) }
        waitForIdle()

        // The layer card sits at (240, 260), 232 × box height in screen px; a
        // drag from its centre must reach the layer, not the cloud above it.
        onNodeWithContentDescription("Медиа-канвас").performTouchInput {
            down(Offset(300f, 290f))
            moveBy(Offset(40f, 0f))
            moveBy(Offset(40f, 0f))
            up()
        }
        waitForIdle()

        assertTrue(callbacks.moves.any { it.first == "t1" && it.second > 0f }, "moves: ${callbacks.moves}")
    }

    // -- Action sets per layer kind -----------------------------------------

    private fun actionLabels(layer: CanvasLayer): List<String> {
        var labels = emptyList<String>()
        runComposeUiTest {
            setContent {
                MaterialTheme {
                    labels = layerToolbarActions(
                        layer = layer,
                        onAction = { _, _ -> },
                        onEditText = {},
                        onTextWidth = { _, _ -> },
                        onRotate = { _, _ -> },
                        onScale = { _, _ -> },
                        onExportToGallery = {},
                        onOpenLightbox = {},
                        onEditAudio = {},
                        onMakeClip = {},
                        onEditImage = {},
                        onEditVideo = {},
                    ).map { it.label }
                }
            }
            waitForIdle()
        }
        return labels
    }

    @Test
    fun `audio set keeps layers duplicate edit clip player save and delete`() {
        assertEquals(
            listOf(
                "Выше по слоям",
                "Ниже по слоям",
                "Дублировать",
                "Редактировать",
                "Сделать клип",
                "Открыть плеер",
                "Сохранить в галерею",
                "Удалить",
            ),
            actionLabels(AudioLayer(id = "a")),
        )
    }

    @Test
    fun `image set keeps transform fullscreen edit layers duplicate reference save delete`() {
        assertEquals(
            listOf(
                "Повернуть влево",
                "Повернуть вправо",
                "Уменьшить",
                "Увеличить",
                "Редактировать",
                "Открыть на весь экран",
                "Дублировать",
                "Выше по слоям",
                "Ниже по слоям",
                "Сохранить в галерею",
                "Использовать как референс",
                "Удалить",
            ),
            actionLabels(ImageLayer(id = "i")),
        )
    }

    @Test
    fun `video set offers the desktop editor and the other transforms`() {
        val labels = actionLabels(VideoLayer(id = "v"))
        assertTrue("Редактировать" in labels, "labels: $labels")
        assertTrue("Открыть на весь экран" in labels)
        assertTrue("Удалить" in labels)
        assertEquals(12, labels.size)
    }

    @Test
    fun `text and stroke sets drop the actions they never had`() {
        val text = actionLabels(TextLayer(id = "t", text = "x"))
        assertEquals(13, text.size)
        assertTrue("Открыть на весь экран" !in text)
        assertTrue("Изменить текст" in text)

        val stroke = actionLabels(StrokeLayer(id = "s", points = listOf(Offset.Zero, Offset(10f, 10f))))
        assertEquals(10, stroke.size)
        assertTrue("Редактировать" !in stroke)
        assertTrue("Открыть на весь экран" !in stroke)
        assertTrue("Удалить" in stroke)
    }

    @Test
    fun `geometry constants meet the touch target floor`() {
        assertTrue(CanvasToolbarButtonSize >= 44.dp)
        assertEquals(48.dp, CanvasToolbarButtonSize)
    }

    @Test
    fun `ordering actions ToTop and ToBottom live in the overflow menu`() = runComposeUiTest {
        setContent { CanvasHarness(listOf(textLayer()), "t1", viewportWidth = 360, viewportHeight = 600) }
        waitForIdle()

        onNodeWithContentDescription("Ещё действия").performClick()
        waitForIdle()
        onNodeWithText("Наверх").performClick()
        waitForIdle()
        assertEquals(listOf("t1" to CanvasAction.ToTop), callbacks.actions)

        onNodeWithContentDescription("Ещё действия").performClick()
        waitForIdle()
        onNodeWithText("Вниз").performClick()
        waitForIdle()
        assertEquals(listOf("t1" to CanvasAction.ToTop, "t1" to CanvasAction.ToBottom), callbacks.actions)
    }

    @Test
    fun `every toolbar button and the overflow trigger are 48 dp`() = runComposeUiTest {
        setContent { CanvasHarness(listOf(textLayer()), "t1", viewportWidth = 360, viewportHeight = 600) }
        waitForIdle()

        val shown = visibleLabels()
        assertTrue(shown.isNotEmpty())
        for (label in shown + "Ещё действия") {
            val bounds = onNodeWithContentDescription(label).fetchSemanticsNode().boundsInRoot
            assertTrue(bounds.width >= 48f && bounds.height >= 48f, "$label bounds $bounds")
        }
    }
}
