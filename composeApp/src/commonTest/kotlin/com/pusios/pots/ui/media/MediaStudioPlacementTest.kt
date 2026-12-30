package com.pusios.pots.ui.media

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Plan §6.3 / W11: where a new layer lands on the visible canvas. Pure
 * functions — no viewport measured yet means the old diagonal cascade, a
 * measured one puts the layer in the middle of what the user sees.
 */
class MediaStudioPlacementTest {

    private val viewport = IntSize(1000, 800)

    @Test
    fun `without a measured viewport the old cascade is the fallback`() {
        assertEquals(Offset(0f, 0f), autoPlacePosition(IntSize(320, 320), 0, IntSize.Zero, Offset.Zero))
        assertEquals(Offset(64f, 64f), autoPlacePosition(IntSize(320, 320), 2, IntSize.Zero, Offset.Zero))
    }

    @Test
    fun `first layer lands in the centre of the visible canvas`() {
        val placed = autoPlacePosition(IntSize(320, 320), 0, viewport, Offset.Zero)
        // 1000/2 − 320/2 = 340, 800/2 − 320/2 = 240.
        assertEquals(Offset(340f, 240f), placed)
    }

    @Test
    fun `each following layer steps down and right so they do not hide exactly`() {
        val first = autoPlacePosition(IntSize(320, 320), 0, viewport, Offset.Zero)
        val second = autoPlacePosition(IntSize(320, 320), 1, viewport, Offset.Zero)
        val third = autoPlacePosition(IntSize(320, 320), 2, viewport, Offset.Zero)
        assertEquals(Offset(first.x + 24f, first.y + 24f), second)
        assertEquals(Offset(first.x + 48f, first.y + 48f), third)
    }

    @Test
    fun `the cascade wraps after six layers`() {
        val first = autoPlacePosition(IntSize(320, 320), 0, viewport, Offset.Zero)
        val seventh = autoPlacePosition(IntSize(320, 320), 6, viewport, Offset.Zero)
        assertEquals(first, seventh)
    }

    @Test
    fun `the pan shifts the centre back to the visible rectangle`() {
        val placed = autoPlacePosition(IntSize(320, 320), 0, viewport, Offset(100f, 50f))
        // 500 − 100 − 160 = 240; 400 − 50 − 160 = 190.
        assertEquals(Offset(240f, 190f), placed)
    }

    @Test
    fun `a layer larger than the viewport clamps to the canvas origin`() {
        val placed = autoPlacePosition(IntSize(320, 320), 0, IntSize(100, 100), Offset.Zero)
        assertEquals(Offset(0f, 0f), placed)
    }

    @Test
    fun `a big pan also clamps at zero`() {
        val placed = autoPlacePosition(IntSize(320, 320), 0, viewport, Offset(900f, 700f))
        assertEquals(Offset(0f, 0f), placed)
    }

    // -- layerSizePx ----------------------------------------------------------

    @Test
    fun `media cards are the studio element box`() {
        assertEquals(IntSize(320, 320), layerSizePx(ImageLayer(id = "i")))
        assertEquals(IntSize(320, 320), layerSizePx(VideoLayer(id = "v")))
    }

    @Test
    fun `an audio card is shorter than a media card`() {
        assertEquals(IntSize(320, 120), layerSizePx(AudioLayer(id = "a")))
    }

    @Test
    fun `a text layer is its default box`() {
        assertEquals(IntSize(240, 64), layerSizePx(TextLayer(id = "t", text = "x")))
    }

    @Test
    fun `strokes and arrows have no box of their own`() {
        assertEquals(IntSize(0, 0), layerSizePx(StrokeLayer(id = "s", points = emptyList())))
        assertEquals(IntSize(0, 0), layerSizePx(ArrowLayer(id = "r", from = Offset.Zero, to = Offset(8f, 8f))))
    }

    @Test
    fun `placement of an audio layer subtracts the shorter height`() {
        val placed = autoPlacePosition(layerSizePx(AudioLayer(id = "a")), 0, viewport, Offset.Zero)
        // 800/2 − 120/2 = 340.
        assertEquals(Offset(340f, 340f), placed)
    }
}
