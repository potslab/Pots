// How a session's numbers become the words on the card, and how an edited time
// becomes an absolute one again. Both are pure: the card's texts and the one
// field the user can type into are decided here, where a test can check them,
// and not inside a composable that only a device can run.

package com.pusios.pots.pinsession

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** The card's numbers, formatted the same way in every language. */
@OptIn(ExperimentalTime::class)
object PinSessionFormat {

    /** «1:42:07» for a session, «42:07» under an hour. */
    fun clock(ms: Long): String {
        val total = (ms / 1_000).coerceAtLeast(0).toInt()
        val hours = total / 3_600
        val minutes = (total % 3_600) / 60
        val seconds = total % 60
        return if (hours > 0) {
            "$hours:${minutes.pad()}:${seconds.pad()}"
        } else {
            "$minutes:${seconds.pad()}"
        }
    }

    /** «04.12 18:00» — a date and a time, in the device's zone. */
    fun dateTime(iso: String?, zone: TimeZone = TimeZone.currentSystemDefault()): String {
        val local = localOf(iso, zone) ?: return ""
        return "${local.dayOfMonth.pad()}.${local.monthNumber.pad()} ${local.hour.pad()}:${local.minute.pad()}"
    }

    /** «04.12» — just the day. */
    fun day(iso: String?, zone: TimeZone = TimeZone.currentSystemDefault()): String {
        val local = localOf(iso, zone) ?: return ""
        return "${local.dayOfMonth.pad()}.${local.monthNumber.pad()}"
    }

    fun localOf(iso: String?, zone: TimeZone): LocalDateTime? {
        if (iso.isNullOrBlank()) return null
        val instant = runCatching { Instant.parse(iso) }.getOrNull() ?: return null
        return instant.toLocalDateTime(zone)
    }

    private fun Int.pad(): String = toString().padStart(2, '0')
}

/**
 * The one field the user can type into: «когда».
 *
 * Accepted: «04.12 18:00», «4.12 18:00», «04.12.2027 18:00», «18:00» (today) and
 * «04.12» (that day, 09:00). The year is taken from the session when it is not
 * typed, and a date that lands more than half a year in the past is read as the
 * next year — «в январе» said in December means January, not eleven months ago.
 * Anything else is refused, and the card keeps the date the model gave.
 */
object PinDateField {

    fun parse(text: String, referenceMs: Long, zone: TimeZone): Long? {
        val trimmed = text.trim().replace(',', ' ')
        val parts = trimmed.split(WHITESPACE).filter { it.isNotEmpty() }
        if (parts.isEmpty() || parts.size > 2) return null
        val reference = Instant.fromEpochMilliseconds(referenceMs).toLocalDateTime(zone)
        // Two tokens are a date and a time; one token is either. A second token that
        // is not a time is a typo, and «04.12 25:00» must not quietly become 09:00.
        val time = if (parts.size == 2) parseTime(parts[1]) ?: return null else parseTime(parts[0])
        if (time != null && parts.size == 1) {
            // Only a time: today, in the reference zone.
            return at(reference.year, reference.monthNumber, reference.dayOfMonth, time.first, time.second, zone)
        }
        val date = parseDate(parts[0]) ?: return null
        val year = date.third ?: reference.year
        val hour = time?.first ?: 9
        val minute = time?.second ?: 0
        // parseDate answers (day, month, year); LocalDateTime wants (year, month, day).
        val millis = at(year, date.second, date.first, hour, minute, zone) ?: return null
        if (date.third == null && millis < referenceMs - HALF_YEAR_MS) {
            // A day without a year that already passed: it is the next one.
            return at(year + 1, date.second, date.first, hour, minute, zone)
        }
        return millis
    }

    /**
     * A typed date that does not exist is refused here and not thrown at the card.
     *
     * «31.02» passes the shape check of [parseDate] — it has a day and a month in
     * range — but there is no 31 February, and `LocalDateTime` answers with an
     * `IllegalArgumentException` that would take the whole app down from the card's
     * coroutine. The field is typed by a human, so a typo is the expected input.
     */
    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int, zone: TimeZone): Long? =
        runCatching {
            LocalDateTime(year, month, day, hour, minute).toInstant(zone).toEpochMilliseconds()
        }.getOrNull()

    /** «18:00» → (18, 0). */
    private fun parseTime(text: String): Pair<Int, Int>? {
        val pieces = text.split(':')
        if (pieces.size != 2) return null
        val hour = pieces[0].toIntOrNull() ?: return null
        val minute = pieces[1].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return hour to minute
    }

    /** «04.12» / «4.12» / «04.12.2027» → (day, month, year or null). */
    private fun parseDate(text: String): Triple<Int, Int, Int?>? {
        val pieces = text.split('.')
        if (pieces.size !in 2..3) return null
        val day = pieces[0].toIntOrNull() ?: return null
        val month = pieces[1].toIntOrNull() ?: return null
        val year = if (pieces.size == 3) pieces[2].toIntOrNull() ?: return null else null
        if (month !in 1..12 || day !in 1..31) return null
        if (year != null && year !in 1970..2200) return null
        return Triple(day, month, year)
    }

    private val WHITESPACE = Regex("\\s+")

    private const val HALF_YEAR_MS = 182L * 24 * 60 * 60 * 1000
}
