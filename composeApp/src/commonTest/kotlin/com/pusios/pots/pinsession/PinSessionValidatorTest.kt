// The validator is the only thing that decides what the model said is a fact of
// the session. These tests are the ones that matter: an item nobody said, a date
// nobody said, and a reply that is not JSON at all.

package com.pusios.pots.pinsession

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
class PinSessionValidatorTest {

    private val start = 1_760_000_000_000L
    private val now = start + 60_000

    private fun iso(offsetMs: Long): String = Instant.fromEpochMilliseconds(start + offsetMs).toString()

    private fun session(): PinSession = PinSession(
        id = "pin-1",
        startedAtMs = start,
        segments = listOf(
            PinSegment(index = 0, startMs = 0, endMs = 10_000, text = "запиши меня к стоматологу завтра в десять"),
            PinSegment(index = 1, startMs = 10_000, endMs = 20_000, text = "и купи хлеба по дороге домой"),
        ),
    )

    private fun parse(json: String): PinParseOutcome = PinSessionValidator.parse(json, session(), now)

    @Test
    fun `a traceable item is accepted with the id the card acts on`() {
        val outcome = parse(
            """{"schema":"$PIN_SESSION_SCHEMA","summary":"визит и хлеб",
               "events":[{"title":"Стоматолог","start":"${iso(86_400_000)}","sourceSegments":[0],"confidence":0.9}]}""",
        )
        assertIs<PinParseOutcome.Parsed>(outcome)
        assertEquals(1, outcome.result.events.size)
        assertEquals("event:0", outcome.result.events.single().id)
        assertEquals("Стоматолог", outcome.result.events.single().title)
    }

    @Test
    fun `an item without a source in the transcript is dropped`() {
        val outcome = parse(
            """{"events":[{"title":"Стоматолог","start":"${iso(86_400_000)}"}]}""",
        )
        assertIs<PinParseOutcome.Parsed>(outcome)
        assertTrue(outcome.result.events.isEmpty(), "an item nobody said must not survive")
        assertTrue(outcome.rejected.any { it.contains("нет источника") }, outcome.rejected.toString())
    }

    @Test
    fun `an item pointing at a fragment that does not exist is dropped`() {
        val outcome = parse(
            """{"events":[{"title":"Стоматолог","start":"${iso(86_400_000)}","sourceSegments":[7]}]}""",
        )
        assertIs<PinParseOutcome.Parsed>(outcome)
        assertTrue(outcome.result.events.isEmpty())
    }

    @Test
    fun `a date before the session is a mistake and is dropped`() {
        val outcome = parse(
            """{"events":[{"title":"Стоматолог","start":"${iso(-48L * 60 * 60 * 1000)}","sourceSegments":[0]}]}""",
        )
        assertIs<PinParseOutcome.Parsed>(outcome)
        assertTrue(outcome.result.events.isEmpty())
        assertTrue(outcome.rejected.any { it.contains("дата вне окна") }, outcome.rejected.toString())
    }

    @Test
    fun `a date two years ahead is a typo and is dropped`() {
        val outcome = parse(
            """{"events":[{"title":"Отпуск","start":"${iso(3L * 365 * 24 * 60 * 60 * 1000)}","sourceSegments":[0]}]}""",
        )
        assertIs<PinParseOutcome.Parsed>(outcome)
        assertTrue(outcome.result.events.isEmpty())
    }

    @Test
    fun `an event without an absolute date is not an event`() {
        val outcome = parse(
            """{"events":[{"title":"Стоматолог","start":"завтра","sourceSegments":[0]}],
                "unresolved":["когда именно к стоматологу"]}""",
        )
        assertIs<PinParseOutcome.Parsed>(outcome)
        assertTrue(outcome.result.events.isEmpty())
        assertEquals(listOf("когда именно к стоматологу"), outcome.result.unresolved)
    }

    @Test
    fun `a task with a date nobody can parse keeps the task and loses the date`() {
        val outcome = parse(
            """{"tasks":[{"title":"Купить хлеб","due":"после работы","sourceSegments":[1]}]}""",
        )
        assertIs<PinParseOutcome.Parsed>(outcome)
        assertEquals(1, outcome.result.tasks.size)
        assertNull(outcome.result.tasks.single().dueIso)
    }

    @Test
    fun `the same item from two windows is merged, not doubled`() {
        val outcome = parse(
            """{"events":[
                 {"title":"Стоматолог","start":"${iso(86_400_000)}","sourceSegments":[0],"confidence":0.4},
                 {"title":"стоматолог!","start":"${iso(86_400_000)}","sourceSegments":[1],"confidence":0.8}]}""",
        )
        assertIs<PinParseOutcome.Parsed>(outcome)
        assertEquals(1, outcome.result.events.size)
        assertEquals(0.8f, outcome.result.events.single().confidence)
        assertEquals(listOf(0, 1), outcome.result.events.single().sourceSegments)
    }

    @Test
    fun `a reply that is not JSON fails the window instead of inventing a result`() {
        val outcome = parse("Конечно! Вот что я услышал: …")
        assertIs<PinParseOutcome.Failed>(outcome)
    }

    @Test
    fun `a reply under someone else's schema is refused`() {
        val outcome = parse("""{"schema":"pots.something/9","events":[]}""")
        assertIs<PinParseOutcome.Failed>(outcome)
    }

    @Test
    fun `a note without a body is not a note`() {
        val outcome = parse("""{"notes":[{"title":"Хлеб","sourceSegments":[1]}]}""")
        assertIs<PinParseOutcome.Parsed>(outcome)
        assertTrue(outcome.result.notes.isEmpty())
    }
}
