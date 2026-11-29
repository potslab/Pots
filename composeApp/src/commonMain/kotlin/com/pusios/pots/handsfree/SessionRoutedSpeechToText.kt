package com.pusios.pots.handsfree

import com.pusios.pots.data.SttEngine

/**
 * A recognizer that decides which engine runs at the start of every session.
 *
 * The decision depends on facts that change while the app is running: the
 * neural model finishes downloading in the settings, and free memory moves
 * with whatever else the phone is doing. A recognizer built once per
 * composition would keep the dialogue on Vosk after the download, silently,
 * until the process restarted — the reason written in the settings card is not
 * visible in the chat.
 *
 * So the engine is built at construction (that is what [isAvailable] answers)
 * and rebuilt on [start] when [routeSttEngine] now answers differently. The
 * previous engine is cancelled and released before the new one takes over, so
 * two microphones are never open at once.
 */
internal class SessionRoutedSpeechToText(
    private val requested: SttEngine,
    private val voskModelId: String,
    private val neuralModelId: String,
    private val facts: (String) -> SttRuntimeFacts = { id -> sttRuntimeFacts(id) },
    private val create: (SttEngine, String, String) -> SpeechToText? = { engine, vosk, neural ->
        createSpeechToText(engine, vosk, neural)
    },
) : SpeechToText {

    private var delegate: SpeechToText? = null
    private var delegateEngine: SttEngine? = null

    /** False when the platform has no recognizer at all: the button stays hidden. */
    val isSupported: Boolean get() = delegate != null

    init {
        switchTo(routeSttEngine(requested, facts(neuralModelId)))
    }

    override val isAvailable: Boolean get() = delegate?.isAvailable == true

    override fun start(
        listener: SpeechToTextListener,
        profile: RecognitionProfile,
    ) {
        // The model may have been downloaded since the last session.
        switchTo(routeSttEngine(requested, facts(neuralModelId)))
        val current = delegate
        if (current == null) {
            listener.onError(SpeechToTextError.Unavailable)
            return
        }
        current.start(listener, profile)
    }

    override fun stop() {
        delegate?.stop()
    }

    override fun cancel() {
        delegate?.cancel()
    }

    override fun release() {
        delegate?.release()
        delegate = null
        delegateEngine = null
    }

    /** Builds the engine for [target], unless the same one is already running. */
    private fun switchTo(target: SttRoute) {
        if (target.engine == delegateEngine && delegate != null) return
        val previous = delegate
        delegate = create(target.engine, voskModelId, neuralModelId)
        delegateEngine = target.engine
        previous?.cancel()
        previous?.release()
    }
}

/**
 * The recognizer every consumer gets — the hands-free chat, the overlay pill
 * and dictation — with the engine re-decided on each session start.
 *
 * Null when the platform has no recognizer, exactly like [createSpeechToText],
 * so a button that cannot work is hidden rather than failing at the tap.
 */
internal fun createSessionRoutedSpeechToText(
    engine: SttEngine,
    voskModelId: String,
    neuralModelId: String,
): SpeechToText? = SessionRoutedSpeechToText(engine, voskModelId, neuralModelId).takeIf { it.isSupported }
