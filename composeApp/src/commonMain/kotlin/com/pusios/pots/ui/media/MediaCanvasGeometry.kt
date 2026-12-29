package com.pusios.pots.ui.media

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize

/** The visible canvas rectangle in px and the current pan, both in screen px. */
internal data class CanvasFrame(val viewportPx: IntSize, val offsetPx: Offset)

/**
 * Where a freshly added layer lands: the centre of the visible canvas, a small
 * cascade step per index so several elements do not hide each other exactly,
 * clamped to the canvas origin (plan §6.3, UX-15).
 *
 * Coordinates are canvas px of the layer's own space: the viewport centre minus
 * the pan and half the layer's box. Without a measured viewport (a test, the
 * first frame) the old `index * 32` cascade is the fallback so nothing jumps
 * off-screen.
 */
internal fun autoPlacePosition(sizePx: IntSize, index: Int, viewportPx: IntSize, offsetPx: Offset): Offset {
    if (viewportPx == IntSize.Zero) return Offset(index * 32f, index * 32f)
    val step = (index % 6) * 24f
    val x = viewportPx.width / 2f - offsetPx.x - sizePx.width / 2f + step
    val y = viewportPx.height / 2f - offsetPx.y - sizePx.height / 2f + step
    return Offset(x.coerceAtLeast(0f), y.coerceAtLeast(0f))
}

/**
 * Deterministic placement box of a layer, in canvas px (plan W11): media cards
 * are 320 px, audio cards are shorter, text is its default box, and strokes and
 * arrows have no box of their own — they are centred without a size subtraction.
 */
internal fun layerSizePx(layer: CanvasLayer): IntSize = when (layer) {
    is ImageLayer, is VideoLayer -> IntSize(320, 320)
    is AudioLayer -> IntSize(320, 120)
    is TextLayer -> IntSize(240, 64)
    is StrokeLayer, is ArrowLayer -> IntSize(0, 0)
}
