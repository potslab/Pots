package com.pusios.pots.companion

/**
 * The cube's sound for a report, named the way PotsWatch names its cues: the firmware plays
 * the same recipe, so the cube and the watch speak one sound language. A name the cube does
 * not know is heard as [MESSAGE], so a new name is safe to send before the firmware has it.
 */
internal object CopotsCues {
    /** A squad message landed: the phone's tri-tone, sung. The Pulse report. */
    const val MESSAGE = "message"

    /** One Bigfoot whoop, a squadmate's serious catch: a scheduled task came back with one. */
    const val HEADS_UP = "heads_up"

    /**
     * How long the cube takes with a cue, the 150 ms its amplifier needs to come up included.
     * The durations are the firmware's own (`hg_render_cue list`); a name it does not know is
     * played as `message`, so it waits just as long.
     */
    fun millis(name: String): Long = when (name) {
        HEADS_UP -> 2_000L
        else -> 1_100L
    }
}

/** An unsolicited message for the cube: a heartbeat report, a scheduled task's result. */
internal data class CopotsNotify(val title: String, val text: String, val cue: String = CopotsCues.MESSAGE)

/**
 * The notifications that arrived while the cube could not take them.
 *
 * A heartbeat report or a scheduled task's result can land at any moment, the middle of an
 * answer included. Sent right then, it is lost twice: the cube's own notify handler steps
 * aside while it is answering, and the speech pipeline started for it bumps the generation
 * and cuts the dialog's answer off. They used to be dropped for that reason — a report that
 * came in during a long reply was never heard at all. Queued instead, and handed over once
 * the cube is free.
 *
 * At most [MAX_PENDING] are kept, oldest giving way to newest: a report nobody heard three
 * turns ago is history, not news.
 */
internal class CopotsNotifyQueue {

    private val pending = ArrayList<CopotsNotify>()

    @Volatile
    private var draining = false

    fun add(title: String, text: String, cue: String = CopotsCues.MESSAGE) {
        synchronized(pending) {
            if (pending.size >= MAX_PENDING) pending.removeAt(0)
            pending += CopotsNotify(title, text, cue)
        }
    }

    /**
     * The next report to deliver, or null when none is left. One delivery runs at a time:
     * a second caller gets null, so two reports never talk over each other on the cube.
     */
    fun next(): CopotsNotify? = synchronized(pending) {
        if (draining) return null
        if (pending.isEmpty()) return null
        draining = true
        pending.removeAt(0)
    }

    /** The delivery is over; the queue may hand out the next one. */
    fun delivered() {
        synchronized(pending) { draining = false }
    }

    internal companion object {
        const val MAX_PENDING = 4
    }
}
