package com.pusios.pots.companion

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Every voice message carries the id of the turn it speaks for
 * (utterance=uuid + seq): the feeder latches on the id of the first new
 * ASSISTANT row of the turn and ignores foreign rows; a frame with a seen id
 * is dropped as a repeat until turn.start, and a stop of a foreign generation
 * never closes our stream.
 */
class CopotsTtsIdTest {

    @Test
    fun `tts start and sentence frames carry utterance and seq`() {
        val utterance = CopotsTtsId.newUtterance()
        assertTrue(utterance.isNotBlank())
        val start = CopotsTtsId.startFrame(utterance, 1)
        assertEquals(utterance, CopotsTtsId.utteranceOf(start))
        assertEquals(1, CopotsTtsId.seqOf(start))
        val sentence = CopotsTtsId.sentenceFrame(utterance, 2, " hello")
        assertEquals(utterance, CopotsTtsId.utteranceOf(sentence))
        assertEquals(2, CopotsTtsId.seqOf(sentence))
        val stop = CopotsTtsId.stopFrame(utterance, 3)
        assertEquals(utterance, CopotsTtsId.utteranceOf(stop))
        assertEquals(3, CopotsTtsId.seqOf(stop))
    }

    @Test
    fun `a repeated frame id is dropped until next turn start`() {
        val gate = CopotsTtsId.TurnGate()
        val utterance = CopotsTtsId.newUtterance()
        assertTrue(gate.accept(utterance, 1))
        assertFalse(gate.accept(utterance, 1))
        gate.turnStart()
        assertTrue(gate.accept(utterance, 1))
    }

    @Test
    fun `seq grows but a replayed seq is dropped`() {
        val gate = CopotsTtsId.TurnGate()
        val utterance = CopotsTtsId.newUtterance()
        assertTrue(gate.accept(utterance, 1))
        assertTrue(gate.accept(utterance, 2))
        assertFalse(gate.accept(utterance, 2))
        assertFalse(gate.accept(utterance, 1))
    }

    @Test
    fun `turn start opens a new generation, seen ids speak again`() {
        val gate = CopotsTtsId.TurnGate()
        val first = CopotsTtsId.newUtterance()
        assertTrue(gate.accept(first, 1))
        assertFalse(gate.accept(first, 1))
        gate.turnStart()
        // A repeat is dropped only until turn.start: after it the cube
        // listens anew and the same id is a deliberate resend, not a dup.
        assertTrue(gate.accept(first, 1))
        assertFalse(gate.accept(first, 1))
        val second = CopotsTtsId.newUtterance()
        assertTrue(gate.accept(second, 1))
    }

    @Test
    fun `foreign stop never closes our stream`() {
        val stream = CopotsTtsId.StreamState()
        val ours = CopotsTtsId.newUtterance()
        val foreign = CopotsTtsId.newUtterance()
        stream.onStart(ours)
        assertTrue(stream.open)
        stream.onStop(foreign)
        assertTrue(stream.open)
        stream.onStop(ours)
        assertFalse(stream.open)
    }

    @Test
    fun `a repeated stop frame is dropped until the next turn`() {
        val gate = CopotsTtsId.TurnGate()
        val utterance = CopotsTtsId.newUtterance()
        val stop = CopotsTtsId.stopFrame(utterance, 3)
        val id = CopotsTtsId.utteranceOf(stop)!!
        val seq = CopotsTtsId.seqOf(stop)!!
        assertTrue(gate.accept(id, seq))
        // The dialog sends through the gate, so a second stop under the same
        // id never reaches the link and cannot close a stream twice.
        assertFalse(gate.accept(id, seq))
        gate.turnStart()
        assertTrue(gate.accept(id, seq))
    }

    @Test
    fun `the same seq under another utterance is not a repeat`() {
        val gate = CopotsTtsId.TurnGate()
        assertTrue(gate.accept(CopotsTtsId.newUtterance(), 1))
        assertTrue(gate.accept(CopotsTtsId.newUtterance(), 1))
    }

    @Test
    fun `feeder latch keeps only the first new assistant row`() {
        val latch = CopotsTtsId.FeedLatch()
        assertNull(latch.latched)
        assertTrue(latch.keep("a1"))
        assertEquals("a1", latch.latched)
        assertTrue(latch.keep("a1"))
        assertFalse(latch.keep("b2"))
        // The latched id stays: a later row of the same turn is a rewrite, and
        // the dialog reads the answer back by exactly this id.
        assertEquals("a1", latch.latched)
    }

    @Test
    fun `feeder latch never takes an answer that predates the turn`() {
        // Third request of a dialogue: two answers are already on screen. The
        // first emission of the turn carries only the new question, so a latch
        // that knows nothing of the old rows picked the FIRST answer and read it
        // aloud again. Every pre-existing id is refused, the new one is taken.
        val latch = CopotsTtsId.FeedLatch(setOf("a1", "a2"))
        assertFalse(latch.keep("a1"))
        assertFalse(latch.keep("a2"))
        assertNull(latch.latched)
        assertTrue(latch.keep("a3"))
        assertEquals("a3", latch.latched)
        assertFalse(latch.keep("a2"))
        assertEquals("a3", latch.latched)
    }
}
