package com.pusios.pots.ui.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/**
 * Decides when the main agent takes a short turn of its own to react to a finished sub-agent.
 *
 * - Never on top of a running main turn: a result that lands during a turn is remembered
 *   ([waitingForReaction]); the turn in flight was planned before the result existed, so
 *   [onMainTurnFinished] schedules the reaction once that turn is over.
 * - Batching: completions that land within [debounceMs] of each other produce one turn, because
 *   every new result restarts the wait.
 * - Budget: at most [maxTurnsPerWindow] automatic turns per [windowMs]; beyond that the results
 *   still reach the context, they just do not start turns by themselves.
 * - A user turn cancels a pending reaction and consumes the results already in the context: the
 *   user's own turn reads them.
 * - [cancel] is the kill switch: no pending or deferred reaction survives it.
 */
@OptIn(ExperimentalTime::class)
internal class CrowdAutoTurn(
    private val scope: CoroutineScope,
    private val isMainBusy: () -> Boolean,
    private val startMainTurn: () -> Unit,
    private val canStartTurn: () -> Boolean = { true },
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val debounceMs: Long = DEBOUNCE_MS,
    private val maxTurnsPerWindow: Int = MAX_TURNS_PER_WINDOW,
    private val windowMs: Long = WINDOW_MS,
) {
    private val turnTimes = mutableListOf<Long>()
    private var pending: Job? = null

    /** A delivered result still owes the dialogue a reaction. */
    private var waitingForReaction: Boolean = false

    /** A sub-agent result just reached the main context. */
    fun onResultDelivered() {
        if (!canStartTurn()) {
            // The mode is off (kill switch) or this backend cannot take an automatic turn: no
            // reaction is owed, and a flag left over from before must not wake one later.
            waitingForReaction = false
            return
        }
        waitingForReaction = true
        if (isMainBusy()) {
            // The running turn cannot read a result that arrived after it was planned; keep the
            // flag and let onMainTurnFinished schedule the reaction when it ends.
            return
        }
        scheduleReaction()
    }

    /**
     * The main turn in flight ended (completed, failed or was stopped by the user). Reacts to
     * results that arrived while it ran. Idempotent: with no result waiting this is a no-op, and
     * a second call does not start a duplicate turn.
     */
    fun onMainTurnFinished() {
        if (!waitingForReaction) return
        if (!canStartTurn()) {
            // Kill switch while the turn ran: the debt is dropped, not deferred.
            waitingForReaction = false
            return
        }
        if (isMainBusy()) return
        scheduleReaction()
    }

    private fun scheduleReaction() {
        pending?.cancel()
        pending = scope.launch {
            delay(debounceMs)
            if (!canStartTurn()) {
                waitingForReaction = false
                return@launch
            }
            if (isMainBusy()) return@launch
            val now = clock()
            turnTimes.removeAll { it <= now - windowMs }
            if (turnTimes.size >= maxTurnsPerWindow) return@launch
            turnTimes += now
            waitingForReaction = false
            startMainTurn()
        }
    }

    /** The user wrote or said something: their own turn reads the results, no auto reaction. */
    fun onUserTurnStarted() {
        pending?.cancel()
        pending = null
        waitingForReaction = false
    }

    fun cancel() {
        pending?.cancel()
        pending = null
        waitingForReaction = false
    }

    companion object {
        /** Quiet time after the last completion before the main agent reacts. */
        const val DEBOUNCE_MS = 1_500L

        /** Automatic reactions allowed in one window; a chain of results cannot loop turns. */
        const val MAX_TURNS_PER_WINDOW = 3

        const val WINDOW_MS = 120_000L
    }
}
