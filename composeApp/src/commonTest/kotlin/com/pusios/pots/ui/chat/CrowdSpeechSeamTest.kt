package com.pusios.pots.ui.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Hands-Free and «Толпа» meet at one seam: which history row is the answer the chat reads out.
 * A sub-agent's result is data, never assistant words, so it must not be spoken as a reply —
 * the main agent's own reaction is what the owner hears.
 */
class CrowdSpeechSeamTest {

    private val ack = History(role = History.Role.ASSISTANT, content = "Запустил, скажу как будет готово")
    private val resultRow = History(
        role = History.Role.SUBAGENT_RESULT,
        content = "subagent_result\ntask_id: t1\ntitle: отчёт\nstatus: completed\n---\nитог",
    )
    private val followUp = History(role = History.Role.ASSISTANT, content = "Готово: три пункта")

    @Test
    fun `a sub-agent result is never read out as the assistant's reply`() {
        val history = listOf(History(role = History.Role.USER, content = "собери отчёт"), ack, resultRow)
        // the turn is finished and the last assistant row is the quick acknowledgement
        assertEquals(ack.content, history.finalSpokenReply(turnFinished = true)?.content)
    }

    @Test
    fun `after the automatic main turn the reaction is what the owner hears`() {
        val history = listOf(
            History(role = History.Role.USER, content = "собери отчёт"),
            ack,
            resultRow,
            followUp,
        )
        assertEquals(followUp.content, history.finalSpokenReply(turnFinished = true)?.content)
    }

    @Test
    fun `nothing is spoken while the main agent is still answering`() {
        val history = listOf(History(role = History.Role.USER, content = "собери отчёт"), ack, resultRow)
        assertNull(history.finalSpokenReply(turnFinished = false))
    }
}
