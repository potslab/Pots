package com.pusios.pots.ui.potsik

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/*
 * One screenshot request: the frame in hand, the bubble it is in, and the text
 * the user has written for it.
 *
 * «Экран» no longer sends the frame at once. The frame lands in a bubble over
 * Потсик with four icon actions — cancel, text, voice, send — and the request
 * is the user's to send. Everything that decides what each action means lives
 * here, where it can be tested without a device; the overlay only carries the
 * decisions out (writes the PNG, starts the microphone, asks the chat).
 */

/** Where the screenshot request is right now. */
enum class PotsikShotStep {
    /** No frame in hand. */
    None,

    /** The bubble over Потсик: the preview and the four icon actions. Nothing is sent. */
    Preview,

    /** The text field, with the frame already attached. */
    Text,

    /** Dictation of a caption for the frame. */
    Voice,
}

/** The request's state: the frame, the step, and the draft typed for it. */
data class PotsikShotFlowState(
    val step: PotsikShotStep = PotsikShotStep.None,
    val shot: PotsikShot? = null,
    val draft: String = "",
) {
    val hasShot: Boolean get() = shot != null
}

/** What a request decided to ask. */
sealed interface PotsikShotAction {
    /** Nothing is asked: no frame, wrong step, or an empty question. */
    data object Nothing : PotsikShotAction

    /** Ask [question] about the frame in hand. */
    data class Ask(val question: String) : PotsikShotAction
}

/**
 * The state machine of the screenshot bubble.
 *
 * The four actions of the bubble are the only way a request moves forward:
 *
 * 1. [cancel] drops the frame and the draft, back to no request;
 * 2. [openText] opens the field with the frame attached, keeping the draft;
 * 3. [startVoice] opens dictation for a caption, the frame stays in hand;
 * 4. [askBare] sends the frame with the default caption ([potsikScreenshotCaption]).
 *
 * Text and voice go through [askText] and [askVoice]; both send with the frame.
 * A capture never asks anything by itself: [captured] only opens the bubble.
 */
class PotsikShotFlow {

    private val _state = MutableStateFlow(PotsikShotFlowState())
    val state: StateFlow<PotsikShotFlowState> = _state.asStateFlow()

    /**
     * A frame was captured: the bubble opens and waits for one of its four
     * actions. A newer frame replaces the one in hand; the draft is kept, so
     * something typed before the capture is not lost.
     */
    fun captured(shot: PotsikShot) {
        _state.value = _state.value.copy(step = PotsikShotStep.Preview, shot = shot)
    }

    /** The typed text changed. */
    fun editDraft(text: String) {
        _state.value = _state.value.copy(draft = text)
    }

    /** #1 cancel: the frame and the draft are dropped. Nothing is sent. */
    fun cancel() {
        _state.value = PotsikShotFlowState()
    }

    /** #2 text: the field opens with the frame attached; the draft it already has is kept. */
    fun openText(): Boolean = moveTo(PotsikShotStep.Text)

    /**
     * The field closed without asking: back to the bubble while the frame is
     * still in hand; no frame → no request.
     */
    fun closeText(): PotsikShotStep {
        val current = _state.value
        return if (current.hasShot) {
            _state.value = current.copy(step = PotsikShotStep.Preview)
            PotsikShotStep.Preview
        } else {
            _state.value = PotsikShotFlowState()
            PotsikShotStep.None
        }
    }

    /** #3 voice: dictation for a caption; the frame stays in hand. */
    fun startVoice(): Boolean = moveTo(PotsikShotStep.Voice)

    /** Dictation ended without asking: the frame is still in hand, back to the bubble. */
    fun stopVoice(): PotsikShotStep = closeText()

    /** The dictation's text folds into the field, which opens for editing. */
    fun voiceToText(text: String? = null): Boolean {
        val current = _state.value
        if (!current.hasShot) return false
        _state.value = current.copy(step = PotsikShotStep.Text, draft = text ?: current.draft)
        return true
    }

    /** #4 send bare: the default caption the vision path always used. */
    fun askBare(caption: String): PotsikShotAction = ask(caption, PotsikShotStep.Preview)

    /** #2 the typed question about the frame. */
    fun askText(): PotsikShotAction = ask(_state.value.draft, PotsikShotStep.Text)

    /** #3 the dictated question about the frame (also when dictation started in the field). */
    fun askVoice(spoken: String): PotsikShotAction {
        val step = _state.value.step
        if (step != PotsikShotStep.Voice && step != PotsikShotStep.Text) return PotsikShotAction.Nothing
        return ask(spoken, step)
    }

    /**
     * The question left the device: the request is over, the frame is spent.
     * A newer frame taken while the question was on its way is not cleared.
     */
    fun sent(shot: PotsikShot?) {
        val current = _state.value
        if (shot != null && current.shot != null && current.shot !== shot) return
        _state.value = PotsikShotFlowState()
    }

    /** The ask failed before leaving (the PNG could not be written): the frame stays for a retry. */
    fun failed() = Unit

    /** The frame is gone without a question (the cloud closed, the mode ended). */
    fun dropped() {
        _state.value = PotsikShotFlowState()
    }

    private fun moveTo(step: PotsikShotStep): Boolean {
        val current = _state.value
        if (!current.hasShot) return false
        _state.value = current.copy(step = step)
        return true
    }

    private fun ask(text: String, step: PotsikShotStep): PotsikShotAction {
        val current = _state.value
        if (!current.hasShot || current.step != step) return PotsikShotAction.Nothing
        val question = text.trim()
        if (question.isEmpty()) return PotsikShotAction.Nothing
        return PotsikShotAction.Ask(question)
    }
}
