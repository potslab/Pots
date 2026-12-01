// Hermes as a chat engine: one turn is POST /api/sessions/{id}/chat/stream and the SSE frames it
// answers with (the contract this build implements, and its behaviour as a user sees it, is written
// down in docs/features/agent-profiles.md § "Hermes chat"; Hermes pinned at v0.23.3).
//
// The stream is read through Ktor's SSE plugin, not by hand: with this Ktor version a plain
// `client.post` returns only after the response body has ended (checked over a real loopback socket),
// so a hand-read channel would deliver the whole answer at once and never stream. The plugin is the
// client path that hands frames over as they arrive.
//
// Secret safety: the bearer/basic value is only ever put on the wire. Nothing here logs, and every
// failure leaves as a closed-set BackendError — never as an exception message, which can quote the
// request and therefore the key.

package com.pusios.pots.data

import io.ktor.client.HttpClient
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.sse.SSEClientException
import io.ktor.client.plugins.sse.sse
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.basicAuth
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.sse.ServerSentEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * One Hermes `api_server` turn.
 *
 * [sessionId] is the profile's remembered session, so the conversation continues where it stopped;
 * a null/blank value opens a new one and reports it through [onSessionId] (the profile persists it,
 * this object holds no storage). [readIdleTimeoutMs] is the whole liveness rule for the stream: it
 * is a dead-socket backstop, not a limit on the engine's thinking time — see its default.
 */
