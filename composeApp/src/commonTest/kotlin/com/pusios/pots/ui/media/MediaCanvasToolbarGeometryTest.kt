package com.pusios.pots.ui.media

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Geometry of the floating layer toolbar: the layer's screen AABB, the row
 * plan that keeps every button on screen, and the placement that picks the
 * side and clamps into the visible canvas.
 */
class MediaCanvasToolbarGeometryTest {

    private val metrics = LayerToolbarMetrics(buttonPx = 48f, spacingPx = 4f, paddingPx = 6f, gapPx = 8f)

    // -- Layer screen AABB ---------------------------------------------------

    @Test
    fun `aabb of a centred layer matches offset plus scaled box`() {
        val aabb = layerScreenAabb(
            transform = LayerTransform(x = 100f, y = 50f),
            box = Size(232f, 232f),
            density = 2f,
            canvasScale = 1f,
            canvasOffset = Offset(10f, 20f),
        )
        assertEquals(110f, aabb.left)
        assertEquals(70f, aabb.top)
        assertEquals(464f, aabb.width)
        assertEquals(464f, aabb.height)
        assertEquals(342f, aabb.center.x)
        assertEquals(302f, aabb.center.y)
    }

    @Test
    fun `small and large layer scales grow the aabb around the same centre`() {
        val small = layerScreenAabb(
            transform = LayerTransform(x = 40f, y = 60f, scale = 0.2f),
            box = Size(200f, 100f),
            density = 1f,
            canvasScale = 1f,
            canvasOffset = Offset.Zero,
        )
        val large = layerScreenAabb(
            transform = LayerTransform(x = 40f, y = 60f, scale = 4f),
            box = Size(200f, 100f),
            density = 1f,
            canvasScale = 1f,
            canvasOffset = Offset.Zero,
        )
        assertEquals(120f, small.left)
        assertEquals(40f, small.width)
        assertEquals(800f, large.width)
        assertEquals(140f, small.center.x)
        assertEquals(140f, large.center.x)
        assertEquals(110f, small.center.y)
        assertEquals(110f, large.center.y)
    }

    @Test
    fun `canvas zoom scales the aabb around the layer centre`() {
        val aabb = layerScreenAabb(
            transform = LayerTransform(x = 0f, y = 0f),
            box = Size(100f, 100f),
            density = 1f,
            canvasScale = 3f,
            canvasOffset = Offset.Zero,
        )
        assertEquals(300f, aabb.width)
        assertEquals(50f, aabb.center.x)
    }

    @Test
    fun `rotation by 90 degrees swaps the aabb extents`() {
        val aabb = layerScreenAabb(
            transform = LayerTransform(x = 0f, y = 0f, rotation = 90f),
            box = Size(200f, 100f),
            density = 1f,
            canvasScale = 1f,
            canvasOffset = Offset.Zero,
        )
        assertEquals(100f, aabb.width, 0.01f)
        assertEquals(200f, aabb.height, 0.01f)
        assertEquals(100f, aabb.center.x, 0.01f)
        assertEquals(50f, aabb.center.y, 0.01f)
    }

    @Test
    fun `stroke layer position is in canvas units`() {
        val aabb = layerScreenAabb(
            transform = LayerTransform(x = 10f, y = 20f),
            box = Size(50f, 50f),
            density = 2f,
            canvasScale = 1f,
            canvasOffset = Offset.Zero,
            stroke = true,
        )
        // 10 units × density 2 = 20 px; box 50 dp × density 2 = 100 px.
        assertEquals(20f, aabb.left)
        assertEquals(40f, aabb.top)
        assertEquals(100f, aabb.width)
    }

    // -- Row plan ------------------------------------------------------------

    @Test
    fun `short action row stays on one line`() {
        val plan = planLayerToolbar(actionCount = 4, maxWidthPx = 400f, metrics = metrics)
        assertEquals(listOf(listOf(0, 1, 2, 3)), plan.rows)
        assertTrue(plan.overflow.isEmpty())
        // 4×48 + 3×4 + 2×6
        assertEquals(216f, plan.widthPx)
        assertEquals(60f, plan.heightPx)
    }

    @Test
    fun `wide row splits into two balanced rows instead of clipping`() {
        // Phone-safe width 344 dp: capacity 6 per row, 12 actions fit exactly.
        val plan = planLayerToolbar(actionCount = 12, maxWidthPx = 344f, metrics = metrics)
        assertEquals(2, plan.rows.size)
        assertEquals(listOf(0, 1, 2, 3, 4, 5), plan.rows[0])
        assertEquals(listOf(6, 7, 8, 9, 10, 11), plan.rows[1])
        assertTrue(plan.overflow.isEmpty())
        assertTrue(plan.widthPx <= 344f)
        // 2×48 + 4 + 2×6
        assertEquals(112f, plan.heightPx)
    }

    @Test
    fun `odd count balances the rows`() {
        val plan = planLayerToolbar(actionCount = 8, maxWidthPx = 344f, metrics = metrics)
        assertEquals(listOf(listOf(0, 1, 2, 3), listOf(4, 5, 6, 7)), plan.rows)
        assertEquals(4 * 48f + 3 * 4f + 12f, plan.widthPx)
    }

    @Test
    fun `audio set with eight actions fits two phone rows with no overflow`() {
        val plan = planLayerToolbar(actionCount = 8, maxWidthPx = 344f, metrics = metrics)
        assertTrue(plan.overflow.isEmpty())
        assertEquals(8, plan.rows.sumOf { it.size })
    }

