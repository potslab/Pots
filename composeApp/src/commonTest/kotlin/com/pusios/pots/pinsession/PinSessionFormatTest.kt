// The card's texts and the one field the user types into. Both are pure, so the
// tests are exact: a clock, a date, and the answers of «когда».
//
// The impossible-date cases are here because the field is typed by a human: a
// «31.02» used to reach `LocalDateTime`, which throws, and the throw happened
// inside the card's coroutine — on Android that is a dead app, not an error line.

package com.pusios.pots.pinsession

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
class PinSessionFormatTest {

    /** 2026-11-29, 12:00 UTC — a Sunday, far enough from any typed date to matter. */
    private val referenceMs = Instant.parse("2026-11-29T12:00:00Z").toEpochMilliseconds()

    private fun localOf(ms: Long) = Instant.fromEpochMilliseconds(ms).toLocalDateTime(TimeZone.UTC)

    @Test
    fun `a session clock reads as minutes, then hours`() {
        assertEquals("0:00", PinSessionFormat.clock(0))
        assertEquals("0:42", PinSessionFormat.clock(42_000))
        assertEquals("16:42", PinSessionFormat.clock(16 * 60_000L + 42_000))
        assertEquals("1:02:07", PinSessionFormat.clock(3_600_000L + 2 * 60_000L + 7_000))
        assertEquals("0:00", PinSessionFormat.clock(-5_000), "a clock cannot run backwards")
    }

    @Test
    fun `an absolute time reads as a day and a time, or just the day`() {
        val iso = "2026-12-04T15:07:00Z"
        assertEquals("04.12 15:07", PinSessionFormat.dateTime(iso, TimeZone.UTC))
        assertEquals("04.12", PinSessionFormat.day(iso, TimeZone.UTC))
        assertEquals("", PinSessionFormat.dateTime(null, TimeZone.UTC))
        assertEquals("", PinSessionFormat.day("not a date", TimeZone.UTC))
    }

    @Test
    fun `a day and a time are taken as typed`() {
        val typed = PinDateField.parse("04.12 18:00", referenceMs, TimeZone.UTC)
        assertNotNull(typed)
        val local = localOf(typed)
        assertEquals(4, local.dayOfMonth)
        assertEquals(12, local.monthNumber)
        assertEquals(2026, local.year)
        assertEquals(18, local.hour)
        assertEquals(0, local.minute)
    }

    @Test
    fun `a time alone means today, a day alone means nine in the morning`() {
        val timeOnly = localOf(assertNotNull(PinDateField.parse("18:00", referenceMs, TimeZone.UTC)))
        assertEquals(29, timeOnly.dayOfMonth)
        assertEquals(11, timeOnly.monthNumber)
        assertEquals(18, timeOnly.hour)

        val dayOnly = localOf(assertNotNull(PinDateField.parse("04.12", referenceMs, TimeZone.UTC)))
        assertEquals(4, dayOnly.dayOfMonth)
        assertEquals(12, dayOnly.monthNumber)
        assertEquals(9, dayOnly.hour)
    }

    @Test
    fun `a day without a year that already passed is the next year`() {
        val local = localOf(assertNotNull(PinDateField.parse("04.01 10:00", referenceMs, TimeZone.UTC)))
        assertEquals(4, local.dayOfMonth)
        assertEquals(1, local.monthNumber)
        assertEquals(2027, local.year)
    }

    @Test
    fun `a date that does not exist is refused, not thrown`() {
        assertNull(PinDateField.parse("31.02 18:00", referenceMs, TimeZone.UTC))
        assertNull(PinDateField.parse("30.02", referenceMs, TimeZone.UTC))
        assertNull(PinDateField.parse("31.04 10:00", referenceMs, TimeZone.UTC))
        assertNull(PinDateField.parse("29.02 10:00", referenceMs, TimeZone.UTC), "2026 is not a leap year")
        assertNull(PinDateField.parse("32.01 10:00", referenceMs, TimeZone.UTC))
        assertNull(PinDateField.parse("04.13 10:00", referenceMs, TimeZone.UTC))
    }

    @Test
    fun `a leap day with a leap year is accepted`() {
        val local = localOf(assertNotNull(PinDateField.parse("29.02.2028 10:00", referenceMs, TimeZone.UTC)))
        assertEquals(29, local.dayOfMonth)
        assertEquals(2, local.monthNumber)
        assertEquals(2028, local.year)
    }

    @Test
    fun `words and impossible times are refused`() {
        assertNull(PinDateField.parse("", referenceMs, TimeZone.UTC))
        assertNull(PinDateField.parse("завтра", referenceMs, TimeZone.UTC))
        assertNull(PinDateField.parse("04.12 25:00", referenceMs, TimeZone.UTC))
        assertNull(PinDateField.parse("04.12 18:00 завтра", referenceMs, TimeZone.UTC))
    }
}
