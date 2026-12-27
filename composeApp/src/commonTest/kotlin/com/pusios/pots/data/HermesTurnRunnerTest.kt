// The runner that writes a backend turn into chat rows, pinned by behaviour: what a finished turn
// keeps, what a dead turn removes, when the approval dialog appears and disappears, and which text
// a regenerate posts. The fake backend makes the runner reachable without RemoteDataRepository's
// 22 collaborators.

package com.pusios.pots.data

import com.pusios.pots.ui.chat.History
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HermesTurnRunnerTest {

    @Test
    fun `a finished turn keeps its tool row and writes the answer with its reasoning`() = runTest {
        val harness = Harness()
        val backend = FakeBackend(
            listOf(
                BackendEvent.Reasoning("думаю"),
                BackendEvent.ToolCall("shell", "ls", ToolPhase.STARTED),
                BackendEvent.ToolCall("shell", "a.txt", ToolPhase.COMPLETED),
                BackendEvent.Text("При", "msg_1"),
                BackendEvent.Text("вет", "msg_1"),
                BackendEvent.Finished(FinishStatus.COMPLETED, "Привет"),
            ),
        )

        harness.runner(backend).run("привет", listOf("data:image/jpeg;base64,AAA"))

        assertEquals("привет", backend.sent)
        assertEquals(listOf("data:image/jpeg;base64,AAA"), backend.sentImages)
        val rows = harness.rows.value
        // The settled tool row stays: it is already part of the saved conversation, and a live chat
        // that drops it shows a conversation a reload from storage disagrees with.
        assertEquals(listOf(History.Role.ASSISTANT, History.Role.TOOL), rows.map { it.role })
        assertEquals("a.txt", rows[1].content)
        assertEquals("shell", rows[1].toolName)
        assertEquals("Привет", rows[0].content)
        assertEquals("думаю", rows[0].reasoningContent)
        assertEquals(1, harness.saves)
    }

    @Test
    fun `a turn that dies leaves no tool row and no empty bubble`() = runTest {
        val harness = Harness()
        var failure: BackendChatException? = null

        try {
            harness.runner(
                FakeBackend(
                    listOf(
                        BackendEvent.ToolCall("shell", "ls", ToolPhase.STARTED),
                        BackendEvent.ToolCall("shell", "a.txt", ToolPhase.COMPLETED),
                        BackendEvent.Failed(BackendError.STREAM_BROKEN),
                    ),
                ),
            ).run("привет")
        } catch (e: BackendChatException) {
            failure = e
        }

        assertEquals(BackendError.STREAM_BROKEN, failure?.error)
        assertTrue(harness.rows.value.isEmpty(), "rows were: ${harness.rows.value}")
        assertEquals(0, harness.saves)
    }

    @Test
    fun `a tool that never finished leaves no spinner when the turn completes`() = runTest {
        val harness = Harness()

        harness.runner(
            FakeBackend(
                listOf(
                    BackendEvent.ToolCall("shell", "ls", ToolPhase.STARTED),
                    BackendEvent.Finished(FinishStatus.COMPLETED, "готово"),
                ),
            ),
        ).run("привет")

        val rows = harness.rows.value
        assertEquals(listOf(History.Role.ASSISTANT), rows.map { it.role })
        assertEquals("готово", rows.single().content)
    }

    @Test
    fun `an approval request surfaces and is cleared when the turn ends`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val harness = Harness()
        val backend = object : AgentChatBackend {
            override suspend fun send(message: String, images: List<String>): Flow<BackendEvent> = flow {
                emit(BackendEvent.ApprovalRequest("prompt_1", "rm -rf build", "опасно", listOf("once", "deny")))
                gate.await()
                emit(BackendEvent.Finished(FinishStatus.COMPLETED, "готово"))
            }

            override suspend fun approve(requestId: String, choice: String): Boolean = true

            override suspend fun cancel() = Unit
        }

        val turn = launch { harness.runner(backend).run("удали build") }
        testScheduler.advanceUntilIdle()

        val pending = harness.approval.value
        assertEquals("prompt_1", pending?.requestId)
        assertEquals("rm -rf build", pending?.command)
        assertEquals(listOf("once", "deny"), pending?.choices)

        gate.complete(Unit)
        turn.join()

        assertNull(harness.approval.value)
        assertEquals("готово", harness.rows.value.single().content)
    }

    @Test
    fun `a null question resends the last user turn and an empty chat has nothing to send`() {
        val history = listOf(
            History(role = History.Role.USER, content = "первый"),
            History(role = History.Role.ASSISTANT, content = "ответ"),
            History(role = History.Role.USER, content = "второй"),
        )

        assertEquals("второй", hermesTurnMessage(null, history))
        assertEquals("явный", hermesTurnMessage("явный", history))
        assertNull(hermesTurnMessage(null, listOf(History(role = History.Role.ASSISTANT, content = "ответ"))))
        assertNull(hermesTurnMessage(null, emptyList()))
    }

    @Test
    fun `regenerate skips a camera observation when finding the user question`() {
        // Camera observations are stored as USER rows; a regenerate must resend the question
        // the user actually asked, not the frame note appended after it.
        val history = listOf(
            History(role = History.Role.USER, content = "что на фото?"),
            History(role = History.Role.ASSISTANT, content = "не вижу"),
            History(role = History.Role.USER, content = "[camera observation] Live camera frame frame-1"),
        )

        assertEquals("что на фото?", hermesTurnMessage(null, history))
    }

    /**
     * The companion dialogue submits its turn through this same runner, and the
     * cube voices the answer. The rows are stamped at creation, so the chat
     * effect can never observe an answer of that turn as a local one — not even
     * on the first streaming frame.
     */
    @Test
    fun `the runner stamps every answer row as spoken on the companion`() = runTest {
        val harness = Harness()

        harness.runner(
            FakeBackend(
                listOf(
                    BackendEvent.Text("При", "msg_1"),
                    BackendEvent.Text("вет", "msg_1"),
                    BackendEvent.Finished(FinishStatus.COMPLETED, "Привет"),
                ),
            ),
            spokenOnCompanion = true,
        ).run("привет")

        val answer = harness.rows.value.single { it.role == History.Role.ASSISTANT }
        assertTrue(answer.spokenOnCompanion, "row was: $answer")
        assertTrue(harness.rows.value.all { it.role == History.Role.ASSISTANT || !it.spokenOnCompanion })
    }

    @Test
    fun `a turn of the phone itself is not stamped as spoken on the companion`() = runTest {
        val harness = Harness()

        harness.runner(
            FakeBackend(
                listOf(
                    BackendEvent.Text("Привет", "msg_1"),
                    BackendEvent.Finished(FinishStatus.COMPLETED, "Привет"),
                ),
            ),
        ).run("привет")

        assertFalse(harness.rows.value.single { it.role == History.Role.ASSISTANT }.spokenOnCompanion)
    }

    private class Harness {
        val rows = MutableStateFlow<List<History>>(emptyList())
        val approval = MutableStateFlow<BackendApprovalRequest?>(null)
        var saves = 0

        fun runner(
            backend: AgentChatBackend,
            spokenOnCompanion: Boolean = false,
        ) = HermesTurnRunner(
            backend = backend,
            rows = rows,
            pendingApproval = approval,
            saveConversation = { saves++ },
            spokenOnCompanion = spokenOnCompanion,
        )
    }

    private class FakeBackend(private val events: List<BackendEvent>) : AgentChatBackend {
        var sent: String? = null
        var sentImages: List<String> = emptyList()

        override suspend fun send(message: String, images: List<String>): Flow<BackendEvent> = flow {
            sent = message
            sentImages = images
            events.forEach { emit(it) }
        }

        override suspend fun approve(requestId: String, choice: String): Boolean = true

        override suspend fun cancel() = Unit
    }
}