    @Test
    fun `text set beyond two full rows overflows into the menu`() {
        // 13 actions (text layer) at capacity 6: 11 visible + «…», 2 in the menu.
        val plan = planLayerToolbar(actionCount = 13, maxWidthPx = 344f, metrics = metrics)
        assertEquals(2, plan.rows.size)
        assertEquals(6, plan.slotsIn(0))
        assertEquals(6, plan.slotsIn(1))
        assertEquals(11, plan.rows.sumOf { it.size })
        assertEquals(listOf(11, 12), plan.overflow)
        assertTrue(plan.widthPx <= 344f)
    }

    @Test
    fun `very narrow screen keeps one button per row and overflows the rest`() {
        // Two buttons need 2×48 + 4 + 12 = 112 px; 100 px holds one.
        val plan = planLayerToolbar(actionCount = 5, maxWidthPx = 100f, metrics = metrics)
        assertEquals(1, plan.slotsIn(0))
        assertEquals(1, plan.slotsIn(1))
        assertEquals(listOf(1, 2, 3, 4), plan.overflow)
        assertTrue(plan.widthPx <= 100f)
    }

    @Test
    fun `no actions produce an empty plan`() {
        val plan = planLayerToolbar(actionCount = 0, maxWidthPx = 344f, metrics = metrics)
        assertTrue(plan.rows.isEmpty())
        assertTrue(plan.overflow.isEmpty())
        assertEquals(0f, plan.widthPx)
        assertEquals(0f, plan.heightPx)
    }

    // -- Placement -----------------------------------------------------------

    private val viewport = Rect(8f, 8f, 408f, 800f) // 416×808 screen with an 8 px margin
    private val cloud = Size(216f, 60f) // four buttons on one row

    @Test
    fun `toolbar prefers the room above the layer`() {
        val placement = placeLayerToolbar(
            layerAabb = Rect(left = 100f, top = 300f, right = 300f, bottom = 500f),
            toolbarSize = cloud,
            safeArea = viewport,
            gapPx = 8f,
        )
        assertTrue(placement.above)
        assertEquals(232f, placement.y)
        assertEquals(200f - cloud.width / 2f, placement.x)
    }

    @Test
    fun `toolbar drops below when there is no room above`() {
        val placement = placeLayerToolbar(
            layerAabb = Rect(left = 100f, top = 20f, right = 300f, bottom = 220f),
            toolbarSize = cloud,
            safeArea = viewport,
            gapPx = 8f,
        )
        assertFalse(placement.above)
        assertEquals(228f, placement.y)
    }

    @Test
    fun `toolbar is clamped at the left edge`() {
        val placement = placeLayerToolbar(
            layerAabb = Rect(left = 0f, top = 300f, right = 60f, bottom = 400f),
            toolbarSize = cloud,
            safeArea = viewport,
            gapPx = 8f,
        )
        assertEquals(viewport.left, placement.x)
    }

    @Test
    fun `toolbar is clamped at the right edge`() {
        val placement = placeLayerToolbar(
            layerAabb = Rect(left = 350f, top = 300f, right = 420f, bottom = 400f),
            toolbarSize = cloud,
            safeArea = viewport,
            gapPx = 8f,
        )
        assertEquals(viewport.right - cloud.width, placement.x)
    }

    @Test
    fun `large layer near the top clamps the cloud into the safe area`() {
        val placement = placeLayerToolbar(
            layerAabb = Rect(left = 20f, top = -200f, right = 400f, bottom = 500f),
            toolbarSize = cloud,
            safeArea = viewport,
            gapPx = 8f,
        )
        assertTrue(placement.y >= viewport.top)
        assertTrue(placement.y + cloud.height <= viewport.bottom)
        assertTrue(placement.x >= viewport.left)
        assertTrue(placement.x + cloud.width <= viewport.right)
    }

    @Test
    fun `layer hugging the bottom picks the roomier side and stays on screen`() {
        val placement = placeLayerToolbar(
            layerAabb = Rect(left = 60f, top = 700f, right = 360f, bottom = 900f),
            toolbarSize = cloud,
            safeArea = viewport,
            gapPx = 8f,
        )
        assertTrue(placement.above)
        assertTrue(placement.y + cloud.height <= 700f - 8f + 0.01f)
        assertTrue(placement.y >= viewport.top)
    }

    @Test
    fun `narrow screen two-row cloud stays inside the visible canvas`() {
        val narrow = Rect(8f, 8f, 328f, 640f) // 336 px wide
        val twoRow = planLayerToolbar(actionCount = 12, maxWidthPx = narrow.width, metrics = metrics)
        val placement = placeLayerToolbar(
            layerAabb = Rect(left = 200f, top = 200f, right = 500f, bottom = 400f),
            toolbarSize = Size(twoRow.widthPx, twoRow.heightPx),
            safeArea = narrow,
            gapPx = 8f,
        )
        assertTrue(placement.x >= narrow.left)
        assertTrue(placement.x + twoRow.widthPx <= narrow.right)
        assertTrue(placement.y >= narrow.top)
        assertTrue(placement.y + twoRow.heightPx <= narrow.bottom)
    }

    @Test
    fun `ordering extras ride the overflow menu and leave the row plan alone`() {
        // Plan W5: «Наверх» and «Вниз» are appended to the overflow menu only.
        // The 13 text actions keep the pre-W5 grid: 11 buttons + «…» in the rows.
        val plan = planLayerToolbar(actionCount = 13, maxWidthPx = 344f, metrics = metrics)
        assertEquals(11, plan.rows.sumOf { it.size })
        assertEquals(2, plan.rows.size)
        assertEquals(2, plan.overflow.size)
        assertEquals(4, plan.overflow.size + 2, "the menu holds the overflow tail plus the two ordering extras")
        assertTrue(plan.widthPx <= 344f)
    }
}
