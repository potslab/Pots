// The Hermes chat adapter, pinned by behaviour: what a turn emits, where the approval answer goes,
// and what a broken, silent or rejected connection becomes.
//
// The fake api_server is an HttpClient engine, not MockEngine: the adapter reads the answer through
// Ktor's SSE plugin, and the plugin refuses an engine that does not declare the SSE capability
// (MockEngine does not). The engine is also what keeps a stream open here — a real client returns
// from `post` only after the body has ended, so the plugin is what makes a frame arrive while the
// server is still talking.

package com.pusios.pots.data

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngineBase
import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.engine.callContext
import io.ktor.client.plugins.sse.DefaultClientSSESession
import io.ktor.client.plugins.sse.SSE
import io.ktor.client.plugins.sse.SSECapability
import io.ktor.client.plugins.sse.SSEClientContent
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpRequestPipeline
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpProtocolVersion
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.util.date.GMTDate
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.InternalAPI
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HermesApiServerBackendTest {

    @Test
    fun `a session wrapped in the hermes session envelope still starts the chat`() = streamingTest {
        // The shape the live api_server answers with: 201 and the session one level down. Reading
        // only the top level left the id empty, so the turn died before the first frame — while
        // «Проверить подключение» (a plain /v1/capabilities GET) kept saying everything was fine.
        val server = FakeHermes { request ->
            when (request.path) {
                "/api/sessions" -> Reply(
                    status = HttpStatusCode.Created,
                    body = """{"object":"hermes.session","session":{"id":"api_env","object":"hermes.session"}}""",
                )
                "/api/sessions/api_env/chat/stream" -> Reply(
                    stream = sse(frame("assistant.delta", """{"message_id":"msg_1","delta":"ок"}"""), frame("done", "{}")),
                )
                else -> Reply(status = HttpStatusCode.NotFound)
            }
        }
        var openedSession = ""
        val backend = backend(server, sessionId = null, onSessionId = { openedSession = it })

        val events = backend.send("привет").toList()

        assertEquals("api_env", openedSession)
        assertEquals(listOf("/api/sessions", "/api/sessions/api_env/chat/stream"), server.requests.map { it.path })
        assertEquals(BackendEvent.Text("ок", "msg_1"), events.first())
    }

    @Test
    fun `a turn streams reasoning, tool calls and text, and finishes with the final answer`() = streamingTest {
        val stream = sse(
            ": keepalive\n\n",
            frame("run.started", """{"session_id":"api_1","run_id":"run_1","seq":1}"""),
            frame("message.started", """{"message":{"id":"msg_1","role":"assistant"}}"""),
            frame("tool.progress", """{"run_id":"run_1","delta":"думаю"}"""),
            frame("tool.started", """{"run_id":"run_1","tool_name":"shell","preview":"ls"}"""),
            frame("tool.completed", """{"run_id":"run_1","tool_name":"shell","preview":"a.txt"}"""),
            frame("assistant.delta", """{"run_id":"run_1","message_id":"msg_1","delta":"При"}"""),
            frame("assistant.delta", """{"run_id":"run_1","message_id":"msg_1","delta":"вет"}"""),
            // An event this client does not know yet must not break the turn.
            frame("future.unknown", """{"run_id":"run_1"}"""),
            frame("assistant.completed", """{"run_id":"run_1","content":"Привет","completed":true}"""),
            frame("run.completed", """{"run_id":"run_1"}"""),
            frame("done", "{}"),
        )
        val server = FakeHermes { request ->
            when (request.path) {
                "/api/sessions" -> Reply(body = """{"id":"api_1"}""")
                "/api/sessions/api_1/chat/stream" -> Reply(stream = stream)
                else -> Reply(status = HttpStatusCode.NotFound)
            }
        }
        var openedSession = ""
        val backend = backend(server, sessionId = null, onSessionId = { openedSession = it })

        val events = backend.send("привет").toList()

        assertEquals(
            listOf(
                BackendEvent.Reasoning("думаю"),
                BackendEvent.ToolCall("shell", "ls", ToolPhase.STARTED),
                BackendEvent.ToolCall("shell", "a.txt", ToolPhase.COMPLETED),
                BackendEvent.Text("При", "msg_1"),
                BackendEvent.Text("вет", "msg_1"),
                BackendEvent.Finished(FinishStatus.COMPLETED, "Привет"),
            ),
            events,
        )
        assertEquals("api_1", openedSession)
        assertEquals(listOf("/api/sessions", "/api/sessions/api_1/chat/stream"), server.requests.map { it.path })
        // The turn travels as a POST body; a GET would reach Hermes with no message at all.
        assertEquals(listOf("POST", "POST"), server.requests.map { it.method })
        assertEquals(
            listOf<String?>("Bearer $PLACEHOLDER_SECRET", "Bearer $PLACEHOLDER_SECRET"),
            server.requests.map { it.authorization },
        )
        assertTrue(server.requests.last().body.contains("""{"message":"привет"}"""))
    }

    @Test
    fun `assistant commentary is answer text, not reasoning`() = streamingTest {
        val stream = sse(
            frame("assistant.commentary", """{"run_id":"run_1","message_id":"msg_1","text":"Сейчас посмотрю файл."}"""),
            // Already streamed as a delta: showing it again would duplicate the sentence.
            frame("assistant.commentary", """{"run_id":"run_1","text":"уже отправлено","already_streamed":true}"""),
            frame("assistant.completed", """{"run_id":"run_1","content":"готово"}"""),
            frame("run.completed", """{"run_id":"run_1"}"""),
            frame("done", "{}"),
        )
        val server = FakeHermes { Reply(stream = stream) }

        val events = backend(server).send("проверь").toList()

        assertEquals(
            listOf(
                BackendEvent.Text("Сейчас посмотрю файл.", "msg_1"),
                BackendEvent.Finished(FinishStatus.COMPLETED, "готово"),
            ),
            events,
        )
    }

    @Test
    fun `a remembered session is continued without opening a new one`() = streamingTest {
        val server = FakeHermes { request ->
            when (request.path) {
                "/api/sessions/api_kept/chat/stream" -> Reply(stream = sse(frame("done", "{}")))
                else -> Reply(status = HttpStatusCode.NotFound)
            }
        }

        backend(server, sessionId = "api_kept").send("ещё раз").toList()

        assertEquals(listOf("/api/sessions/api_kept/chat/stream"), server.requests.map { it.path })
    }

    @Test
    fun `an image rides as a vision part`() = streamingTest {
        val server = FakeHermes { request ->
            when (request.path) {
                "/api/sessions/api_1/chat/stream" -> Reply(stream = sse(frame("done", "{}")))
                else -> Reply(status = HttpStatusCode.NotFound)
            }
        }

        backend(server).send("что на фото", listOf("data:image/jpeg;base64,AAA")).toList()

        val body = server.requests.single().body
        assertTrue(body.contains(""""type":"image_url""""), "body was: $body")
        assertTrue(body.contains("data:image/jpeg;base64,AAA"), "body was: $body")
    }

    @Test
    fun `an approval request reaches the ui and the answer is posted on the run that asked`() = streamingTest {
        val stream = sse(
            frame(
                "approval.request",
                """{"run_id":"run_7","request_id":"prompt_1","command":"rm -rf build","description":"опасно","choices":["once","deny"]}""",
            ),
            frame("assistant.completed", """{"run_id":"run_7","content":"готово"}"""),
            frame("run.completed", """{"run_id":"run_7"}"""),
            frame("done", "{}"),
        )
        val server = FakeHermes { request ->
            when (request.path) {
                "/api/sessions/api_1/chat/stream" -> Reply(stream = stream)
                "/v1/runs/run_7/approval" -> Reply(body = """{"resolved":1}""")
                else -> Reply(status = HttpStatusCode.NotFound)
            }
        }
        val backend = backend(server)

        val events = backend.send("удали build").toList()

        val approval = events.filterIsInstance<BackendEvent.ApprovalRequest>().single()
        assertEquals("rm -rf build", approval.command)
        assertEquals("опасно", approval.description)
        assertEquals(listOf("once", "deny"), approval.choices)
        assertEquals(BackendEvent.Finished(FinishStatus.COMPLETED, "готово"), events.last())

        assertTrue(backend.approve("prompt_1", "once"))

        val posted = server.requests.last { it.path == "/v1/runs/run_7/approval" }
        assertEquals("""{"request_id":"prompt_1","choice":"once"}""", posted.body)
    }

    @Test
    fun `a session the server has forgotten is reopened instead of failing the turn`() = streamingTest {
        // A gateway restart forgets every session id it handed out, and the app remembers one per
        // profile. The probe kept passing (it is a plain capabilities GET), so the chat looked
        // healthy and then failed on every turn until the profile was cleared.
        val server = FakeHermes { request ->
            when (request.path) {
                "/api/sessions/api_old/chat/stream" -> Reply(
                    status = HttpStatusCode.NotFound,
                    body = """{"error":{"message":"Session not found: api_old","code":"session_not_found"}}""",
                )
                "/api/sessions" -> Reply(
                    status = HttpStatusCode.Created,
                    body = """{"object":"hermes.session","session":{"id":"api_new"}}""",
                )
                "/api/sessions/api_new/chat/stream" -> Reply(
                    stream = sse(frame("assistant.delta", """{"delta":"ок"}"""), frame("done", "{}")),
                )
                else -> Reply(status = HttpStatusCode.NotFound)
            }
        }
        var openedSession = ""
        val backend = backend(server, sessionId = "api_old", onSessionId = { openedSession = it })

        val events = backend.send("привет").toList()

        assertEquals("api_new", openedSession)
        assertEquals(BackendEvent.Finished(FinishStatus.COMPLETED, "ок"), events.last())
        assertEquals(
            listOf("/api/sessions/api_old/chat/stream", "/api/sessions", "/api/sessions/api_new/chat/stream"),
            server.requests.map { it.path },
        )
    }

    @Test
    fun `a stream that ends without a terminal event is reported as broken`() = streamingTest {
        val server = FakeHermes { Reply(stream = sse(frame("assistant.delta", """{"delta":"При"}"""))) }

        val events = backend(server).send("привет").toList()

        assertEquals(
            listOf(BackendEvent.Text("При", ""), BackendEvent.Failed(BackendError.STREAM_BROKEN)),
            events,
        )
    }

    @Test
    fun `a stream that goes silent times out instead of waiting forever`() = streamingTest {
        // A channel that carries one frame and is never closed: a server that stopped talking
        // without hanging up.
        val silent = ByteChannel(autoFlush = true)
        silent.writeStringUtf8(frame("run.started", """{"session_id":"api_1","run_id":"run_1"}"""))
        val server = FakeHermes { Reply(stream = silent) }

        val events = backend(server, readIdleTimeoutMs = 150).send("привет").toList()

        assertEquals(listOf(BackendEvent.Failed(BackendError.TIMEOUT)), events)
    }

    @Test
    fun `a silent turn is given minutes, not the old thirty seconds`() {
        // Measured against the live api_server: the first frame of an ordinary three-command turn
        // arrived 32 s after the request and no `: keepalive` comment ever reached the reader, so
        // the previous 30 s rule turned a working engine into a timeout mid-answer.
        assertTrue(HermesApiServerBackend.READ_IDLE_TIMEOUT_MS >= 120_000L)
    }

    @Test
    fun `a cancelled turn stops the run on the server`() = streamingTest {
        val stream = ByteChannel(autoFlush = true)
        stream.writeStringUtf8(frame("assistant.delta", """{"run_id":"run_9","message_id":"msg_1","delta":"При"}"""))
        val server = FakeHermes { request ->
            when (request.path) {
                "/api/sessions/api_1/chat/stream" -> Reply(stream = stream)
                "/v1/runs/run_9/stop" -> Reply(body = "{}")
                else -> Reply(status = HttpStatusCode.NotFound)
            }
        }
        val backend = backend(server)
        val firstText = CompletableDeferred<Unit>()

        val turn = launch {
            backend.send("привет").collect { if (it is BackendEvent.Text) firstText.complete(Unit) }
        }
        withTimeout(5_000) { firstText.await() }
        turn.cancelAndJoin()

        assertEquals(listOf("/api/sessions/api_1/chat/stream", "/v1/runs/run_9/stop"), server.requests.map { it.path })
    }

    @Test
    fun `an http failure becomes the code the ui phrases`() = streamingTest {
        suspend fun failure(status: HttpStatusCode): List<BackendEvent> {
            val server = FakeHermes { Reply(status = status) }
            return backend(server).send("привет").toList()
        }

        assertEquals(listOf(BackendEvent.Failed(BackendError.UNAUTHORIZED)), failure(HttpStatusCode.Unauthorized))
        assertEquals(listOf(BackendEvent.Failed(BackendError.SESSION_OWNED)), failure(HttpStatusCode.Conflict))
        assertEquals(listOf(BackendEvent.Failed(BackendError.TOO_MANY_RUNS)), failure(HttpStatusCode.TooManyRequests))
        assertEquals(listOf(BackendEvent.Failed(BackendError.SERVER)), failure(HttpStatusCode.InternalServerError))
    }

    @Test
    fun `a failure never carries the key`() = streamingTest {
        val server = FakeHermes { Reply(status = HttpStatusCode.Unauthorized) }

        val events = backend(server).send("привет").toList()

        assertFalse(PLACEHOLDER_SECRET in events.toString())
    }

    /**
     * Real time, not the test clock: a stream read waits on the plugin's reader coroutine, and a
     * virtual clock would race ahead and fire the idle timeout before a frame could arrive.
     */
    private fun streamingTest(body: suspend CoroutineScope.() -> Unit) = runTest {
        withContext(Dispatchers.Default) { body() }
    }

    private fun backend(
        server: FakeHermes,
        sessionId: String? = "api_1",
        onSessionId: (String) -> Unit = {},
        readIdleTimeoutMs: Long = 30_000L,
    ) = HermesApiServerBackend(
        connection = CONNECTION,
        secret = PLACEHOLDER_SECRET,
        sessionId = sessionId,
        onSessionId = onSessionId,
        client = server.client,
        readIdleTimeoutMs = readIdleTimeoutMs,
    )

    private companion object {
        val CONNECTION = BackendConnection(baseUrl = "http://127.0.0.1:8642")

        /** A placeholder, not a credential. */
        const val PLACEHOLDER_SECRET = "test-bearer-token-placeholder"
    }
}

/** A complete SSE body from the given raw chunks, closed so the reader reaches its end. */
private fun sse(vararg chunks: String): ByteReadChannel = ByteReadChannel(chunks.joinToString(""))

/** One SSE frame as Hermes writes it: an `event:` line, one `data:` line, a blank line. */
private fun frame(event: String, data: String): String = "event: $event\ndata: $data\n\n"

/** What one request looked like. Every body here is JSON, so it is kept as text. */
private data class Recorded(
    val method: String,
    val path: String,
    val authorization: String?,
    val body: String,
)

/** The body as the adapter set it: a plain string for JSON, or already-rendered bytes. */
private fun Any?.bodyText(): String = when (this) {
    is String -> this
    is OutgoingContent.ByteArrayContent -> bytes().decodeToString()
    else -> ""
}

private data class Reply(
    val status: HttpStatusCode = HttpStatusCode.OK,
    val body: String? = null,
    val stream: ByteReadChannel? = null,
) {
    val contentType: String get() = if (stream != null) "text/event-stream" else "application/json"
}

/**
 * A stand-in api_server: it records every request and answers from [route]. It declares the SSE
 * capability because the adapter's client installs the SSE plugin, which refuses an engine without
 * it — that is why this is not MockEngine.
 */
@OptIn(InternalAPI::class)
@Suppress("DEPRECATION") // DefaultClientSSESession is how the engine-side SSE adapter builds a session.
private class FakeHermes(private val route: (Recorded) -> Reply) : HttpClientEngineBase("fake-hermes") {

    val requests = mutableListOf<Recorded>()

    /** Request bodies by path, captured before the SSE plugin wraps them. */
    private val bodies = mutableMapOf<String, String>()

    override val dispatcher: CoroutineDispatcher = Dispatchers.Unconfined
    override val config = HttpClientEngineConfig()
    override val supportedCapabilities = setOf(SSECapability)

    override suspend fun execute(data: HttpRequestData): HttpResponseData {
        val recorded = Recorded(
            method = data.method.value,
            path = data.url.encodedPath,
            authorization = data.headers[HttpHeaders.Authorization],
            body = bodies[data.url.encodedPath].orEmpty(),
        )
        requests += recorded
        val reply = route(recorded)
        // A real engine hands the SSE session over itself (that is what the response adapter does
        // inside CIO); a plain channel would never be recognised as a session. The two-argument
        // constructor is the adapter's own choice: it derives the session scope from the call, not
        // from the engine — a session that scoped itself to the engine would cancel it on close and
        // every later request would fail with "Engine failed".
        val outgoing = data.body
        val content = outgoing as? SSEClientContent
        val body: Any = if (content != null && reply.stream != null) {
            DefaultClientSSESession(content, reply.stream)
        } else {
            reply.stream ?: ByteReadChannel(reply.body.orEmpty())
        }
        return HttpResponseData(
            statusCode = reply.status,
            requestTime = GMTDate(),
            headers = headersOf(HttpHeaders.ContentType, reply.contentType),
            version = HttpProtocolVersion.HTTP_1_1,
            body = body,
            // The call's own context, not the engine's: the response is a scope over the call.
            callContext = callContext(),
        )
    }

    val client = HttpClient(this) { install(SSE) { maxReconnectionAttempts = 0 } }.apply {
        // An SSE request reaches the engine as a wrapper whose inner content is private, so the
        // bytes the adapter set are readable only while the request is still being built.
        requestPipeline.intercept(HttpRequestPipeline.Before) {
            bodies[context.url.build().encodedPath] = context.body.bodyText()
            proceed()
        }
    }
}
