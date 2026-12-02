package com.pusios.pots.companion

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The end of a turn used to be gated by a fixed 60-second wait on the pacer.
 * A pacer plays in real time, so any answer longer than a minute lost its tail.
 * The rule now is silence, not duration.
 */
class CopotsDrainTest {

    private val stall = CopotsDrain.STALL_MS

    @Test
    fun `waits while the pacer is alive and moving, however long the answer`() {
        val d = CopotsDrain()
        d.arm(0)
        var now = 0L
        repeat(20) {
            // twenty minutes of speech, a beat every 300 ms
            repeat(3000 / 300) {
                d.beat(now)
                assertTrue(d.waiting(true, now), "alive and moving at $now")
                now += 300
            }
        }
    }

    @Test
    fun `gives up once the pacer has gone quiet past the stall`() {
        val d = CopotsDrain()
        d.arm(5_000)
        assertTrue(d.waiting(true, 5_000 + stall - 1))
        assertFalse(d.waiting(true, 5_000 + stall))
    }

    @Test
    fun `a beat restarts the stall window`() {
        val d = CopotsDrain()
        d.arm(0)
        assertTrue(d.waiting(true, stall - 1))
        d.beat(stall - 1)
        assertTrue(d.waiting(true, stall + 1))
        assertFalse(d.waiting(true, 2 * stall - 1 + 1))
    }

    @Test
    fun `never waits for a pacer that is already gone`() {
        val d = CopotsDrain()
        d.arm(0)
        assertFalse(d.waiting(false, 0))
        assertFalse(d.waiting(false, 10_000))
    }

    @Test
    fun `a fresh drain does not wait`() {
        assertFalse(CopotsDrain().waiting(true, 1_000))
    }
}

/** A report that came during an answer must not be lost; it waits its turn. */
class CopotsNotifyQueueTest {

    @Test
    fun `hands out one at a time, in the order the reports came`() {
        val q = CopotsNotifyQueue()
        assertNull(q.next())
        q.add("Пульс", "первая")
        q.add("Пульс", "вторая")
        assertEquals(CopotsNotify("Пульс", "первая"), q.next())
        assertNull(q.next()) // the first is still being delivered
        q.delivered()
        assertEquals(CopotsNotify("Пульс", "вторая"), q.next())
        q.delivered()
        assertNull(q.next())
    }

    @Test
    fun `when more than the limit pile up, the oldest give way`() {
        val q = CopotsNotifyQueue()
        (1..CopotsNotifyQueue.MAX_PENDING + 2).forEach { q.add("Пульс", "отчёт $it") }
        val got = mutableListOf<String>()
        while (true) {
            val n = q.next() ?: break
            got += n.text
            q.delivered()
        }
        assertEquals((3..CopotsNotifyQueue.MAX_PENDING + 2).map { "отчёт $it" }, got)
    }
}
