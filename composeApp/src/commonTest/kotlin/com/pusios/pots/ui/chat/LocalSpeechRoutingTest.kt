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
 * origin, and the local voice must ignore it — the local setting stays untouched
 * and still governs every reply that did not come from the cube.
 */
class LocalSpeechRoutingTest {

    private fun assistant(content: String = "Ответ", companion: Boolean = false) = History(
        role = History.Role.ASSISTANT,
        content = content,
        spokenOnCompanion = companion,
    )

    @Test
    fun `a companion reply is never read on the phone while read-aloud is on`() {
        val reply = assistant(companion = true)

        assertNull(listOf(reply).localSpeechReply(turnFinished = true, localSpeechEnabled = true))
    }

    @Test
    fun `a plain reply is still read while the setting is on`() {
        val reply = assistant()

        assertSame(reply, listOf(reply).localSpeechReply(turnFinished = true, localSpeechEnabled = true))
    }

    @Test
    fun `the setting still silences a plain reply`() {
        assertNull(listOf(assistant()).localSpeechReply(turnFinished = true, localSpeechEnabled = false))
    }

    @Test
    fun `turning local speech off does not change the reply origin`() {
        val reply = assistant(companion = true)

        // The companion keeps its own voice switch: the local setting only
        // decides the local route, never the reply's origin.
        listOf(reply).localSpeechReply(turnFinished = true, localSpeechEnabled = false)
        assertTrue(reply.spokenOnCompanion)
    }

    @Test
    fun `an unfinished turn is never read`() {
        assertNull(listOf(assistant()).localSpeechReply(turnFinished = false, localSpeechEnabled = true))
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
