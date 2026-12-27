package com.pusios.pots.camera

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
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

    /**
     * Runs [block] while time remains; returns null when the budget runs out first.
     *
     * The step runs in its own supervisor scope rather than a child of the caller: on expiry
     * it is cancelled and [run] returns at once, without awaiting its completion. A blocking
     * inference (LiteRT `sendMessage` is a JNI call) cannot be interrupted by coroutine
     * cancellation, and awaiting it would hold the reply past the budget; the orphaned step
     * still receives the cancel signal and unwinds on its own while its mutex keeps a second
     * inference from starting.
     */
    suspend fun <T> run(block: suspend () -> T): T? {
        if (expired.isCompleted) return null
        val detached = CoroutineScope(currentCoroutineContext() + SupervisorJob() + detachedFailureHandler)
        val work = detached.async { block() }
        return select<T?> {
            expired.onAwait {
                work.cancel()
                null
            }
            work.onAwait { it }
        }
    }

    private companion object {
        val detachedFailureHandler = CoroutineExceptionHandler { _, cause ->
            if (cause !is CancellationException) {
                println("CameraDeadline: detached camera step failed: ${cause.message?.take(200)}")
            }
        }
    }
}
