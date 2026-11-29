// «Ничего не создаётся без подтверждения» — this file is where that sentence is
// true. The analysis produces items; an item reaches the calendar, the task list
// or the notes folder only through [PinSessionActions.add], and the decision is
// written down before the card is redrawn, so a double tap creates one event and
// not two.

package com.pusios.pots.pinsession

import kotlinx.datetime.TimeZone
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** What creating one item did. */
data class PinAddResult(
    val decision: PinItemDecision,
    /** Why it did not work, in the user's language, or null when it did. */
    val message: String? = null,
)

/** The three existing write paths of the app, behind one seam so the card can be tested. */
interface PinCreationSink {
    suspend fun createEvent(event: PinEvent): String?
    suspend fun createTask(task: PinTask): String?
    suspend fun createNote(note: PinNote): String?

    companion object {
        /** A sink that refuses everything: the platform has nowhere to put the item. */
        val None = object : PinCreationSink {
            override suspend fun createEvent(event: PinEvent): String = "на этом устройстве нет календаря"

            override suspend fun createTask(task: PinTask): String = "задачи недоступны"

            override suspend fun createNote(note: PinNote): String = "заметки недоступны"
        }
    }
}

/**
 * The confirmation layer between the card and the app.
 *
 * Every method takes the session id and the item id, reads the stored session and
 * acts on *that* item — the same object the card is showing, never a re-parse of
 * the model's text. A failed creation leaves the item [PinItemDecision.Pending],
 * so the user can try again; a successful one is [PinItemDecision.Added] and is
 * never repeated.
 */
class PinSessionActions(
    private val store: PinSessionStore,
    private val sink: PinCreationSink,
) {

    /** Adds one item. Returns its decision after the attempt. */
    suspend fun add(sessionId: String, itemId: String): PinAddResult {
        val session = store.load(sessionId) ?: return PinAddResult(PinItemDecision.Pending, "сессия не найдена")
        val current = session.decision(itemId)
        if (current != PinItemDecision.Pending) return PinAddResult(current)
        val result = session.result ?: return PinAddResult(PinItemDecision.Pending, "разбор не готов")
        val ref = result.refs().firstOrNull { it.id == itemId }
            ?: return PinAddResult(PinItemDecision.Pending, "пункт не найден")
        val failure = when (ref.kind) {
            PinItemKind.Event -> sink.createEvent(result.events[ref.index])
            PinItemKind.Task -> sink.createTask(result.tasks[ref.index])
            PinItemKind.Note -> sink.createNote(result.notes[ref.index])
        }
        if (failure != null) return PinAddResult(PinItemDecision.Pending, failure)
        store.decide(sessionId, itemId, PinItemDecision.Added)
        return PinAddResult(PinItemDecision.Added)
    }

    /** Skips one item: nothing is created, and the card says so. */
    fun skip(sessionId: String, itemId: String): PinItemDecision {
        val session = store.load(sessionId) ?: return PinItemDecision.Pending
        if (session.decision(itemId) == PinItemDecision.Added) return PinItemDecision.Added
        store.decide(sessionId, itemId, PinItemDecision.Skipped)
        return PinItemDecision.Skipped
    }

    /**
     * «Изменить»: the user corrects the title and, for a dated item, the time.
     *
     * The edit is applied to the stored item and nowhere else — ids are not
     * reassigned, so the decisions already taken stay attached to the right item,
     * and a date the user typed goes through [PinDateField] rather than through
     * the model. Returns a message to show, or null when the edit was saved.
     */
    @OptIn(ExperimentalTime::class)
    fun edit(
        sessionId: String,
        itemId: String,
        title: String,
        whenText: String?,
        referenceMs: Long,
        zone: TimeZone = TimeZone.currentSystemDefault(),
    ): String? {
        val session = store.load(sessionId) ?: return "сессия не найдена"
        val result = session.result ?: return "разбор не готов"
        val ref = result.refs().firstOrNull { it.id == itemId } ?: return "пункт не найден"
        val newTitle = title.trim()
        if (newTitle.isEmpty()) return "название не может быть пустым"
        val typed = whenText?.takeIf { it.isNotBlank() }
        val whenMs = typed?.let { PinDateField.parse(it, referenceMs, zone) }
        if (typed != null && whenMs == null) return "не понял дату — например, 04.12 18:00"
        val iso = whenMs?.let { Instant.fromEpochMilliseconds(it).toString() }
        val updated = when (ref.kind) {
            PinItemKind.Event -> result.copy(
                events = result.events.mapIndexed { index, event ->
                    if (index == ref.index) event.copy(title = newTitle, startIso = iso ?: event.startIso) else event
                },
            )

            PinItemKind.Task -> result.copy(
                tasks = result.tasks.mapIndexed { index, task ->
                    if (index == ref.index) task.copy(title = newTitle, dueIso = iso ?: task.dueIso) else task
                },
            )

            PinItemKind.Note -> result.copy(
                notes = result.notes.mapIndexed { index, note ->
                    if (index == ref.index) note.copy(title = newTitle) else note
                },
            )
        }
        return if (store.update(sessionId) { it.copy(result = updated) } == null) "не удалось сохранить" else null
    }

    /**
     * «Добавить всё»: every item still pending, in the card's order. Stops at the
     * first refusal — a missing calendar permission would otherwise produce one
     * error per event — and returns what was actually created.
     */
    suspend fun addAll(sessionId: String): PinBulkResult {
        val session = store.load(sessionId) ?: return PinBulkResult(0, 0, "сессия не найдена")
        val result = session.result ?: return PinBulkResult(0, 0, "разбор не готов")
        var added = 0
        var skipped = 0
        for (ref in result.refs()) {
            when (session.decision(ref.id)) {
                PinItemDecision.Added -> added++

                PinItemDecision.Skipped -> skipped++

                PinItemDecision.Pending -> {
                    val outcome = add(sessionId, ref.id)
                    if (outcome.decision == PinItemDecision.Added) {
                        added++
                    } else {
                        return PinBulkResult(added, skipped, outcome.message)
                    }
                }
            }
        }
        return PinBulkResult(added, skipped, null)
    }
}

/** What «Добавить всё» managed. */
data class PinBulkResult(val added: Int, val skipped: Int, val failure: String?)
