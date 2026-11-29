// The chat-turn contract every non-native engine fills in (3.22.0).
//
// The UI never asks which engine answered: the repository runs one turn through [AgentChatBackend]
// and writes the same History rows (USER / ASSISTANT / TOOL_EXECUTING / TOOL), the same `isLoading`
// and the same UiError as the native path. Hermes is the first implementation; the native Pots
// engine is the reference for what those rows must look like.

package com.pusios.pots.data

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.Flow

/** One observable step of a single chat turn, whatever engine produced it. */
sealed interface BackendEvent {
    /** A text chunk of the answer; [messageId] groups chunks of one assistant message. */
    data class Text(val delta: String, val messageId: String) : BackendEvent

    /**
     * A chunk of the model's reasoning, kept out of the answer body: the chat renders it in the
     * thinking block, never as the reply.
     */
    data class Reasoning(val delta: String) : BackendEvent

    /** A tool the engine started, finished or failed; [preview] is the engine's one-line summary. */
    data class ToolCall(val name: String, val preview: String, val phase: ToolPhase) : BackendEvent

    /** The engine needs the owner's permission before it runs [command]; answer with [approve]. */
    data class ApprovalRequest(
        val requestId: String,
        val command: String,
        val description: String,
        val choices: List<String>,
    ) : BackendEvent

    /** The turn ended on its own; [content] is the final answer text (deltas may have been partial). */
    data class Finished(val status: FinishStatus, val content: String) : BackendEvent

    /** The turn cannot continue; the runner turns this into a [BackendChatException]. */
    data class Failed(val error: BackendError) : BackendEvent
}

enum class ToolPhase {
    STARTED,
    COMPLETED,
    FAILED,
}

enum class FinishStatus {
    COMPLETED,

    /** The engine stopped early but its text is usable (partial answer, iteration budget). */
    PARTIAL,
    INTERRUPTED,
    CANCELLED,
}

/**
 * Why a turn failed, as a closed set the UI phrases with its own resources.
 *
 * Deliberately not a message: a transport exception or a server error body can quote the request,
 * and the request carries the backend key. Nothing here is ever built from that text.
 */
enum class BackendError {
    /** 401/403 — the address answers, the key is wrong. */
    UNAUTHORIZED,

    /** 429 — Hermes' `max_concurrent_runs` is spent. */
    TOO_MANY_RUNS,

    /** 409 `permission_denied` — another surface (panel, CLI) owns this session. */
    SESSION_OWNED,

    /** The read idle window passed with no frame; Hermes sends a keepalive every 10 s. */
    TIMEOUT,

    /** The stream ended without a terminal event — a dropped connection, not a finished turn. */
    STREAM_BROKEN,

    /** The host is not reachable at all. */
    UNREACHABLE,

    /** Any other non-2xx answer or an `error` frame. */
    SERVER,

    /** The engine accepts only images, and the turn carried something else. */
    UNSUPPORTED_ATTACHMENT,

    /** A Hermes profile with no address saved: nothing to connect to. */
    MISSING_CONNECTION,
}

/** A tool approval waiting for the owner; the chat screen renders it as a dialog. */
@Immutable
data class BackendApprovalRequest(
    val requestId: String,
    val command: String,
    val description: String,
    /** The engine's own tokens (`once`, `session`, `always`, `deny`), never invented here. */
    val choices: List<String>,
)

/** What the runner throws when a backend reports a [BackendError]; mapped in `toUiError()`. */
class BackendChatException(val error: BackendError) : Exception("backend error: $error")

/**
 * One chat engine. [send] is a single turn: the flow ends after a terminal event, and a failure is
 * an event ([BackendEvent.Failed]), not an exception — so the runner has exactly one error path.
 *
 * No retries live behind this interface: a retried `send` would post the same message into the
 * engine's session twice, and the engine keeps the history.
 */
interface AgentChatBackend {
    /**
     * One turn: [message] plus [images] as `data:image/...` URLs (the only attachment shape the
     * Hermes endpoint accepts). The flow ends after a terminal event, and a failure is an event
     * ([BackendEvent.Failed]), not an exception — so the runner has exactly one error path.
     *
     * No retries live behind this interface: a retried `send` would post the same message into the
     * engine's session twice, and the engine keeps the history.
     */
    suspend fun send(message: String, images: List<String> = emptyList()): Flow<BackendEvent>

    /** Answers the pending [BackendEvent.ApprovalRequest]; false when the engine no longer waits. */
    suspend fun approve(requestId: String, choice: String): Boolean

    /** Stops the turn in flight; safe to call when nothing runs. */
    suspend fun cancel()
}
