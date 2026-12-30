package com.pusios.pots.ui.media

import androidx.compose.runtime.saveable.SaverScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Plan W1: the overlay stack survives a configuration change, capped at depth 2. */
class MediaOverlayStackSaverTest {

    private val scope = SaverScope { true }

    private fun roundTrip(stack: MediaOverlayStack): MediaOverlayStack {
        val saved = with(MediaOverlayStackSaver) { with(scope) { save(stack) } }
        if (stack.frames.isEmpty()) {
            // An empty stack saves as null (nothing to remember) and restores to empty.
            return if (saved == null) MediaOverlayStack() else MediaOverlayStackSaver.restore(saved) ?: MediaOverlayStack()
        }
        assertNotNull(saved)
        return MediaOverlayStackSaver.restore(saved) ?: MediaOverlayStack()
    }

    private fun saveFrames(stack: MediaOverlayStack): List<String> {
        val saved = with(MediaOverlayStackSaver) { with(scope) { save(stack) } }
        assertNotNull(saved)
        @Suppress("UNCHECKED_CAST")
        return saved as List<String>
    }

    @Test
    fun roundTripKeepsOverlayAndArg() {
        val stack = MediaOverlayStack().push(MediaOverlay.Lightbox, "element-7")
        assertEquals(stack, roundTrip(stack))
    }

    @Test
    fun nestedPairRoundTrips() {
        val stack = MediaOverlayStack().push(MediaOverlay.Export).push(MediaOverlay.CanvasPrompt)
        assertEquals(stack, roundTrip(stack))
    }

    @Test
    fun emptyStackRoundTrips() {
        assertEquals(MediaOverlayStack(), roundTrip(MediaOverlayStack()))
    }

    @Test
    fun emptyArgRestoresAsNull() {
        val stack = MediaOverlayStack().push(MediaOverlay.Models)
        val restored = roundTrip(stack)
        assertEquals(null, restored.top?.arg)
    }

    @Test
    fun savedFormatIsNamePipeArg() {
        val stack = MediaOverlayStack().push(MediaOverlay.Lightbox, "id-1")
        assertEquals(listOf("Lightbox|id-1"), saveFrames(stack))
    }

    @Test
    fun unknownOverlayNameIsDropped() {
        val restored = MediaOverlayStackSaver.restore(listOf("Nope|1", "Models|"))
        assertEquals(listOf(OverlayFrame(MediaOverlay.Models, null)), restored?.frames)
    }

    @Test
    fun depthAboveTwoIsCapped() {
        val restored = MediaOverlayStackSaver.restore(
            listOf("Export|", "CanvasPrompt|", "Models|"),
        )
        assertNotNull(restored)
        assertEquals(2, restored.frames.size)
        assertTrue(restored.frames.size <= MEDIA_OVERLAY_MAX_DEPTH)
    }

    @Test
    fun restoreOfEmptyListIsEmptyStack() {
        assertEquals(MediaOverlayStack(), MediaOverlayStackSaver.restore(emptyList<String>()))
    }
}
