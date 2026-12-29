package com.pusios.pots.ui.chat

import androidx.lifecycle.viewModelScope
import com.pusios.pots.crowd.CrowdResultCard
import com.pusios.pots.crowd.CrowdSettings
import com.pusios.pots.crowd.CrowdTask
import com.pusios.pots.crowd.CrowdTaskStatus
import com.pusios.pots.data.TaskScheduler
import com.pusios.pots.testutil.FakeDataRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * «Толпа» in the chat: the strip's state, the independent main agent, and the exactly-once
 * delivery of a finished sub-agent with its short automatic main turn. A fake repository and a
 * hand-driven clock only — no provider calls, no real waiting.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelCrowdTest {

    private val testDispatcher = StandardTestDispatcher()
    private val unconfinedDispatcher = UnconfinedTestDispatcher()
    private lateinit var fakeRepository: FakeDataRepository
    private var now = 1_700_000_000_000L

    @BeforeTest
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        fakeRepository = FakeDataRepository()
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(
        backgroundDispatcher: CoroutineDispatcher = unconfinedDispatcher,
    ): ChatViewModel {
        val noOpScheduler = TaskScheduler(fakeRepository, enabled = false)
        return ChatViewModel(
            dataRepository = fakeRepository,
            taskScheduler = noOpScheduler,
            backgroundDispatcher = backgroundDispatcher,
            crowdClock = { now },
        )
    }

    /**
     * Runs a case with a fresh view model whose `state` has a collector (`state` is a
     * `stateIn(WhileSubscribed)`: without one its `.value` never moves). The view model is closed
     * at the end because the strip's ticker loops inside its scope — `runTest`'s own final
     * `advanceUntilIdle` would otherwise spin on it forever, exactly like a real screen that is
     * never destroyed.
     */
    private fun runCrowdTest(block: suspend TestScope.(ChatViewModel) -> Unit) = runTest {
        val viewModel = createViewModel()
        val collector = backgroundScope.launch(unconfinedDispatcher) { viewModel.state.collect {} }
        try {
            block(viewModel)
        } finally {
            collector.cancel()
            viewModel.viewModelScope.cancel()
        }
    }

    private fun task(
        id: String,
        status: CrowdTaskStatus,
        parentConversationId: String? = null,
        startedAt: Long? = null,
        finishedAt: Long? = null,
    ) = CrowdTask(
        id = id,
        parentConversationId = parentConversationId,
        title = "задача $id",
        brief = "бриф $id",
        status = status,
        createdAt = now,
        queuedAt = now,
        startedAt = startedAt,
        finishedAt = finishedAt,
        resultFull = "итог $id",
        resultSummary = "итог $id",
    )

    private fun card(id: String, status: CrowdTaskStatus = CrowdTaskStatus.COMPLETED) = CrowdResultCard(
        taskId = id,
        title = "задача $id",
        status = status,
        summary = "итог $id",
        excerpt = "итог $id",
        error = null,
        content = "subagent_result\ntask_id: $id\ntitle: задача $id\nstatus: ${status.wire}\n---\nитог $id",
    )

    private fun ChatUiState.resultRows(): List<History> = history.filter { it.role == History.Role.SUBAGENT_RESULT }

    @Test
    fun `with the crowd off nothing of it exists in the chat`() = runCrowdTest { viewModel ->
        // A finished task with an undelivered result is somehow in the store, mode is off.
        fakeRepository.setCrowdTasks(listOf(task("t1", CrowdTaskStatus.COMPLETED, startedAt = now, finishedAt = now)))
        fakeRepository.enqueueCrowdResult(card("t1"))
        runCurrent()

        val state = viewModel.state.value
        assertFalse(state.crowdEnabled)
        assertTrue(state.crowdTasks.isEmpty())
        assertEquals(0L, state.crowdNowMs)
        assertTrue(state.resultRows().isEmpty())
        assertTrue(fakeRepository.appendedCrowdResults.isEmpty())
        // the stale card is dropped instead of waiting to surprise the user after an enable
        assertTrue(fakeRepository.pendingCrowdResults().isEmpty())
        assertEquals(0, fakeRepository.askCalls.size)
    }

    @Test
    fun `an enabled crowd exposes its queue and ticks the strip clock`() {
        fakeRepository.setCrowdSettings(CrowdSettings(enabled = true))
        runCrowdTest { viewModel ->
            fakeRepository.setCrowdTasks(listOf(task("t1", CrowdTaskStatus.RUNNING, startedAt = now)))
            runCurrent()
            val started = viewModel.state.value
            assertTrue(started.crowdEnabled)
            assertEquals(listOf("t1"), started.crowdTasks.map { it.id })
            assertEquals(now, started.crowdNowMs)

            now += SUBAGENT_PULSE_STEP_MS
            advanceTimeBy(SUBAGENT_PULSE_STEP_MS)
            runCurrent()
            assertEquals(now, viewModel.state.value.crowdNowMs)
        }
    }

    @Test
    fun `the main agent stays free while sub-agents run`() {
        fakeRepository.setCrowdSettings(CrowdSettings(enabled = true))
        runCrowdTest { viewModel ->
            fakeRepository.setCrowdTasks(listOf(task("t1", CrowdTaskStatus.RUNNING, startedAt = now)))
            runCurrent()

            viewModel.state.value.actions.ask("сделай отчёт")
            runCurrent()

            val state = viewModel.state.value
            assertFalse(state.isLoading)
            assertEquals(listOf(History.Role.USER, History.Role.ASSISTANT), state.history.map { it.role })
            assertEquals(CrowdTaskStatus.RUNNING, state.crowdTasks.single().status)
            assertEquals(1, fakeRepository.askCalls.size)
        }
    }

    @Test
    fun `a finished result lands once as its own card and the main agent reacts after the debounce`() {
        fakeRepository.setCrowdSettings(CrowdSettings(enabled = true))
        runCrowdTest { viewModel ->
            fakeRepository.setCrowdTasks(listOf(task("t1", CrowdTaskStatus.QUEUED)))
            runCurrent()

            val finished = task("t1", CrowdTaskStatus.COMPLETED, startedAt = now, finishedAt = now)
            fakeRepository.setCrowdTasks(listOf(finished))
            fakeRepository.enqueueCrowdResult(card("t1"))
            runCurrent()

            var state = viewModel.state.value
            assertEquals(listOf("t1"), fakeRepository.appendedCrowdResults)
            assertEquals(1, state.resultRows().size)
            assertEquals("итог t1", parseSubagentResult(state.resultRows().single().content).body)
            // the result is in the context, no automatic turn has started yet
            assertEquals(0, fakeRepository.askCalls.size)

            // another emission of the same finished task must not post the result again
            fakeRepository.setCrowdTasks(listOf(finished.copy(title = "задача t1 (ещё раз)")))
            runCurrent()
            assertEquals(1, fakeRepository.appendedCrowdResults.size)
            assertEquals(1, viewModel.state.value.resultRows().size)

            // the short main turn follows one debounce later, over the history as it is
            now += 1_000
            advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS)
            runCurrent()
            assertEquals(1, fakeRepository.askCalls.size)
            assertNull(fakeRepository.askCalls.single().first)
            state = viewModel.state.value
            assertEquals(History.Role.ASSISTANT, state.history.last().role)
            assertEquals(1, state.resultRows().size)
        }
    }

    @Test
    fun `a result that arrives during a main turn waits in the context instead of interrupting`() {
        fakeRepository.setCrowdSettings(CrowdSettings(enabled = true))
        runCrowdTest { viewModel ->
            fakeRepository.setCrowdTasks(listOf(task("t1", CrowdTaskStatus.RUNNING, startedAt = now)))
            runCurrent()

            val gate = CompletableDeferred<Unit>()
            fakeRepository.askGate = gate
            viewModel.state.value.actions.ask("вопрос")
            runCurrent()
            assertTrue(viewModel.state.value.isLoading)

            val finished = task("t1", CrowdTaskStatus.COMPLETED, startedAt = now, finishedAt = now)
            fakeRepository.setCrowdTasks(listOf(finished))
            fakeRepository.enqueueCrowdResult(card("t1"))
            runCurrent()
            assertEquals(listOf("t1"), fakeRepository.appendedCrowdResults)

            // however long the turn lasts, nothing starts a second one behind it
            now += 1_000
            advanceTimeBy(5_000)
            runCurrent()
            assertEquals(1, fakeRepository.askCalls.size)

            gate.complete(Unit)
            runCurrent()
            assertFalse(viewModel.state.value.isLoading)
            assertEquals(1, fakeRepository.askCalls.size)
            // the result is still in the history for the next turn
            assertEquals(1, viewModel.state.value.resultRows().size)
        }
    }

    @Test
    fun `a result of another conversation is not posted into this one`() {
        fakeRepository.setCrowdSettings(CrowdSettings(enabled = true))
        fakeRepository.currentConversationId.value = "chat-a"
        runCrowdTest { viewModel ->
            fakeRepository.setCrowdTasks(listOf(task("t1", CrowdTaskStatus.QUEUED, parentConversationId = "chat-b")))
            runCurrent()

            val finished = task("t1", CrowdTaskStatus.COMPLETED, parentConversationId = "chat-b", startedAt = now, finishedAt = now)
            fakeRepository.setCrowdTasks(listOf(finished))
            fakeRepository.enqueueCrowdResult(card("t1"))
            runCurrent()
            assertTrue(fakeRepository.appendedCrowdResults.isEmpty())
            assertTrue(viewModel.state.value.resultRows().isEmpty())

            // opening its own chat delivers it there
            fakeRepository.currentConversationId.value = "chat-b"
            runCurrent()
            assertEquals(listOf("t1"), fakeRepository.appendedCrowdResults)
            assertEquals(1, viewModel.state.value.resultRows().size)
        }
    }

    @Test
    fun `turning the crowd off is a kill switch for the strip and for pending results`() {
        fakeRepository.setCrowdSettings(CrowdSettings(enabled = true))
        runCrowdTest { viewModel ->
            fakeRepository.setCrowdTasks(listOf(task("t1", CrowdTaskStatus.RUNNING, startedAt = now)))
            runCurrent()
            assertTrue(viewModel.state.value.crowdEnabled)

            // the dispatcher cancels the queue when the switch goes off
            fakeRepository.setCrowdSettings(CrowdSettings(enabled = false))
            fakeRepository.setCrowdTasks(
                listOf(task("t1", CrowdTaskStatus.CANCELLED, startedAt = now, finishedAt = now).copy(cancelRequested = true)),
            )
            fakeRepository.enqueueCrowdResult(card("t1", CrowdTaskStatus.CANCELLED))
            runCurrent()

            val state = viewModel.state.value
            assertFalse(state.crowdEnabled)
            assertTrue(state.crowdTasks.isEmpty())
            assertTrue(state.resultRows().isEmpty())
            assertTrue(fakeRepository.appendedCrowdResults.isEmpty())
            assertTrue(fakeRepository.pendingCrowdResults().isEmpty())
            // the clock froze with the strip
            val frozenAt = state.crowdNowMs
            now += 5_000
            advanceTimeBy(5_000)
            runCurrent()
            assertEquals(frozenAt, viewModel.state.value.crowdNowMs)
            assertEquals(0, fakeRepository.askCalls.size)
        }
    }

    @Test
    fun `turning the mode off reaches the chat even when the queue is idle`() {
        fakeRepository.setCrowdSettings(CrowdSettings(enabled = true))
        runCrowdTest { viewModel ->
            fakeRepository.setCrowdTasks(listOf(task("t1", CrowdTaskStatus.RUNNING, startedAt = now)))
            runCurrent()

            val finished = task("t1", CrowdTaskStatus.COMPLETED, startedAt = now, finishedAt = now)
            fakeRepository.setCrowdTasks(listOf(finished))
            fakeRepository.enqueueCrowdResult(card("t1"))
            runCurrent()
            assertEquals(listOf("t1"), fakeRepository.appendedCrowdResults)
            // the reaction to the result now waits inside the debounce window
            assertEquals(0, fakeRepository.askCalls.size)

            // The kill switch flips while the queue is idle: every task is terminal, so the
            // dispatcher has nothing to cancel and no task update follows this settings change.
            fakeRepository.setCrowdSettings(CrowdSettings(enabled = false))
            runCurrent()

            val state = viewModel.state.value
            assertFalse(state.crowdEnabled, "chat state must show the mode off right after the switch")
            assertTrue(state.crowdTasks.isEmpty(), "strip state must be cleared right after the switch")

            now += 2_000
            advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS + 200)
            runCurrent()
            assertEquals(0, fakeRepository.askCalls.size, "no automatic main turn may fire once the mode is off")
        }
    }

    @Test
    fun `turning the mode on with an empty queue shows in the chat state`() = runCrowdTest { viewModel ->
        // the collectors are already subscribed with the mode off
        runCurrent()
        assertFalse(viewModel.state.value.crowdEnabled)

        // no task spawns after this: the switch is the only fact the chat gets
        fakeRepository.setCrowdSettings(CrowdSettings(enabled = true))
        runCurrent()

        assertTrue(viewModel.state.value.crowdEnabled)
        assertTrue(viewModel.state.value.crowdTasks.isEmpty())
    }

    @Test
    fun `turning the crowd off cancels a main turn already waiting on the debounce`() {
        fakeRepository.setCrowdSettings(CrowdSettings(enabled = true))
        runCrowdTest { viewModel ->
            fakeRepository.setCrowdTasks(listOf(task("t1", CrowdTaskStatus.RUNNING, startedAt = now)))
            runCurrent()

            val finished = task("t1", CrowdTaskStatus.COMPLETED, startedAt = now, finishedAt = now)
            fakeRepository.setCrowdTasks(listOf(finished))
            fakeRepository.enqueueCrowdResult(card("t1"))
            runCurrent()
            assertEquals(listOf("t1"), fakeRepository.appendedCrowdResults)

            // the kill switch flips while the automatic turn is still inside the debounce window
            fakeRepository.setCrowdSettings(CrowdSettings(enabled = false))
            fakeRepository.setCrowdTasks(
                listOf(task("t1", CrowdTaskStatus.CANCELLED, startedAt = now, finishedAt = now).copy(cancelRequested = true)),
            )
            runCurrent()

            now += CrowdAutoTurn.DEBOUNCE_MS
            advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS + 100)
            runCurrent()

            assertFalse(viewModel.state.value.crowdEnabled)
            // with the mode off the waiting reaction is gone: the main agent is not woken by it
            assertEquals(0, fakeRepository.askCalls.size)
        }
    }

    @Test
    fun `cancelling from the circle details reaches the repository`() {
        fakeRepository.setCrowdSettings(CrowdSettings(enabled = true))
        runCrowdTest { viewModel ->
            fakeRepository.setCrowdTasks(listOf(task("t1", CrowdTaskStatus.RUNNING, startedAt = now)))
            runCurrent()

            viewModel.state.value.actions.cancelCrowdTask("t1")
            runCurrent()

            assertEquals(listOf("t1"), fakeRepository.cancelledCrowdTasks)
            assertEquals(CrowdTaskStatus.CANCELLED, viewModel.state.value.crowdTasks.single().status)
        }
    }

    @Test
    fun `a finished circle leaves the strip ten seconds after its timer stopped`() {
        fakeRepository.setCrowdSettings(CrowdSettings(enabled = true))
        runCrowdTest { viewModel ->
            val finished = task("t1", CrowdTaskStatus.COMPLETED, startedAt = now, finishedAt = now)
            fakeRepository.setCrowdTasks(listOf(finished))
            fakeRepository.enqueueCrowdResult(card("t1"))
            runCurrent()

            // the task stays in the queue history, the strip decides visibility from the clock
            now += SUBAGENT_CIRCLE_LINGER_MS
            advanceTimeBy(SUBAGENT_PULSE_STEP_MS)
            runCurrent()
            val state = viewModel.state.value
            assertTrue(state.crowdTasks.isNotEmpty())
            assertTrue(subagentVisibleTasks(state.crowdTasks, state.crowdNowMs).isEmpty())
        }
    }

    @Test
    fun `a result that arrives during the user turn gets its comment once the turn ends`() {
        fakeRepository.setCrowdSettings(CrowdSettings(enabled = true))
        runCrowdTest { viewModel ->
            fakeRepository.setCrowdTasks(listOf(task("t1", CrowdTaskStatus.RUNNING, startedAt = now)))
            runCurrent()

            val gate = CompletableDeferred<Unit>()
            fakeRepository.askGate = gate
            viewModel.state.value.actions.ask("вопрос")
            runCurrent()
            assertTrue(viewModel.state.value.isLoading)

            fakeRepository.setCrowdTasks(listOf(task("t1", CrowdTaskStatus.COMPLETED, startedAt = now, finishedAt = now)))
            fakeRepository.enqueueCrowdResult(card("t1"))
            runCurrent()
            assertEquals(listOf("t1"), fakeRepository.appendedCrowdResults)

            gate.complete(Unit)
            runCurrent()
            assertFalse(viewModel.state.value.isLoading)
            assertEquals(1, fakeRepository.askCalls.size, "the user turn ends without waiting for the reaction")

            now += CrowdAutoTurn.DEBOUNCE_MS
            advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS)
            runCurrent()
            assertEquals(2, fakeRepository.askCalls.size, "the result must get its own comment after the turn")
            assertNull(fakeRepository.askCalls.last().first, "the reaction turn has no synthetic user message")
            assertEquals(1, viewModel.state.value.resultRows().size)

            // nothing starts a second reaction once the comment was made
            now += CrowdAutoTurn.DEBOUNCE_MS
            advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS * 2)
            runCurrent()
            assertEquals(2, fakeRepository.askCalls.size)
        }
    }

    @Test
    fun `several results arriving during a busy turn share one reaction after it`() {
        fakeRepository.setCrowdSettings(CrowdSettings(enabled = true))
        runCrowdTest { viewModel ->
            fakeRepository.setCrowdTasks(
                listOf(
                    task("t1", CrowdTaskStatus.RUNNING, startedAt = now),
                    task("t2", CrowdTaskStatus.RUNNING, startedAt = now),
                ),
            )
            runCurrent()

            val gate = CompletableDeferred<Unit>()
            fakeRepository.askGate = gate
            viewModel.state.value.actions.ask("вопрос")
            runCurrent()

            fakeRepository.setCrowdTasks(
                listOf(
                    task("t1", CrowdTaskStatus.COMPLETED, startedAt = now, finishedAt = now),
                    task("t2", CrowdTaskStatus.COMPLETED, startedAt = now, finishedAt = now),
                ),
            )
            fakeRepository.enqueueCrowdResult(card("t1"))
            fakeRepository.enqueueCrowdResult(card("t2"))
            runCurrent()
            assertEquals(listOf("t1", "t2"), fakeRepository.appendedCrowdResults)

            gate.complete(Unit)
            runCurrent()
            now += CrowdAutoTurn.DEBOUNCE_MS
            advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS)
            runCurrent()

            assertEquals(2, fakeRepository.askCalls.size, "both results share one reaction turn")
            assertEquals(2, viewModel.state.value.resultRows().size, "neither result is lost")
        }
    }

    @Test
    fun `a result arriving while the automatic turn runs gets its own reaction after it`() {
        fakeRepository.setCrowdSettings(CrowdSettings(enabled = true))
        runCrowdTest { viewModel ->
            fakeRepository.setCrowdTasks(
                listOf(
                    task("t1", CrowdTaskStatus.RUNNING, startedAt = now),
                    task("t2", CrowdTaskStatus.RUNNING, startedAt = now),
                ),
            )
            runCurrent()

            val gate = CompletableDeferred<Unit>()
            fakeRepository.askGate = gate
            fakeRepository.setCrowdTasks(
                listOf(
                    task("t1", CrowdTaskStatus.COMPLETED, startedAt = now, finishedAt = now),
                    task("t2", CrowdTaskStatus.RUNNING, startedAt = now),
                ),
            )
            fakeRepository.enqueueCrowdResult(card("t1"))
            runCurrent()
            assertEquals(listOf("t1"), fakeRepository.appendedCrowdResults)

            now += CrowdAutoTurn.DEBOUNCE_MS
            advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS)
            runCurrent()
            assertEquals(1, fakeRepository.askCalls.size, "the reaction to t1 is in flight")
            assertTrue(viewModel.state.value.isLoading)

            // t2 finishes while the automatic turn is still running
            fakeRepository.setCrowdTasks(
                listOf(
                    task("t1", CrowdTaskStatus.COMPLETED, startedAt = now, finishedAt = now),
                    task("t2", CrowdTaskStatus.COMPLETED, startedAt = now, finishedAt = now),
                ),
            )
            fakeRepository.enqueueCrowdResult(card("t2"))
            runCurrent()
            assertEquals(listOf("t1", "t2"), fakeRepository.appendedCrowdResults)

            gate.complete(Unit)
            runCurrent()
            assertFalse(viewModel.state.value.isLoading)
            assertEquals(1, fakeRepository.askCalls.size, "no overlapping automatic turn")

            now += CrowdAutoTurn.DEBOUNCE_MS
            advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS)
            runCurrent()
            assertEquals(2, fakeRepository.askCalls.size, "t2 gets its own comment after the first reaction")
            assertEquals(2, viewModel.state.value.resultRows().size)
        }
    }

    @Test
    fun `the kill switch during a delivery sweep does not arm an automatic turn`() = runCrowdTest { viewModel ->
        fakeRepository.setCrowdSettings(CrowdSettings(enabled = true))
        fakeRepository.setCrowdTasks(listOf(task("t1", CrowdTaskStatus.RUNNING, startedAt = now)))
        runCurrent()

        // Hold the sweep inside the suspending append, then flip the mode off underneath it —
        // the exact interleaving of a background sweep vs. the mode flow collected on Main.
        val gate = CompletableDeferred<Unit>()
        fakeRepository.appendCrowdResultGate = gate
        fakeRepository.setCrowdTasks(listOf(task("t1", CrowdTaskStatus.COMPLETED, startedAt = now, finishedAt = now)))
        fakeRepository.enqueueCrowdResult(card("t1"))
        runCurrent()

        fakeRepository.setCrowdSettings(CrowdSettings(enabled = false))
        runCurrent()
        gate.complete(Unit)
        runCurrent()

        now += CrowdAutoTurn.DEBOUNCE_MS
        advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS * 2)
        runCurrent()

        assertFalse(viewModel.state.value.crowdEnabled)
        assertEquals(0, fakeRepository.askCalls.size, "an automatic main turn must not start after the kill switch")
    }

    @Test
    fun `stopping the user turn does not lose a result that arrived during it`() = runCrowdTest { viewModel ->
        fakeRepository.setCrowdSettings(CrowdSettings(enabled = true))
        fakeRepository.setCrowdTasks(listOf(task("t1", CrowdTaskStatus.RUNNING, startedAt = now)))
        runCurrent()

        val gate = CompletableDeferred<Unit>()
        fakeRepository.askGate = gate
        viewModel.state.value.actions.ask("вопрос")
        runCurrent()
        assertTrue(viewModel.state.value.isLoading)

        fakeRepository.setCrowdTasks(listOf(task("t1", CrowdTaskStatus.COMPLETED, startedAt = now, finishedAt = now)))
        fakeRepository.enqueueCrowdResult(card("t1"))
        runCurrent()
        assertEquals(listOf("t1"), fakeRepository.appendedCrowdResults)

        // The user presses Stop while the result is still waiting for its reaction.
        fakeRepository.askGate = null
        viewModel.state.value.actions.cancel()
        runCurrent()
        assertFalse(viewModel.state.value.isLoading)

        now += CrowdAutoTurn.DEBOUNCE_MS
        advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS + 100)
        runCurrent()

        assertEquals(2, fakeRepository.askCalls.size, "the stopped turn must still hand the result to a reaction")
        assertNull(fakeRepository.askCalls.last().first, "the reaction turn has no synthetic user message")
    }

    @Test
    fun `stopping a turn then asking right away keeps the new turn busy and rejects a third ask`() {
        // The background dispatcher is queued (not unconfined) so the stopped turn unwinds
        // after the next turn already started — the interleaving of a real device.
        runTest {
            val viewModel = createViewModel(StandardTestDispatcher(testScheduler))
            val collector = backgroundScope.launch(unconfinedDispatcher) { viewModel.state.collect {} }
            try {
                fakeRepository.setCrowdSettings(CrowdSettings(enabled = true))
                fakeRepository.setCrowdTasks(listOf(task("t1", CrowdTaskStatus.RUNNING, startedAt = now)))
                runCurrent()

                val gate = CompletableDeferred<Unit>()
                fakeRepository.askGate = gate
                viewModel.state.value.actions.ask("вопрос1")
                runCurrent()
                assertTrue(viewModel.state.value.isLoading)

                fakeRepository.setCrowdTasks(listOf(task("t1", CrowdTaskStatus.COMPLETED, startedAt = now, finishedAt = now)))
                fakeRepository.enqueueCrowdResult(card("t1"))
                runCurrent()
                assertEquals(listOf("t1"), fakeRepository.appendedCrowdResults)

                // Stop, then send the next message at once: the stopped turn unwinds after the new
                // turn already owns the busy flag and must not clear it.
                val gate2 = CompletableDeferred<Unit>()
                viewModel.state.value.actions.cancel()
                fakeRepository.askGate = gate2
                viewModel.state.value.actions.ask("вопрос2")
                runCurrent()

                assertTrue(viewModel.state.value.isLoading, "the new turn owns the busy flag")
                viewModel.state.value.actions.ask("вопрос3")
                runCurrent()
                assertEquals(listOf("вопрос1", "вопрос2"), fakeRepository.askCalls.map { it.first })

                gate2.complete(Unit)
                runCurrent()
                assertFalse(viewModel.state.value.isLoading)

                // The user turn read the result; no stale automatic reaction fires afterwards.
                now += CrowdAutoTurn.DEBOUNCE_MS
                advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS * 2)
                runCurrent()
                assertEquals(2, fakeRepository.askCalls.size)
            } finally {
                collector.cancel()
                viewModel.viewModelScope.cancel()
            }
        }
    }

    @Test
    fun `turning the mode off during a busy turn drops the deferred reaction`() {
        fakeRepository.setCrowdSettings(CrowdSettings(enabled = true))
        runCrowdTest { viewModel ->
            fakeRepository.setCrowdTasks(listOf(task("t1", CrowdTaskStatus.RUNNING, startedAt = now)))
            runCurrent()

            val gate = CompletableDeferred<Unit>()
            fakeRepository.askGate = gate
            viewModel.state.value.actions.ask("вопрос")
            runCurrent()

            fakeRepository.setCrowdTasks(listOf(task("t1", CrowdTaskStatus.COMPLETED, startedAt = now, finishedAt = now)))
            fakeRepository.enqueueCrowdResult(card("t1"))
            runCurrent()

            // kill switch while the user turn is still running
            fakeRepository.setCrowdSettings(CrowdSettings(enabled = false))
            runCurrent()

            gate.complete(Unit)
            runCurrent()
            now += CrowdAutoTurn.DEBOUNCE_MS
            advanceTimeBy(CrowdAutoTurn.DEBOUNCE_MS * 2)
            runCurrent()

            assertFalse(viewModel.state.value.crowdEnabled)
            assertEquals(1, fakeRepository.askCalls.size, "the kill switch cancels the deferred reaction")
        }
    }
}
