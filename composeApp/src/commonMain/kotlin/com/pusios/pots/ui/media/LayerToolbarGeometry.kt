package com.pusios.pots.ui.media

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

// Pure geometry of the floating layer toolbar: where the selected layer sits on
// screen, how the actions distribute over rows and where the cloud lands.
// No Compose UI here, so every case (rotation, edges, narrow screens) is a
// unit test instead of a screenshot.

/** Fixed dp sizes of the cloud, converted to px once per composition. */
@Immutable
internal data class LayerToolbarMetrics(
    /** Side of one button; the same for every action. */
    val buttonPx: Float,
    /** Gap between buttons and between rows. */
    val spacingPx: Float,
    /** Inner padding of the capsule. */
    val paddingPx: Float,
    /** Distance from the layer's screen box to the capsule. */
    val gapPx: Float,
)

/**
 * How the actions fill the cloud at a given width: [rows] holds the action
 * indices visible per row, [overflow] the actions hidden behind the «…»
 * button (which itself takes the last slot of the last row). Indices are in
 * the order the caller passed the actions — primary first.
 */
@Immutable
internal data class LayerToolbarLayout(
    val rows: List<List<Int>>,
    val overflow: List<Int>,
    val widthPx: Float,
    val heightPx: Float,
) {
    /** Slots taken in [rowIndex], the «…» button included. */
    fun slotsIn(rowIndex: Int): Int = rows[rowIndex].size + if (overflow.isNotEmpty() && rowIndex == rows.lastIndex) 1 else 0
}

/** Where the cloud lands, screen px, and on which side of the layer. */
@Immutable
internal data class LayerToolbarPlacement(
    val x: Float,
    val y: Float,
    val above: Boolean,
)

/**
 * The selected layer's axis-aligned screen box.
 *
 * Mirrors `Modifier.layerBox`: the box's top-left is the layer position (px,
 * or canvas units times [density] for strokes) plus the canvas pan, its size
 * is the layer box in dp times [density], and the scale/rotation turn it
 * around its own centre. A rotated box's AABB is the rotated corners'
 * extent — width and height swap at 90°.
 */
internal fun layerScreenAabb(
    transform: LayerTransform,
    box: Size,
    density: Float,
    canvasScale: Float,
    canvasOffset: Offset,
    stroke: Boolean = false,
): Rect {
    val unit = if (stroke) density else 1f
    val boxWidthPx = box.width * density
    val boxHeightPx = box.height * density
    val centerX = transform.x * unit + canvasOffset.x + boxWidthPx / 2f
    val centerY = transform.y * unit + canvasOffset.y + boxHeightPx / 2f
    val scale = transform.scale * canvasScale
    val halfWidth = boxWidthPx * scale / 2f
    val halfHeight = boxHeightPx * scale / 2f
    val radians = transform.rotation * PI / 180.0
    val cosA = abs(cos(radians)).toFloat()
    val sinA = abs(sin(radians)).toFloat()
    val extentX = halfWidth * cosA + halfHeight * sinA
    val extentY = halfWidth * sinA + halfHeight * cosA
    return Rect(centerX - extentX, centerY - extentY, centerX + extentX, centerY + extentY)
}

/**
 * Splits [actionCount] actions into rows that fit [maxWidthPx]: one row when
 * they fit, two balanced rows when two hold them, and otherwise two full rows
 * with the remaining actions behind the «…» button. Every returned row plus
 * its overflow slot is at most `capacity` buttons wide, so no button can ever
 * be clipped by the screen edge.
 */
internal fun planLayerToolbar(
    actionCount: Int,
    maxWidthPx: Float,
    metrics: LayerToolbarMetrics,
): LayerToolbarLayout {
    if (actionCount <= 0) return LayerToolbarLayout(emptyList(), emptyList(), 0f, 0f)
    val slot = metrics.buttonPx + metrics.spacingPx
    val capacity = floor((maxWidthPx - 2f * metrics.paddingPx + metrics.spacingPx) / slot).toInt().coerceAtLeast(1)
    val rows: List<List<Int>>
    val overflow: List<Int>
    val slots: Int
    val rowCount: Int
    when {
        actionCount <= capacity -> {
            rows = listOf((0 until actionCount).toList())
            overflow = emptyList()
            slots = actionCount
            rowCount = 1
        }

        actionCount <= capacity * 2 -> {
            val first = (actionCount + 1) / 2
            rows = listOf((0 until first).toList(), (first until actionCount).toList())
            overflow = emptyList()
            slots = first
            rowCount = 2
        }

        else -> {
            val visible = capacity * 2 - 1
            rows = listOf((0 until capacity).toList(), (capacity until visible).toList())
            overflow = (visible until actionCount).toList()
            slots = capacity
            rowCount = 2
        }
    }
    return LayerToolbarLayout(
        rows = rows,
        overflow = overflow,
        widthPx = rowWidthPx(slots, metrics),
        heightPx = columnHeightPx(rowCount, metrics),
    )
}

/**
 * Places the cloud next to [layerAabb] inside [safeArea] (screen px, already
 * inset from the screen edges): above the layer when it fits, otherwise
 * below, and when neither side fits — on the roomier side, clamped into the
 * safe area. Horizontally it is centred on the layer and clamped, so the
 * capsule never leaves the visible canvas.
 */
internal fun placeLayerToolbar(
    layerAabb: Rect,
    toolbarSize: Size,
    safeArea: Rect,
    gapPx: Float,
): LayerToolbarPlacement {
    val minX = safeArea.left
    val maxX = (safeArea.right - toolbarSize.width).coerceAtLeast(minX)
    val x = (layerAabb.center.x - toolbarSize.width / 2f).coerceIn(minX, maxX)
    val minY = safeArea.top
    val maxY = (safeArea.bottom - toolbarSize.height).coerceAtLeast(minY)
    val spaceAbove = layerAabb.top - gapPx - minY
    val spaceBelow = safeArea.bottom - (layerAabb.bottom + gapPx)
    val above = spaceAbove >= toolbarSize.height || spaceAbove >= spaceBelow
    val y = if (above) {
        (layerAabb.top - gapPx - toolbarSize.height).coerceIn(minY, maxY)
    } else {
        (layerAabb.bottom + gapPx).coerceIn(minY, maxY)
    }
    return LayerToolbarPlacement(x = x, y = y, above = above)
}

private fun rowWidthPx(slots: Int, metrics: LayerToolbarMetrics): Float = if (slots <= 0) 0f else slots * metrics.buttonPx + (slots - 1) * metrics.spacingPx + 2f * metrics.paddingPx

private fun columnHeightPx(rows: Int, metrics: LayerToolbarMetrics): Float = if (rows <= 0) 0f else rows * metrics.buttonPx + (rows - 1) * metrics.spacingPx + 2f * metrics.paddingPx
