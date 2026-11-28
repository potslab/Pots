package com.pusios.pots.ui.potsik

import com.pusios.pots.handsfree.RecordingPhase
import com.pusios.pots.handsfree.joinDictation

// The voice bubble's rules, kept pure.
//
// The bubble has four actions the pill never had — «Начать заново», «Вставить в
// поле без отправки», «Отмена» and «Отправить» — and the one thing that must be
// provable without a device is that two of them send nothing. So what each
// action does is decided here, in a function a test can call, and the overlay
// only carries it out.

/** The bubble's four actions, plus the retry an error adds in place of the send. */
enum class PotsikVoiceAction { Restart, KeepText, Cancel, Send, Retry }

/**
 * Which of the bubble's actions are live, and whether the row exists at all.
 *
 * [visible] is false in [RecordingPhase.Sending]: the transcript is already on
 * its way, and a second command would race the turn that is leaving. The other
 * phases keep the row so the plate does not change height under the finger.
 */
data class PotsikVoiceButtons(
    val visible: Boolean,
    val restart: Boolean,
    val keepText: Boolean,
    val cancel: Boolean,
    val send: Boolean,
    val retry: Boolean,
)

/**
 * The button set of a phase.
 *
 * Listening and speech take every action. Finalising is the engine producing the
 * result: the buttons stay on screen, disabled, because a command during that
 * moment would race the result it is waiting for. An error replaces [Повторить]
 * for [Отправить] — there is nothing to send, and the loop is paused.
 */
fun potsikVoiceButtons(phase: RecordingPhase): PotsikVoiceButtons = when (phase) {
    RecordingPhase.Listening,
    RecordingPhase.SpeechDetected,
    -> PotsikVoiceButtons(
        visible = true,
        restart = true,
        keepText = true,
        cancel = true,
        send = true,
        retry = false,
    )

    RecordingPhase.Finalising -> PotsikVoiceButtons(
        visible = true,
        restart = false,
        keepText = false,
        cancel = false,
        send = false,
        retry = false,
    )

    RecordingPhase.Sending -> PotsikVoiceButtons(
        visible = false,
        restart = false,
        keepText = false,
        cancel = false,
        send = false,
        retry = false,
    )

    RecordingPhase.Error -> PotsikVoiceButtons(
        visible = true,
        restart = true,
        keepText = true,
        cancel = true,
        send = false,
        retry = true,
    )
}

/** What one tap on the bubble does to the voice loop and to the cloud. */
sealed interface PotsikVoiceOutcome {

    /** Nothing at all: the action has nothing to act on. */
    data object Nothing : PotsikVoiceOutcome

    /** Drops this session and opens a new one; nothing is sent. */
    data object Restart : PotsikVoiceOutcome

    /**
     * The loop stops and the recognised text moves into the field's draft, which
     * then opens: the user edits and sends when they decide to. [text] is null
     * when there is nothing recognised, so the draft is left alone.
     */
    data class KeepText(val text: String?) : PotsikVoiceOutcome

    /**
     * The loop stops and the cloud goes back to the menu. The text is not thrown
     * away: it lands in the field's draft, so «ничего не терять» holds even for
     * the action that cancels.
     */
    data class Cancel(val text: String?) : PotsikVoiceOutcome

    /** The loop stops and [text] is submitted at once. */
    data class Send(val text: String) : PotsikVoiceOutcome

    /** The loop was paused by an error: ask again. */
    data object Retry : PotsikVoiceOutcome
}

/**
 * The outcome of an action.
 *
 * [draft] is what the field already held, so a phrase said over a typed draft
 * keeps both, exactly as the voice loop's own submit does ([joinDictation]).
 * Sending with nothing recognised is [PotsikVoiceOutcome.Nothing] — not an empty
 * message, and not a stop: the microphone keeps listening.
 */
fun potsikVoiceOutcome(
    action: PotsikVoiceAction,
    transcript: String,
    draft: String,
): PotsikVoiceOutcome {
    val said = transcript.trim()
    val joined = joinDictation(draft, said)
    return when (action) {
        PotsikVoiceAction.Restart -> PotsikVoiceOutcome.Restart

        PotsikVoiceAction.KeepText -> PotsikVoiceOutcome.KeepText(joined.takeIf { said.isNotEmpty() })

        PotsikVoiceAction.Cancel -> PotsikVoiceOutcome.Cancel(joined.takeIf { said.isNotEmpty() })

        PotsikVoiceAction.Send -> if (said.isEmpty()) {
            PotsikVoiceOutcome.Nothing
        } else {
            PotsikVoiceOutcome.Send(joined)
        }

        PotsikVoiceAction.Retry -> PotsikVoiceOutcome.Retry
    }
}
