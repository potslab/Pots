package com.pusios.pots.handsfree

import com.pusios.pots.data.SttEngine

/**
 * What a recognition session reports back while it runs.
 *
 * The controller needs more than the text: the recording indicator shows the
 * microphone level and the phase, and the inactivity watchdog has to know that
 * the user is still talking. A listener keeps [SpeechToText.start] readable —
 * the alternative was six callbacks in the signature.
 *
 * Exactly one of [onResult] and [onError] ends a session; a session that is
 * cancelled calls neither.
 */
interface SpeechToTextListener {
    /** The running transcript of the session, replaced as recognition improves it. */
    fun onPartial(text: String) = Unit

    /** The final transcript; the session is over. */
    fun onResult(text: String)

    /** Why the session ended without a transcript. */
    fun onError(error: SpeechToTextError)

    /**
     * The current microphone level, normalised to `0..1`. This is the real level
     * of the audio being recognised, not an animation: the wave in the recording
     * indicator is drawn from it.
     */
    fun onLevel(level: Float) = Unit

    /** The engine heard speech begin. Re-arms the controller's watchdog. */
    fun onSpeechStart() = Unit

    /**
     * The engine heard speech end — the user stopped talking, not the session.
     *
     * Only engines that measure the room themselves report this
     * ([com.pusios.pots.handsfree.AdaptiveSpeechGate]); the system recognizer
     * has no such notion and leaves the phase alone.
     */
    fun onSpeechEnd() = Unit

    /**
     * The engine is measuring the room before it can tell speech from noise.
     *
     * Posted once, when the microphone opens. The indicator says so, because a
     * hands-free mode that is silently listening to nothing looks broken.
     */
    fun onCalibrating() = Unit

    /**
     * The measured background level, `0..1` on the same scale as [onLevel].
     *
     * Posted once after calibration. A high value means the room itself is the
     * problem — wind, traffic, a crowd — and the user should speak closer to
     * the microphone; the indicator says that too.
     */
    fun onNoiseFloor(level: Float) = Unit

    /**
     * The engine decided the utterance is over and is finalising it; the result
     * follows in a moment. Lets the indicator freeze its timer instead of
     * looking like it is still listening.
     */
    fun onFinalising() = Unit

    /**
     * One finished fragment of a continuous session, with its offset from the
     * start of that session.
     *
     * Only engines and profiles that produce fragments call this — the dialogue
     * profile does not, because a dialogue has one utterance and one result. The
     * continuous-session recorder is the only consumer: it judges every fragment
     * on its own ([com.pusios.pots.pinsession.SegmentGate]) instead of waiting
     * for the end of a session that never comes.
     */
    fun onSegment(text: String, startMs: Long, endMs: Long) = Unit

    /**
     * Один PCM-чанк того же захвата, что кормит распознавание (16 кГц mono
     * PCM16LE) — production-путь в отдельный диктофон без второго микрофона.
     *
     * Вызывается из read-loop движка на каждый прочитанный буфер, до декода.
     * Только двигатели с собственным захватом (Sherpa/Vosk Android, Desktop
     * Vosk) это шлют; системный распознаватель PCM не отдаёт и метод не зовёт.
     * [sessionByteOffset] — смещение чанка от старта сессии в байтах.
     */
    fun onPcmChunk(pcm: ByteArray, length: Int, sessionByteOffset: Long) = Unit
}

/**
 * How one recognition session ends, and what it reports on the way.
 *
 * The dialogue needs a session that ends by itself: a pause means the phrase is
 * over, and an utterance nobody finishes must not hold the microphone forever.
 * A continuous session («Пин») is the opposite — it ends when the user says so —
 * and the difference is exactly these three bounds. Keeping them in one value
 * rather than in three constructors is what lets the engines stay one class each.
 */
data class RecognitionProfile(
    /** Silence that ends the session; 0 disables the rule. */
    val endOfSpeechSilenceMs: Long = 3_000,
    /** Silence before the first word; 0 disables the rule. */
    val initialSilenceMs: Long = 8_000,
    /** Upper bound on one session; 0 disables the cap. Engines that read the profile finalise the session once the captured audio reaches it. */
    val maxSessionMs: Long = 120_000,
    /** Report every finished fragment through [SpeechToTextListener.onSegment]. */
    val emitSegments: Boolean = false,
    /**
     * Предел одного сегмента декодера (окна) в миллисекундах; 0 — дефолт
     * движка (30 с полного высказывания GigaAM v4). Длинная запись всё равно
     * режется внутренне — профиль лишь задаёт размер куска, который уходит в
     * офлайн-декодер.
     */
    val segmentMs: Long = 0,
) {
    companion object {
        /** The hands-free dialogue: one phrase per session, ending by itself. */
        val Dialogue = RecognitionProfile()

        /**
         * A continuous session: no end by silence, a two-hour cap as the «забыл
         * выключить» guard, and every fragment reported as it is decoded. The cap
         * is the recorder's own limit ([PinSessionLimits]) as well, so the session
         * closes softly with a result rather than being cut mid-fragment.
         */
        val ContinuousSession = RecognitionProfile(
            endOfSpeechSilenceMs = 0,
            initialSilenceMs = 0,
            maxSessionMs = 2 * 60 * 60 * 1_000L,
            emitSegments = true,
        )

        /**
         * Ручная диктовка без автостопа и автоотправки: никакой тишины-конца,
         * никакой верхней границы фразы внутри движка — сессия живёт до явного
         * stop()/cancel() от ManualDictationController. maxSessionMs здесь
         * только «забыл выключить»-страховка на уровне движка: по её
         * достижении движок финализирует сессию и присылает результат.
         */
        val ManualDictation = RecognitionProfile(
            endOfSpeechSilenceMs = 0,
            initialSilenceMs = 0,
            maxSessionMs = 2 * 60 * 60 * 1_000L,
            emitSegments = false,
            // 30 с — полное высказывание GigaAM v4 (≈960 КБ PCM): заметка на
            // 5–30 минут уходит в декодер кусками, не копя сессию целиком.
            segmentMs = 30_000,
        )
    }
}

