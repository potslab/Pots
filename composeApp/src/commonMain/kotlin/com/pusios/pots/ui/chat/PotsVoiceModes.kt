package com.pusios.pots.ui.chat

/**
 * The three voice modes of the bottom platform. They share one microphone, so
 * only one mode can own it at a time.
 */
enum class PotsVoiceMode {
    Off,
    Dictation,
    HandsFree,
    Note,
}

/** What the UI has to do after a mode transition. */
sealed interface PotsVoiceEffect {
    /** Release the microphone before another mode opens it. */
    data object CloseMicrophone : PotsVoiceEffect

    /** Open the microphone for the selected mode. */
    data object OpenMicrophone : PotsVoiceEffect

    /** Dictation never sends: what was said stays in the composer for editing. */
    data object KeepDictationDraft : PotsVoiceEffect

    /** The voice-note backend lives on its own branch and is not wired here yet. */
    data object UnavailableNoteRecorder : PotsVoiceEffect
}

data class PotsVoiceState(
    val mode: PotsVoiceMode = PotsVoiceMode.Off,
    /** Text dictation left in the composer; editable and never auto-sent. */
    val dictationDraft: String = "",
    val noteDraft: String = "",
    val noteError: String? = null,
)

data class PotsVoiceTransition(
    val state: PotsVoiceState,
    val effects: List<PotsVoiceEffect>,
)

/** HandsFree sends one request after three seconds of silence following speech. */
const val POTS_HANDSFREE_SILENCE_MS = 3_000L

/**
 * Selecting a mode, or tapping the active one to switch it off.
 *
 * The previous mode always closes the microphone first — «микрофоном владеет
 * один режим». Leaving dictation keeps its text in the composer.
 */
fun potsVoiceSelect(
    state: PotsVoiceState,
    target: PotsVoiceMode,
    noteAvailable: Boolean,
): PotsVoiceTransition {
    if (target == PotsVoiceMode.Note && !noteAvailable) {
        return PotsVoiceTransition(state, listOf(PotsVoiceEffect.UnavailableNoteRecorder))
    }
    val closing = if (state.mode == PotsVoiceMode.Off) {
        emptyList()
    } else {
        buildList {
            add(PotsVoiceEffect.CloseMicrophone)
            if (state.mode == PotsVoiceMode.Dictation) add(PotsVoiceEffect.KeepDictationDraft)
        }
    }
    if (target == state.mode) {
        return PotsVoiceTransition(state.copy(mode = PotsVoiceMode.Off), closing)
    }
    return PotsVoiceTransition(
        state = state.copy(mode = target, noteError = null),
        effects = closing + PotsVoiceEffect.OpenMicrophone,
    )
}

/** A live dictation transcript is appended to the editable draft, never sent. */
fun potsVoiceDictationTranscript(state: PotsVoiceState, spoken: String): PotsVoiceTransition {
    if (state.mode != PotsVoiceMode.Dictation) return PotsVoiceTransition(state, emptyList())
    val said = spoken.trim()
    if (said.isEmpty()) return PotsVoiceTransition(state, emptyList())
    val draft = if (state.dictationDraft.isBlank()) said else "${state.dictationDraft.trimEnd()} $said"
    return PotsVoiceTransition(state.copy(dictationDraft = draft), emptyList())
}

/** The dictation session ended and the composer already holds the text. */
fun potsVoiceDictationHeld(state: PotsVoiceState, composerText: String): PotsVoiceTransition {
    val draft = composerText.ifBlank { state.dictationDraft }
    return PotsVoiceTransition(
        state = state.copy(mode = PotsVoiceMode.Off, dictationDraft = draft),
        effects = listOf(PotsVoiceEffect.CloseMicrophone, PotsVoiceEffect.KeepDictationDraft),
    )
}

/** A voice-note session updates its draft while recording. */
fun potsVoiceNoteUpdated(state: PotsVoiceState, text: String): PotsVoiceTransition {
    if (state.mode != PotsVoiceMode.Note) return PotsVoiceTransition(state, emptyList())
    return PotsVoiceTransition(state.copy(noteDraft = text), emptyList())
}

/** A failed voice-note session keeps its draft and reports the error. */
fun potsVoiceNoteFailed(state: PotsVoiceState, reason: String): PotsVoiceTransition = PotsVoiceTransition(
    state = state.copy(mode = PotsVoiceMode.Off, noteError = reason),
    effects = listOf(PotsVoiceEffect.CloseMicrophone),
)
