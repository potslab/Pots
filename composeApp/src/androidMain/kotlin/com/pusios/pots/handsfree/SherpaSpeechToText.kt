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
import com.pusios.pots.speech.sherpa.SherpaSttModels
import kotlin.concurrent.thread

/**
 * Speech recognition for the hands-free dialogue loop, backed by a sherpa-onnx
 * neural model (GigaAM v4, transducer, with punctuation).
 *
 * Fully offline once the model is downloaded, and the most accurate of the
 * three engines on Russian. It is an **offline** (window) recognizer — no
 * true streaming transducer in this build — so the session feeds it bounded
 * PCM segments every ~1 s of speech via [StreamingDictationSession]: first
 * hypothesis within 1–2 s, segments cut at silence (no overlapping audio, no
 * text merge), tail finalised without duplicates. End-of-speech, levels and the
 * room gate run exactly like [VoskSpeechToText].
 *
 * The model is not in the APK: [SherpaSttModels] downloads and verifies it on
 * first use, and a missing model is a routing fallback (see [routeSttEngine]),
 * not a crash — a session started without one reports [SpeechToTextError.Failed]
 * instead of opening the microphone.
 */
class SherpaSpeechToText(
    private val context: Context,
    private val modelId: String,
) : SpeechToText {

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var worker: Thread? = null

    @Volatile
    private var stopRequested = false

    @Volatile
    private var cancelRequested = false

    /**
     * The model is downloadable and the native runtime ships with the app, so
     * the engine is always offered; a missing model or a load failure surfaces
     * as a session error. Microphone permission is deliberately not part of
     * this (the button must stay visible so the user can ask for it).
     */
    override val isAvailable: Boolean
        get() = true

    /**
     * Профиль исполняется целиком: окно декода каждые ~1 с непрерывной речи
     * (первая гипотеза за 1–2 с, а не после паузы), тишина/initial silence
     * закрывают диалог, а maxSessionMs — страховка «забыл выключить»:
     * по её достижении движок финализирует сессию и присылает результат.
     * ContinuousSession получает сегменты через
     * StreamingDictationSession.emitSegments.
     */
    override fun start(
        listener: SpeechToTextListener,
        profile: RecognitionProfile,
    ) {
        if (!hasRecordPermission()) {
            listener.onError(SpeechToTextError.PermissionDenied)
            return
        }
        // A superseded session may still be winding down; wait it out so two
        // microphones are never open at once.
        worker?.let { previous ->
            cancelRequested = true
            previous.join(SESSION_JOIN_TIMEOUT_MS)
        }
        stopRequested = false
        cancelRequested = false
        worker = thread(name = "sherpa-stt", isDaemon = true) {
            runSession(listener, profile)
        }
    }

    override fun stop() {
        stopRequested = true
    }

    override fun cancel() {
        cancelRequested = true
    }

    override fun release() {
        cancelRequested = true
        worker?.join(SESSION_JOIN_TIMEOUT_MS)
        worker = null
    }

    private fun runSession(listener: SpeechToTextListener, profile: RecognitionProfile) {
        val recognizer = SherpaSttModels.recognizer(context, modelId)
        if (recognizer == null) {
            if (!cancelRequested) post { listener.onError(SpeechToTextError.Failed) }
            // A newer session may already own the field: only clear our own.
            if (worker === Thread.currentThread()) worker = null
            return
        }

        val bufferSize = maxOf(
            AudioRecord.getMinBufferSize(SAMPLE_RATE_HZ, CHANNEL, ENCODING),
            READ_BUFFER_BYTES,
        )
        var recorder: AudioRecord? = null
        try {
            recorder = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE_HZ,
                CHANNEL,
                ENCODING,
                bufferSize,
            )
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                if (!cancelRequested) post { listener.onError(SpeechToTextError.Failed) }
                return
            }
            recorder.startRecording()

            var accumulated = ""
            // Потоковая сессия: сегменты режутся по тишине/пределу и уходят в
            // декодер ровно один раз (стабильный префикс в partial, хвост без
            // дублей). PCM фразы целиком до паузы не копится.
            val streaming = StreamingDictationSession(
                decodeWindow = { pcm ->
                    if (pcm.isEmpty()) {
                        ""
                    } else {
                        runCatching {
                            SherpaSttModels.transcribe(recognizer, pcm16ToFloats(pcm))
                        }.getOrDefault("")
                    }
                },
                emitSegments = profile.emitSegments,
                // 0 — дефолт движка (12 с), ManualDictation просит 15 с.
                maxSegmentMs = profile.segmentMs,
                onPartial = { text -> post { listener.onPartial(text) } },
                onSegment = { text, startMs, endMs -> post { listener.onSegment(text, startMs, endMs) } },
            )
            // Counted in bytes rather than wall-clock milliseconds: the read loop
            // already knows how much audio it consumed, and the device clock is
            // not what the user's silence is measured in.
            var sessionBytes = 0L
            var silentBytes = 0L
            var speechStarted = false
            // Same measured room as Vosk: a street and a bedroom do not share a
            // silence level (see [AdaptiveSpeechGate]).
            val gate = AdaptiveSpeechGate()
            var wasSpeaking = false
            var floorReported = false
            post { listener.onCalibrating() }
            val buffer = ByteArray(READ_BUFFER_BYTES)
            while (!stopRequested && !cancelRequested) {
                val n = recorder.read(buffer, 0, buffer.size)
                if (n < 0) {
                    if (!cancelRequested) post { listener.onError(SpeechToTextError.Failed) }
                    return
                }
                if (n == 0) continue
                // Тот же захват в диктофон: PCM-чанк уходит слушателю до декода.
                // Копия и абсолютный offset снимаются здесь, до Handler.post:
                // buffer переиспользуется, sessionBytes растёт на следующем кадре.
                enqueuePcmChunk(buffer, n, sessionBytes) { pcm, length, offset ->
                    post { listener.onPcmChunk(pcm, length, offset) }
                }
                sessionBytes += n
                // Поток: гипотеза обновляется каждые ~1 с речи, не ждёт паузы.
                streaming.onPcm(buffer, n)

                val rawLevel = audioLevelOf(buffer, n)
                val speaking = gate.observe(rawLevel)
                // The wave is drawn from these values, so they go out as often as
                // audio arrives (once per read, ≈ 64 ms) instead of on a timer.
                // The level is relative to the measured room: an absolute one is
                // pinned near the top on a street and says nothing.
                val display = gate.displayLevel(rawLevel)
                post { listener.onLevel(display) }
                if (!gate.isCalibrating && !floorReported) {
                    floorReported = true
                    val floor = gate.noiseFloor
                    post { listener.onNoiseFloor(floor) }
                }
                if (speaking != wasSpeaking) {
                    wasSpeaking = speaking
                    if (speaking) post { listener.onSpeechStart() } else post { listener.onSpeechEnd() }
                }
                // The calibration window is neither speech nor silence, and the
                // audio still goes into the phrase buffer: the first words may
                // already be in it.
                if (!gate.isCalibrating) {
                    if (speaking) {
                        silentBytes = 0
                        speechStarted = true
                    } else {
                        silentBytes += n
                    }
                }

                val endOfSpeech = profile.endOfSpeechSilenceMs > 0 && speechStarted &&
                    silentBytes >= profile.endOfSpeechSilenceMs * BYTES_PER_MS
                val noSpeech = profile.initialSilenceMs > 0 && !speechStarted &&
                    silentBytes >= profile.initialSilenceMs * BYTES_PER_MS
                // sessionBytes — абсолютное смещение от старта сессии для
                // onPcmChunk/сегментов; на maxSessionMs его не сбрасываем:
                // cap завершает сессию, а offsets внутри неё остаются сквозными.
                val capped = sessionCapReached(profile, sessionBytes, BYTES_PER_MS)
                if (capped) {
                    val result = streaming.onFinalPcm()
                    finaliseStreaming(streaming, listener, alreadyFinal = result)
                    return
                }
                if (endOfSpeech) {
                    // Тишина после слов закрывает сессию ровно один раз. Даже
                    // пустой финал завершает её: streaming уже finalized, и
                    // продолжать цикл значит слушать движок, который больше не
                    // отдаёт onPcm — следующее слово потерялось бы.
                    val result = streaming.onFinalPcm()
                    finaliseStreaming(streaming, listener, alreadyFinal = result)
                    return
                }
                if (noSpeech) {
                    post { listener.onFinalising() }
                    post { listener.onError(SpeechToTextError.NoMatch) }
                    return
                }
            }

            if (cancelRequested) return
            // stop(): decode whatever is still buffered and report the transcript.
            accumulated = streaming.onFinalPcm()
            finaliseStreaming(streaming, listener, alreadyFinal = accumulated)
        } catch (t: Throwable) {
            if (!cancelRequested) post { listener.onError(SpeechToTextError.Failed) }
        } finally {
            try {
                recorder?.stop()
            } catch (_: Throwable) {
            }
            recorder?.release()
            // A session that outlived its join timeout must not clear the field
            // a newer session has already taken.
            if (worker === Thread.currentThread()) worker = null
        }
    }

    /**
     * Ends the session from the streaming session: reports the final
     * transcript, or «nothing heard». [alreadyFinal] avoids a second decode
     * when the caller already finalised the tail (stop path).
     */
    private fun finaliseStreaming(
        streaming: StreamingDictationSession,
        listener: SpeechToTextListener,
        alreadyFinal: String? = null,
    ) {
        post { listener.onFinalising() }
        val result = alreadyFinal ?: streaming.onFinalPcm()
        if (result.isEmpty()) {
            post { listener.onError(SpeechToTextError.NoMatch) }
        } else {
            post { listener.onResult(result) }
        }
    }

    private fun post(block: () -> Unit) {
        mainHandler.post(block)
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

        /** Real silence that ends the phrase — the same rule Vosk runs under. */
        const val END_OF_SPEECH_SILENCE_MS = 3_000L

        /** Silence before the first word: «ничего не расслышал», then listen again. */
        const val INITIAL_SILENCE_MS = 8_000L

        /** Long enough for one buffer read plus cleanup to finish. */
        const val SESSION_JOIN_TIMEOUT_MS = 1500L
    }
}
