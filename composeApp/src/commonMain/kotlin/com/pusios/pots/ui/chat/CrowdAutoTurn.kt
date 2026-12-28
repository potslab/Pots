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
 * - Only while the main agent is idle: a result that arrives during a turn stays in the context
 *   and is read by the next turn instead of interrupting it.
 * - Batching: completions that land within [debounceMs] of each other produce one turn, because
 *   every new result restarts the wait.
 * - Budget: at most [maxTurnsPerWindow] automatic turns per [windowMs]; beyond that the results
 *   still reach the context, they just do not start turns by themselves.
 * - A user turn cancels a pending reaction: their message reads the results already.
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

    /** A sub-agent result just reached the main context. */
    fun onResultDelivered() {
        if (!canStartTurn()) return
        if (isMainBusy()) return
        pending?.cancel()
        pending = scope.launch {
            delay(debounceMs)
            if (isMainBusy()) return@launch
            val now = clock()
            turnTimes.removeAll { it <= now - windowMs }
            if (turnTimes.size >= maxTurnsPerWindow) return@launch
            turnTimes += now
            startMainTurn()
        }
    }

    /** The user wrote or said something: their own turn reads the results, no auto reaction. */
    fun onUserTurnStarted() {
        pending?.cancel()
        pending = null
    }

    fun cancel() {
        pending?.cancel()
        pending = null
    }

    companion object {
        /** Quiet time after the last completion before the main agent reacts. */
        const val DEBOUNCE_MS = 1_500L

        /** Automatic reactions allowed in one window; a chain of results cannot loop turns. */
        const val MAX_TURNS_PER_WINDOW = 3

        const val WINDOW_MS = 120_000L
    }
}
