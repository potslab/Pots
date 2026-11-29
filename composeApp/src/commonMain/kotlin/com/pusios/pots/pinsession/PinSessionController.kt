// The session as the overlay drives it: start, pause, finish, and the analysis
// that turns a transcript into a card.
//
// This is the only place where a session becomes a message. It owns the recorder
// (so every kept fragment is written to the store the moment the gate accepts
// it), it runs the two-pass analysis off the main thread, and it posts exactly
// one message — the fenced `pin-session` block with the session id. Nothing the
// analysis produced is created here: the card's own buttons are the only path to
// the calendar, the tasks and the notes.

package com.pusios.pots.pinsession

import com.pusios.pots.handsfree.SpeechToText
import com.pusios.pots.handsfree.SpeechToTextError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** What the overlay's bubble and the card are doing. */
enum class PinRunPhase {
    /** No session at all. */
    Idle,

    /** The microphone is open and fragments are landing. */
    Listening,

    /** The microphone is closed on purpose; the session can be resumed. */
    Paused,

    /** The transcript is being structured. */
    Analysing,
}

/** One snapshot of the session for the bubble. */
data class PinRunState(
    val phase: PinRunPhase = PinRunPhase.Idle,
    val sessionId: String? = null,
    val startedAtMs: Long = 0,
    val segments: Int = 0,
    /** Fragments the gate threw away — the card's proof that the filter works. */
    val dropped: Int = 0,
    val lastText: String = "",
    val level: Float = 0f,
    val error: SpeechToTextError? = null,
    /** A refusal the user has to see («ничего не распознано»). */
    val message: String? = null,
) {
    val isLive: Boolean get() = phase == PinRunPhase.Listening || phase == PinRunPhase.Paused
}

/**
 * Runs one session end to end.
 *
 * [start] resumes the session a kill left behind instead of starting a second
 * one, and only within [RESUME_WINDOW_MS]: a session from yesterday is not
 * resumed silently, it waits for the retention purge.
 */
