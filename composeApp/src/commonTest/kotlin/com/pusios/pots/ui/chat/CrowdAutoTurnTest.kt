package com.pusios.pots.ui.chat

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The automatic main turn after a sub-agent finishes: one short reaction, batched, bounded and
 * never on top of a busy main agent. Virtual time only — no real sleeps and no provider calls.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CrowdAutoTurnTest {

    @Test
    fun `a finished result starts exactly one turn after the debounce`() = runTest {
        var turns = 0
        val auto = CrowdAutoTurn(
            scope = backgroundScope,
            isMainBusy = { false },
            startMainTurn = { turns++ },
            clock = { testScheduler.currentTime },
        )
        auto.onResultDelivered()

        advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS - 1)
        runCurrent()
        assertEquals(0, turns)

        advanceTimeBy(2)
        runCurrent()
        assertEquals(1, turns)

        advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS * 4)
        runCurrent()
        assertEquals(1, turns)
    }

    @Test
    fun `two results inside the debounce window share one turn`() = runTest {
        var turns = 0
        val auto = CrowdAutoTurn(
            scope = backgroundScope,
            isMainBusy = { false },
            startMainTurn = { turns++ },
            clock = { testScheduler.currentTime },
        )
        auto.onResultDelivered()
        advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS - 200)
        // the second completion restarts the wait instead of starting a turn of its own
        auto.onResultDelivered()
        advanceTimeBy(300)
        runCurrent()
        assertEquals(0, turns)

        advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS)
        runCurrent()
        assertEquals(1, turns)
    }

    @Test
    fun `a busy main agent gets no automatic turn`() = runTest {
        var turns = 0
        var busy = true
        val auto = CrowdAutoTurn(
            scope = backgroundScope,
            isMainBusy = { busy },
            startMainTurn = { turns++ },
            clock = { testScheduler.currentTime },
        )
        auto.onResultDelivered()
        advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS * 2)
        runCurrent()
        assertEquals(0, turns)

        // busy at delivery time, idle by the time the debounce ends: the result is stale news,
        // the next user turn reads it — still no reaction of its own
        busy = false
        auto.onResultDelivered()
        busy = true
        advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS * 2)
        runCurrent()
        assertEquals(0, turns)
    }

    @Test
    fun `a user turn cancels the pending reaction`() = runTest {
        var turns = 0
        val auto = CrowdAutoTurn(
            scope = backgroundScope,
            isMainBusy = { false },
            startMainTurn = { turns++ },
            clock = { testScheduler.currentTime },
        )
        auto.onResultDelivered()
        advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS / 2)
        auto.onUserTurnStarted()
        advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS * 2)
        runCurrent()
        assertEquals(0, turns)
    }

    @Test
    fun `automatic turns are capped per window and resume after it`() = runTest {
        var turns = 0
        val auto = CrowdAutoTurn(
            scope = backgroundScope,
            isMainBusy = { false },
            startMainTurn = { turns++ },
            clock = { testScheduler.currentTime },
            debounceMs = 100,
            maxTurnsPerWindow = 2,
            windowMs = 1_000,
        )
        repeat(3) {
            auto.onResultDelivered()
            advanceTimeBy(150)
            runCurrent()
        }
        assertEquals(2, turns)

        // the window has passed: one more reaction is allowed again
        advanceTimeBy(1_100)
        auto.onResultDelivered()
        advanceTimeBy(150)
        runCurrent()
        assertEquals(3, turns)
    }

    @Test
    fun `a backend that cannot take an automatic turn never gets one`() = runTest {
        var turns = 0
        val auto = CrowdAutoTurn(
            scope = backgroundScope,
            isMainBusy = { false },
            startMainTurn = { turns++ },
            canStartTurn = { false },
            clock = { testScheduler.currentTime },
        )
        auto.onResultDelivered()
        advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS * 2)
        runCurrent()
        assertEquals(0, turns)
    }

    @Test
    fun `a result delivered during a main turn is reacted to once that turn ends`() = runTest {
        var turns = 0
        var busy = true
        val auto = CrowdAutoTurn(
            scope = backgroundScope,
            isMainBusy = { busy },
            startMainTurn = {
                turns++
                busy = true
            },
            clock = { testScheduler.currentTime },
        )
        auto.onResultDelivered()
        advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS * 2)
        runCurrent()
        assertEquals(0, turns, "the running turn cannot be interrupted")

        busy = false
        auto.onMainTurnFinished()
        advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS - 1)
        runCurrent()
        assertEquals(0, turns)

        advanceTimeBy(2)
        runCurrent()
        assertEquals(1, turns, "the result must get its reaction after the busy turn")

        // A repeated completion notification does not start a second reaction.
        busy = false
        auto.onMainTurnFinished()
        advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS * 2)
        runCurrent()
        assertEquals(1, turns)
    }

    @Test
    fun `results arriving while an automatic turn runs get one more reaction after it`() = runTest {
        var turns = 0
        var busy = false
        val auto = CrowdAutoTurn(
            scope = backgroundScope,
            isMainBusy = { busy },
            startMainTurn = {
                turns++
                busy = true
            },
            clock = { testScheduler.currentTime },
        )
        auto.onResultDelivered()
        advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS + 1)
        runCurrent()
        assertEquals(1, turns)

        // Two more results land while the automatic turn is still running.
        auto.onResultDelivered()
        auto.onResultDelivered()
        advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS * 2)
        runCurrent()
        assertEquals(1, turns, "no overlapping automatic turn")

        busy = false
        auto.onMainTurnFinished()
        advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS + 1)
        runCurrent()
        assertEquals(2, turns, "both results are combined into one reaction")
    }

    @Test
    fun `the kill switch drops a reaction deferred behind a busy turn`() = runTest {
        var turns = 0
        var busy = true
        val auto = CrowdAutoTurn(
            scope = backgroundScope,
            isMainBusy = { busy },
            startMainTurn = { turns++ },
            clock = { testScheduler.currentTime },
        )
        auto.onResultDelivered()
        auto.cancel()
        busy = false
        auto.onMainTurnFinished()
        advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS * 2)
        runCurrent()
        assertEquals(0, turns)
    }

    @Test
    fun `turning the mode off before the debounce ends starts no turn`() = runTest {
        var turns = 0
        var allowed = true
        val auto = CrowdAutoTurn(
            scope = backgroundScope,
            isMainBusy = { false },
            startMainTurn = { turns++ },
            canStartTurn = { allowed },
            clock = { testScheduler.currentTime },
        )
        auto.onResultDelivered()
        advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS / 2)
        allowed = false
        advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS)
        runCurrent()
        assertEquals(0, turns, "the kill switch must win over a reaction already on its way")
    }

    @Test
    fun `a result delivered while the mode is off arms nothing`() = runTest {
        var turns = 0
        var allowed = false
        val auto = CrowdAutoTurn(
            scope = backgroundScope,
            isMainBusy = { false },
            startMainTurn = { turns++ },
            canStartTurn = { allowed },
            clock = { testScheduler.currentTime },
        )
        auto.onResultDelivered()
        advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS * 2)
        runCurrent()
        assertEquals(0, turns)

        // Switching the mode back on must not resurrect a reaction that was refused.
        allowed = true
        auto.onMainTurnFinished()
        advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS * 2)
        runCurrent()
        assertEquals(0, turns)
    }

    @Test
    fun `a user turn consumes the results already in the context`() = runTest {
        var turns = 0
        var busy = false
        val auto = CrowdAutoTurn(
            scope = backgroundScope,
            isMainBusy = { busy },
            startMainTurn = { turns++ },
            clock = { testScheduler.currentTime },
        )
        auto.onResultDelivered()
        advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS / 2)
        auto.onUserTurnStarted()
        busy = true
        advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS * 2)
        runCurrent()
        busy = false
        auto.onMainTurnFinished()
        advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS * 2)
        runCurrent()
        assertEquals(0, turns, "the user's own turn already reads the result")
    }
}
