package com.pusios.pots.companion

/**
 * How long the end of a turn keeps waiting for the speech pacer.
 *
 * The pacer emits at the speed of speech, so "how long" has no fixed answer: an answer that
 * runs five minutes still has minutes of audio queued when its last word arrives from the
 * agent. A fixed wait is wrong for every answer longer than it — the 60 s that stood there
 * ran out under any reply past a minute, and the stop sent next closed the cube's stream,
 * the rest of the reply discarded mid-sentence. That was the «answers cut off after a
 * minute or two».
 *
 * What can be bounded is silence. The pacer reports a beat for every packet it sends and
 * every bubble it shows, and a pacer that has not moved for [STALL_MS] is not slow — it is
 * stuck (a synthesizer that never came back). The turn is closed on that rather than left
 * open forever.
 *
 * Plain clock arithmetic, no Android and no threads, so the rule is testable.
 */
internal class CopotsDrain {

    @Volatile
    private var beatAt: Long? = null

    /** Starts the clock: nothing has been emitted yet, count silence from here. */
    fun arm(now: Long) {
        beatAt = now
    }

    /** The pacer moved. */
    fun beat(now: Long) {
        beatAt = now
    }

    /** True while the pacer [is alive][pacerAlive] and moved within [STALL_MS]. */
    fun waiting(pacerAlive: Boolean, now: Long): Boolean {
        val at = beatAt
        // Never armed: no first packet yet, so there is no silence to count from.
        return pacerAlive && at != null && now - at < STALL_MS
    }

    internal companion object {
        /**
         * Past the longest legitimate silence. The cloud synthesizer gets its connect and
         * read timeouts (20 s + 60 s, `CoPhoneCloud`) before the phone falls back to the
         * local one, and that whole window can pass between two packets of one answer.
         */
        const val STALL_MS = 90_000L
    }
}
