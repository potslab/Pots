package com.pusios.pots.ui.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/**
 * Plan W5 / UX-07: the draw list IS the z-order. «Выше/Ниже по слоям» move a
 * layer one step, «Наверх/Вниз» move it to the end — both are clamped and
 * an unknown id or a move past the edge is a no-op that changes nothing.
 */
class MediaLayerActionsTest {

    private fun layers() = listOf(
        TextLayer(id = "a", text = "A"),
        TextLayer(id = "b", text = "B"),
        TextLayer(id = "c", text = "C"),
    )

    private fun List<CanvasLayer>.ids(): List<String> = map { it.id }

    @Test
    fun `one step up moves the layer towards the top`() {
        assertEquals(listOf("a", "c", "b"), layers().movedBy("b", +1).ids())
    }

    @Test
    fun `one step down moves the layer towards the bottom`() {
        assertEquals(listOf("b", "a", "c"), layers().movedBy("b", -1).ids())
    }

    @Test
    fun `a step past the top is a no-op`() {
        val list = layers()
        assertSame(list, list.movedBy("c", +1))
    }

    @Test
    fun `a step past the bottom is a no-op`() {
        val list = layers()
        assertSame(list, list.movedBy("a", -1))
    }

    @Test
    fun `an unknown id is a no-op`() {
        val list = layers()
        assertSame(list, list.movedBy("nope", +1))
    }

    @Test
    fun `a larger delta is clamped to the edge`() {
        assertEquals(listOf("b", "c", "a"), layers().movedBy("a", +99).ids())
        assertEquals(listOf("c", "a", "b"), layers().movedBy("c", -99).ids())
    }

    @Test
    fun `a single layer list cannot move`() {
        val list = listOf(TextLayer(id = "only", text = "X"))
        assertSame(list, list.movedBy("only", +1))
        assertSame(list, list.movedBy("only", -1))
    }

    @Test
    fun `toTop puts the layer last`() {
        assertEquals(listOf("b", "c", "a"), layers().toTop("a").ids())
    }

    @Test
    fun `toBottom puts the layer first`() {
        assertEquals(listOf("c", "a", "b"), layers().toBottom("c").ids())
    }

    @Test
    fun `toTop and toBottom ignore unknown ids`() {
        val list = layers()
        assertSame(list, list.toTop("nope"))
        assertSame(list, list.toBottom("nope"))
    }

    @Test
    fun `moving does not change the layers themselves`() {
        val list = layers()
        val moved = list.movedBy("a", +1)
        assertEquals(setOf("a", "b", "c"), moved.ids().toSet())
        assertEquals(list.first { it.id == "b" }, moved.first { it.id == "b" })
    }
}
