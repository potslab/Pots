package com.pusios.pots.ui.chat

import com.pusios.pots.crowd.CrowdResultCard
import com.pusios.pots.crowd.CrowdTask
import com.pusios.pots.crowd.CrowdTaskStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The strip's timing rules are pure functions on purpose: the timer format, the ten-second
 * linger and its fade are what the user actually sees, and they must not depend on a frame clock.
 */
class SubagentStripModelTest {

    private fun task(
        id: String,
        status: CrowdTaskStatus,
        queuedAt: Long = 0L,
        startedAt: Long? = null,
        finishedAt: Long? = null,
    ) = CrowdTask(
        id = id,
        title = "задача $id",
        brief = "бриф $id",
        status = status,
        createdAt = queuedAt,
        queuedAt = queuedAt,
        startedAt = startedAt,
        finishedAt = finishedAt,
    )

    @Test
    fun `timer reads mm ss under an hour and hh mm ss from an hour`() {
        assertEquals("00:00", formatSubagentElapsed(0))
        assertEquals("00:59", formatSubagentElapsed(59))
        assertEquals("01:01", formatSubagentElapsed(61))
        assertEquals("59:59", formatSubagentElapsed(3599))
        assertEquals("01:00:00", formatSubagentElapsed(3600))
        assertEquals("01:02:05", formatSubagentElapsed(3725))
        assertEquals("00:00", formatSubagentElapsed(-5))
    }

    @Test
    fun `a running circle counts from its own start and never hides`() {
        val running = task("a", CrowdTaskStatus.RUNNING, queuedAt = 1_000, startedAt = 1_500)
        val now = 1_500L + 42_000L
        val visible = subagentVisibleTasks(listOf(running), now)
        assertEquals(listOf("a"), visible.map { it.id })
        assertEquals(42L, visible.single().elapsedSeconds(now))
        // a long run keeps showing an hour in
        assertEquals(listOf("a"), subagentVisibleTasks(listOf(running), 1_500L + 3_600_000L).map { it.id })
    }

    @Test
    fun `a finished circle stays ten seconds after its timer stopped and then disappears`() {
        val finishedAt = 100_000L
        val done = task("a", CrowdTaskStatus.COMPLETED, startedAt = 1_000, finishedAt = finishedAt)

        assertEquals(listOf("a"), subagentVisibleTasks(listOf(done), finishedAt).map { it.id })
        assertEquals(listOf("a"), subagentVisibleTasks(listOf(done), finishedAt + 9_999).map { it.id })
        assertTrue(subagentVisibleTasks(listOf(done), finishedAt + SUBAGENT_CIRCLE_LINGER_MS).isEmpty())
        assertTrue(subagentVisibleTasks(listOf(done), finishedAt + 60_000).isEmpty())
    }

    @Test
    fun `a circle restored after a restart is hidden once its ten seconds are over`() {
        // The app was closed while the task ran and the task finished a minute before the strip
        // is composed again: the persisted finishedAt says the linger has passed.
        val done = task("a", CrowdTaskStatus.COMPLETED, startedAt = 10_000, finishedAt = 20_000)
        assertTrue(subagentVisibleTasks(listOf(done), 80_000).isEmpty())
        // and one that finished two seconds ago is still there
        assertEquals(listOf("a"), subagentVisibleTasks(listOf(done), 22_000).map { it.id })
    }

    @Test
    fun `the fade takes only the last two seconds of the linger`() {
        val finishedAt = 50_000L
        val done = task("a", CrowdTaskStatus.FAILED, startedAt = 1_000, finishedAt = finishedAt)

        assertEquals(1f, subagentCircleAlpha(done, finishedAt))
        assertEquals(1f, subagentCircleAlpha(done, finishedAt + 7_999))
        assertEquals(0.5f, subagentCircleAlpha(done, finishedAt + 9_000))
        assertEquals(0f, subagentCircleAlpha(done, finishedAt + SUBAGENT_CIRCLE_LINGER_MS))
        assertEquals(1f, subagentCircleAlpha(task("b", CrowdTaskStatus.RUNNING, startedAt = 1_000), finishedAt + 9_000))
    }

