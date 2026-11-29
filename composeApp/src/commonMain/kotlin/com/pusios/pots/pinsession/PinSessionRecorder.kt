// The continuous session's engine side: one microphone, one gate, one list of
// kept fragments. The session ends when the user says so (or at the «забыл
// выключить» cap), not when the recognizer thinks a phrase is over — that is the
// whole difference between «Пин» and the hands-free dialogue, and it is decided
// by the [RecognitionProfile] this recorder starts its sessions with.

package com.pusios.pots.pinsession

import com.pusios.pots.handsfree.RecognitionProfile
import com.pusios.pots.handsfree.SpeechToText
import com.pusios.pots.handsfree.SpeechToTextError
import com.pusios.pots.handsfree.SpeechToTextListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The «забыл выключить» bounds. Past either one the session closes softly with its result. */
data class PinSessionLimits(
    /** Two hours of continuous audio: the Vosk measurement shows a flat RSS plateau. */
    val maxDurationMs: Long = 2 * 60 * 60 * 1_000L,
    /** ~20 s per fragment, so this is the same two hours with a wide margin. */
    val maxSegments: Int = 2_000,
)

/** What the session indicator is doing. */
enum class PinRecorderPhase {
    /** No session. */
    Idle,

    /** The microphone is open and fragments are being judged. */
    Listening,

    /** The microphone is closed on purpose; the session is kept and can be resumed. */
    Paused,

    /** The microphone is closed and the transcript is ready to be analysed. */
    Finished,

    /** The engine is not there or refused to start. */
    Unavailable,
}

/** Everything the session bubble draws. */
data class PinRecorderState(
    val phase: PinRecorderPhase = PinRecorderPhase.Idle,
    val startedAtMs: Long = 0,
    /** Fragments the gate kept, not the ones it dropped. */
    val segmentCount: Int = 0,
    /** Fragments the gate threw away — the debug line of the card, and the proof that it works. */
    val droppedCount: Int = 0,
    /** The tail of the last kept fragment, for the live line under the wave. */
    val lastText: String = "",
    /** The microphone level, 0..1 — the wave is drawn from it. */
    val level: Float = 0f,
    val error: SpeechToTextError? = null,
    /** The cap closed the session, not the user. */
    val autoStopped: Boolean = false,
) {
    val isLive: Boolean get() = phase == PinRecorderPhase.Listening
}

/**
 * Runs one continuous session.
 *
 * Pure except for the engine: the clock, the gate and the persistence callback
 * are injected, so a test drives a session of any length through a fake
 * recognizer and asserts exactly what was kept and what was thrown away. The
 * recorder never logs a fragment — a transcript is somebody's conversation.
 *
 * [onKept] receives every fragment the gate accepted; [merged] tells the caller
 * that it *replaces* the last one instead of following it (a sentence the
 * recognizer cut in two). The caller writes it to the store at once, which is
 * what makes a process kill cost one fragment and not the session.
 */
