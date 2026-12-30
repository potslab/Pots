package com.pusios.pots.ui.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Plan §6.1 / §7 inv. 1: one overlay stack, one set of transition rules. */
class MediaOverlayStackTest {

    @Test
    fun enumHasSeventeenOverlays() {
        assertEquals(17, MediaOverlay.entries.size)
    }

    @Test
    fun pushOnEmptyOpensIt() {
        val stack = MediaOverlayStack().push(MediaOverlay.Models)
        assertEquals(listOf(OverlayFrame(MediaOverlay.Models)), stack.frames)
    }

    @Test
    fun modalReplacesModal() {
        val stack = MediaOverlayStack().push(MediaOverlay.Models).push(MediaOverlay.Prompt)
        assertEquals(listOf(OverlayFrame(MediaOverlay.Prompt)), stack.frames)
    }

    @Test
    fun exportToCanvasPromptIsTheOnlyNestedPair() {
        val stack = MediaOverlayStack().push(MediaOverlay.Export).push(MediaOverlay.CanvasPrompt)
        assertEquals(
            listOf(OverlayFrame(MediaOverlay.Export), OverlayFrame(MediaOverlay.CanvasPrompt)),
            stack.frames,
        )
        assertTrue(stack.frames.size <= 2)
    }

    @Test
    fun canvasPromptIsNoOpOverItself() {
        val nested = MediaOverlayStack().push(MediaOverlay.Export).push(MediaOverlay.CanvasPrompt)
        assertEquals(nested, nested.push(MediaOverlay.CanvasPrompt))
    }

    @Test
    fun modalOverNestedPairDropsToSingleFrame() {
        val nested = MediaOverlayStack().push(MediaOverlay.Export).push(MediaOverlay.CanvasPrompt)
        assertEquals(listOf(OverlayFrame(MediaOverlay.Models)), nested.push(MediaOverlay.Models).frames)
    }

    @Test
    fun canvasPromptOverOtherModalIsSingleFrame() {
        val stack = MediaOverlayStack().push(MediaOverlay.History).push(MediaOverlay.CanvasPrompt)
        assertEquals(listOf(OverlayFrame(MediaOverlay.CanvasPrompt)), stack.frames)
    }

    @Test
    fun textEditorNeverOpensOverModal() {
        val stack = MediaOverlayStack().push(MediaOverlay.Projects)
        assertEquals(stack, stack.push(MediaOverlay.TextEditor))
    }

    @Test
    fun modalReplacesTextEditor() {
        val stack = MediaOverlayStack().push(MediaOverlay.TextEditor)
        assertEquals(listOf(OverlayFrame(MediaOverlay.Models)), stack.push(MediaOverlay.Models).frames)
    }

    @Test
    fun textEditorKeepsItsArg() {
        val stack = MediaOverlayStack().push(MediaOverlay.TextEditor, "layer-1")
        assertEquals(listOf(OverlayFrame(MediaOverlay.TextEditor, "layer-1")), stack.frames)
    }

    @Test
    fun popExpectedRemovesOnlyTheExpectedTop() {
        val stack = MediaOverlayStack().push(MediaOverlay.Models)
        assertEquals(stack, stack.pop(MediaOverlay.Prompt))
        assertEquals(MediaOverlayStack(), stack.pop(MediaOverlay.Models))
    }

    @Test
    fun popOnEmptyIsIdempotent() {
        val empty = MediaOverlayStack()
        assertEquals(empty, empty.pop())
        assertEquals(empty, empty.pop(MediaOverlay.Models))
    }

    @Test
    fun poppingNestedPromptLeavesExport() {
        val nested = MediaOverlayStack().push(MediaOverlay.Export).push(MediaOverlay.CanvasPrompt)
        assertEquals(
            listOf(OverlayFrame(MediaOverlay.Export)),
            nested.pop(MediaOverlay.CanvasPrompt).frames,
        )
    }

    @Test
    fun argTravelsWithTheFrame() {
        val stack = MediaOverlayStack().push(MediaOverlay.Lightbox, "element-7")
        assertEquals("element-7", stack.top?.arg)
        assertNull(MediaOverlayStack().top)
    }
}
