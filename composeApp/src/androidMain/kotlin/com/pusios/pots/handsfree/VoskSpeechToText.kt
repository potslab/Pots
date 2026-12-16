package com.pusios.pots.handsfree

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.pusios.pots.speech.vosk.VoskModels
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer

/**
 * Speech recognition for the hands-free dialogue loop, backed by Vosk.
 *
 * Fully offline: the Russian small model ships inside the app, so recognition
 * works in airplane mode. A worker thread owns the microphone and the Vosk
 * recognizer; callbacks are delivered on the main thread, matching the system
 * recognizer.
 *
 * Vosk's own endpointer is not the end of the session. It fires after a short
 * trailing pause (the bundled model is configured for 0.5–2 s) and used to end
 * the utterance — which cut long dictation at the first pause and closed the
 * microphone for the rest of it. Here a fired endpoint only means "this segment
 * is final": its text is appended to the running transcript and the session
 * keeps listening until the [RecognitionProfile] says it is over — real silence
 * for the dialogue, the user's own «стоп» or the profile's cap for a continuous
 * session, which also receives every fragment through
 * [SpeechToTextListener.onSegment].
 *
 * Session state is per attempt ([VoskSession]), not per engine: a superseded
 * attempt that is still loading the model when the next one starts keeps its
 * cancellation and never opens a second microphone.
 */