class PinSessionRecorder(
    private val speechToText: SpeechToText?,
    private val clock: () -> Long,
    private val gate: SegmentGate = SegmentGate(),
    private val limits: PinSessionLimits = PinSessionLimits(),
    private val onKept: (segment: PinSegment, merged: Boolean) -> Unit = { _, _ -> },
    /**
     * Runs the «the engine never confirmed the stop» guard. Null disables it, which
     * is what a test that drives the callbacks by hand wants.
     */
    private val scope: CoroutineScope? = null,
) {

    private val _state = MutableStateFlow(PinRecorderState())
    val state: StateFlow<PinRecorderState> = _state.asStateFlow()

    private var onFinished: (() -> Unit)? = null

    /**
     * Set by [stop] and by nothing else.
     *
     * A pause closes the microphone through the same [SpeechToText.stop] call, and
     * every engine answers a stop with a result or an error — so without this flag
     * a pause would be indistinguishable from «завершить» and would start the
     * analysis instead of waiting for [resume].
     */
    private var finishing = false

    /**
     * Which engine run the callbacks belong to.
     *
     * A resume starts a new run, and the finalisation of the paused one may still
     * be in flight: it must not be read as the end of the new run.
     */
    private var run = 0

    /** Where the running engine's clock starts; a resumed session continues the old numbering. */
    private var offsetMs = 0L

    /**
     * The session-time end of the last kept fragment.
     *
     * The engine's clock restarts with every run, so a resume has to shift it by
     * hand: without this, every fragment after «продолжить» would be stamped from
     * zero — the transcript would run backwards and the map prompt would date the
     * whole session to its first minute.
     */
    private var lastEndMs = 0L

    /** Starts a new session, or resumes [existing] after a pause or a kill. */
    fun start(existing: PinSession? = null) {
        val engine = speechToText
        if (engine == null || !engine.isAvailable) {
            _state.value = _state.value.copy(phase = PinRecorderPhase.Unavailable, error = SpeechToTextError.Unavailable)
            return
        }
        val now = clock()
        val startedAt = existing?.startedAtMs ?: now
        gate.reset(fromIndex = existing?.segments?.size ?: 0)
        // The engine counts bytes from its own start, the session from its own. The
        // last stored fragment's end plus the gate's merge gap keeps a resumed
        // transcript ordered and stops the first new fragment being glued to it.
        lastEndMs = existing?.segments?.lastOrNull()?.endMs ?: 0L
        offsetMs = continuationOffset()
        finishing = false
        _state.value = PinRecorderState(
            phase = PinRecorderPhase.Listening,
            startedAtMs = startedAt,
            segmentCount = existing?.segments?.size ?: 0,
            lastText = existing?.segments?.lastOrNull()?.text.orEmpty(),
        )
        engine.start(newListener(), RecognitionProfile.ContinuousSession)
    }

    /** Closes the microphone but keeps the session; [resume] continues it. */
    fun pause() {
        if (_state.value.phase != PinRecorderPhase.Listening) return
        // The phase moves first: every engine answers a stop with a result, and a
        // result that arrives while the session still reads «слушаю» would be the
        // engine's own cap — that is, the end of the session, which a pause is not.
        _state.value = _state.value.copy(phase = PinRecorderPhase.Paused, level = 0f)
        speechToText?.stop()
    }

    fun resume() {
        if (_state.value.phase != PinRecorderPhase.Paused) return
        // A session that is on its way out is not a session to resume.
        if (finishing) return
        val engine = speechToText
        if (engine == null || !engine.isAvailable) {
            _state.value = _state.value.copy(phase = PinRecorderPhase.Unavailable)
            return
        }
        finishing = false
        // A new engine run counts from zero, so the shift has to be recomputed from
        // the last kept fragment — otherwise everything after «продолжить» lands in
        // the first seconds of the session.
        offsetMs = continuationOffset()
        _state.value = _state.value.copy(phase = PinRecorderPhase.Listening, error = null)
        engine.start(newListener(), RecognitionProfile.ContinuousSession)
    }

    /** Ends the session: the microphone closes and the transcript is ready. */
    fun stop(autoStopped: Boolean = false) {
        val phase = _state.value.phase
        if (phase != PinRecorderPhase.Listening && phase != PinRecorderPhase.Paused) return
        // A second tap does not cut the tail of the first one short.
        if (finishing) return
        // The engine finalises asynchronously and its last fragment is the one the
        // user was saying when they tapped «стоп»: the session is closed here, but
        // the tail is still accepted (see [newListener]) until the engine answers.
        finishing = true
        _state.value = _state.value.copy(
            phase = PinRecorderPhase.Paused,
            level = 0f,
            autoStopped = autoStopped,
        )
        if (phase == PinRecorderPhase.Listening) {
            speechToText?.stop()
            awaitTail()
        } else {
            // Nothing is running (a paused session): there is no tail to wait for.
            finish(autoStopped)
        }
    }

    /**
     * The guard against an engine that never answers.
     *
     * A stop is normally confirmed with a result or an error, but a recognizer can
     * be cancelled underneath the session — Vosk's `cancel()` answers nothing at
     * all — and then the session would wait for a tail that never comes: no card,
     * and «Пин» refuses to start again because the recorder never left [Paused].
     * The session closes on its own instead, with whatever was already kept.
     */
    private fun awaitTail() {
        val scope = scope ?: return
        val current = run
        scope.launch {
            delay(TAIL_TIMEOUT_MS)
            if (run == current && finishing && _state.value.phase == PinRecorderPhase.Paused) {
                finish(_state.value.autoStopped)
            }
        }
    }

    /** Throws the session away without analysing it. */
    fun cancel() {
        run++
        finishing = false
        speechToText?.cancel()
        _state.value = PinRecorderState()
    }

    fun elapsedMs(): Long {
        val startedAt = _state.value.startedAtMs
        return if (startedAt == 0L) 0 else (clock() - startedAt).coerceAtLeast(0)
    }

    /**
     * True between a stop and the engine's answer: the microphone is closed, but the
     * session is ending and must not be offered as resumable. The bubble shows
     * «разбираю» for this, not «продолжить».
     */
    val isFinishing: Boolean get() = finishing

    fun onFinished(block: () -> Unit) {
        onFinished = block
    }

    /**
     * The shift that makes a fresh engine run continue the transcript: past the last
     * kept fragment, plus the gate's merge gap so the first new fragment is not glued
     * to the old one. Zero for a session that has not kept anything yet.
     */
    private fun continuationOffset(): Long = if (lastEndMs == 0L) 0L else lastEndMs + gate.mergeGapMs

    private fun finish(autoStopped: Boolean) {
        finishing = false
        _state.value = _state.value.copy(
            phase = PinRecorderPhase.Finished,
            level = 0f,
            autoStopped = autoStopped,
        )
        val callback = onFinished
        onFinished = null
        callback?.invoke()
    }

    /**
     * One engine run's callbacks.
     *
     * A listener per run, not one for the recorder's lifetime: a resume starts a new
     * run, and the finalisation of the paused one may still arrive afterwards. A
     * fragment that arrives after the session was closed is ignored — the engine
     * finalises asynchronously, and the last words of a stopped session belong to the
     * session only when they were kept while it was still live.
     */
    private fun newListener(): SpeechToTextListener {
        val myRun = ++run
        return object : SpeechToTextListener {

            private fun current(): Boolean = myRun == run

            override fun onLevel(level: Float) {
                if (!current() || _state.value.phase != PinRecorderPhase.Listening) return
                _state.value = _state.value.copy(level = level)
            }

            override fun onPartial(text: String) {
                if (!current() || _state.value.phase != PinRecorderPhase.Listening) return
                if (text.isBlank()) return
                _state.value = _state.value.copy(lastText = text.trim().takeLast(LIVE_TAIL_CHARS))
            }

            override fun onSegment(text: String, startMs: Long, endMs: Long) {
                if (!current()) return
                // Accepted while the session is live and while the engine is
                // finalising it after a stop: the last fragment is the one the user was
                // saying when they tapped «стоп».
                val phase = _state.value.phase
                if (phase != PinRecorderPhase.Listening && phase != PinRecorderPhase.Paused) return
                // The engine's clock restarts with every run; the session's does not.
                val raw = RawSegment(startMs + offsetMs, endMs + offsetMs, text)
                when (val verdict = gate.offer(raw)) {
                    is GateVerdict.Keep -> {
                        onKept(verdict.segment, verdict.merged)
                        lastEndMs = verdict.segment.endMs
                        val count = if (verdict.merged) {
                            _state.value.segmentCount
                        } else {
                            _state.value.segmentCount + 1
                        }
                        _state.value = _state.value.copy(
                            segmentCount = count,
                            lastText = verdict.segment.text.takeLast(LIVE_TAIL_CHARS),
                        )
                        if (count >= limits.maxSegments || elapsedMs() >= limits.maxDurationMs) {
                            stop(autoStopped = true)
                        }
                    }

                    is GateVerdict.Drop -> _state.value = _state.value.copy(
                        droppedCount = _state.value.droppedCount + 1,
                    )
                }
            }

            override fun onFinalising() = Unit

            override fun onResult(text: String) {
                if (!current()) return
                when (_state.value.phase) {
                    // The profile has no silence end, so a result while still
                    // listening is the engine's own cap: the session is over.
                    PinRecorderPhase.Listening -> finish(autoStopped = true)

                    // A result while paused is the finalisation of a stop — and only
                    // of a stop: a pause is confirmed here too, and must stay paused.
                    PinRecorderPhase.Paused -> if (finishing) finish(_state.value.autoStopped)

                    else -> Unit
                }
            }

            override fun onError(error: SpeechToTextError) {
                if (!current()) return
                when (_state.value.phase) {
                    // The microphone was taken away — a call, a revoked permission, an
                    // engine that died. A session with something in it is kept and the
                    // bubble offers «продолжить», which restarts the recognizer; nothing
                    // is analysed behind the user's back.
                    PinRecorderPhase.Listening -> if (_state.value.segmentCount > 0) {
                        _state.value = _state.value.copy(
                            phase = PinRecorderPhase.Paused,
                            level = 0f,
                            error = error,
                        )
                    } else {
                        // Nothing was heard at all: an empty session is not worth
                        // keeping, and saying so is better than a pause with no reason.
                        _state.value = _state.value.copy(error = error)
                        finish(autoStopped = false)
                    }

                    // The engine's own finalisation after a deliberate stop.
                    PinRecorderPhase.Paused -> if (finishing) finish(_state.value.autoStopped)

                    else -> Unit
                }
            }
        }
    }

    private companion object {
        /** The live line under the wave shows the tail of what is being said. */
        const val LIVE_TAIL_CHARS = 160

        /**
         * How long a stop waits for the engine's tail before closing the session
         * without it. Generous: a finalise on a phone is tens of milliseconds, and
         * the cost of being wrong here is a card that never appears.
         */
        const val TAIL_TIMEOUT_MS = 3_000L
    }
}