/**
 * Speech recognition for the hands-free dialogue loop.
 *
 * The interface is deliberately tiny: the controller only needs to start a session and be told
 * what was said. Platform quirks (the Android recognizer's lifecycle, its permission model,
 * its "no match" case) live in the actuals.
 */
interface SpeechToText {
    /** True when the platform can recognize speech right now. */
    val isAvailable: Boolean

    /**
     * Starts a recognition session.
     *
     * [SpeechToTextListener.onPartial] receives the running transcript,
     * [SpeechToTextListener.onResult] the final one. Must be called from the main thread —
     * the Android recognizer requires it.
     *
     * [profile] is how the session ends: the dialogue's default, or the continuous
     * one a «Пин» session runs under. Engines that cannot honour a field of it
     * ignore that field rather than fail — a recognizer that decodes after the
     * phrase has no fragments to emit, and the recorder does not ask it for any.
     */
    fun start(listener: SpeechToTextListener, profile: RecognitionProfile = RecognitionProfile.Dialogue)

    /** Stops listening and lets the recognizer finalise the current result. */
    fun stop()

    /** Stops listening and discards the session. */
    fun cancel()

    /**
     * Releases the resources the recognizer holds.
     *
     * The default implementation does nothing — only platforms with an operating-system
     * resource (Android's recognizer) have anything to release.
     */
    fun release() = Unit
}

/**
 * True when the session captured past its profile's [RecognitionProfile.maxSessionMs].
 * One predicate for every engine that reads the profile, so the «забыл выключить»
 * cap means the same thing in Sherpa, Vosk Android and Desktop Vosk. `0` disables it.
 */
internal fun sessionCapReached(
    profile: RecognitionProfile,
    sessionBytes: Long,
    bytesPerMs: Int,
): Boolean = profile.maxSessionMs > 0 && sessionBytes >= profile.maxSessionMs * bytesPerMs

/**
 * Microphone level (0..1) above which a frame counts as speech.
 *
 * The engines that measure the room ([AdaptiveSpeechGate]) send levels relative
 * to the measured background, so for them this means "a fifth of the wave's
 * span above the room" — the same number indoors and on a street. The system
 * recognizer has no such notion and sends an absolute level; the number still
 * separates talking from a quiet phone, and its own engine does the real
 * endpointing anyway.
 */
internal const val SPEECH_LEVEL_THRESHOLD = 0.25f

/** Why a recognition session ended without a transcript. */
enum class SpeechToTextError {
    /** The platform has no speech recognition service, or it is switched off. */
    Unavailable,

    /**
     * The service exists but could not be reached: no network, a timeout, or
     * the server answered with an error. Its own case, not [Unavailable] —
     * «нет распознавания на устройстве» and «сервис недоступен» are two
     * different sentences, and only the second one makes «Повторить» obvious.
     */
    ServiceUnavailable,

    /** The microphone permission is missing. */
    PermissionDenied,

    /** Nothing was recognised in the session. */
    NoMatch,

    /**
     * The recognizer stopped answering: neither a result nor an error arrived
     * within the controller's inactivity watchdog. Its own case, not [Failed],
     * because the user is told «распознавание не отвечает» — a different thing
     * to fix than a session that failed for some other reason.
     */
    Timeout,

    /** The recognizer failed for another reason. */
    Failed,
}

/**
 * Creates the platform's speech recognizer for the selected engine, or null
 * when the platform has none.
 *
 * A null result is not an error: the hands-free button is simply hidden on platforms without
 * a recognizer. [voskModelId] selects the offline Vosk model and [neuralModelId] the neural
 * (sherpa-onnx) one; both are Android only.
 *
 * Routing happens inside this call, not in its callers: [routeSttEngine] turns the requested
 * engine into the one that can actually run on this device (see [SttRoute]). Every consumer —
 * hands-free chat, the overlay pill, dictation — therefore obeys the same single decision.
 */
expect fun createSpeechToText(engine: SttEngine, voskModelId: String, neuralModelId: String): SpeechToText?
