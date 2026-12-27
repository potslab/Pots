// Wire-level tests for the 2026-07-28 revision: the request shape (stateless `_meta`, mirrored
// headers, no session id), the `resultType` contract, and the fallback to legacy `initialize`
// for servers that predate the revision. A real loopback HTTP server plays both eras.

package com.pusios.pots.mcp

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class McpStatelessClientTest {

    private class Recorded(
        val method: String,
        val headers: Map<String, String>,
        val body: String,
    ) {
        val json: JsonObject by lazy { Json.parseToJsonElement(body).jsonObject }

        val rpcMethod: String get() = json["method"]!!.jsonPrimitive.content
    }

    private class StubServer(val respond: (Recorded) -> StubResponse) {
        val recorded = mutableListOf<Recorded>()
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

        val url: String get() = "http://127.0.0.1:${server.address.port}/mcp"

        init {
            server.createContext("/mcp") { exchange -> handle(exchange) }
            server.start()
        }

        private fun handle(exchange: HttpExchange) {
            val body = exchange.requestBody.bufferedReader().readText()
            val headers =
                exchange.requestHeaders.entries.associate { (key, values) -> key.lowercase() to values.joinToString(", ") }
            val request = Recorded(exchange.requestMethod, headers, body)
            recorded += request
            val response = respond(request)
            val bytes = response.body.encodeToByteArray()
            exchange.responseHeaders.add("Content-Type", response.contentType)
            response.sessionId?.let { exchange.responseHeaders.add("Mcp-Session-Id", it) }
            exchange.sendResponseHeaders(response.status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }

        fun stop() = server.stop(0)
    }

    private class StubResponse(
        val status: Int = 200,
        val body: String = "",
        val contentType: String = "application/json",
        val sessionId: String? = null,
    )

    private var stub: StubServer? = null

    @AfterTest
    fun tearDown() {
        stub?.stop()
    }

    private fun start(respond: (Recorded) -> StubResponse): StubServer {
        val server = StubServer(respond)
        stub = server
        return server
    }

    private val discoverBody =
        """
        {"jsonrpc":"2.0","id":1,"result":{"resultType":"complete","supportedVersions":["2026-07-28"],
        "capabilities":{"tools":{}},"_meta":{"io.modelcontextprotocol/serverInfo":{"name":"Pots Device Agent","version":"1.0"}},
        "instructions":"Control this device"}}
        """.trimIndent()

    private val toolsBody =
        """
        {"jsonrpc":"2.0","id":2,"result":{"resultType":"complete","tools":[
        {"name":"device_info","description":"Device info","inputSchema":{"type":"object"},
        "annotations":{"readOnlyHint":true,"destructiveHint":false}}]}}
        """.trimIndent()

    @Test
    fun `modern server is driven statelessly with mirrored headers and per-request meta`() {
        val server =
            start { request ->
                when (request.rpcMethod) {
                    "server/discover" -> StubResponse(body = discoverBody)

                    "tools/list" -> StubResponse(body = toolsBody)

                    "tools/call" -> StubResponse(
                        body = """
                            {"jsonrpc":"2.0","id":3,"result":{"resultType":"complete",
                            "content":[{"type":"text","text":"linux x86_64"}],"isError":false}}
                        """.trimIndent(),
                    )

                    else -> StubResponse(status = 404, body = """{"jsonrpc":"2.0","error":{"code":-32601,"message":"Method not found"}}""")
                }
            }

        val client = McpClient(url = server.url, headers = mapOf("X-Test" to "1"))
        val tools = runBlocking {
            client.initialize()
            val listed = client.listTools()
            val answer = client.callTool("device_info", buildJsonObject { put("verbose", true) })
            assertEquals("linux x86_64", answer)
            listed
        }

        assertEquals(McpEra.Modern, client.era)
        assertEquals(1, tools.size)
        assertEquals("device_info", tools.single().name)
        assertEquals(true, tools.single().annotations?.readOnlyHint)
        assertEquals(false, tools.single().annotations?.destructiveHint, "annotations survive deserialization")

        val methods = server.recorded.map { it.rpcMethod }
        assertEquals(listOf("server/discover", "tools/list", "tools/call"), methods, "no initialize on a modern server")

        val discover = server.recorded[0]
        assertEquals("2026-07-28", discover.headers["mcp-protocol-version"])
        assertEquals("server/discover", discover.headers["mcp-method"])
        assertNull(discover.headers["mcp-name"], "Mcp-Name belongs to tools/call, not discover")
        assertNull(discover.headers["mcp-session-id"])

        val meta = discover.json["params"]!!.jsonObject["_meta"]!!.jsonObject
        assertEquals("2026-07-28", meta["io.modelcontextprotocol/protocolVersion"]!!.jsonPrimitive.content)
        assertEquals("Pots", meta["io.modelcontextprotocol/clientInfo"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        assertTrue(meta.containsKey("io.modelcontextprotocol/clientCapabilities"))

        val call = server.recorded[2]
        assertEquals("tools/call", call.headers["mcp-method"])
        assertEquals("device_info", call.headers["mcp-name"])
        assertNull(call.headers["mcp-session-id"], "the client never invents a session")
        assertEquals("1", call.headers["x-test"], "static headers are forwarded")

        client.close()
    }

    @Test
    fun `absent resultType counts as complete for pre-revision servers`() {
        val server =
            start { request ->
                when (request.rpcMethod) {
                    "server/discover" -> StubResponse(body = discoverBody.replace("\"resultType\":\"complete\",", ""))
                    "tools/list" -> StubResponse(body = """{"jsonrpc":"2.0","id":2,"result":{"tools":[{"name":"legacy_tool"}]}}""")
                    else -> StubResponse(status = 404, body = "")
                }
            }

        val client = McpClient(url = server.url, headers = emptyMap())
        val tools = runBlocking {
            client.initialize()
            client.listTools()
        }

        assertEquals(McpEra.Modern, client.era)
        assertEquals(listOf("legacy_tool"), tools.map { it.name })
        client.close()
    }

    @Test
    fun `input_required result is rejected with an actionable message`() {
        val server =
            start { request ->
                when (request.rpcMethod) {
                    "server/discover" -> StubResponse(body = discoverBody)

                    "tools/call" -> StubResponse(
                        body = """{"jsonrpc":"2.0","id":2,"result":{"resultType":"input_required","inputRequests":{}}}""",
                    )

                    else -> StubResponse(status = 404, body = "")
                }
            }

        val client = McpClient(url = server.url, headers = emptyMap())
        val failure = runBlocking {
            client.initialize()
            assertFailsWith<McpProtocolException> { client.callTool("device_info", buildJsonObject {}) }
        }
        assertTrue(failure.message!!.contains("input_required"), failure.message)
        client.close()
    }

    @Test
    fun `unknown resultType and unknown tool are protocol errors`() {
        val server =
            start { request ->
                when (request.rpcMethod) {
                    "server/discover" -> StubResponse(body = discoverBody)
                    "tools/call" -> StubResponse(body = """{"jsonrpc":"2.0","id":2,"result":{"resultType":"weird"}}""")
                    else -> StubResponse(status = 404, body = "")
                }
            }

        val client = McpClient(url = server.url, headers = emptyMap())
        val failure = runBlocking {
            client.initialize()
            assertFailsWith<McpProtocolException> { client.callTool("device_info", buildJsonObject {}) }
        }
        assertTrue(failure.message!!.contains("weird"), failure.message)
        client.close()
    }

    @Test
    fun `legacy server is detected on 400 without a modern error and gets the initialize handshake`() {
        val server =
            start { request ->
                when (request.rpcMethod) {
                    "server/discover" -> StubResponse(status = 400, body = "")

                    "initialize" -> StubResponse(
                        status = 200,
                        sessionId = "legacy-session-1",
                        body = """
                            {"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2024-11-05",
                            "capabilities":{"tools":{}},"serverInfo":{"name":"legacy","version":"0.1"}}}
                        """.trimIndent(),
                    )

                    "notifications/initialized" -> StubResponse(status = 202, body = "")

                    "tools/list" -> StubResponse(
                        body = """{"jsonrpc":"2.0","id":2,"result":{"tools":[{"name":"search"}]}}""",
                    )

                    else -> StubResponse(status = 404, body = "")
                }
            }

        val client = McpClient(url = server.url, headers = emptyMap())
        val tools = runBlocking {
            client.initialize()
            client.listTools()
        }

        assertEquals(McpEra.Legacy, client.era)
        assertEquals(listOf("search"), tools.map { it.name })
        assertEquals(
            listOf("server/discover", "initialize", "notifications/initialized", "tools/list"),
            server.recorded.map { it.rpcMethod },
        )
        val initialize = server.recorded[1]
        assertNull(initialize.headers["mcp-protocol-version"], "the legacy handshake carries no modern headers")
        assertNull(initialize.json["params"]!!.jsonObject["_meta"], "legacy initialize has no per-request meta")
        assertEquals(
            "legacy-session-1",
            server.recorded[3].headers["mcp-session-id"],
            "the session id from initialize is reused",
        )
        client.close()
    }

    @Test
    fun `legacy server answering 400 with invalid params for discover falls back to initialize`() {
        val server =
            start { request ->
                when (request.rpcMethod) {
                    "server/discover" -> StubResponse(
                        status = 400,
                        body = """{"jsonrpc":"2.0","id":1,"error":{"code":-32602,"message":"Invalid params"}}""",
                    )

                    "initialize" -> StubResponse(
                        body = """{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-11-25","capabilities":{}}}""",
                    )

                    "notifications/initialized" -> StubResponse(status = 202, body = "")

                    "tools/list" -> StubResponse(
                        body = """{"jsonrpc":"2.0","id":2,"result":{"tools":[{"name":"search"}]}}""",
                    )

                    else -> StubResponse(status = 404, body = "")
                }
            }

        val client = McpClient(url = server.url, headers = emptyMap())
        val tools = runBlocking {
            client.initialize()
            client.listTools()
        }

        assertEquals(McpEra.Legacy, client.era)
        assertEquals(listOf("search"), tools.map { it.name })
        assertEquals("initialize", server.recorded[1].rpcMethod)
        client.close()
    }

    @Test
    fun `legacy server answering 200 with method-not-found for discover falls back too`() {
        val server =
            start { request ->
                when (request.rpcMethod) {
                    "server/discover" -> StubResponse(
                        status = 200,
                        body = """{"jsonrpc":"2.0","id":1,"error":{"code":-32601,"message":"Method not found"}}""",
                    )

                    "initialize" -> StubResponse(
                        body = """{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2024-11-05","capabilities":{}}}""",
                    )

                    "notifications/initialized" -> StubResponse(status = 202, body = "")

                    else -> StubResponse(status = 404, body = "")
                }
            }

        val client = McpClient(url = server.url, headers = emptyMap())
        runBlocking { client.initialize() }

        assertEquals(McpEra.Legacy, client.era)
        assertEquals("initialize", server.recorded[1].rpcMethod)
        client.close()
    }

    @Test
    fun `unsupported version error makes the client follow the server's supported list`() {
        val server =
            start { request ->
                val version = request.headers["mcp-protocol-version"]
                when {
                    request.rpcMethod == "server/discover" && version != "2026-09-01" ->
                        StubResponse(
                            status = 400,
                            body = """{"jsonrpc":"2.0","id":1,"error":{"code":-32022,
                                "message":"Unsupported protocol version","data":{"supported":["2026-09-01"],"requested":"$version"}}}""",
                        )

                    request.rpcMethod == "server/discover" -> StubResponse(body = discoverBody)

                    request.rpcMethod == "tools/list" ->
                        StubResponse(body = """{"jsonrpc":"2.0","id":2,"result":{"resultType":"complete","tools":[{"name":"device_info"}]}}""")

                    else -> StubResponse(status = 404, body = "")
                }
            }

        val client = McpClient(url = server.url, headers = emptyMap())
        val tools = runBlocking {
            client.initialize()
            client.listTools()
        }

        assertEquals(McpEra.Modern, client.era)
        assertEquals("2026-09-01", client.protocolVersion)
        assertEquals(listOf("device_info"), tools.map { it.name })
        val versions = server.recorded.filter { it.rpcMethod == "server/discover" }.map { it.headers["mcp-protocol-version"] }
        assertEquals(listOf("2026-07-28", "2026-09-01"), versions)
        assertEquals(
            "2026-09-01",
            server.recorded.last().json["params"]!!.jsonObject["_meta"]!!.jsonObject["io.modelcontextprotocol/protocolVersion"]!!
                .jsonPrimitive.content,
        )
        client.close()
    }

    @Test
    fun `a 401 surfaces as McpHttpException with the challenge`() {
        val server =
            start { request ->
                when (request.rpcMethod) {
                    "server/discover" -> StubResponse(status = 401, body = "unauthorized")
                    else -> StubResponse(status = 404, body = "")
                }
            }

        val client = McpClient(url = server.url, headers = emptyMap())
        val failure = runBlocking { assertFailsWith<McpHttpException> { client.initialize() } }
        assertEquals(401, failure.status)
        client.close()
    }
}
