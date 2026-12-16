// The junk gate, on the phrases a continuous session actually hears: silence, a
// filler, a cough, a repeat, and a sentence the recognizer cut in two.

package com.pusios.pots.pinsession

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PinSegmentGateTest {

    private fun keep(verdict: GateVerdict): GateVerdict.Keep {
        assertIs<GateVerdict.Keep>(verdict, "expected the fragment to be kept")
        return verdict
    }

    private fun drop(verdict: GateVerdict): GateDrop {
        assertIs<GateVerdict.Drop>(verdict, "expected the fragment to be dropped")
        return verdict.reason
    }

    @Test
    fun `silence is dropped as empty, not stored as a blank fragment`() {
        assertEquals(GateDrop.Empty, drop(SegmentGate().offer(RawSegment(0, 2_000, "   "))))
    }

    @Test
    fun `a fragment too short to be a sentence is dropped`() {
        assertEquals(GateDrop.TooShort, drop(SegmentGate().offer(RawSegment(0, 2_000, "..."))))
        assertEquals(GateDrop.TooShort, drop(SegmentGate().offer(RawSegment(0, 2_000, "да"))))
    }

    @Test
    fun `a cough is dropped as too brief`() {
        assertEquals(GateDrop.TooBrief, drop(SegmentGate().offer(RawSegment(0, 300, "включи свет"))))
    }

    @Test
    fun `fillers are dropped when they are the whole fragment`() {
        assertEquals(GateDrop.StopWords, drop(SegmentGate().offer(RawSegment(0, 2_000, "ну вот это"))))
    }

    @Test
    fun `filler after a kept fragment is still dropped`() {
        // A filler is junk even inside the continuation window: it must not be glued
        // into the previous sentence, or the transcript quietly keeps every «ну».
        val gate = SegmentGate()
        keep(gate.offer(RawSegment(0, 2_000, "привет мир")))
        assertEquals(GateDrop.StopWords, drop(gate.offer(RawSegment(2_200, 2_600, "ну"))))
    }

    @Test
    fun `a decoder stutter is not five words`() {
        // «ну ну ну ну ну ну» collapses to three, and three fillers are still a filler.
        assertEquals(GateDrop.StopWords, drop(SegmentGate().offer(RawSegment(0, 2_000, "ну ну ну ну ну ну"))))
    }

    @Test
    fun `a short shaky fragment is dropped, a long one is kept`() {
        val gate = SegmentGate()
        assertEquals(GateDrop.LowConfidence, drop(gate.offer(RawSegment(0, 2_000, "окей давай", meanConf = 0.3f))))
        val kept = keep(gate.offer(RawSegment(4_000, 8_000, "перенеси встречу на четверг вечером", meanConf = 0.3f)))
        assertTrue(kept.segment.lowConfidence)
    }

    @Test
    fun `a repeated phrase inside the window is a duplicate`() {
        val gate = SegmentGate()
        keep(gate.offer(RawSegment(0, 2_000, "позвони маме завтра")))
        assertEquals(GateDrop.Duplicate, drop(gate.offer(RawSegment(3_000, 5_000, "Позвони маме завтра"))))
    }

    @Test
    fun `a sentence the recognizer cut in two is glued back together`() {
        val gate = SegmentGate()
        keep(gate.offer(RawSegment(0, 18_000, "напомни мне завтра")))
        val glued = keep(gate.offer(RawSegment(18_400, 20_000, "сходить в поликлинику")))
        assertTrue(glued.merged)
        assertEquals("напомни мне завтра сходить в поликлинику", glued.segment.text)
        assertEquals(0, glued.segment.index)
    }

    @Test
    fun `a new sentence after a pause is its own fragment`() {
        val gate = SegmentGate()
        keep(gate.offer(RawSegment(0, 18_000, "напомни мне завтра")))
        val next = keep(gate.offer(RawSegment(20_000, 24_000, "и купи хлеба по дороге")))
        assertEquals(false, next.merged)
        assertEquals(1, next.segment.index)
    }

    @Test
    fun `a resumed session continues the numbering it had`() {
        val gate = SegmentGate()
        gate.reset(fromIndex = 4)
        assertEquals(4, keep(gate.offer(RawSegment(0, 2_000, "продолжаем разговор"))).segment.index)
    }
}
