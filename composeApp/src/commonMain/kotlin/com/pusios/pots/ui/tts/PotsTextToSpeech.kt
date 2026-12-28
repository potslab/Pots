package com.pusios.pots.ui.tts

import com.pusios.pots.data.TtsEngine
import nl.marc_apps.tts.TextToSpeechInstance

/**
 * The app-wide speaking voice, independent of the engine that produces it.
 *
 * Three engines exist: the platform TTS wrapped by [NativeTextToSpeech],
 * the bundled offline Piper voice (Android only, see
 * [createPiperTextToSpeech]) and the cloud voice that synthesizes through a
 * configured media service ([CloudTextToSpeech]). Everything that reads
 * answers aloud — the chat, the hands-free loop, the cube dialogue — talks to
 * this interface, so switching the engine in the settings is a one-line
 * decision in `App`.
 */
interface PotsTextToSpeech {
    /** True when this engine can produce audio right now. */
    val isAvailable: Boolean

    /**
     * Speaks [text].
     *
     * [interrupt] cuts whatever is currently playing; [flush] drops speech that
     * was queued but not started yet. The call returns once the utterance has
     * finished playing (or was interrupted), so sequential calls queue up.
     */
    suspend fun say(text: String, flush: Boolean = true, interrupt: Boolean = true)

    /** Cuts the current speech immediately. */
    fun stop()

    /**
     * Bumped by [stop]. A chunked speaker reads its text piece by piece, and
     * stopping only the utterance that plays right now would let the next piece
     * start on its own — the answer kept talking after the stop button. The
     * chunk loop compares this value between pieces and drops the rest.
     */
    val stopGeneration: Int get() = 0

    /**
     * Releases the heavy resources of the engine (model, audio track). The
     * platform-native engine is owned by the app entry point and survives the
     * call; engines that load their own model free it and re-initialize lazily
     * on the next [say].
     */
    fun close()
}

/**
 * The platform/system engine (nl.marc-apps:tts) behind [PotsTextToSpeech].
 *
 * The underlying instance is created and owned by the platform entry point
 * (it outlives recompositions and engine switches), so [close] deliberately
 * does not shut it down.
 */
class NativeTextToSpeech(private val tts: TextToSpeechInstance) : PotsTextToSpeech {
    override val isAvailable: Boolean = true

    @Volatile
    private var stops = 0

    override val stopGeneration: Int get() = stops

    override suspend fun say(text: String, flush: Boolean, interrupt: Boolean) = tts.say(text, flush, interrupt)

    override fun stop() {
        stops += 1
        tts.stop()
    }

    override fun close() = Unit
}

/** The voice used when the user has not picked one explicitly. */
const val DEFAULT_PIPER_VOICE_ID = "ru_RU-irina-medium"

/**
 * What the Settings "test the voice" button says. The phrase is Russian on
 * purpose: every Piper voice the app offers speaks Russian.
 */
const val PIPER_TEST_PHRASE = "Привет! Я Потсик. Так звучит выбранный голос."

/**
 * Picks the engine for the current setting. Piper falls back to the platform
 * voice when unavailable (a Piper setting never leaves the app mute); Cloud
 * does not — an unconfigured cloud engine is null, so the chat's read-aloud
 * affordances hide instead of silently speaking with another voice.
 */
fun resolveTextToSpeech(
    engine: TtsEngine,
    piper: () -> PotsTextToSpeech?,
    native: () -> PotsTextToSpeech?,
    cloud: () -> PotsTextToSpeech? = { null },
): PotsTextToSpeech? = when (engine) {
    TtsEngine.Piper -> piper() ?: native()
    TtsEngine.Native -> native()
    TtsEngine.Cloud -> cloud()
}

/**
 * Creates the bundled offline Piper engine for [voiceId], or null on platforms
 * without Piper support or when the voice is not installed.
 */
expect fun createPiperTextToSpeech(voiceId: String): PotsTextToSpeech?
