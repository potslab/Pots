// Rate limits and hardening of the agent MCP endpoint: sliding-window request cap (`429`),
// concurrent tool-call cap, response size cap and the destructive flag in the audit log.

package com.pusios.pots.devicecontrol

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DeviceMcpHardeningTest {
    private var now = 1_800_000_000L
    private val controller = ControllerIdentity.create()
    private val identity = AgentIdentity.generate()
    private val provisioned =
        DeviceAgentProvisioning.provision(
            provisioning = controller.issueProvisioning(nowSeconds = now),
            os = DeviceOs.Android,
            name = "Pixel",
            privilege = PrivilegeLevel.User,
            nowSeconds = now,
            identity = identity,
        )

    private fun audit(): DeviceAuditLog = DeviceAuditLog()

    private fun tools(
        destructiveHandler: (JsonObject) -> JsonObject = { buildJsonObject { put("ok", JsonPrimitive(true)) } },
        readOnlyHandler: (JsonObject) -> JsonObject = { buildJsonObject { put("ok", JsonPrimitive(true)) } },
    ): DeviceToolRegistry = DeviceToolRegistry(
        listOf(
            DeviceTool("read_tool", "read", emptySchema(), readOnly = true, destructive = false, handler = readOnlyHandler),
            DeviceTool("exec", "shell", emptySchema(), readOnly = false, destructive = true, handler = destructiveHandler),
        ),
    )

    private fun emptySchema(): JsonObject = buildJsonObject {
        put("type", JsonPrimitive("object"))
        put("properties", buildJsonObject {})
    }

    private fun callBody(tool: String, args: JsonObject = JsonObject(emptyMap())): String = buildJsonObject {
        put("jsonrpc", JsonPrimitive("2.0"))
        put("id", JsonPrimitive(1))
        put("method", JsonPrimitive("tools/call"))
        put(
            "params",
            buildJsonObject {
                put("name", JsonPrimitive(tool))
                put("arguments", args)
                put("_meta", meta())
            },
        )
    }.toString()

    private fun meta(): JsonObject = buildJsonObject {
        put("io.modelcontextprotocol/protocolVersion", JsonPrimitive(DeviceControlProtocol.VERSION))
        put("io.modelcontextprotocol/clientCapabilities", buildJsonObject {})
    }

    private fun call(
        endpoint: DeviceMcpEndpoint,
        tool: String,
        args: JsonObject = JsonObject(emptyMap()),
    ): DeviceHttpResponse = endpoint.handle(
        DeviceHttpRequest(
            method = "POST",
            headers =
            mapOf(
                "mcp-protocol-version" to DeviceControlProtocol.VERSION,
                "mcp-method" to "tools/call",
                "mcp-name" to tool,
            ),
            body = callBody(tool, args),
        ),
    )

    private fun listRequest(): DeviceHttpRequest = DeviceHttpRequest(
        method = "POST",
        headers = mapOf("mcp-protocol-version" to DeviceControlProtocol.VERSION, "mcp-method" to "tools/list"),
        body =
        buildJsonObject {
            put("jsonrpc", JsonPrimitive("2.0"))
            put("id", JsonPrimitive(1))
            put("method", JsonPrimitive("tools/list"))
            put("params", buildJsonObject { put("_meta", meta()) })
        }.toString(),
    )

    @Test
    fun `requests beyond the window budget get 429 with Retry-After and the window frees again`() {
        val limiter = DeviceRateLimiter(maxRequests = 2, windowSeconds = 10, clock = { now })
        val endpoint =
            DeviceMcpEndpoint(provisioned.announcement, tools(), audit(), clock = { now }, rateLimiter = limiter)

        assertEquals(200, endpoint.handle(listRequest()).status)
        assertEquals(200, endpoint.handle(listRequest()).status)

        val limited = endpoint.handle(listRequest())
        assertEquals(429, limited.status)
        assertEquals("10", limited.headers["Retry-After"])
        assertEquals(DeviceMcpEndpoint.RATE_LIMITED, limited.body.errorCode())

        now += 10
        assertEquals(200, endpoint.handle(listRequest()).status, "after the window a new request is accepted")
    }

    @Test
    fun `the default budget is sixty requests per ten seconds`() {
        assertEquals(60, DeviceControlProtocol.MAX_REQUESTS_PER_WINDOW)
        assertEquals(10L, DeviceControlProtocol.RATE_LIMIT_WINDOW_SECONDS)
        val limiter = DeviceRateLimiter(DeviceControlProtocol.MAX_REQUESTS_PER_WINDOW, DeviceControlProtocol.RATE_LIMIT_WINDOW_SECONDS) { now }
        val endpoint = DeviceMcpEndpoint(provisioned.announcement, tools(), audit(), clock = { now }, rateLimiter = limiter)
        repeat(DeviceControlProtocol.MAX_REQUESTS_PER_WINDOW) {
            assertEquals(200, endpoint.handle(listRequest()).status, "request ${it + 1} is inside the budget")
        }
        assertEquals(429, endpoint.handle(listRequest()).status)
    }

    @Test
    fun `an oversized response becomes a clear error instead of an over-limit body`() {
        val huge = "x".repeat(DeviceControlProtocol.MAX_RESPONSE_BYTES + 64)
        val endpoint =
            DeviceMcpEndpoint(
                provisioned.announcement,
                tools(destructiveHandler = { buildJsonObject { put("blob", JsonPrimitive(huge)) } }),
                audit(),
                clock = { now },
            )

        val response = call(endpoint, "exec")
        assertEquals(200, response.status)
        assertEquals(DeviceMcpEndpoint.INTERNAL_ERROR, response.body.errorCode())
        assertTrue(response.body.contains("exceeds the agent limit"), response.body)
        assertTrue(
            response.body.encodeToByteArray().size <= DeviceControlProtocol.MAX_RESPONSE_BYTES,
            "the returned error itself must fit the response cap",
        )
    }

    @Test
    fun `request bodies over one mebibyte are refused with 413`() {
        val endpoint = DeviceMcpEndpoint(provisioned.announcement, tools(), audit(), clock = { now })
        val body = "x".repeat(DeviceControlProtocol.MAX_REQUEST_BYTES + 1)
        val response = endpoint.handle(DeviceHttpRequest("POST", emptyMap(), body))
        assertEquals(413, response.status)
    }

    @Test
    fun `a fifth concurrent tool call is refused while four are running`() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val blocking =
            DeviceTool("exec", "shell", emptySchema(), readOnly = false, destructive = true, handler = {
                entered.countDown()
                release.await(5, TimeUnit.SECONDS)
                buildJsonObject { put("done", JsonPrimitive(true)) }
            })
        val semaphore = Semaphore(1)
        val endpoint =
            DeviceMcpEndpoint(
                provisioned.announcement,
                DeviceToolRegistry(listOf(blocking)),
                audit(),
                clock = { now },
                concurrentCalls = semaphore,
            )

        val first = Thread { call(endpoint, "exec") }
        first.start()
        assertTrue(entered.await(5, TimeUnit.SECONDS), "the first tool call must be inside its handler")

        val second = call(endpoint, "exec")
        assertEquals(429, second.status)
        assertEquals(DeviceMcpEndpoint.RATE_LIMITED, second.body.errorCode())
        assertTrue(second.body.contains("Too many concurrent tool calls"), second.body)

        release.countDown()
        first.join(5_000)
        assertTrue(!first.isAlive, "the first call finishes and releases its permit")

        // The permit was released: the next call runs.
        val third = call(endpoint, "exec")
        assertEquals(200, third.status)
    }

    @Test
    fun `the audit log flags destructive and shell calls and leaves read-only calls unflagged`() {
        val audit = audit()
        val endpoint = DeviceMcpEndpoint(provisioned.announcement, tools(), audit, clock = { now })
        assertEquals(200, call(endpoint, "exec").status)
        assertEquals(200, call(endpoint, "read_tool").status)

        val entries = audit.entries()
        assertEquals(2, entries.size)
        assertTrue(entries[0].destructive, "exec is destructive and must be flagged in the audit log")
        assertTrue(!entries[1].destructive, "a read-only tool is not destructive")
        assertEquals("exec", entries[0].tool)
    }

    @Test
    fun `a failing destructive tool is still audited with its error and the flag`() {
        val audit = audit()
        val endpoint =
            DeviceMcpEndpoint(
                provisioned.announcement,
                tools(destructiveHandler = { throw IllegalStateException("su not found") }),
                audit,
                clock = { now },
            )
        val response = call(endpoint, "exec")
        assertEquals(200, response.status)
        val entry = audit.entries().single()
        assertTrue(!entry.ok)
        assertTrue(entry.destructive)
        assertEquals("su not found", entry.error)
    }

    private fun String.errorCode(): Int? = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(this).jsonObject["error"]?.jsonObject?.get("code")?.jsonPrimitive?.content?.toInt() }
        .getOrNull()
}
