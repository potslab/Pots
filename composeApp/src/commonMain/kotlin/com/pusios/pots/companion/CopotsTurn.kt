package com.pusios.pots.companion

import com.pusios.pots.data.SttEngine
import com.pusios.pots.handsfree.SttFallback
import com.pusios.pots.handsfree.SttRuntimeFacts
import com.pusios.pots.handsfree.routeSttEngine

/**
 * Which engine recognizes a cube utterance, and whether it can at all.
 *
 * The rule for the companion dialogue is the owner's: the cube is recognized by
 * exactly the engine chosen in the app's own settings — read through
 * `DataRepository.getSttEngine()` at the moment the utterance starts — never by
 * the legacy companion preference and never by a hard-coded default. A chosen
 * engine that cannot take a recorded buffer is reported to the cube as a clear
 * status and the utterance is dropped; it is never swapped for another engine,
 * and the cloud transcription endpoint is never called in its place.
 *
 * Availability reuses [routeSttEngine], the same routing the hands-free chat,
 * the overlay and dictation go through, so «модель не скачана» or «мало памяти»
 * mean the same thing everywhere. Where the shared routing would silently fall
 * back to Vosk, the cube path refuses instead: a fallback is exactly the silent
 * substitution this path must not do.
 */
internal sealed interface CopotsSttRoute {

    /** The engine runs the utterance as chosen. */
    data class Engine(val engine: SttEngine) : CopotsSttRoute

    /**
     * The chosen engine cannot recognize the cube's recorded audio. [reason] is
     * a short Russian sentence shown on the cube and kept in the phone log.
     */
    data class Unsupported(val engine: SttEngine, val reason: String) : CopotsSttRoute
}

/**
 * The engine that may run [requested] for a recorded utterance.
 *
 * The `when` is deliberately exhaustive: an engine added to [SttEngine] later
 * stops this file from compiling until someone decides, explicitly, whether it
 * can transcribe a buffer from the cube. That compile error is the point — the
 * alternative is a new engine quietly never being used, or quietly being
 * replaced by Vosk.
 */
internal fun copotsSttRoute(requested: SttEngine, facts: SttRuntimeFacts): CopotsSttRoute {
    val shared = routeSttEngine(requested, facts)
    if (shared.isFallback) {
        return CopotsSttRoute.Unsupported(requested, unavailableReason(requested, shared.fallback!!))
    }
    return when (shared.engine) {
        SttEngine.Vosk -> CopotsSttRoute.Engine(SttEngine.Vosk)
        // sherpa-onnx's offline recognizer decodes a whole 16 kHz buffer.
        SttEngine.Neural -> CopotsSttRoute.Engine(SttEngine.Neural)
        // Android's SpeechRecognizer opens the phone's own microphone; there is
        // no supported way to hand it the cube's recorded audio.
        SttEngine.System -> CopotsSttRoute.Unsupported(requested, SYSTEM_REASON)
    }
}

/** Shown on the cube when the chosen engine has no way to read the cube's audio. */
internal const val SYSTEM_REASON: String =
    "Система распознаёт только микрофон телефона. Выберите Vosk или Нейро в Настройки → Речь."

internal fun unavailableReason(requested: SttEngine, fallback: SttFallback): String = when (fallback) {
    SttFallback.ModelMissing ->
        "Модель ${engineName(requested)} не скачана. Скачайте её в Настройки → Речь или выберите Vosk."

    SttFallback.LowMemory ->
        "Мало памяти для ${engineName(requested)}. Освободите память или выберите Vosk."
}

internal fun engineName(engine: SttEngine): String = when (engine) {
    SttEngine.Vosk -> "Vosk"
    SttEngine.Neural -> "Нейро"
    SttEngine.System -> "Система"
}

/** What one recorded utterance became. */
internal sealed interface CopotsTurnOutcome {

    /** The link or the turn generation moved on: this result belongs to a dead utterance. */
    data object Stale : CopotsTurnOutcome

    /** Nothing usable was heard: no turn, no request. */
    data object Empty : CopotsTurnOutcome

    /**
     * A turn to run: the utterance, the generation it was recorded under and the
     * chat that was open when the capture window opened.
     */
    data class Turn(val generation: Long, val chatId: String?, val text: String) : CopotsTurnOutcome
}

/**
 * Ties one utterance to one turn: the generation, and the chat it was spoken in.
 *
 * The capture window opens at LISTEN_START; the recognizer runs on its own
 * thread and may finish after the link dropped, after an abort, or after the
 * user switched chats. Every such case must end with no turn at all — a
 * transcription that arrives late must not be submitted to whatever chat is
 * open by then (plan D4, review focus 3 and 5).
 *
 * Pure on purpose: the dialog owns threads and BLE, this owns the rules, so the
 * red/green cases run in commonTest without a device.
 */
internal class CopotsTurnGate {

    private var generation = 0L
    private var chatId: String? = null

    /** A new capture window in [chat]: a new generation, and the old ones go stale. */
    fun begin(chat: String?): Long {
        generation += 1
        chatId = chat
        return generation
    }

    /** The link dropped, the turn was aborted or the companion was forgotten. */
    fun invalidate() {
        generation += 1
        chatId = null
    }

    /** The generation a result must carry to still be current. */
    fun current(): Long = generation

    /** The utterance [generation] recorded in, or why it starts no turn. */
    fun accept(generation: Long, text: String?): CopotsTurnOutcome {
        if (generation != this.generation) return CopotsTurnOutcome.Stale
        val spoken = text?.trim().orEmpty()
        if (spoken.isEmpty()) return CopotsTurnOutcome.Empty
        return CopotsTurnOutcome.Turn(generation, chatId, spoken)
    }

    /**
     * True when the turn's reply is still the answer to speak: the same
     * generation, and the chat the utterance was spoken in is still the open
     * one. A reply read out of another chat is never spoken on the cube.
     */
    fun replyBelongs(generation: Long, chatNow: String?): Boolean =
        generation == this.generation && chatId == chatNow
}
