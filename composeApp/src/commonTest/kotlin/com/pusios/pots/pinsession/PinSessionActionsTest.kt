// «Ничего не создаётся без подтверждения» — this is the test that says so.
//
// The analysis produces items; these tests prove that an item reaches the
// calendar, the task list or the notes folder only through a tap, that a second
// tap creates nothing, and that «Пропустить» creates nothing at all.

package com.pusios.pots.pinsession

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
class PinSessionActionsTest {

    private val start = 1_760_000_000_000L

    private fun iso(offsetMs: Long): String = Instant.fromEpochMilliseconds(start + offsetMs).toString()

    private class RecordingSink(private val refusing: Set<PinItemKind> = emptySet()) : PinCreationSink {
        val events = mutableListOf<PinEvent>()
        val tasks = mutableListOf<PinTask>()
        val notes = mutableListOf<PinNote>()

        override suspend fun createEvent(event: PinEvent): String? {
            if (PinItemKind.Event in refusing) return "нет доступа к календарю"
            events += event
            return null
        }

        override suspend fun createTask(task: PinTask): String? {
            if (PinItemKind.Task in refusing) return "задачи недоступны"
            tasks += task
            return null
        }

        override suspend fun createNote(note: PinNote): String? {
            if (PinItemKind.Note in refusing) return "заметки недоступны"
            notes += note
            return null
        }
    }

    /** A stored session with one event, one task and one note, all pending. */
    private fun storeWithResult(): Pair<PinSessionStore, String> {
        val store = PinSessionStore(MemoryPinIo(), ReversingPinSealer(), { start })
        val result = PinSessionResult(
            summary = "визит и хлеб",
            events = listOf(
                PinEvent(id = "event:0", title = "Стоматолог", startIso = iso(86_400_000), sourceSegments = listOf(0)),
            ),
            tasks = listOf(PinTask(id = "task:0", title = "Купить хлеб", sourceSegments = listOf(1))),
            notes = listOf(PinNote(id = "note:0", title = "Хлеб", body = "купить по дороге", sourceSegments = listOf(1))),
        )
        val session = PinSession(
            id = "pin-1",
            startedAtMs = start,
            state = PinSessionState.Ready,
            segments = listOf(
                PinSegment(0, 0, 10_000, "запиши меня к стоматологу завтра"),
                PinSegment(1, 10_000, 20_000, "купи хлеба по дороге домой"),
            ),
            result = result,
        )
        assertTrue(store.save(session))
        return store to session.id
    }

    @Test
    fun `nothing is created before the user taps`() = runTest {
        val (store, id) = storeWithResult()
        val sink = RecordingSink()
        val actions = PinSessionActions(store, sink)

        // The card has been drawn: the result exists, and no destination was touched.
        assertEquals(1, store.load(id)!!.result!!.events.size)
        assertTrue(sink.events.isEmpty() && sink.tasks.isEmpty() && sink.notes.isEmpty())

        val outcome = actions.add(id, "event:0")
        assertEquals(PinItemDecision.Added, outcome.decision)
        assertEquals(1, sink.events.size)
        assertEquals("Стоматолог", sink.events.single().title)
    }

    @Test
    fun `a second tap does not create the same event twice`() = runTest {
        val (store, id) = storeWithResult()
        val sink = RecordingSink()
        val actions = PinSessionActions(store, sink)

        actions.add(id, "event:0")
        actions.add(id, "event:0")

        assertEquals(1, sink.events.size)
        assertEquals(PinItemDecision.Added, store.load(id)!!.decision("event:0"))
    }

    @Test
    fun `skip creates nothing and is remembered`() = runTest {
        val (store, id) = storeWithResult()
        val sink = RecordingSink()
        val actions = PinSessionActions(store, sink)

        assertEquals(PinItemDecision.Skipped, actions.skip(id, "task:0"))
        assertTrue(sink.tasks.isEmpty())
        assertEquals(PinItemDecision.Skipped, store.load(id)!!.decision("task:0"))
    }

    @Test
    fun `a refused creation stays pending so the user can try again`() = runTest {
        val (store, id) = storeWithResult()
        val actions = PinSessionActions(store, RecordingSink(refusing = setOf(PinItemKind.Event)))

        val outcome = actions.add(id, "event:0")

        assertEquals(PinItemDecision.Pending, outcome.decision)
        assertEquals("нет доступа к календарю", outcome.message)
        assertEquals(PinItemDecision.Pending, store.load(id)!!.decision("event:0"))
    }

    @Test
    fun `add all stops at the first refusal instead of one error per item`() = runTest {
        val (store, id) = storeWithResult()
        val sink = RecordingSink(refusing = setOf(PinItemKind.Task))
        val actions = PinSessionActions(store, sink)

        val bulk = actions.addAll(id)

        assertEquals(1, bulk.added)
        assertEquals(0, bulk.skipped)
        assertEquals("задачи недоступны", bulk.failure)
        assertEquals(1, sink.events.size)
        assertTrue(sink.notes.isEmpty(), "the bulk must not continue past the refusal")
        assertEquals(PinItemDecision.Pending, store.load(id)!!.decision("note:0"))
    }

    @Test
    fun `an edit rewrites the item the card shows and keeps its id`() {
        val (store, id) = storeWithResult()
        val actions = PinSessionActions(store, RecordingSink())

        val failure = actions.edit(
            sessionId = id,
            itemId = "event:0",
            title = "Стоматолог (платно)",
            whenText = "05.12 09:30",
            referenceMs = start,
            zone = kotlinx.datetime.TimeZone.UTC,
        )

        assertNull(failure)
        val event = store.load(id)!!.result!!.events.single()
        assertEquals("Стоматолог (платно)", event.title)
        assertEquals("event:0", event.id)
        assertEquals("2025-12-05T09:30", PinSessionFormat.localOf(event.startIso, kotlinx.datetime.TimeZone.UTC).toString())
    }

    @Test
    fun `a note is renamed from the card and keeps its body`() {
        val (store, id) = storeWithResult()
        val actions = PinSessionActions(store, RecordingSink())

        // The card passes whenText = null for a note: it has no date to edit.
        val failure = actions.edit(id, "note:0", "Хлеб и молоко", whenText = null, referenceMs = start)

        assertNull(failure)
        val note = store.load(id)!!.result!!.notes.single()
        assertEquals("Хлеб и молоко", note.title)
        assertEquals("купить по дороге", note.body)
        assertEquals("note:0", note.id)
    }

    @Test
    fun `an edit that cannot be parsed is refused and changes nothing`() {
        val (store, id) = storeWithResult()
        val actions = PinSessionActions(store, RecordingSink())
        val before = store.load(id)!!.result!!.events.single().startIso

        val failure = actions.edit(id, "event:0", "Стоматолог", "когда-нибудь", start)

        assertEquals("не понял дату — например, 04.12 18:00", failure)
        assertEquals(before, store.load(id)!!.result!!.events.single().startIso)
    }
}
