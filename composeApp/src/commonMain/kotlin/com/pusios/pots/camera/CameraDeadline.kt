package com.pusios.pots.camera

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select

/**
 * One shared time budget for a camera prologue: the send-time capture plus any local vision
 * description, or the whole tool-loop drain of queued frames.
 *
 * A single timer ([arm]) covers every step instead of giving each step its own timeout, so
 * a slow capture eats out of the same ~1.2 s the description may use: when the budget is
 * gone, [run] answers null at once and never starts the work. The timer is a plain
 * coroutine `delay`, so tests on virtual time observe the same total bound.
 */
class CameraDeadline(val budgetMs: Long) {

    private val expired = CompletableDeferred<Unit>()

    val isExpired: Boolean get() = expired.isCompleted

    /** Waits out the budget in the caller's coroutine (launch it next to the work). */
    suspend fun arm() {
        delay(budgetMs)
        expired.complete(Unit)
    }

    /** Marks the budget as spent; a later [run] does nothing. */
    fun expire() {
        expired.complete(Unit)
    }

    /** Runs [block] while time remains; returns null when the budget runs out first. */
    suspend fun <T> run(block: suspend () -> T): T? = coroutineScope {
        if (expired.isCompleted) return@coroutineScope null
        val work = async { block() }
        select<T?> {
            expired.onAwait {
                work.cancel()
                null
            }
            work.onAwait { it }
        }
    }
}