    @Test
    fun `active circles come first, running before queued, and finished ones newest first`() {
        val tasks = listOf(
            task("done-old", CrowdTaskStatus.COMPLETED, queuedAt = 1, finishedAt = 500_000),
            task("queued", CrowdTaskStatus.QUEUED, queuedAt = 2),
            task("done-new", CrowdTaskStatus.COMPLETED, queuedAt = 3, finishedAt = 504_000),
            task("running", CrowdTaskStatus.RUNNING, queuedAt = 4, startedAt = 505_000),
        )
        val visible = subagentVisibleTasks(tasks, nowMs = 505_000)
        assertEquals(listOf("running", "queued", "done-new", "done-old"), visible.map { it.id })
        assertEquals(1f, subagentCircleAlpha(visible.last(), nowMs = 505_000))
    }

    @Test
    fun `a terminal task without a finish time is not shown`() {
        val broken = task("a", CrowdTaskStatus.INTERRUPTED, startedAt = 10_000, finishedAt = null)
        assertTrue(subagentVisibleTasks(listOf(broken), 10_001).isEmpty())
        assertEquals(0f, subagentCircleAlpha(broken, 10_001))
    }

    @Test
    fun `a running ring breathes on the timer tick, a queued one stays dim, a finished one is solid`() {
        val running = task("r", CrowdTaskStatus.RUNNING, startedAt = 0)
        val queued = task("q", CrowdTaskStatus.QUEUED)
        val done = task("d", CrowdTaskStatus.COMPLETED, startedAt = 0, finishedAt = 0)

        assertEquals(1f, subagentPulseAlpha(running, 0))
        assertEquals(0.5f, subagentPulseAlpha(running, SUBAGENT_PULSE_STEP_MS))
        assertEquals(1f, subagentPulseAlpha(running, SUBAGENT_PULSE_STEP_MS * 2))
        assertEquals(0.35f, subagentPulseAlpha(queued, 0))
        assertEquals(1f, subagentPulseAlpha(done, 0))
    }

    @Test
    fun `statuses map to their own labels and every one of them has one`() {
        val labels = CrowdTaskStatus.entries.map { subagentStatusLabelRes(it) }
        assertEquals(CrowdTaskStatus.entries.size, labels.toSet().size)
    }

    @Test
    fun `a persona picks a badge and an unknown one falls back to the robot`() {
        assertEquals("🛠️", subagentPersonaBadge("coder"))
        assertEquals("🔎", subagentPersonaBadge("researcher"))
        assertEquals("🤖", subagentPersonaBadge("no-such-persona"))
        assertEquals("🤖", subagentPersonaBadge(null))
    }

    @Test
    fun `the result card reads its header back from the text the core wrote`() {
        val done = CrowdTask(
            id = "task-7",
            title = "Собрать отчёт",
            brief = "бриф",
            status = CrowdTaskStatus.COMPLETED,
            createdAt = 1,
            queuedAt = 1,
            startedAt = 2,
            finishedAt = 3,
            resultFull = "Итог: 3 пункта",
            resultSummary = "Итог: 3 пункта",
        )
        val header = parseSubagentResult(CrowdResultCard.from(done).content)
        assertEquals("task-7", header.taskId)
        assertEquals("Собрать отчёт", header.title)
        assertEquals("completed", header.status)
        assertNull(header.error)
        assertEquals("Итог: 3 пункта", header.body)
    }

    @Test
    fun `a failed result keeps its error line apart from the body`() {
        val failed = CrowdTask(
            id = "task-8",
            title = "Упала задача",
            brief = "бриф",
            status = CrowdTaskStatus.FAILED,
            createdAt = 1,
            queuedAt = 1,
            startedAt = 2,
            finishedAt = 3,
            error = "Провайдер недоступен",
        )
        val header = parseSubagentResult(CrowdResultCard.from(failed).content)
        assertEquals("failed", header.status)
        assertEquals("Провайдер недоступен", header.error)
        assertFalse(header.body.contains("Провайдер недоступен"))
    }
}
