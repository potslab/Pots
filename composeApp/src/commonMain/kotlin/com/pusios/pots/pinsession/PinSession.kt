// Continuous listening session («Пин»): the domain model, shared by the overlay
// that records, the analyzer that structures and the card that asks for
// confirmation. Nothing here touches Android, so the whole shape of a session is
// testable on the desktop target.

package com.pusios.pots.pinsession

import kotlinx.serialization.Serializable

/** Where a session is in its life. Only [Recording] is written by the recorder. */
@Serializable
enum class PinSessionState {
    /** The microphone is open, or was when the process died — the session can be resumed. */
    Recording,

    /** The microphone is closed and the transcript is being structured. */
    Analysing,

    /** The analysis produced a result the user has not decided on yet. */
    Ready,

    /** The analysis could not produce a result; the transcript is kept. */
    Failed,

    /** The user threw the session away. */
    Discarded,
}

/**
 * One recognised fragment, with its place in the session.
 *
 * [startMs] and [endMs] are milliseconds from the start of the session, not
 * epoch: the session's own [PinSession.startedAtMs] turns them into wall clock,
 * and a fragment stored before the clock changed stays meaningful.
 */
@Serializable
data class PinSegment(
    val index: Int,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val meanConf: Float? = null,
    val lowConfidence: Boolean = false,
)

/** What the user did with one item of the analysis. Nothing is created before [Added]. */
@Serializable
enum class PinItemDecision { Pending, Added, Skipped }

/** The three kinds of item the analysis can produce. */
enum class PinItemKind { Event, Task, Note }

/** A stable handle on one item: `event:0`, `task:2`, `note:1`. */
data class PinItemRef(val kind: PinItemKind, val index: Int) {
    val id: String get() = "${kind.name.lowercase()}:$index"
}

@Serializable
data class PinEvent(
    val id: String,
    val title: String,
    /** ISO-8601 with an offset, as the model returned it and the validator accepted it. */
    val startIso: String,
    val endIso: String? = null,
    val allDay: Boolean = false,
    val location: String? = null,
    val notes: String? = null,
    val confidence: Float = 0f,
    val sourceSegments: List<Int> = emptyList(),
)

@Serializable
data class PinTask(
    val id: String,
    val title: String,
    val dueIso: String? = null,
    val priority: String = "normal",
    val notes: String? = null,
    val confidence: Float = 0f,
    val sourceSegments: List<Int> = emptyList(),
)

@Serializable
data class PinNote(
    val id: String,
    val title: String,
    val body: String,
    val tags: List<String> = emptyList(),
    val confidence: Float = 0f,
    val sourceSegments: List<Int> = emptyList(),
)

/**
 * The structured analysis of a session.
 *
 * [sourceSegments] on every item is the cheap defence against invention: an item
 * that cannot be traced to a fragment the user actually said is dropped by the
 * validator, so a model that made something up loses the item instead of the
 * user's trust.
 */
@Serializable
data class PinSessionResult(
    val schema: String = PIN_SESSION_SCHEMA,
    val summary: String = "",
    val events: List<PinEvent> = emptyList(),
    val tasks: List<PinTask> = emptyList(),
    val notes: List<PinNote> = emptyList(),
    val unresolved: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = events.isEmpty() && tasks.isEmpty() && notes.isEmpty()

    /** Every item of the result as one list, in the order the card shows them. */
    fun refs(): List<PinItemRef> =
        events.indices.map { PinItemRef(PinItemKind.Event, it) } +
            tasks.indices.map { PinItemRef(PinItemKind.Task, it) } +
            notes.indices.map { PinItemRef(PinItemKind.Note, it) }
}

/** The schema id the analyzer asks for and the validator insists on. */
const val PIN_SESSION_SCHEMA = "pots.pin.session/1"

/**
 * One recorded session.
 *
 * The transcript lives in [segments] and is written as the session runs, so a
 * process kill loses at most the fragment being decoded. [result] is set once
 * the analysis has been validated; [decisions] is what the user has done with
 * each item, and it is stored with the session so the card survives a restart.
 */
@Serializable
data class PinSession(
    val id: String,
    val startedAtMs: Long,
    val endedAtMs: Long? = null,
    val state: PinSessionState = PinSessionState.Recording,
    val engine: String = "",
    val segments: List<PinSegment> = emptyList(),
    val result: PinSessionResult? = null,
    val decisions: Map<String, PinItemDecision> = emptyMap(),
    val windowsAnalysed: Int = 0,
    val windowsTotal: Int = 0,
    val failure: String? = null,
) {
    val durationMs: Long get() = (endedAtMs ?: startedAtMs) - startedAtMs

    fun decision(id: String): PinItemDecision = decisions[id] ?: PinItemDecision.Pending

    /** The transcript as one text, for the analyzer and for «Показать расшифровку». */
    fun transcript(): String = segments.joinToString("\n") { it.text }

    /** True while the session can still take fragments: the recorder resumes it after a kill. */
    val isResumable: Boolean get() = state == PinSessionState.Recording
}
