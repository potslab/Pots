package com.pusios.pots.ui.potsik

import com.pusios.pots.handsfree.RecordingPhase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The voice bubble's two rules that must hold without a device.
 *
 * The bubble has four actions and only one of them may send. «Отмена» and
 * «Вставить в поле без отправки» both end the session, and both must leave the
 * recognised phrase in the field's draft instead of putting it on the wire — a
 * cancel that sends is the worst kind of bug, because the user's next action is
 * usually to say the phrase again and get two messages.
 */
class PotsikVoiceBubbleTest {

    @Test
    fun `cancel never sends and keeps the phrase in the draft`() {
        val outcome = potsikVoiceOutcome(PotsikVoiceAction.Cancel, transcript = "привет", draft = "")
        assertTrue(outcome is PotsikVoiceOutcome.Cancel, "was $outcome")
        assertEquals("привет", (outcome as PotsikVoiceOutcome.Cancel).text)
    }

    @Test
    fun `keep text never sends and opens the field`() {
        val outcome = potsikVoiceOutcome(PotsikVoiceAction.KeepText, transcript = "привет", draft = "")
        assertTrue(outcome is PotsikVoiceOutcome.KeepText, "was $outcome")
        assertEquals("привет", (outcome as PotsikVoiceOutcome.KeepText).text)
    }

    @Test
    fun `restart never sends`() {
        val outcome = potsikVoiceOutcome(PotsikVoiceAction.Restart, transcript = "привет", draft = "")
        assertEquals(PotsikVoiceOutcome.Restart, outcome)
    }

    @Test
    fun `retry never sends`() {
        val outcome = potsikVoiceOutcome(PotsikVoiceAction.Retry, transcript = "привет", draft = "")
        assertEquals(PotsikVoiceOutcome.Retry, outcome)
    }

    @Test
    fun `send submits the phrase at once`() {
        val outcome = potsikVoiceOutcome(PotsikVoiceAction.Send, transcript = "привет", draft = "")
        assertEquals(PotsikVoiceOutcome.Send("привет"), outcome)
    }

    @Test
    fun `send with nothing recognised does nothing at all`() {
        // Not an empty message, and not a stop: the microphone keeps listening.
        assertEquals(
            PotsikVoiceOutcome.Nothing,
            potsikVoiceOutcome(PotsikVoiceAction.Send, transcript = "   ", draft = "заметка"),
        )
    }

    @Test
    fun `a phrase said over a typed draft keeps both`() {
        // Same rule as the chat: the draft is the user's, the phrase is added.
        assertEquals(
            PotsikVoiceOutcome.Send("заметка привет"),
            potsikVoiceOutcome(PotsikVoiceAction.Send, transcript = "привет", draft = "заметка"),
        )
        assertEquals(
            "заметка привет",
            (potsikVoiceOutcome(PotsikVoiceAction.KeepText, transcript = "привет", draft = "заметка") as PotsikVoiceOutcome.KeepText).text,
        )
    }

    @Test
    fun `nothing recognised leaves the draft alone`() {
        // Null means «do not touch the field» — an empty cancel must not wipe
        // what was typed before the microphone was opened.
        assertNull((potsikVoiceOutcome(PotsikVoiceAction.Cancel, transcript = "", draft = "заметка") as PotsikVoiceOutcome.Cancel).text)
        assertNull((potsikVoiceOutcome(PotsikVoiceAction.KeepText, transcript = "", draft = "заметка") as PotsikVoiceOutcome.KeepText).text)
    }

    @Test
    fun `listening takes all four actions`() {
        for (phase in listOf(RecordingPhase.Listening, RecordingPhase.SpeechDetected)) {
            val buttons = potsikVoiceButtons(phase)
            assertTrue(buttons.visible, "$phase")
            assertTrue(buttons.restart && buttons.keepText && buttons.cancel && buttons.send, "$phase")
            assertFalse(buttons.retry, "$phase")
        }
    }

    @Test
    fun `finalising keeps the row but no action is live`() {
        val buttons = potsikVoiceButtons(RecordingPhase.Finalising)
        assertTrue(buttons.visible)
        assertFalse(buttons.restart || buttons.keepText || buttons.cancel || buttons.send || buttons.retry)
    }

    @Test
    fun `sending hides the row`() {
        val buttons = potsikVoiceButtons(RecordingPhase.Sending)
        assertFalse(buttons.visible)
        assertFalse(buttons.restart || buttons.keepText || buttons.cancel || buttons.send || buttons.retry)
    }

    @Test
    fun `an error offers the retry instead of the send`() {
        val buttons = potsikVoiceButtons(RecordingPhase.Error)
        assertTrue(buttons.visible)
        assertTrue(buttons.restart && buttons.keepText && buttons.cancel && buttons.retry)
        assertFalse(buttons.send)
    }
}
