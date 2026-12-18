package com.pusios.pots.ui.chat

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Who reads an answer aloud.
 *
 * The companion (CoPots) dialogue submits its turn through the same repository,
 * so the cube's answer lands in the phone's chat history. The chat screen used to
 * read every finished reply itself, which made the cube and the phone speak the
 * same answer at once. A reply produced by the companion dialogue carries its
 * origin and the local voice ignores it; whether a local reply is actually spoken
 * is decided by the owner's setting in [LocalSpeechEffect], not by this seam.
 */
class LocalSpeechRoutingTest {

    private fun assistant(content: String = "Ответ", companion: Boolean = false) = History(
        role = History.Role.ASSISTANT,
        content = content,
        spokenOnCompanion = companion,
    )

    @Test
    fun `a companion reply is never read on the phone`() {
        assertNull(listOf(assistant(companion = true)).localSpeechReply(turnFinished = true))
    }

    @Test
    fun `a plain reply stays readable on the phone`() {
        val reply = assistant()

        assertSame(reply, listOf(reply).localSpeechReply(turnFinished = true))
    }

    @Test
    fun `the origin of a reply is untouched by the local route`() {
        val reply = assistant(companion = true)

        // The companion keeps its own voice switch: the origin only decides that the
        // phone stays silent, never that the cube stops.
        listOf(reply).localSpeechReply(turnFinished = true)
        assertTrue(reply.spokenOnCompanion)
    }

    @Test
    fun `an unfinished turn is never read`() {
        assertNull(listOf(assistant()).localSpeechReply(turnFinished = false))
    }

    @Test
    fun `a tool-call request is never read`() {
        val request = History(
            role = History.Role.ASSISTANT,
            content = "",
            toolCalls = kotlinx.collections.immutable.persistentListOf(
                ToolCallInfo(id = "call", name = "search", arguments = "{}"),
            ),
        )

        assertNull(listOf(request).localSpeechReply(turnFinished = true))
    }

    @Test
    fun `history offers the local speech control only for locally spoken replies`() {
        assertFalse(assistant(companion = true).hasLocalSpeechControl())
        assertTrue(assistant().hasLocalSpeechControl())
    }

    @Test
    fun `the hands-free loop still receives the final reply of a turn`() {
        val reply = assistant()

        assertSame(reply, listOf(reply).finalSpokenReply(turnFinished = true))
    }
}