class VoskSpeechToText(
    private val context: Context,
    private val modelId: String,
) : SpeechToText {

    private val mainHandler = Handler(Looper.getMainLooper())

    private val runner = VoskSessionRunner(
        loadModel = { VoskModels.ensure(context, modelId) },
        runWithModel = ::runWithModel,
    )

    private val sessions = VoskSessionHost(
        joinTimeoutMs = SESSION_JOIN_TIMEOUT_MS,
        post = { block -> mainHandler.post(block) },
        body = runner::run,
    )

    /**
     * The model is bundled and the native lib ships with the app, so the
     * engine is always offered; a load failure surfaces as a session error.
     * Microphone permission is deliberately not part of this (the button must
     * stay visible so the user can ask for it).
     */
    override val isAvailable: Boolean
        get() = true

    override fun start(
        listener: SpeechToTextListener,
        profile: RecognitionProfile,
    ) {
        if (!hasRecordPermission()) {
            listener.onError(SpeechToTextError.PermissionDenied)
            return
        }
        sessions.start(listener, profile)
    }

    override fun stop() {
        sessions.stop()
    }

    override fun cancel() {
        sessions.cancel()
    }

    override fun release() {
        sessions.release()
    }

    private fun runWithModel(session: VoskSession, model: Model) {
        val profile = session.profile
        val bufferSize = maxOf(
            AudioRecord.getMinBufferSize(SAMPLE_RATE_HZ, CHANNEL, ENCODING),
            READ_BUFFER_BYTES,
        )
        var recorder: AudioRecord? = null
        var recognizer: Recognizer? = null
        try {
            recorder = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE_HZ,
                CHANNEL,
                ENCODING,
                bufferSize,
            )
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                session.postError(SpeechToTextError.Failed)
                return
            }
            recognizer = Recognizer(model, SAMPLE_RATE_HZ.toFloat())
            recorder.startRecording()

            var accumulated = ""
            // Counted in bytes rather than wall-clock milliseconds: the read loop
            // already knows how much audio it consumed, and the device clock is
            // not what the user's silence is measured in.
            var sessionBytes = 0L
            var silentBytes = 0L
            var speechStarted = false
            // The room is measured, not assumed: a street and a bedroom do not
            // share a silence level (see [AdaptiveSpeechGate]).
            val gate = AdaptiveSpeechGate()
            var wasSpeaking = false
            var floorReported = false
            session.postCalibrating()
            // Where the fragment being decoded began, in bytes since the start of
            // the session. Only meaningful when the profile reports fragments.
            var segmentStartBytes = 0L
            val buffer = ByteArray(READ_BUFFER_BYTES)
            while (!session.isStopRequested && !session.isCancelRequested) {
                val n = recorder.read(buffer, 0, buffer.size)
                if (n < 0) {
                    session.postError(SpeechToTextError.Failed)
                    return
                }
                if (n == 0) continue
                // Тот же захват в диктофон: PCM-чанк уходит слушателю до декода.
                session.postPcmChunk(buffer.copyOf(n), n, sessionBytes)
                sessionBytes += n

                val rawLevel = audioLevelOf(buffer, n)
                val speaking = gate.observe(rawLevel)
                // The wave is drawn from these values, so they go out as often as
                // audio arrives (once per read, ≈ 64 ms) instead of on a timer.
                // The level is relative to the measured room: an absolute one is
                // pinned near the top on a street and says nothing.
                session.postLevel(gate.displayLevel(rawLevel))
                if (!gate.isCalibrating && !floorReported) {
                    floorReported = true
                    session.postNoiseFloor(gate.noiseFloor)
                }
                if (speaking != wasSpeaking) {
                    wasSpeaking = speaking
                    if (speaking) session.postSpeechStart() else session.postSpeechEnd()
                }
                // The calibration window is neither speech nor silence: the
                // user is being told to wait, so counting it as silence would
                // spend the initial-silence budget before anyone spoke. The
                // audio still goes to the recognizer — the first words may
                // already be in it.
                if (!gate.isCalibrating) {
                    if (speaking) {
                        silentBytes = 0
                        speechStarted = true
                    } else {
                        silentBytes += n
                    }
                }

                if (recognizer.acceptWaveForm(buffer, n)) {
                    val segment = textOf(recognizer.result)
                    val segmentEndBytes = sessionBytes
                    // A continuous session stores fragments, so the endpoint is a
                    // fragment boundary rather than the end of the utterance.
                    if (profile.emitSegments) {
                        session.postSegment(
                            text = segment,
                            startMs = segmentStartBytes / BYTES_PER_MS,
                            endMs = segmentEndBytes / BYTES_PER_MS,
                        )
                    }
                    segmentStartBytes = segmentEndBytes
                    if (segment.isNotEmpty()) {
                        // Vosk ended a segment. The phrase may continue after the
                        // pause, so the session keeps listening and only the
                        // transcript grows — this is the fix for the phrase that
                        // used to stop at the first pause.
                        accumulated = combine(accumulated, segment)
                        session.postPartial(accumulated)
                    }
                } else {
                    val partial = combine(accumulated, textOf(recognizer.partialResult))
                    if (partial.isNotEmpty()) {
                        session.postPartial(partial)
                    }
                }

                val endOfSpeech = profile.endOfSpeechSilenceMs > 0 && speechStarted &&
                    silentBytes >= profile.endOfSpeechSilenceMs * BYTES_PER_MS
                val noSpeech = profile.initialSilenceMs > 0 && !speechStarted &&
                    silentBytes >= profile.initialSilenceMs * BYTES_PER_MS
                val capped = sessionCapReached(profile, sessionBytes, BYTES_PER_MS)
                if (endOfSpeech || noSpeech || capped) {
                    finalise(session, recognizer, accumulated, segmentStartBytes, sessionBytes)
                    return
                }
            }

            if (session.isCancelRequested) return
            // stop(): finalise whatever was said so far.
            finalise(session, recognizer, accumulated, segmentStartBytes, sessionBytes)
        } catch (t: Throwable) {
            session.postError(SpeechToTextError.Failed)
        } finally {
            try {
                recorder?.stop()
            } catch (_: Throwable) {
            }
            recorder?.release()
            try {
                recognizer?.close()
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * Ends the session: reports the final transcript, or «nothing heard» when
     * there is none. [SpeechToTextListener.onFinalising] goes out first so the
     * indicator freezes before the result arrives.
     */
    private fun finalise(
        session: VoskSession,
        recognizer: Recognizer,
        accumulated: String,
        segmentStartBytes: Long,
        sessionBytes: Long,
    ) {
        session.postFinalising()
        val tail = textOf(recognizer.finalResult)
        if (session.profile.emitSegments && tail.isNotEmpty()) {
            // The fragment still being decoded when the session ended is a
            // fragment like any other: without it the last words of a session
            // would never reach the gate.
            session.postSegment(
                text = tail,
                startMs = segmentStartBytes / BYTES_PER_MS,
                endMs = sessionBytes / BYTES_PER_MS,
            )
        }
        val result = combine(accumulated, tail)
        if (result.isEmpty()) {
            session.postError(SpeechToTextError.NoMatch)
        } else {
            session.postResult(result)
        }
    }

    private fun hasRecordPermission(): Boolean = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.RECORD_AUDIO,
    ) == PackageManager.PERMISSION_GRANTED

    private companion object {
        const val SAMPLE_RATE_HZ = 16_000
        const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        const val ENCODING = AudioFormat.ENCODING_PCM_16BIT

        /** 16-bit mono at 16 kHz: 32 bytes per millisecond of audio. */
        const val BYTES_PER_MS = SAMPLE_RATE_HZ * 2 / 1_000

        /**
         * 2 KB ≈ 64 ms of audio: the granularity of one wave bar, and small
         * enough that the end-of-speech check is not a quarter-second late.
         */
        const val READ_BUFFER_BYTES = 2048

        /**
         * How long a superseded session is waited for before the next one starts.
         * Not a correctness bound: a superseded session keeps its own cancel flag
         * and ends by itself. This only keeps the usual handover invisible.
         */
        const val SESSION_JOIN_TIMEOUT_MS = 1500L
    }
}

/** Extracts the text field from a Vosk result JSON ({"text": ...} / {"partial": ...}). */
private fun textOf(json: String): String = try {
    val obj = JSONObject(json)
    (obj.optString("text") + " " + obj.optString("partial")).trim()
} catch (_: Throwable) {
    ""
}

/**
 * Joins the phrase just decoded to the transcript so far, so a sentence that
 * paused mid-way keeps its earlier words. Shared by both offline engines: they
 * both accumulate phrases across end-of-speech pauses.
 */
internal fun combine(accumulated: String, next: String): String = when {
    next.isEmpty() -> accumulated
    accumulated.isEmpty() -> next
    else -> "$accumulated $next"
}
