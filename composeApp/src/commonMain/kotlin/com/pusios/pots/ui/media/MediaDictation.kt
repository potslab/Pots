package com.pusios.pots.ui.media

import androidx.compose.runtime.Stable
import com.pusios.pots.handsfree.ManualDictationController
import com.pusios.pots.handsfree.ManualDictationState
import com.pusios.pots.handsfree.ManualPhase
import com.pusios.pots.handsfree.SpeechToText
import com.pusios.pots.handsfree.SpeechToTextError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** UI state of the media prompt voice input: listening phase, live transcript and failure. */
data class MediaDictationUiState(
    val phase: ManualPhase = ManualPhase.Idle,
    val transcript: String = "",
    val level: Float = 0f,
    val error: SpeechToTextError? = null,
) {
    /** True while the microphone session is open (the button shows «stop»). */
    val isListening: Boolean
        get() = phase == ManualPhase.Listening || phase == ManualPhase.SpeechDetected || phase == ManualPhase.Calibrating
}

/**
 * Voice input for the media studio prompt field.
 *
 * One manual dictation session ([ManualDictationController], no auto-stop, no
 * auto-send): the recognised text is written into the prompt draft on every
 * partial and final update, a second tap stops and keeps the text, cancel
 * restores the draft as it was before the session started.
 *
 * Insertion goes to the END of the draft, separated by a space: the dock and
 * the sheet edit plain `String` drafts (no cursor offset is tracked across
 * both forms), so appending is the one insertion point that never destroys
 * what the user already typed. Partial updates replace the previously
 * dictated tail instead of duplicating it: every update is rebuilt from the
 * draft snapshot taken when the session started.
 *
 * [speechToText] is the recognizer for the active engine/model from settings
 * (`createSessionRoutedSpeechToText`); null on platforms without one, where
 * the mic button stays hidden ([isSupported]).
 */
@Stable
class MediaDictationController(
    private val scope: CoroutineScope,
    private val speechToText: SpeechToText?,
) {
    private val manual = ManualDictationController(scope, speechToText)

    private val _state = MutableStateFlow(MediaDictationUiState())
    val state: StateFlow<MediaDictationUiState> = _state.asStateFlow()

    /** False on platforms with no recognizer at all: the mic button is not shown. */
    val isSupported: Boolean get() = speechToText != null

    private var baseDraft = ""
    private var applyDraft: ((String) -> Unit)? = null
    private var collectJob: Job? = null
    private var session = 0
    private var finalizing = false

    /** Starts a session; partial/final text lands in [onDraft] after [draft] (see class docs). */
    fun start(draft: String, onDraft: (String) -> Unit) {
        if (_state.value.isListening) return
        val stt = speechToText
        if (stt == null || !stt.isAvailable) {
            _state.value = MediaDictationUiState(error = SpeechToTextError.Unavailable)
            return
        }
        val id = ++session
        baseDraft = draft
        applyDraft = onDraft
        finalizing = false
        collectJob?.cancel()
        _state.value = MediaDictationUiState(phase = ManualPhase.Listening)
        manual.startManual()
        collectJob = scope.launch {
            manual.state.collect { manualState -> if (id == session) onManual(manualState) }
        }
    }

    /**
     * Second tap: stops the microphone and keeps what was recognised. An engine
     * that finalises asynchronously still lands through [onManual] (`Idle` with
     * a fresh transcript) and replaces the tail with the final text.
     */
    fun stop() {
        if (!_state.value.isListening) return
        val text = manual.stopAndKeep()
        finalizing = true
        _state.value = MediaDictationUiState(phase = ManualPhase.Idle, transcript = text)
        applyDraft?.invoke(appendTranscript(baseDraft, text))
    }

    /** Explicit cancel (cancel button, screen leave, mode switch): restores the pre-session draft. */
    fun cancel() {
        val wasListening = _state.value.isListening
        session++
        finalizing = false
        collectJob?.cancel()
        collectJob = null
        runCatching { manual.cancel() }
        if (wasListening) applyDraft?.invoke(baseDraft)
        _state.value = MediaDictationUiState()
    }

    /** The microphone permission was refused: nothing started, the user is told why. */
    fun onPermissionDenied() {
        _state.value = MediaDictationUiState(error = SpeechToTextError.PermissionDenied)
    }

    fun clearError() {
        if (_state.value.error != null) _state.value = _state.value.copy(error = null)
    }

    private fun onManual(manualState: ManualDictationState) {
        when (manualState.phase) {
            ManualPhase.Listening, ManualPhase.SpeechDetected, ManualPhase.Calibrating -> {
                _state.value = MediaDictationUiState(
                    phase = manualState.phase,
                    transcript = manualState.transcript,
                    level = manualState.level,
                )
                applyDraft?.invoke(appendTranscript(baseDraft, manualState.transcript))
            }

            ManualPhase.Idle -> {
                // stopAndKeep() sets Idle immediately; a late async final still arrives here.
                if (finalizing && manualState.transcript.isNotBlank()) {
                    _state.value = _state.value.copy(transcript = manualState.transcript)
                    applyDraft?.invoke(appendTranscript(baseDraft, manualState.transcript))
                }
            }

            ManualPhase.Error -> {
                val error = manualState.error ?: SpeechToTextError.Failed
                finalizing = false
                collectJob?.cancel()
                collectJob = null
                runCatching { manual.cancel() }
                applyDraft?.invoke(baseDraft)
                _state.value = MediaDictationUiState(error = error)
            }
        }
    }
}

/**
 * Puts the recognised [transcript] after [draft]: nothing the user typed is
 * replaced, spacing is added only when needed, an empty transcript is a no-op.
 */
internal fun appendTranscript(draft: String, transcript: String): String {
    val spoken = transcript.trim()
    if (spoken.isEmpty()) return draft
    if (draft.isEmpty()) return spoken
    val separator = if (draft.last().isWhitespace()) "" else " "
    return draft + separator + spoken
}
