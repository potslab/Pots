@file:OptIn(kotlin.time.ExperimentalTime::class)

package com.pusios.pots.ui.settings

// Compose-free presentation logic for the scheduled-task list: what a row says and how a
// timestamp reads. Kept out of the composables so the labels can be unit-tested on the JVM
// (the settings screen itself needs a Compose runtime and a device).

import com.pusios.pots.data.CronExpression
import com.pusios.pots.data.ScheduledTask
import com.pusios.pots.data.TaskStatus
import com.pusios.pots.data.TaskTrigger
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** What a task does, in the three shapes the scheduler understands. */
enum class ScheduledTaskType { ONE_OFF, RECURRING, EVERY_HEARTBEAT }

/** Whether the scheduler will fire the task, the user paused it, or it already ran. */
enum class ScheduledTaskState { ACTIVE, PAUSED, DONE }

/** Everything a task row needs, already decided — the composable only picks strings. */
data class ScheduledTaskRow(
    val type: ScheduledTaskType,
    val state: ScheduledTaskState,
    /** When it fires next; null for paused, finished, and every-heartbeat tasks. */
    val nextRunEpochMs: Long?,
)

fun scheduledTaskRow(task: ScheduledTask): ScheduledTaskRow = ScheduledTaskRow(
    type = when (task.trigger) {
        TaskTrigger.TIME -> ScheduledTaskType.ONE_OFF
        TaskTrigger.CRON -> ScheduledTaskType.RECURRING
        TaskTrigger.HEARTBEAT -> ScheduledTaskType.EVERY_HEARTBEAT
    },
    state = when (task.status) {
        TaskStatus.PENDING -> ScheduledTaskState.ACTIVE
        TaskStatus.PAUSED -> ScheduledTaskState.PAUSED
        TaskStatus.COMPLETED -> ScheduledTaskState.DONE
    },
    // A heartbeat addition has no clock, and a paused or finished task will not fire, so a
    // "next run" line there would be a promise the scheduler never keeps.
    nextRunEpochMs = task.scheduledAtEpochMs.takeIf {
        task.status == TaskStatus.PENDING && task.trigger != TaskTrigger.HEARTBEAT && it > 0
    },
)

/**
 * How many tasks the header's counter reports. `done` matters because the list keeps finished
 * tasks: without it a screen full of completed one-offs would claim "0 active, 0 paused".
 */
data class ScheduledTaskCounts(val active: Int, val paused: Int, val done: Int = 0)

fun scheduledTaskCounts(tasks: List<ScheduledTask>): ScheduledTaskCounts = ScheduledTaskCounts(
    active = tasks.count { it.status == TaskStatus.PENDING },
    paused = tasks.count { it.status == TaskStatus.PAUSED },
    done = tasks.count { it.status == TaskStatus.COMPLETED },
)

/**
 * Applies the editor's fields to [existing].
 *
 * A finished task that gets a new future run time is the owner's way of rescheduling it ("move
 * the reminder to tomorrow"), so it goes back to PENDING. Leaving it COMPLETED kept the edit and
 * still never fired — a save that looked like it worked and did nothing.
 */
fun applyTaskEdit(
    existing: ScheduledTask,
    description: String,
    prompt: String,
    scheduledAtEpochMs: Long,
    cron: String?,
    nowEpochMs: Long,
): ScheduledTask {
    val revive = existing.status == TaskStatus.COMPLETED &&
        existing.trigger != TaskTrigger.HEARTBEAT &&
        scheduledAtEpochMs > nowEpochMs
    return existing.copy(
        description = description,
        prompt = prompt,
        scheduledAtEpochMs = scheduledAtEpochMs,
        cron = cron,
        status = if (revive) TaskStatus.PENDING else existing.status,
    )
}

/** True when [text] is a cron expression the scheduler can actually advance. */
fun isValidCron(text: String): Boolean = try {
    CronExpression(text).nextAfter(Instant.fromEpochMilliseconds(0L)) != null
} catch (_: Exception) {
    false
}

