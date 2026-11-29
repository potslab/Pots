@file:OptIn(kotlin.time.ExperimentalTime::class)

package com.pusios.pots.ui.settings

// Row labels and the schedule the editor's pickers produce, exercised without Compose: these are
// the bits that used to print "PENDING" and a raw instant at the owner, and that must not move a
// task by a day when the owner picks a date west of UTC.

import com.pusios.pots.data.ScheduledTask
import com.pusios.pots.data.TaskStatus
import com.pusios.pots.data.TaskTrigger
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScheduledTaskFormattingTest {

    private val utc = TimeZone.UTC

    private fun task(
        trigger: TaskTrigger = TaskTrigger.TIME,
        status: TaskStatus = TaskStatus.PENDING,
        scheduledAtEpochMs: Long = 1_800_000_000_000L,
        cron: String? = null,
    ) = ScheduledTask(
        id = "task-1",
        description = "Check the rate",
        prompt = "Check",
        scheduledAtEpochMs = scheduledAtEpochMs,
        createdAtEpochMs = 0L,
        cron = cron,
        trigger = trigger,
        status = status,
    )

    @Test
    fun `type follows the trigger`() {
        assertEquals(ScheduledTaskType.ONE_OFF, scheduledTaskRow(task(TaskTrigger.TIME)).type)
        assertEquals(ScheduledTaskType.RECURRING, scheduledTaskRow(task(TaskTrigger.CRON, cron = "0 9 * * *")).type)
        assertEquals(ScheduledTaskType.EVERY_HEARTBEAT, scheduledTaskRow(task(TaskTrigger.HEARTBEAT)).type)
    }

    @Test
    fun `state follows the status instead of leaking the enum name`() {
        assertEquals(ScheduledTaskState.ACTIVE, scheduledTaskRow(task(status = TaskStatus.PENDING)).state)
        assertEquals(ScheduledTaskState.PAUSED, scheduledTaskRow(task(status = TaskStatus.PAUSED)).state)
        assertEquals(ScheduledTaskState.DONE, scheduledTaskRow(task(status = TaskStatus.COMPLETED)).state)
    }

    @Test
    fun `only a pending clocked task advertises a next run`() {
        val epoch = 1_800_000_000_000L
        assertEquals(epoch, scheduledTaskRow(task(scheduledAtEpochMs = epoch)).nextRunEpochMs)
        assertNull(scheduledTaskRow(task(status = TaskStatus.PAUSED, scheduledAtEpochMs = epoch)).nextRunEpochMs)
        assertNull(scheduledTaskRow(task(status = TaskStatus.COMPLETED, scheduledAtEpochMs = epoch)).nextRunEpochMs)
        assertNull(scheduledTaskRow(task(TaskTrigger.HEARTBEAT, scheduledAtEpochMs = 0L)).nextRunEpochMs)
    }

    @Test
    fun `counts report every state the list can show`() {
        val counts = scheduledTaskCounts(
            listOf(
                task(status = TaskStatus.PENDING),
                task(status = TaskStatus.PENDING),
                task(status = TaskStatus.PAUSED),
                task(status = TaskStatus.COMPLETED),
            ),
        )
        // A list of finished one-offs must not read as "0 active, 0 paused" and nothing else.
        assertEquals(ScheduledTaskCounts(active = 2, paused = 1, done = 1), counts)
    }

    @Test
    fun `editing a finished task with a future time puts it back on the schedule`() {
        val done = task(status = TaskStatus.COMPLETED, scheduledAtEpochMs = 1_700_000_000_000L)
        val now = 1_800_000_000_000L
        val future = now + 60_000L

        val edited = applyTaskEdit(done, "Check the rate", "check", future, null, now)

        assertEquals(TaskStatus.PENDING, edited.status)
        assertEquals(future, edited.scheduledAtEpochMs)
    }

    @Test
    fun `editing a finished task with a past time leaves it finished`() {
        val done = task(status = TaskStatus.COMPLETED)
        val now = 1_800_000_000_000L

        val edited = applyTaskEdit(done, "Check the rate", "check", now - 1, null, now)

        // Nothing would fire, so claiming "active" would be the same silent no-op in reverse.
        assertEquals(TaskStatus.COMPLETED, edited.status)
    }

    @Test
    fun `editing never revives a heartbeat addition`() {
        val done = task(trigger = TaskTrigger.HEARTBEAT, status = TaskStatus.COMPLETED, scheduledAtEpochMs = 0L)
        val now = 1_800_000_000_000L

        val edited = applyTaskEdit(done, "Watch the server", "watch", now + 60_000L, null, now)

        assertEquals(TaskStatus.COMPLETED, edited.status)
    }

    @Test
    fun `cron validation accepts real expressions and rejects the rest`() {
        assertTrue(isValidCron("0 9 * * *"))
        assertTrue(isValidCron("*/15 * * * 1-5"))
        assertFalse(isValidCron("every day"))
        assertFalse(isValidCron("0 9 * *"))
        assertFalse(isValidCron(""))
    }

    @Test
    fun `a rescheduled cron keeps a future next run instead of being due now`() {
        // 1_800_000_000_000 ms = 2027-01-15T08:00:00Z; the next "0 9 * * *" is one hour later.
        assertEquals(1_800_003_600_000L, nextCronRunEpochMs("0 9 * * *", 1_800_000_000_000L, utc))
        // An unparsable expression falls back to the anchor instead of throwing.
        assertEquals(42L, nextCronRunEpochMs("every day", 42L, utc))
    }

    @Test
    fun `a picked day and a picked clock make one local wall clock`() {
        // DatePicker reports midnight UTC of the chosen day: 2026-11-29.
        val pickedDay = 1795910400000L
        // In UTC+03:00, 29 Nov 09:00 local is 06:00Z — the day must not move.
        assertEquals(1795932000000L, combineTaskDateAndTime(pickedDay, 9, 0, TimeZone.of("UTC+03:00")))
        assertEquals(1795942800000L, combineTaskDateAndTime(pickedDay, 9, 0, utc))
    }

    @Test
    fun `the picker round-trips a day west of UTC`() {
        val minusFive = TimeZone.of("UTC-05:00")
        // 2026-11-30T01:00Z is 29 Nov 20:00 local — a calendar day earlier than its UTC date.
        val local = 1796000400000L
        val pickerMillis = taskPickerDateMillis(local, minusFive)
        // The picker must open on the 29th, not on the 30th the instant falls on in UTC.
        assertEquals(1795910400000L, pickerMillis)
        assertEquals(local, combineTaskDateAndTime(pickerMillis, 20, 0, minusFive))
    }

    @Test
    fun `the clock picker opens on the hour and minute already set`() {
        assertEquals(20, taskHourOf(1796000400000L, TimeZone.of("UTC-05:00")))
        assertEquals(0, taskMinuteOf(1796000400000L, TimeZone.of("UTC-05:00")))
        assertEquals(9, taskHourOf(1795942800000L, utc))
        assertEquals(0, taskMinuteOf(1795942800000L, utc))
    }

    @Test
    fun `timestamps are readable and the epoch is not a date`() {
        assertEquals("—", formatTaskTimestamp(0L, utc))
        // 1_800_000_000_000 ms = 2027-01-15T08:00:00Z
        assertEquals("15.01.2027 8:00", formatTaskTimestamp(1_800_000_000_000L, utc))
    }

    /** Guards the offset used by the formatter: the zone, not the machine, decides the hour. */
    @Test
    fun `the zone shifts the rendered hour`() {
        val plusThree = TimeZone.of("UTC+03:00")
        assertEquals("15.01.2027 11:00", formatTaskTimestamp(1_800_000_000_000L, plusThree))
    }

    @Test
    fun `the picker cells split the same instant into date and clock`() {
        val plusThree = TimeZone.of("UTC+03:00")
        assertEquals("29.11.2026", formatTaskDateShort(1795971900000L, plusThree))
        assertEquals("20:05", formatTaskTimeShort(1795971900000L, plusThree))
    }
}