@OptIn(ExperimentalTime::class)
class PinSessionController(
    private val store: PinSessionStore,
    speechToText: SpeechToText?,
    private val model: PinModel,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val engine: String = "",
    /** Posts the card's message into the chat. */
    private val postMessage: suspend (String) -> Unit = {},
) {

    private val recorder = PinSessionRecorder(
        speechToText = speechToText,
        clock = now,
        onKept = ::keep,
        // The stop guard runs here: the scope outlives the overlay window, so a
        // session closed by the window still gets its card.
        scope = scope,
    )

    private val _state = MutableStateFlow(PinRunState())
    val state: StateFlow<PinRunState> = _state.asStateFlow()

    private var session: PinSession? = null
    private var analysisJob: Job? = null

    init {
        recorder.onFinished { analysisJob = scope.launch { analyse() } }
        scope.launch {
            recorder.state.collect { recorded ->
                val current = _state.value
                _state.value = current.copy(
                    phase = when (recorded.phase) {
                        PinRecorderPhase.Listening -> PinRunPhase.Listening
                        // A stop closes the microphone through the same call as a
                        // pause and waits for the engine's tail; that wait is the
                        // beginning of the analysis, not a session the user can
                        // resume, so the bubble must not offer «продолжить» there.
                        PinRecorderPhase.Paused ->
                            if (recorder.isFinishing) PinRunPhase.Analysing else PinRunPhase.Paused

                        PinRecorderPhase.Finished -> PinRunPhase.Analysing
                        // The recorder going idle is either a cancel or the end of an
                        // analysis; the analysis keeps its own phase until it lands.
                        PinRecorderPhase.Idle, PinRecorderPhase.Unavailable ->
                            if (current.phase == PinRunPhase.Analysing) PinRunPhase.Analysing else PinRunPhase.Idle
                    },
                    segments = recorded.segmentCount,
                    dropped = recorded.droppedCount,
                    lastText = recorded.lastText,
                    level = recorded.level,
                    error = recorded.error,
                )
            }
        }
    }

    /** Elapsed session time, pause included: the number the card will show. */
    fun elapsedMs(): Long {
        val startedAt = _state.value.startedAtMs
        return if (startedAt == 0L) 0 else (now() - startedAt).coerceAtLeast(0)
    }

    /** Starts a session, or resumes the one a kill left behind. */
    fun start() {
        if (_state.value.phase != PinRunPhase.Idle) return
        runCatching { store.purgeExpired() }
        // A kill in the middle of an analysis leaves a transcript and no card: it
        // is re-run here, in the background, instead of waiting for the retention
        // purge. The new session is unaffected — the two do not share state.
        store.interruptedAnalysis()
            ?.takeIf { now() - it.startedAtMs < RESUME_WINDOW_MS }
            ?.let { orphan -> scope.launch { analyse(orphan) } }
        val resumable = store.unfinished()?.takeIf { now() - it.startedAtMs < RESUME_WINDOW_MS }
        if (resumable != null) {
            session = resumable
            _state.value = PinRunState(
                phase = PinRunPhase.Listening,
                sessionId = resumable.id,
                startedAtMs = resumable.startedAtMs,
                segments = resumable.segments.size,
                lastText = resumable.segments.lastOrNull()?.text.orEmpty(),
            )
            recorder.start(resumable)
            return
        }
        val started = now()
        val fresh = PinSession(id = "pin-$started", startedAtMs = started, engine = engine)
        session = fresh
        store.save(fresh)
        _state.value = PinRunState(phase = PinRunPhase.Listening, sessionId = fresh.id, startedAtMs = started)
        recorder.start()
    }

    fun pause() = recorder.pause()

    fun resume() = recorder.resume()

    /** «Завершить»: the tail is awaited and the analysis starts when it lands. */
    fun finish() = recorder.stop()

    /** Throws the session away: the microphone closes and the file goes. */
    fun discard() {
        val id = _state.value.sessionId
        recorder.cancel()
        analysisJob?.cancel()
        analysisJob = null
        session = null
        if (id != null) {
            store.delete(id)
            PinSessionCards.forget(id)
        }
        _state.value = PinRunState()
    }

    /** Called by the recorder for every fragment the gate kept. */
    private fun keep(segment: PinSegment, merged: Boolean) {
        val current = session ?: return
        val segments = if (merged) {
            current.segments.dropLast(1) + segment
        } else {
            current.segments + segment
        }
        val next = current.copy(segments = segments)
        session = next
        // Written now, not at the end: a kill costs the fragment being decoded.
        store.save(next)
    }

    /**
     * Structures [target] and leaves its card in the chat.
     *
     * A null [target] means the session this controller is running: the phase
     * moves to «разбираю» and back to idle. A non-null one is a session a kill
     * left behind, re-run at [start] — it has no bubble of its own, so the state
     * of the new session is not touched.
     */
    private suspend fun analyse(target: PinSession? = null) {
        val current = target ?: session ?: return
        val live = target == null
        val endedAt = now()
        if (live) _state.value = _state.value.copy(phase = PinRunPhase.Analysing, level = 0f)
        if (current.segments.isEmpty()) {
            // Nothing was heard: there is no session worth a card, and saying so
            // is better than an analysis of nothing. The chat is where the card
            // would have been, so the sentence goes there — a bubble that merely
            // reset would look like a bug.
            if (live) {
                session = null
                _state.value = PinRunState(message = EMPTY_SESSION_TEXT)
                postMessage(EMPTY_SESSION_TEXT)
            }
            store.delete(current.id)
            return
        }
        val ended = current.copy(state = PinSessionState.Analysing, endedAtMs = endedAt)
        if (live) session = ended
        store.save(ended)
        val outcome = PinAnalyzer(model).analyse(
            session = ended,
            nowMs = endedAt,
            sessionStartIso = Instant.fromEpochMilliseconds(ended.startedAtMs).toString(),
        )
        val finished = ended.copy(
            state = if (outcome.result != null) PinSessionState.Ready else PinSessionState.Failed,
            result = outcome.result,
            windowsAnalysed = outcome.windowsAnalysed,
            windowsTotal = outcome.windowsTotal,
            failure = outcome.failure,
        )
        if (live) session = finished
        store.save(finished)
        // The card is shown from the store, so the same object the user sees is
        // the object the buttons act on.
        PinSessionCards.publish(finished)
        postMessage(pinSessionBlock(finished.id))
        if (live) _state.value = PinRunState()
    }

    private companion object {
        /** A session older than this is not resumed on a tap: it is not «the one I was in». */
        const val RESUME_WINDOW_MS = 6L * 60 * 60 * 1000

        /** What the chat is told when a session ends without a single kept fragment. */
        const val EMPTY_SESSION_TEXT = "ничего не распознано — сессия пуста"
    }
}

/**
 * The message of a finished session: the fenced block the chat renders as the
 * card, and nothing else. The summary, the items and the decisions live in the
 * store — a message is capped and the card must outlive it.
 */
fun pinSessionBlock(sessionId: String): String =
    "```pin-session\n{\"sessionId\":\"$sessionId\"}\n```"