/**
 * First fire of [cron] after [fromEpochMs]. The edit dialog needs it: a saved cron task whose
 * next run is left at 0 would be due on the very next poll, so "edit the schedule" would fire
 * the task instead of rescheduling it.
 */
fun nextCronRunEpochMs(
    cron: String,
    fromEpochMs: Long,
    zone: TimeZone = TimeZone.currentSystemDefault(),
): Long = try {
    CronExpression(cron).nextAfter(Instant.fromEpochMilliseconds(fromEpochMs), zone)?.toEpochMilliseconds()
        ?: fromEpochMs
} catch (_: Exception) {
    fromEpochMs
}

/**
 * The wall clock the owner picked, from a calendar day plus a time of day.
 *
 * [dateUtcMillis] is what `DatePicker` reports: midnight UTC of the chosen day. That is the
 * picker's contract, not a time-zone decision of ours, so the day is read back in UTC and only
 * then paired with the local hour and minute. Reading the day in the local zone would shift it
 * by a whole day for anyone east of UTC — the classic "picked the 3rd, scheduled the 2nd".
 */
fun combineTaskDateAndTime(
    dateUtcMillis: Long,
    hour: Int,
    minute: Int,
    zone: TimeZone = TimeZone.currentSystemDefault(),
): Long {
    val date = Instant.fromEpochMilliseconds(dateUtcMillis).toLocalDateTime(TimeZone.UTC).date
    return LocalDateTime(date, LocalTime(hour, minute)).toInstant(zone).toEpochMilliseconds()
}

/**
 * The midnight-UTC millis `DatePicker` wants as its initial selection for a local [epochMs].
 * The reverse of [combineTaskDateAndTime], so opening the picker and confirming without
 * touching anything leaves the schedule exactly where it was.
 */
fun taskPickerDateMillis(epochMs: Long, zone: TimeZone = TimeZone.currentSystemDefault()): Long {
    val date = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(zone).date
    return LocalDateTime(date, LocalTime(0, 0)).toInstant(TimeZone.UTC).toEpochMilliseconds()
}

/** The date part of the picker row: `29.11.2026`. Numeric on purpose — no month-name table. */
fun formatTaskDateShort(epochMs: Long, zone: TimeZone = TimeZone.currentSystemDefault()): String {
    val local = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(zone)
    val month = local.monthNumber.toString().padStart(2, '0')
    val day = local.day.toString().padStart(2, '0')
    return "$day.$month.${local.year}"
}

/** The time part of the picker row: `9:05` — the same shape [formatTaskTimestamp] uses. */
fun formatTaskTimeShort(epochMs: Long, zone: TimeZone = TimeZone.currentSystemDefault()): String {
    val local = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(zone)
    val minute = local.minute.toString().padStart(2, '0')
    return "${local.hour}:$minute"
}

/** Hour of day of [epochMs] — what the clock picker opens on. */
fun taskHourOf(epochMs: Long, zone: TimeZone = TimeZone.currentSystemDefault()): Int =
    Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(zone).hour

/** Minute of hour of [epochMs] — what the clock picker opens on. */
fun taskMinuteOf(epochMs: Long, zone: TimeZone = TimeZone.currentSystemDefault()): Int =
    Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(zone).minute

/**
 * Human-readable timestamp for the list and history rows: `29.11.2026 9:05`. Numeric rather than
 * `29 Nov 2026`, because the app speaks Russian and a hand-rolled English month table read as a
 * bug. Returns an em dash for the epoch, which is what "never ran" and "no schedule" both store.
 */
fun formatTaskTimestamp(epochMs: Long, zone: TimeZone = TimeZone.currentSystemDefault()): String {
    if (epochMs <= 0L) return "—"
    return "${formatTaskDateShort(epochMs, zone)} ${formatTaskTimeShort(epochMs, zone)}"
}
