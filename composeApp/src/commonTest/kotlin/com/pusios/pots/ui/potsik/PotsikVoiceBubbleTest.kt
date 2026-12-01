package com.pusios.pots.ui.potsik

import com.pusios.pots.handsfree.RecordingPhase
import com.pusios.pots.handsfree.joinDictation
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
        // Calibration is part of listening as far as the user is concerned: the
        // microphone is open and every action must work from the first frame.
        for (phase in listOf(RecordingPhase.Calibrating, RecordingPhase.Listening, RecordingPhase.SpeechDetected)) {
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

    @Test
    fun `a paused session keeps its actions`() {
        // Paused in the chat and then shown in the bubble: the plate is the same
        // session, and every action there ends the pause by acting on the text.
        val buttons = potsikVoiceButtons(RecordingPhase.Paused)
        assertTrue(buttons.visible)
        assertTrue(buttons.restart && buttons.keepText && buttons.cancel && buttons.send)
        assertFalse(buttons.retry)
    }

    // ---- the overlay's two writers of one phrase -----------------------------

    /**
     * The overlay in miniature: a bubble action moves the phrase into the draft,
     * and then the window closes, folding whatever the loop still holds. The loop
     * keeps its transcript after a session ends, so these two paths write the
     * same phrase — the chain, not each piece alone, is what has to hold.
     */
    private class Overlay {
        val fold = PotsikVoiceFold()
        var transcript = ""
        var draft = ""

        fun say(partial: String) {
            transcript = partial
            fold.onTranscript(partial)
        }

        fun action(action: PotsikVoiceAction) {
            when (val outcome = potsikVoiceOutcome(action, transcript, draft)) {
                is PotsikVoiceOutcome.KeepText -> {
                    outcome.text?.let { draft = it }
                    fold.folded(transcript)
                }

                is PotsikVoiceOutcome.Cancel -> {
                    outcome.text?.let { draft = it }
                    fold.folded(transcript)
                }

                is PotsikVoiceOutcome.Send -> {
                    // The controller clears the transcript as it submits.
                    draft = outcome.text
                    transcript = ""
                    fold.onTranscript("")
                }

                PotsikVoiceOutcome.Restart -> {
                    transcript = ""
                    fold.onTranscript("")
                }

                PotsikVoiceOutcome.Nothing, PotsikVoiceOutcome.Retry -> Unit
            }
        }

        fun close() {
            fold.remainder(transcript)?.let { draft = joinDictation(draft, it) }
        }
    }

    @Test
    fun `keep text then close puts the phrase in the draft once`() {
        val overlay = Overlay().apply { say("привет") }
        overlay.action(PotsikVoiceAction.KeepText)
        overlay.close()
        assertEquals("привет", overlay.draft)
    }

    @Test
    fun `cancel then close puts the phrase in the draft once`() {
        val overlay = Overlay().apply { say("пока") }
        overlay.action(PotsikVoiceAction.Cancel)
        overlay.close()
        assertEquals("пока", overlay.draft)
    }

    @Test
    fun `a window reopened on the same transcript does not fold it again`() {
        val overlay = Overlay().apply { say("привет") }
        overlay.action(PotsikVoiceAction.KeepText)
        overlay.close()
        // The same object serves the next opening of the cloud: the loop's
        // transcript is still «привет», and it is already in the draft.
        overlay.close()
        assertEquals("привет", overlay.draft)
    }

    @Test
    fun `a plain close still folds what was recognised`() {
        // No action at all: the window goes down while the phrase is unsent.
        val overlay = Overlay().apply { say("привет") }
        overlay.close()
        assertEquals("привет", overlay.draft)
    }

    @Test
    fun `a phrase said again in a new session is folded again`() {
        val overlay = Overlay().apply { say("привет") }
        overlay.action(PotsikVoiceAction.KeepText)
        overlay.close()
        // A new session clears the transcript before it hears anything.
        overlay.say("")
        overlay.say("привет")
        overlay.close()
        assertEquals("привет привет", overlay.draft)
    }

    @Test
    fun `send leaves nothing for close to fold`() {
        val overlay = Overlay().apply { say("привет") }
        overlay.action(PotsikVoiceAction.Send)
        overlay.close()
        assertEquals("привет", overlay.draft)
    }

    @Test
    fun `a phrase said over a typed draft is folded onto it once`() {
        val overlay = Overlay().apply {
            draft = "заметка"
            say("привет")
        }
        overlay.action(PotsikVoiceAction.KeepText)
        overlay.close()
        assertEquals("заметка привет", overlay.draft)
    }
}
