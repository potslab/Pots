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
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Speech recognition for the hands-free dialogue loop, backed by a sherpa-onnx
 * neural model (GigaAM v4, transducer, with punctuation).
 *
 * Fully offline once the model is downloaded, and the most accurate of the
 * three engines on Russian. It is an **offline** (window) recognizer — no true
 * streaming transducer in this build — so the session feeds it bounded PCM
 * segments via [StreamingDictationSession].
 *
 * Two things this class owns beyond the model:
 *
 * 1. **Full-context windows.** GigaAM v4 is trained on a complete utterance.
 *    The default [DictationSegmentPolicy] therefore closes a segment only after
 *    a real phrase pause (1.2 s), decodes up to 30 s of speech as one window,
 *    and never cuts at a 300 ms word gap or at 12 s — those cuts produced
 *    mangled boundaries («любви… Смотрит», «грешной. Мои») and hallucinated
 *    extra words at the end of a phrase.
 * 2. **Decoding never blocks the microphone.** One decode of an 8–12 s window
 *    takes longer than 1 s even on a desktop CPU, so decoding inline on the
 *    `AudioRecord` read loop overran the recorder's buffer and dropped audio
 *    between every partial. Capture and decode are separate threads here: the
 *    read loop only copies chunks into a bounded queue, and the decode thread
 *    drains it into [StreamingDictationSession]. A slow decode costs latency
 *    (the queued audio is kept), never words. [SherpaSttModels.transcribe]
 *    serialises decodes on the shared recognizer.
 *
 * End-of-speech, levels and the room gate run exactly like [VoskSpeechToText].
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
    private val lock = Any()

    @Volatile
    private var current: Session? = null

    /**
     * The model is downloadable and the native runtime ships with the app, so
     * the engine is always offered; a missing model or a load failure surfaces
     * as a session error. Microphone permission is deliberately not part of
     * this (the button must stay visible so the user can ask for it).
     */
    override val isAvailable: Boolean
        get() = true

    /** One recognition run: capture thread, decode worker, its own cancel flags. */
    private inner class Session(
        private val listener: SpeechToTextListener,
        private val profile: RecognitionProfile,
    ) {
        @Volatile
        var stopRequested = false

        @Volatile
        var cancelRequested = false

        @Volatile
        var decoder: DecodeWorker? = null

        val thread: Thread = thread(name = "sherpa-stt", isDaemon = true) { run() }

        /** Non-blocking cancel signal for the decode side (used from the UI thread). */
        fun signalCancel() {
            cancelRequested = true
            decoder?.signalCancel()
        }

        private fun run() {
            val recognizer = SherpaSttModels.recognizer(context, modelId)
            if (recognizer == null) {
                if (!cancelRequested) post { listener.onError(SpeechToTextError.Failed) }
                return
            }

            val bufferSize = maxOf(
                AudioRecord.getMinBufferSize(SAMPLE_RATE_HZ, CHANNEL, ENCODING),
                READ_BUFFER_BYTES,
            )
            var record: AudioRecord? = null
            var worker: DecodeWorker? = null
            try {
                val capture = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    SAMPLE_RATE_HZ,
                    CHANNEL,
                    ENCODING,
                    bufferSize,
                )
                record = capture
                if (capture.state != AudioRecord.STATE_INITIALIZED) {
                    if (!cancelRequested) post { listener.onError(SpeechToTextError.Failed) }
                    return
                }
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
                    policy = DictationSegmentPolicy.forProfile(profile.segmentMs),
                    emitSegments = profile.emitSegments,
                    onPartial = { text -> post { listener.onPartial(text) } },
                    onSegment = { text, startMs, endMs -> post { listener.onSegment(text, startMs, endMs) } },
                )
                worker = DecodeWorker(
                    streaming = streaming,
                    onFinalising = { post { listener.onFinalising() } },
                    onResult = { text -> post { listener.onResult(text) } },
                    onEmpty = { post { listener.onError(SpeechToTextError.NoMatch) } },
                    onFailure = { post { listener.onError(SpeechToTextError.Failed) } },
                )
                decoder = worker
                capture.startRecording()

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
                    val n = capture.read(buffer, 0, buffer.size)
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
                    // Декод идёт в отдельном потоке: цикл чтения микрофона не ждёт
                    // нейросеть и буфер AudioRecord не переполняется. offer копирует
                    // чанк; ограничение очереди — только страховка от вечного лага.
                    worker.offer(buffer, n)
                    sessionBytes += n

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
                    if (capped || endOfSpeech) {
                        // Микрофон закрывается сразу: хвостовой декод может занять
                        // секунды, но следующая сессия не должна ждать его с открытым
                        // микрофоном. Результат постит поток декода.
                        stopRecorder(record)
                        record = null
                        worker.finish()
                        return
                    }
                    if (noSpeech) {
                        stopRecorder(record)
                        record = null
                        worker.signalCancel()
                        worker.cancelAndJoin()
                        post { listener.onFinalising() }
                        post { listener.onError(SpeechToTextError.NoMatch) }
                        return
                    }
                }

                if (cancelRequested) {
                    stopRecorder(record)
                    record = null
                    worker.signalCancel()
                    worker.cancelAndJoin()
                    return
                }
                // stop(): decode whatever is still buffered and report the transcript.
                stopRecorder(record)
                record = null
                worker.finish()
            } catch (t: Throwable) {
                if (!cancelRequested) post { listener.onError(SpeechToTextError.Failed) }
            } finally {
                stopRecorder(record)
                // An error path may leave the decode thread waiting for input.
                worker?.let { w ->
                    if (w.isAlive()) {
                        w.signalCancel()
                        w.cancelAndJoin()
                    }
                }
                // A session that outlived its join timeout must not clear the
                // field a newer session already took.
                val self = this
                synchronized(lock) {
                    if (current === self) current = null
                }
            }
        }
    }

    override fun start(
        listener: SpeechToTextListener,
        profile: RecognitionProfile,
    ) {
        if (!hasRecordPermission()) {
            listener.onError(SpeechToTextError.PermissionDenied)
            return
        }
        // A superseded session may still be winding down; wait it out so two
        // microphones are never open at once. The slot is cleared before the
        // join: the old session's finally must not block on this lock, and a
        // late finish must not clear the session started here.
        val previous = synchronized(lock) {
            val old = current
            current = null
            old
        }
        previous?.let { old ->
            old.signalCancel()
            old.thread.join(SESSION_JOIN_TIMEOUT_MS)
        }
        synchronized(lock) {
            current = Session(listener, profile)
        }
    }

    override fun stop() {
        current?.stopRequested = true
    }

    override fun cancel() {
        current?.signalCancel()
    }

    override fun release() {
        val session = synchronized(lock) {
            val old = current
            current = null
            old
        }
        session?.let {
            it.signalCancel()
            it.thread.join(SESSION_JOIN_TIMEOUT_MS)
        }
    }

    private fun stopRecorder(recorder: AudioRecord?) {
        if (recorder == null) return
        runCatching { recorder.stop() }
        runCatching { recorder.release() }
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

        /** Long enough for one buffer read plus cleanup to finish. */
        const val SESSION_JOIN_TIMEOUT_MS = 1500L

        /**
         * ~8 MB ≈ 4 minutes of 16 kHz PCM: the decoder may lag behind live
         * speech by a segment decode, never by this much. Backpressure only
         * kicks in if something is badly broken; audio is never dropped.
         */
        const val MAX_QUEUED_CHUNKS = 4096

        /** Decode thread wake-up interval when the queue is empty. */
        const val POLL_TIMEOUT_MS = 20L

        /** Backpressure retry slice; the queue only fills if decoding is minutes behind. */
        const val QUEUE_OFFER_TIMEOUT_MS = 100L
    }

    /**
     * Single decode thread draining captured PCM into [StreamingDictationSession].
     *
     * The capture thread calls [offer] (a cheap copy into the queue); the
     * decode thread calls the session's blocking `onPcm`, so a slow window costs
     * queue latency, not microphone samples. [finish] closes the input, waits
     * for the tail decode and lets the thread post `onFinalising` → result.
     */
    private inner class DecodeWorker(
        private val streaming: StreamingDictationSession,
        private val onFinalising: () -> Unit,
        private val onResult: (String) -> Unit,
        private val onEmpty: () -> Unit,
        private val onFailure: () -> Unit,
    ) {
        private val queue = ArrayBlockingQueue<ByteArray>(MAX_QUEUED_CHUNKS)
        private val closed = AtomicBoolean(false)
        private val cancelled = AtomicBoolean(false)

        private val thread: Thread = thread(name = "sherpa-stt-decode", isDaemon = true) { run() }

        fun offer(buffer: ByteArray, length: Int) {
            if (cancelled.get() || closed.get()) return
            val copy = buffer.copyOf(length)
            while (!cancelled.get() && !closed.get()) {
                if (queue.offer(copy, QUEUE_OFFER_TIMEOUT_MS, TimeUnit.MILLISECONDS)) return
            }
        }

        private fun run() {
            try {
                while (true) {
                    val chunk = queue.poll(POLL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                    if (chunk != null) {
                        if (cancelled.get()) break
                        streaming.onPcm(chunk)
                        continue
                    }
                    if (cancelled.get()) break
                    if (closed.get() && queue.isEmpty()) break
                }
                if (cancelled.get()) return
                onFinalising()
                val result = streaming.onFinalPcm()
                if (cancelled.get()) return
                if (result.isEmpty()) onEmpty() else onResult(result)
            } catch (t: Throwable) {
                if (!cancelled.get()) onFailure()
            }
        }

        fun isAlive(): Boolean = thread.isAlive

        /** Closes input, lets the queue drain and waits for the final decode. */
        fun finish() {
            closed.set(true)
            thread.join()
        }

        /** Non-blocking stop signal (safe from the UI thread). */
        fun signalCancel() {
            cancelled.set(true)
            closed.set(true)
            queue.clear()
        }

        /** Waits briefly for a decode already in flight after [signalCancel]. */
        fun cancelAndJoin() {
            signalCancel()
            thread.join(SESSION_JOIN_TIMEOUT_MS)
        }
    }
}