class HermesApiServerBackend(
    private val connection: BackendConnection,
    private val secret: String,
    sessionId: String?,
    private val onSessionId: (String) -> Unit,
    private val client: HttpClient,
    private val readIdleTimeoutMs: Long = READ_IDLE_TIMEOUT_MS,
) : AgentChatBackend {

    private var sessionId: String? = sessionId?.takeIf { it.isNotBlank() }
    private var activeRunId: String? = null

    /**
     * A turn as a flow of events. A failure is the last event, not an exception, so the chat runner
     * has one error path; cancellation is the one thing that still propagates as an exception —
     * otherwise a stopped turn would look like a finished one.
     */
    override suspend fun send(message: String, images: List<String>): Flow<BackendEvent> = flow {
        try {
            emitAll(turn(message, images))
        } catch (e: BackendChatException) {
            emit(BackendEvent.Failed(e.error))
        }
    }

    override suspend fun approve(requestId: String, choice: String): Boolean {
        val runId = activeRunId ?: return false
        val response = try {
            withTimeout(APPROVAL_TIMEOUT_MS) {
                client.post("$baseUrl/v1/runs/$runId/approval") {
                    authorize()
                    contentType(ContentType.Application.Json)
                    setBody(JsonObject(mapOf("request_id" to JsonPrimitive(requestId), "choice" to JsonPrimitive(choice))).toString())
                }
            }
        } catch (e: TimeoutCancellationException) {
            return false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return false
        }
        return response.status.value in 200..299
    }

    /**
     * Asks Hermes to stop the run. Closing the stream also interrupts the run server-side, so this
     * is the explicit half of one cancel — one request, never retried, and a failure is ignored on
     * purpose: there is nothing useful to tell the user about a stop that did not land.
     */
    override suspend fun cancel() {
        val runId = activeRunId ?: return
        withContext(NonCancellable) {
            try {
                withTimeout(STOP_TIMEOUT_MS) {
                    client.post("$baseUrl/v1/runs/$runId/stop") { authorize() }
                }
            } catch (e: CancellationException) {
                // The timeout's own cancellation: the stop did not land, and that is not an error.
            } catch (e: Exception) {
                // Best effort by design.
            }
        }
    }

    private fun turn(message: String, images: List<String>): Flow<BackendEvent> = channelFlow {
        activeRunId = null
        // The plugin owns the socket and pushes frames here; this coroutine is the only one that
        // emits, so the events stay in one flow and a stalled read can be timed out per frame.
        val frames = Channel<ServerSentEvent>(Channel.BUFFERED)
        // A frame handed over already means the turn ran on the server: replaying it into a new
        // session would post the same question twice, so the recovery below is one-shot and only
        // before the first frame.
        var streamed = false
        val reader = launch {
            var retriedSession = false
            try {
                while (true) {
                    val session = try {
                        ensureSession()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: BackendChatException) {
                        frames.close(e)
                        return@launch
                    } catch (e: Exception) {
                        frames.close(BackendChatException(transportError(e)))
                        return@launch
                    }
                    try {
                        client.sse(
                            "$baseUrl/api/sessions/$session/chat/stream",
                            {
                                // The builder defaults to GET and would drop the message: the
                                // endpoint is POST /api/sessions/{id}/chat/stream with the turn
                                // as its JSON body.
                                method = HttpMethod.Post
                                authorize()
                                contentType(ContentType.Application.Json)
                                setBody(chatBody(message, images))
                            },
                        ) {
                            incoming.collect {
                                frames.send(it)
                                streamed = true
                            }
                        }
                        frames.close()
                        return@launch
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: SSEClientException) {
                        val status = e.response?.status
                        // A remembered session dies with the server process — every restart of
                        // the gateway forgets every id — and the api_server answers the stream
                        // with 404 session_not_found. Without this the chat stayed broken until
                        // the profile was cleared, even though the connection probe kept passing.
                        // Nothing has run yet, so the same turn is replayed into a fresh session.
                        if (status == HttpStatusCode.NotFound && !retriedSession && !streamed) {
                            retriedSession = true
                            sessionId = null
                            continue
                        }
                        // A rejected or non-SSE answer: the status is the only part worth keeping.
                        frames.close(BackendChatException(status?.toBackendError() ?: BackendError.SERVER))
                        return@launch
                    } catch (e: Exception) {
                        frames.close(BackendChatException(transportError(e)))
                        return@launch
                    }
                }
            } catch (e: CancellationException) {
                throw e
            }
        }
        val content = StringBuilder()
        var status = FinishStatus.COMPLETED
        var terminal = false
        try {
            while (true) {
                val result = try {
                    withTimeout(readIdleTimeoutMs) { frames.receiveCatching() }
                } catch (e: TimeoutCancellationException) {
                    send(BackendEvent.Failed(BackendError.TIMEOUT))
                    return@channelFlow
                }
                val frame = result.getOrNull() ?: run {
                    // The reader ended on an error, or the socket closed: either way the turn
                    // cannot continue, and the error (if any) is the one the UI should phrase.
                    (result.exceptionOrNull() as? BackendChatException)?.let { throw it }
                    break
                }
                val payload = parseObject(frame.data.orEmpty()) ?: continue
                payload.text("run_id")?.let { activeRunId = it }
                when (frame.event) {
                    "assistant.delta" -> payload.text("delta")?.takeIf { it.isNotEmpty() }?.let {
                        send(BackendEvent.Text(it, payload.text("message_id").orEmpty()))
                    }

                    // `tool.progress` is the model's thinking stream and stays in the thinking
                    // block; `assistant.commentary` is the prose it writes beside its tool calls —
                    // answer text the owner must see, so it rides the bubble like a delta.
                    "tool.progress" -> payload.text("delta")?.takeIf { it.isNotEmpty() }?.let {
                        send(BackendEvent.Reasoning(it))
                    }

                    // Skipped when the same text already arrived as deltas: one copy, not two.
                    "assistant.commentary" -> if (!payload.flag("already_streamed")) {
                        payload.text("text")?.takeIf { it.isNotBlank() }?.let {
                            send(BackendEvent.Text(it, payload.text("message_id").orEmpty()))
                        }
                    }

                    "tool.started", "tool.completed", "tool.failed" -> send(
                        BackendEvent.ToolCall(
                            name = payload.text("tool_name").orEmpty(),
                            preview = payload.text("preview").orEmpty(),
                            phase = when (frame.event) {
                                "tool.started" -> ToolPhase.STARTED
                                "tool.completed" -> ToolPhase.COMPLETED
                                else -> ToolPhase.FAILED
                            },
                        ),
                    )

                    "approval.request" -> send(
                        BackendEvent.ApprovalRequest(
                            requestId = payload.text("request_id").orEmpty(),
                            command = payload.text("command").orEmpty(),
                            description = payload.text("description").orEmpty(),
                            choices = payload.stringList("choices"),
                        ),
                    )

                    "assistant.completed" -> {
                        payload.text("content")?.let {
                            content.setLength(0)
                            content.append(it)
                        }
                        status = when {
                            payload.flag("interrupted") -> FinishStatus.INTERRUPTED
                            payload.flag("partial") -> FinishStatus.PARTIAL
                            else -> FinishStatus.COMPLETED
                        }
                    }

                    "run.completed" -> {
                        terminal = true
                        val partial = payload.flag("partial")
                        send(BackendEvent.Finished(if (partial) FinishStatus.PARTIAL else FinishStatus.COMPLETED, content.toString()))
                    }

                    // A failed run that still produced text is a partial answer, not a lost one:
                    // the iteration budget and a mid-turn refusal both land here.
                    "run.failed" -> {
                        terminal = true
                        if (content.isEmpty()) {
                            send(BackendEvent.Failed(BackendError.SERVER))
                        } else {
                            send(BackendEvent.Finished(FinishStatus.PARTIAL, content.toString()))
                        }
                    }

                    "run.cancelled" -> {
                        terminal = true
                        send(BackendEvent.Finished(FinishStatus.CANCELLED, content.toString()))
                    }

                    "error" -> {
                        terminal = true
                        send(BackendEvent.Failed(BackendError.SERVER))
                    }

                    "done" -> {
                        if (!terminal) {
                            terminal = true
                            send(BackendEvent.Finished(status, content.toString()))
                        }
                    }

                    else -> Unit // Unknown events are part of the contract's future, not an error.
                }
                if (terminal) break
            }
        } catch (e: CancellationException) {
            // The owner stopped the turn: the stream dies here, and the explicit stop goes out on
            // a non-cancelled context so it is not dropped with the coroutine.
            cancel()
            throw e
        } finally {
            reader.cancel()
        }
        if (!terminal) send(BackendEvent.Failed(BackendError.STREAM_BROKEN))
    }

    private suspend fun ensureSession(): String {
        sessionId?.let { return it }
        val response = try {
            withTimeout(SESSION_TIMEOUT_MS) {
                client.post("$baseUrl/api/sessions") {
                    authorize()
                    contentType(ContentType.Application.Json)
                    setBody("{}")
                }
            }
        } catch (e: TimeoutCancellationException) {
            throw BackendChatException(BackendError.TIMEOUT)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw BackendChatException(transportError(e))
        }
        if (response.status.value !in 200..299) {
            response.drainQuietly()
            throw BackendChatException(response.status.toBackendError())
        }
        val body = try {
            response.bodyAsText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw BackendChatException(BackendError.SERVER)
        }
        val root = parseObject(body) ?: throw BackendChatException(BackendError.SERVER)
        // Hermes 201s the session wrapped in an envelope — `{"object": "hermes.session",
        // "session": {"id": …}}` — while the shape this adapter was first written against put `id`
        // at the top level. Both are read: the chat cannot start without an id, and a probe that
        // passed must not be followed by a chat that dies on a one-level difference.
        val id = root.text("id") ?: (root["session"] as? JsonObject)?.text("id")
        if (id.isNullOrBlank()) throw BackendChatException(BackendError.SERVER)
        sessionId = id
        onSessionId(id)
        return id
    }

    /**
     * The endpoint takes a plain string for a text-only turn and the vision content shape for one
     * with images — a string would drop them silently, and `image_url` is the only attachment type
     * it accepts.
     */
    private fun chatBody(message: String, images: List<String>): String {
        val content: JsonElement = if (images.isEmpty()) {
            JsonPrimitive(message)
        } else {
            JsonArray(
                listOf(JsonObject(mapOf("type" to JsonPrimitive("text"), "text" to JsonPrimitive(message)))) +
                    images.map {
                        JsonObject(
                            mapOf(
                                "type" to JsonPrimitive("image_url"),
                                "image_url" to JsonObject(mapOf("url" to JsonPrimitive(it))),
                            ),
                        )
                    },
            )
        }
        return JsonObject(mapOf("message" to content)).toString()
    }

    private fun HttpRequestBuilder.authorize() {
        when (connection.auth) {
            BackendAuth.BEARER -> bearerAuth(secret)
            BackendAuth.BASIC -> basicAuth(connection.username, secret)
        }
    }

    private val baseUrl: String get() = connection.baseUrl.trim().trimEnd('/')

    private suspend fun HttpResponse.drainQuietly() {
        try {
            bodyAsText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The status already decided the outcome; the body is only drained to free the socket.
        }
    }

    private fun transportError(e: Exception): BackendError = if (e is HttpRequestTimeoutException || e is ConnectTimeoutException) BackendError.TIMEOUT else BackendError.UNREACHABLE

    private fun HttpStatusCode.toBackendError(): BackendError = when (value) {
        401, 403 -> BackendError.UNAUTHORIZED

        // The api_server refuses a session another surface (panel, CLI) is holding.
        409 -> BackendError.SESSION_OWNED

        429 -> BackendError.TOO_MANY_RUNS

        else -> BackendError.SERVER
    }

    internal companion object {
        /**
         * How long a silent stream may stay silent. It is a backstop for a socket that died without
         * an error — not a limit on how long the engine may think.
         *
         * Measured against the live api_server (a three-command turn): the first frame arrived
         * 32 s after the request, and a tool-heavy turn ran 96 s over six API calls, while the
         * server sent **no** `: keepalive` comments in that stream at all. Ktor's SSE plugin does
         * not hand comments to the reader, so silence between frames is normal and the old 30 s
         * rule killed live turns mid-answer. Three minutes is still a real liveness check: a
         * dropped connection raises an error on the socket long before it, and Stop is instant.
         */
        internal const val READ_IDLE_TIMEOUT_MS = 180_000L
        const val SESSION_TIMEOUT_MS = 10_000L
        const val APPROVAL_TIMEOUT_MS = 10_000L
        const val STOP_TIMEOUT_MS = 5_000L
    }
}

private fun parseObject(text: String): JsonObject? = try {
    SharedJson.parseToJsonElement(text).jsonObject
} catch (e: Exception) {
    null
}

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.flag(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull == true

private fun JsonObject.stringList(key: String): List<String> = (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()
