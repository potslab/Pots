// The ADB confirmation dialog's chat half: the view model follows AdbGate.pending and hands the
// owner's answer back to the gate, so a gated tool waits for a real answer instead of timing out.

package com.pusios.pots.ui.chat

import com.pusios.pots.adb.AdbGate
import com.pusios.pots.data.TaskScheduler
import com.pusios.pots.testutil.FakeDataRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelAdbConfirmTest {

    private val testDispatcher = StandardTestDispatcher()
    private val unconfinedDispatcher = UnconfinedTestDispatcher()
    private lateinit var fakeRepository: FakeDataRepository

    @BeforeTest
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        fakeRepository = FakeDataRepository()
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(gate: AdbGate?): ChatViewModel = ChatViewModel(
        fakeRepository,
        TaskScheduler(fakeRepository, enabled = false),
        unconfinedDispatcher,
        adbGate = gate,
    )

    /**
     * `ChatViewModel.state` is a `stateIn(WhileSubscribed)` view, so a collector has to be active
     * for _state updates to reach it — just like the chat screen collecting it in the app.
     * `runCurrent` is used instead of `advanceUntilIdle`: the latter would run the gate's 120 s
     * timeout and turn the still-unanswered request into a refusal.
     */
    private suspend fun kotlinx.coroutines.CoroutineScope.collectingState(viewModel: ChatViewModel): Job = launch(testDispatcher) { viewModel.state.collect { } }

    @Test
    fun `an adb confirmation reaches the chat and the allow answer goes back to the gate`() = runTest {
        val gate = AdbGate()
        val viewModel = createViewModel(gate)
        val collector = collectingState(viewModel)
        testDispatcher.scheduler.runCurrent()

        val call = async(testDispatcher) { gate.confirm("adb_shell", "Run on TV: settings put global x 1") }
        testDispatcher.scheduler.runCurrent()

        val request = assertNotNull(viewModel.state.value.pendingAdbConfirm, "the dialog must follow the gate")
        assertEquals("adb_shell", request.tool)
        assertTrue(request.summary.contains("settings put"))

        viewModel.state.value.actions.respondAdbConfirm(request.id, true)
        testDispatcher.scheduler.runCurrent()

        assertTrue(call.await(), "Allow must reach the waiting tool")
        assertNull(viewModel.state.value.pendingAdbConfirm)
        collector.cancel()
    }

    @Test
    fun `a denied adb confirmation releases the tool immediately`() = runTest {
        val gate = AdbGate()
        val viewModel = createViewModel(gate)
        val collector = collectingState(viewModel)
        testDispatcher.scheduler.runCurrent()

        val call = async(testDispatcher) { gate.confirm("adb_uninstall", "Uninstall com.example.app") }
        testDispatcher.scheduler.runCurrent()

        val request = assertNotNull(viewModel.state.value.pendingAdbConfirm)
        viewModel.state.value.actions.respondAdbConfirm(request.id, false)
        testDispatcher.scheduler.runCurrent()

        assertFalse(call.await(), "Deny must answer the tool at once, not after the 120 s window")
        assertNull(viewModel.state.value.pendingAdbConfirm)
        collector.cancel()
    }

    @Test
    fun `without a gate no adb dialog appears`() = runTest {
        val viewModel = createViewModel(null)
        val collector = collectingState(viewModel)
        testDispatcher.scheduler.runCurrent()

        assertNull(viewModel.state.value.pendingAdbConfirm)
        collector.cancel()
    }
}
