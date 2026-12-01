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
 * moment would race the result it is waiting for. An error swaps the send for a
 * retry: there is nothing to send, and the loop is paused.
 */
fun potsikVoiceButtons(phase: RecordingPhase): PotsikVoiceButtons = when (phase) {
    RecordingPhase.Calibrating,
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

    // Paused in the chat and then opened in the bubble: the plate is the same
    // session, and the bubble has no pause of its own — its buttons keep working
    // as they do while listening, and every one of them ends the pause.
    RecordingPhase.Paused -> PotsikVoiceButtons(
        visible = true,
        restart = true,
        keepText = true,
        cancel = true,
        send = true,
        retry = false,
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

/**
 * The bridge between the loop's transcript and the field's draft.
 *
 * The loop keeps its transcript after a session ends — the chat's composer is
 * where that text goes — so the overlay has two writers of the same phrase: a
 * bubble action, which moves it into the draft, and the overlay's `close`,
 * which folds whatever was recognised before the window goes away. Without a
 * memory of what has already been folded, the two write it twice, and a window
 * reopened on the same transcript folds it again.
 *
 * [onTranscript] is fed every transcript value; a blank one means the loop
 * cleared it for a new session, so a phrase said again is folded again.
 */
class PotsikVoiceFold {

    /** The phrase an action has already put into the draft, trimmed. */
    private var folded: String = ""

    /** The loop's transcript changed: an empty one starts the memory over. */
    fun onTranscript(transcript: String) {
        if (transcript.isBlank()) folded = ""
    }

    /** [transcript] has just been put into the draft by an action. */
    fun folded(transcript: String) {
        folded = transcript.trim()
    }

    /** What [PotsikCloudOverlay.close] still has to fold, or null when it is already there. */
    fun remainder(transcript: String): String? {
        val said = transcript.trim()
        return said.takeIf { it.isNotEmpty() && it != folded }
    }
}
