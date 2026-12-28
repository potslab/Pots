package com.pusios.pots.crowd

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class CrowdDispatcherTest {

    private class FakePersistence(var raw: String? = null) : CrowdTaskPersistence {
        var saves = 0

        override fun loadRaw(): String? = raw

        override fun saveRaw(raw: String) {
            saves++
            this.raw = raw
        }
    }

    /** Scripted runner: starts are recorded, each run waits for its gate (or the test cancels). */
    private class GateRunner : AgentRunner {
        val started = mutableListOf<String>()
        val cancelled = mutableListOf<String>()
        private val gates = mutableMapOf<String, CompletableDeferred<AgentRunResult>>()

        fun gate(taskId: String): CompletableDeferred<AgentRunResult> = gates.getOrPut(taskId) { CompletableDeferred() }

        override suspend fun run(request: AgentRunRequest, onProgress: (AgentRunProgress) -> Unit): AgentRunResult {
            started += request.taskId
            onProgress(AgentRunProgress(text = "partial ${request.title}", iterations = 1))
            val gate = gate(request.taskId)
            return try {
                gate.await()
            } catch (e: CancellationException) {
                cancelled += request.taskId
                throw e
            }
        }
    }

    private class InstantRunner(private val reply: (AgentRunRequest) -> String = { "done ${it.title}" }) : AgentRunner {
        val started = mutableListOf<String>()

        override suspend fun run(request: AgentRunRequest, onProgress: (AgentRunProgress) -> Unit): AgentRunResult {
            started += request.taskId
            return AgentRunResult(content = reply(request), iterations = 1, toolCalls = 0, tokensIn = 7, tokensOut = 11)
        }
    }

    private class HangingRunner : AgentRunner {
        override suspend fun run(request: AgentRunRequest, onProgress: (AgentRunProgress) -> Unit): AgentRunResult {
            onProgress(AgentRunProgress(text = "partial work"))
            awaitCancellation()
        }
    }

    private class ThrowingRunner : AgentRunner {
        override suspend fun run(request: AgentRunRequest, onProgress: (AgentRunProgress) -> Unit): AgentRunResult {
            onProgress(AgentRunProgress(text = "got this far"))
            throw IllegalStateException("provider exploded")
        }
    }

    private fun TestScope.buildDispatcher(
        runner: AgentRunner,
        settings: MutableStateFlow<CrowdSettings> = MutableStateFlow(CrowdSettings(enabled = true)),
        persistence: FakePersistence = FakePersistence(),
        store: CrowdTaskStore = CrowdTaskStore(persistence, clock = { 1_000L }),
        clock: () -> Long = { 1_000L },
    ): CrowdDispatcher = CrowdDispatcher(
        store = store,
        runner = runner,
        settings = { settings.value },
        scope = this,
        clock = clock,
        persistenceDispatcher = EmptyCoroutineContext,
    )

    private fun request(
        title: String = "Task",
        priority: CrowdPriority = CrowdPriority.NORMAL,
        parent: String? = "chat-1",
        key: String? = null,
        timeout: Int? = null,
    ) = CrowdSpawnRequest(
        title = title,
        task = "Full brief for $title",
        priority = priority,
        idempotencyKey = key,
        timeoutSeconds = timeout,
        parentConversationId = parent,
    )

    @Test
    fun `spawn returns before the run finishes and respects maxConcurrent`() = runTest {
        val runner = GateRunner()
        val dispatcher = buildDispatcher(runner, settings = MutableStateFlow(CrowdSettings(enabled = true, maxConcurrent = 2)))

        val first = dispatcher.spawn(request("One"))
        val second = dispatcher.spawn(request("Two"))
        val third = dispatcher.spawn(request("Three"))
        assertTrue(first.success && second.success && third.success)
        // spawn returned while no run has completed yet
        assertNotNull(third.taskId)
        assertNotNull(third.queuePosition, "a fresh spawn reports its place in the waiting line")

        runCurrent()

        val tasks = dispatcher.tasks.value.associateBy { it.id }
        assertEquals(CrowdTaskStatus.RUNNING, tasks.getValue(first.taskId!!).status)
        assertEquals(CrowdTaskStatus.RUNNING, tasks.getValue(second.taskId!!).status)
        assertEquals(CrowdTaskStatus.QUEUED, tasks.getValue(third.taskId!!).status)
        assertEquals(listOf(first.taskId, second.taskId), runner.started)

        // finishing one frees a slot for the waiter
        runner.gate(first.taskId!!).complete(AgentRunResult(content = "result one", tokensIn = 3, tokensOut = 4))
        runCurrent()

        val after = dispatcher.tasks.value.associateBy { it.id }
        assertEquals(CrowdTaskStatus.COMPLETED, after.getValue(first.taskId!!).status)
        assertEquals(CrowdTaskStatus.RUNNING, after.getValue(third.taskId!!).status)
        assertTrue(third.taskId in runner.started)

        runner.gate(second.taskId!!).complete(AgentRunResult(content = "result two"))
        runner.gate(third.taskId!!).complete(AgentRunResult(content = "result three"))
        runCurrent()
        assertTrue(dispatcher.tasks.value.all { it.status == CrowdTaskStatus.COMPLETED })
    }

    @Test
    fun `queued tasks start in priority order and FIFO inside a priority`() = runTest {
        val runner = GateRunner()
        val dispatcher = buildDispatcher(runner, settings = MutableStateFlow(CrowdSettings(enabled = true, maxConcurrent = 1)))

        val blocker = dispatcher.spawn(request("Blocker"))
        runCurrent()
        val low = dispatcher.spawn(request("Low", CrowdPriority.LOW))
        val normal = dispatcher.spawn(request("Normal", CrowdPriority.NORMAL))
        val highA = dispatcher.spawn(request("High A", CrowdPriority.HIGH))
        val highB = dispatcher.spawn(request("High B", CrowdPriority.HIGH))
        runCurrent()

        val expected = listOf(blocker, highA, highB, normal, low).map { it.taskId!! }
        assertEquals(listOf(expected.first()), runner.started)
        for ((index, id) in expected.withIndex()) {
            runner.gate(id).complete(AgentRunResult(content = "done $id"))
            runCurrent()
            val supposed = expected.take(index + 2).last()
            assertEquals(expected.take(index + 2), runner.started, "next to start must be $supposed")
        }
        assertEquals(expected, runner.started, "priority first, FIFO inside: high A, high B, normal, low")
    }

    @Test
    fun `timeout marks the task timed_out and keeps the partial result`() = runTest {
        val dispatcher = buildDispatcher(HangingRunner(), settings = MutableStateFlow(CrowdSettings(enabled = true, timeoutSeconds = 30)))

        val spawned = dispatcher.spawn(request("Slow", timeout = 30))
        advanceTimeBy(29_000)
        runCurrent()
        assertEquals(CrowdTaskStatus.RUNNING, dispatcher.tasks.value.single().status)

        advanceTimeBy(2_000)
        runCurrent()

        val task = dispatcher.tasks.value.single()
        assertEquals(CrowdTaskStatus.TIMED_OUT, task.status)
        assertEquals("partial work", task.resultFull)
        assertNotNull(task.error)
        assertTrue(task.error!!.contains("30"), "error mentions the timeout: ${task.error}")
        assertNotNull(spawned.taskId)
    }

    @Test
    fun `cancel of a running task cancels cooperatively and keeps the partial result`() = runTest {
        val runner = GateRunner()
        val dispatcher = buildDispatcher(runner, settings = MutableStateFlow(CrowdSettings(enabled = true)))

        val spawned = dispatcher.spawn(request("Cancel me"))
        runCurrent()
        val id = spawned.taskId!!

        assertTrue(dispatcher.cancel(id))
        runCurrent()

        val task = dispatcher.tasks.value.single()
        assertEquals(CrowdTaskStatus.CANCELLED, task.status)
        assertEquals("partial Cancel me", task.resultFull)
        assertTrue(id in runner.cancelled, "the runner coroutine was cancelled")
        assertFalse(dispatcher.cancel(id), "cancelling an already finished task is a no-op")
    }

    @Test
    fun `cancel of a running task wakes the queue for the next waiting task`() = runTest {
        val runner = GateRunner()
        val dispatcher = buildDispatcher(runner, settings = MutableStateFlow(CrowdSettings(enabled = true, maxConcurrent = 1)))

        val first = dispatcher.spawn(request("First"))
        runCurrent()
        val second = dispatcher.spawn(request("Second"))
        runCurrent()
        assertEquals(listOf(first.taskId), runner.started)

        assertTrue(dispatcher.cancel(first.taskId!!))
        runCurrent()

        val byId = dispatcher.tasks.value.associateBy { it.id }
        assertEquals(CrowdTaskStatus.CANCELLED, byId.getValue(first.taskId!!).status)
        assertEquals(
            CrowdTaskStatus.RUNNING,
            byId.getValue(second.taskId!!).status,
            "the slot freed by a cancelled run must start the waiting task",
        )
        assertEquals(listOf(first.taskId, second.taskId), runner.started)

        runner.gate(second.taskId!!).complete(AgentRunResult(content = "done second"))
        runCurrent()
        assertEquals(CrowdTaskStatus.COMPLETED, dispatcher.tasks.value.first { it.id == second.taskId }.status)
    }

    @Test
    fun `cancel of a queued task finishes it without ever starting it`() = runTest {
        val runner = GateRunner()
        val dispatcher = buildDispatcher(runner, settings = MutableStateFlow(CrowdSettings(enabled = true, maxConcurrent = 1)))

        val first = dispatcher.spawn(request("Running"))
        runCurrent()
        val waiting = dispatcher.spawn(request("Waiting"))
        runCurrent()

        assertTrue(dispatcher.cancel(waiting.taskId!!))
        runCurrent()

        val tasks = dispatcher.tasks.value.associateBy { it.id }
        assertEquals(CrowdTaskStatus.CANCELLED, tasks.getValue(waiting.taskId!!).status)
        assertTrue(waiting.taskId !in runner.started)
        assertEquals(CrowdTaskStatus.RUNNING, tasks.getValue(first.taskId!!).status)

        runner.gate(first.taskId!!).complete(AgentRunResult(content = "ok"))
        runCurrent()
    }

    @Test
    fun `spawn is idempotent per parent conversation and healthy with another parent`() = runTest {
        val dispatcher = buildDispatcher(InstantRunner())

        val first = dispatcher.spawn(request("Once", key = "k-1", parent = "chat-1"))
        val duplicate = dispatcher.spawn(request("Once", key = "k-1", parent = "chat-1"))
        val otherChat = dispatcher.spawn(request("Once", key = "k-1", parent = "chat-2"))
        runCurrent()

        assertTrue(first.success && duplicate.success && otherChat.success)
        assertEquals(first.taskId, duplicate.taskId)
        assertTrue(duplicate.deduplicated)
        assertFalse(first.deduplicated)
        assertTrue(otherChat.taskId != first.taskId)
        assertEquals(2, dispatcher.tasks.value.size)
    }

    @Test
    fun `rate limit caps spawns per conversation per minute`() = runTest {
        val runner = GateRunner()
        val settings = MutableStateFlow(CrowdSettings(enabled = true, maxConcurrent = 1, maxQueue = 100))
        val dispatcher = buildDispatcher(runner, settings = settings)

        repeat(CrowdDispatcher.SPAWN_RATE_LIMIT_PER_MINUTE) { index ->
            assertTrue(dispatcher.spawn(request("T$index")).success)
        }
        val blocked = dispatcher.spawn(request("One too many"))
        assertFalse(blocked.success)
        assertEquals("rate_limited", blocked.error)

        // another conversation has its own budget
        assertTrue(dispatcher.spawn(request("Other", parent = "chat-2")).success)
        runCurrent()
    }

    @Test
    fun `queue limit rejects a spawn when the waiting line is full`() = runTest {
        val runner = GateRunner()
        val settings = MutableStateFlow(CrowdSettings(enabled = true, maxConcurrent = 1, maxQueue = 1))
        val dispatcher = buildDispatcher(runner, settings = settings)

        val running = dispatcher.spawn(request("Running"))
        runCurrent()
        val waiting = dispatcher.spawn(request("Waiting"))
        val rejected = dispatcher.spawn(request("Rejected"))
        runCurrent()

        assertTrue(running.success && waiting.success)
        assertFalse(rejected.success)
        assertEquals("queue_full", rejected.error)

        runner.gate(running.taskId!!).complete(AgentRunResult(content = "done"))
        runner.gate(waiting.taskId!!).complete(AgentRunResult(content = "done"))
        runCurrent()
    }

    @Test
    fun `disabled mode rejects spawns`() = runTest {
        val dispatcher = buildDispatcher(InstantRunner(), settings = MutableStateFlow(CrowdSettings(enabled = false)))

        val result = dispatcher.spawn(request("Nope"))

        assertFalse(result.success)
        assertEquals("crowd_disabled", result.error)
        assertTrue(dispatcher.tasks.value.isEmpty())
    }

    @Test
    fun `switching the mode off cancels queued tasks and running ones`() = runTest {
        val runner = GateRunner()
        val settings = MutableStateFlow(CrowdSettings(enabled = true, maxConcurrent = 1))
        val dispatcher = buildDispatcher(runner, settings = settings)

        val running = dispatcher.spawn(request("Running"))
        runCurrent()
        val waiting = dispatcher.spawn(request("Waiting"))
        runCurrent()

        settings.value = CrowdSettings(enabled = false)
        dispatcher.onSettingsChanged()
        runCurrent()

        val tasks = dispatcher.tasks.value.associateBy { it.id }
        assertEquals(CrowdTaskStatus.CANCELLED, tasks.getValue(running.taskId!!).status)
        assertEquals(CrowdTaskStatus.CANCELLED, tasks.getValue(waiting.taskId!!).status)
        assertTrue(running.taskId in runner.cancelled)
        assertFalse(dispatcher.spawn(request("After off")).success)

        // The kill switch cancels through the same cancellation path as cancel(): the queue
        // must stay alive, so enabling again runs new work.
        settings.value = CrowdSettings(enabled = true, maxConcurrent = 1)
        dispatcher.onSettingsChanged()
        runCurrent()
        val revived = dispatcher.spawn(request("After on"))
        runCurrent()
        assertEquals(CrowdTaskStatus.RUNNING, dispatcher.tasks.value.first { it.id == revived.taskId }.status)
        runner.gate(revived.taskId!!).complete(AgentRunResult(content = "done"))
        runCurrent()
        assertEquals(CrowdTaskStatus.COMPLETED, dispatcher.tasks.value.first { it.id == revived.taskId }.status)
    }

    @Test
    fun `switching the mode off with an idle queue still publishes the switch`() = runTest {
        val settings = MutableStateFlow(CrowdSettings(enabled = true))
        val dispatcher = buildDispatcher(InstantRunner(), settings = settings)
        val spawned = dispatcher.spawn(request("Finished"))
        runCurrent()
        // The queue is idle: its only task is terminal and its result is already handed over,
        // so the kill switch below has nothing left to cancel or commit.
        assertNotNull(dispatcher.consumeResult(spawned.taskId!!))
        assertTrue(dispatcher.tasks.value.all { it.status.isTerminal && it.resultDelivered })

        val taskEmissions = mutableListOf<List<CrowdTask>>()
        val taskCollector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            dispatcher.tasks.collect { taskEmissions += it }
        }
        val modeEmissions = mutableListOf<Boolean>()
        val modeCollector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            dispatcher.enabled.collect { modeEmissions += it }
        }
        runCurrent()
        assertEquals(listOf(true), modeEmissions)

        settings.value = CrowdSettings(enabled = false)
        dispatcher.onSettingsChanged()
        runCurrent()

        // the queue itself did not change, yet the chat hears the kill switch
        assertEquals(1, taskEmissions.size, "an idle queue produces no task update")
        assertEquals(listOf(true, false), modeEmissions)
        assertFalse(dispatcher.enabled.value)
        // and the mode coming back with an empty queue is a published fact as well
        settings.value = CrowdSettings(enabled = true)
        dispatcher.onSettingsChanged()
        runCurrent()
        assertEquals(listOf(true, false, true), modeEmissions)
        assertTrue(dispatcher.enabled.value)
        taskCollector.cancel()
        modeCollector.cancel()
    }

    @Test
    fun `provider failure becomes failed with the partial text and message`() = runTest {
        val dispatcher = buildDispatcher(ThrowingRunner())

        val spawned = dispatcher.spawn(request("Boom"))
        runCurrent()

        val task = dispatcher.tasks.value.single()
        assertEquals(CrowdTaskStatus.FAILED, task.status)
        assertEquals("provider exploded", task.error)
        assertEquals("got this far", task.resultFull)
        assertNotNull(spawned.taskId)
    }

    @Test
    fun `finished result is handed over exactly once across a restart`() = runTest {
        val persistence = FakePersistence()
        val store = CrowdTaskStore(persistence, clock = { 1_000L })
        val first = buildDispatcher(InstantRunner(), persistence = persistence, store = store)
        val spawned = first.spawn(request("Persisted"))
        runCurrent()
        val id = spawned.taskId!!
        assertEquals("done Persisted", first.tasks.value.single().resultFull)
        assertEquals(7, first.tasks.value.single().tokensIn)
        assertEquals(11, first.tasks.value.single().tokensOut)

        // second "process": same raw JSON, fresh dispatcher + store
        val secondStore = CrowdTaskStore(persistence, clock = { 2_000L })
        val second = buildDispatcher(
            InstantRunner(),
            store = secondStore,
            persistence = persistence,
            clock = { 2_000L },
        )
        second.start()
        runCurrent()

        val pending = second.pendingResults()
        assertEquals(listOf(id), pending.map { it.taskId })
        val card = second.consumeResult(id)
        assertNotNull(card)
        assertEquals(CrowdTaskStatus.COMPLETED, card.status)
        assertTrue(card.content.contains("subagent_result"))
        assertTrue(card.content.contains(CrowdResultCard.UNTRUSTED_NOTICE))
        assertNull(second.consumeResult(id), "a second consume returns null")
        assertTrue(second.pendingResults().isEmpty())

        // third "process": delivery was persisted, the result is not handed over again
        val third = buildDispatcher(
            InstantRunner(),
            store = CrowdTaskStore(persistence, clock = { 3_000L }),
            persistence = persistence,
            clock = { 3_000L },
        )
        third.start()
        runCurrent()
        assertTrue(third.pendingResults().isEmpty())
        assertNull(third.consumeResult(id))
    }

    @Test
    fun `queued tasks resume after restart and interrupted running keeps its partial`() = runTest {
        val now = 5_000L
        val interrupted = CrowdTask(
            id = "old-running",
            title = "Was running",
            brief = "brief",
            status = CrowdTaskStatus.RUNNING,
            createdAt = now - 1_000,
            queuedAt = now - 1_000,
            startedAt = now - 900,
            resultFull = "half an answer",
            resultSummary = "half an answer",
        )
        val queued = CrowdTask(
            id = "old-queued",
            title = "Was waiting",
            brief = "brief",
            status = CrowdTaskStatus.QUEUED,
            createdAt = now - 1_000,
            queuedAt = now - 1_000,
        )
        val persistence = FakePersistence(CrowdTaskCodec.encode(listOf(interrupted, queued)))
        val runner = InstantRunner()
        val dispatcher = buildDispatcher(
            runner,
            persistence = persistence,
            store = CrowdTaskStore(persistence, clock = { now }),
            clock = { now },
        )

        dispatcher.start()
        runCurrent()

        val byId = dispatcher.tasks.value.associateBy { it.id }
        assertEquals(CrowdTaskStatus.INTERRUPTED, byId.getValue("old-running").status)
        assertEquals("half an answer", byId.getValue("old-running").resultFull)
        assertEquals(CrowdTaskStatus.COMPLETED, byId.getValue("old-queued").status)
        assertEquals(listOf("old-queued"), runner.started)
    }

    @Test
    fun `priority change reorders the waiting line`() = runTest {
        val runner = GateRunner()
        val dispatcher = buildDispatcher(runner, settings = MutableStateFlow(CrowdSettings(enabled = true, maxConcurrent = 1)))

        val running = dispatcher.spawn(request("Running"))
        runCurrent()
        val normal = dispatcher.spawn(request("Normal", CrowdPriority.NORMAL))
        val low = dispatcher.spawn(request("Low", CrowdPriority.LOW))
        runCurrent()

        assertTrue(dispatcher.setPriority(low.taskId!!, CrowdPriority.HIGH))
        assertFalse(dispatcher.setPriority("missing", CrowdPriority.HIGH))

        runner.gate(running.taskId!!).complete(AgentRunResult(content = "done"))
        runCurrent()
        assertEquals(low.taskId, dispatcher.tasks.value.first { it.status == CrowdTaskStatus.RUNNING }.id)

        runner.gate(low.taskId!!).complete(AgentRunResult(content = "done"))
        runCurrent()
        assertEquals(normal.taskId, dispatcher.tasks.value.first { it.status == CrowdTaskStatus.RUNNING }.id)
        runner.gate(normal.taskId!!).complete(AgentRunResult(content = "done"))
        runCurrent()
    }

    @Test
    fun `events announce queued started and finished`() = runTest {
        val runner = GateRunner()
        val dispatcher = buildDispatcher(runner)
        val events = mutableListOf<CrowdEvent>()
        val job = launch { dispatcher.events.collect { events += it } }
        runCurrent()

        val spawned = dispatcher.spawn(request("Events"))
        runCurrent()
        runner.gate(spawned.taskId!!).complete(AgentRunResult(content = "done"))
        runCurrent()
        job.cancel()

        assertTrue(events.any { it is CrowdEvent.Queued && it.task.id == spawned.taskId })
        assertTrue(events.any { it is CrowdEvent.Started && it.task.id == spawned.taskId })
        assertTrue(events.any { it is CrowdEvent.Finished && it.task.id == spawned.taskId })
    }

    @Test
    fun `spawn answers fast without waiting for the runner`() = runTest {
        val runner = HangingRunner()
        val dispatcher = buildDispatcher(runner)

        val startedAt = System.nanoTime()
        val result = dispatcher.spawn(request("Fast"))
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000

        assertTrue(result.success)
        assertTrue(elapsedMs < 100, "spawn took ${elapsedMs}ms")
    }

    @Test
    fun `a run that finishes after an accepted cancel is still finalized as cancelled`() = runTest {
        lateinit var dispatcher: CrowdDispatcher
        val runner = object : AgentRunner {
            override suspend fun run(request: AgentRunRequest, onProgress: (AgentRunProgress) -> Unit): AgentRunResult {
                // cancel() is accepted while the task is RUNNING, then the run returns anyway.
                dispatcher.cancel(request.taskId)
                return AgentRunResult(content = "finished anyway", iterations = 1)
            }
        }
        dispatcher = buildDispatcher(runner)

        val spawned = dispatcher.spawn(request("Stubborn"))
        runCurrent()

        val task = dispatcher.tasks.value.first { it.id == spawned.taskId }
        assertEquals(CrowdTaskStatus.CANCELLED, task.status)
        assertTrue(task.cancelRequested)
        assertEquals(CrowdDispatcher.CANCEL_REQUESTED, task.error)
    }
}
