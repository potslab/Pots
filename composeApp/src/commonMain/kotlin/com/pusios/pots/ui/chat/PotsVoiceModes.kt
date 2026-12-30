package com.pusios.pots.ui.chat

import com.pusios.pots.handsfree.HandsFreeController
import com.pusios.pots.handsfree.HandsFreeStatus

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

    /** The voice-note backend lives on its own branch and is not wired here yet. */
    data object UnavailableNoteRecorder : PotsVoiceEffect
}

data class PotsVoiceState(
    val mode: PotsVoiceMode = PotsVoiceMode.Off,
    val noteDraft: String = "",
    val noteError: String? = null,
)

data class PotsVoiceTransition(
    val state: PotsVoiceState,
    val effects: List<PotsVoiceEffect>,
)

/**
 * Selecting a mode, or tapping the active one to switch it off.
 *
 * The previous mode always closes the microphone first — «микрофоном владеет
 * один режим». Dictation never sends: its session only writes the transcript
 * into the composer field (`applyDictation`), so closing the mode leaves the
 * text editable and the send stays the user's own action.
 */
fun potsVoiceSelect(
    state: PotsVoiceState,
    target: PotsVoiceMode,
    noteAvailable: Boolean,
    /**
     * Микрофон уже занят петлёй, запущенной в обход площадки (assist-жест,
     * QS-плитка): чип её не показывает (`mode == Off`), но закрыть её перед
     * открытием своего микрофона всё равно нужно.
     */
    loopActive: Boolean = false,
): PotsVoiceTransition {
    if (target == PotsVoiceMode.Note && !noteAvailable) {
        return PotsVoiceTransition(state, listOf(PotsVoiceEffect.UnavailableNoteRecorder))
    }
    val closing = if (state.mode == PotsVoiceMode.Off && !loopActive) {
        emptyList()
    } else {
        listOf(PotsVoiceEffect.CloseMicrophone)
    }
    if (target == PotsVoiceMode.Off || target == state.mode) {
        return PotsVoiceTransition(state.copy(mode = PotsVoiceMode.Off), closing)
    }
    return PotsVoiceTransition(
        state = state.copy(mode = target, noteError = null),
        effects = closing + PotsVoiceEffect.OpenMicrophone,
    )
}

/**
 * Whether opening this voice session has to switch the chat's «Озвучка» on.
 *
 * Hands-free always starts with the voice on, so the answer is read out without
 * a second tap; a loop started from the top bar has no chip of its own, hence
 * `Off` counts as hands-free. Dictation does the opposite — it only writes text
 * and has nothing to say — so entering it must never flip a user setting.
 */
fun potsVoiceShouldEnableSpeechOutput(
    mode: PotsVoiceMode,
    status: HandsFreeStatus,
    speechOutputEnabled: Boolean,
): Boolean = status != HandsFreeStatus.Idle &&
    mode != PotsVoiceMode.Dictation &&
    !speechOutputEnabled

/**
 * Keeps the platform highlight bound to the controller: when the hands-free
 * loop stops on its own (a spoken goodbye, a stop after the reply) or dictation
 * ends with «оставить текст», the mode must not stay highlighted while the
 * microphone is closed. Every other exit sets the mode to Off before going Idle.
 */
fun potsVoiceReconcile(state: PotsVoiceState, handsFreeStatus: HandsFreeStatus): PotsVoiceState {
    val closedMic = handsFreeStatus == HandsFreeStatus.Idle &&
        (state.mode == PotsVoiceMode.HandsFree || state.mode == PotsVoiceMode.Dictation)
    return if (closedMic) state.copy(mode = PotsVoiceMode.Off) else state
}

/** A voice-note session updates its draft while recording. */
fun potsVoiceNoteUpdated(state: PotsVoiceState, text: String): PotsVoiceTransition {
    if (state.mode != PotsVoiceMode.Note) return PotsVoiceTransition(state, emptyList())
    return PotsVoiceTransition(state.copy(noteDraft = text), emptyList())
}

/** A saved voice-note session turns the platform off and keeps the saved text. */
fun potsVoiceNoteSaved(state: PotsVoiceState, text: String): PotsVoiceTransition = PotsVoiceTransition(
    state = state.copy(mode = PotsVoiceMode.Off, noteDraft = text, noteError = null),
    effects = emptyList(),
)

/** A failed voice-note session keeps its draft and reports the error. */
fun potsVoiceNoteFailed(state: PotsVoiceState, reason: String): PotsVoiceTransition = PotsVoiceTransition(
    state = state.copy(mode = PotsVoiceMode.Off, noteError = reason),
    effects = listOf(PotsVoiceEffect.CloseMicrophone),
)

/**
 * Что верхняя кнопка петли делает с другим владельцем микрофона до переключения.
 *
 * Владелец определяется по фактическому микрофону ([manualDictation] —
 * `HandsFreeController.isManualMode`), а не по «петля активна»: ручная диктовка
 * живёт на том же контроллере, и по одному статусу её от петли не отличить.
 * Заметка закрывается штатно и сохраняется ([StopNote]); ручная диктовка
 * закрывается через `stop()` (текст остаётся в поле, отложенный ответ
 * сбрасывается), и тогда `toggle()` один раз открывает петлю — отложенный ответ
 * не звучит поверх нового микрофона. Активную петлю закрывает её собственный
 * toggle, её здесь не трогаем.
 */
enum class PotsVoiceTopBarAction {
    None,
    StopNote,
    SwitchDictationToHandsFree,
}

fun potsVoiceTopBarAction(mode: PotsVoiceMode, manualDictation: Boolean): PotsVoiceTopBarAction = when {
    mode == PotsVoiceMode.Note -> PotsVoiceTopBarAction.StopNote
    manualDictation -> PotsVoiceTopBarAction.SwitchDictationToHandsFree
    else -> PotsVoiceTopBarAction.None
}

/**
 * Освобождает микрофон у фактического владельца перед сменой чипа.
 *
 * Исполняет [PotsVoiceEffect.CloseMicrophone] по факту, а не по прошлому чипу:
 * петля могла быть запущена в обход площадки (assist-жест/QS-плитка) при
 * `mode == Off`, а ручная диктовка живёт на том же [HandsFreeController], что и
 * петля, — `isManualMode` отличает её от разговора.
 *
 * Переход в другой микрофон ([opening]) — не «конец диктовки»: ручная сессия
 * гасится через [HandsFreeController.stop] (текст остаётся в поле, отложенный
 * ответ сбрасывается). Иначе `finishListening()` начал бы говорить отложенный
 * ответ уже поверх нового владельца (заметки) и хвостом речи увёл бы общий
 * распознаватель из-под него. Закрытие в Off — штатный конец диктовки: микрофон
 * свободен, и отложенный ответ звучит.
 */
internal fun closePotsVoiceMicrophone(
    opening: Boolean,
    handsFree: HandsFreeController,
    noteRecording: Boolean,
    stopNote: () -> Unit,
) {
    if (noteRecording) {
        stopNote()
        return
    }
    when {
        handsFree.isManualMode ->
            if (opening) handsFree.stop() else handsFree.finishListening()

        handsFree.isActive -> handsFree.stop()
    }
}
