// The agent's MCP core at the wire level: stateless 2026-07-28 requests with mirrored headers,
// the HeaderMismatch / UnsupportedProtocolVersion / _meta validation rules, resultType, tool
// annotations and audit, plus the legacy initialize handshake for the existing Pots client.

package com.pusios.pots.devicecontrol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeviceMcpEndpointTest {
    private val now = 1_800_000_000L
    private val controller = ControllerIdentity.create()
    private val identity = AgentIdentity.generate()
    private val provisioned =
        DeviceAgentProvisioning.provision(
            provisioning = controller.issueProvisioning(nowSeconds = now),
            os = DeviceOs.Linux,
            name = "devbox",
            privilege = PrivilegeLevel.User,
            nowSeconds = now,
            identity = identity,
        )
    private val audit = DeviceAuditLog()
    private val tools =
        DeviceTools.default(
            deviceId = identity.deviceId,
            controllerId = controller.controllerId,
            osName = "Linux",
            osVersion = "6.9",
            arch = "amd64",
            user = "alice",
            privilege = PrivilegeLevel.User,
            hostname = "devbox",
        )
    private val endpoint = DeviceMcpEndpoint(provisioned.announcement, tools, audit, clock = { now })

    private fun modern(
        method: String,
        params: JsonObject? = null,
        version: String = "2026-07-28",
        name: String? = null,
        headersOverride: Map<String, String>? = null,
    ): DeviceHttpRequest {
        val meta =
            buildJsonObject {
                put("io.modelcontextprotocol/protocolVersion", version)
                put(
                    "io.modelcontextprotocol/clientInfo",
                    buildJsonObject {
                        put("name", "Pots")
                        put("version", "1.0")
                    },
                )
                put("io.modelcontextprotocol/clientCapabilities", buildJsonObject {})
            }
        val fullParams =
            buildJsonObject {
                params?.forEach { (key, value) -> put(key, value) }
                put("_meta", meta)
            }
        val body =
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", 1)
                put("method", method)
                put("params", fullParams)
            }.toString()
        val headers =
            headersOverride?.toMutableMap()
                ?: mutableMapOf(
                    "mcp-protocol-version" to version,
                    "mcp-method" to method,
                )
        if (name != null && headersOverride == null) headers["mcp-name"] = name
        return DeviceHttpRequest("POST", headers, body)
    }

    private fun DeviceHttpResponse.json(): JsonObject = Json.parseToJsonElement(body).jsonObject

    private fun toolNames(response: DeviceHttpResponse): List<String> = response.json()["result"]!!.jsonObject["tools"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }

    @Test
    fun `server discover is a complete stateless result that names the device`() {
        val response = endpoint.handle(modern("server/discover"))

        assertEquals(200, response.status)
        val result = response.json()["result"]!!.jsonObject
        assertEquals("complete", result["resultType"]!!.jsonPrimitive.content)
        assertEquals(
            listOf("2026-07-28"),
            result["supportedVersions"]!!.jsonArray.map { it.jsonPrimitive.content },
        )
        assertTrue(result["capabilities"]!!.jsonObject.containsKey("tools"))
        val meta = result["_meta"]!!.jsonObject
        assertEquals("Pots Device Agent", meta["io.modelcontextprotocol/serverInfo"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        val device = meta["io.pots/device"]!!.jsonObject
        assertEquals(controller.controllerId, device["cid"]!!.jsonPrimitive.content)
        assertEquals(identity.deviceId, device["did"]!!.jsonPrimitive.content)
        assertEquals(identity.fingerprint, device["fp"]!!.jsonPrimitive.content)
        assertEquals("linux", device["os"]!!.jsonPrimitive.content)
    }

    @Test
    fun `missing per-request meta is invalid params`() {
        val body = """{"jsonrpc":"2.0","id":1,"method":"tools/list","params":{}}"""
        val response =
            endpoint.handle(
                DeviceHttpRequest(
                    "POST",
                    mapOf("mcp-protocol-version" to "2026-07-28", "mcp-method" to "tools/list"),
                    body,
                ),
            )

        assertEquals(400, response.status)
        assertEquals(-32602, response.json()["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun `a mirrored header that disagrees with the body is HeaderMismatch`() {
        val wrongVersion = endpoint.handle(modern("tools/list", version = "2026-07-28", headersOverride = mapOf("mcp-protocol-version" to "2025-11-25", "mcp-method" to "tools/list")))
        assertEquals(400, wrongVersion.status)
        assertEquals(-32020, wrongVersion.json()["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())
        assertTrue(wrongVersion.json()["error"]!!.jsonObject["message"]!!.jsonPrimitive.content.contains("MCP-Protocol-Version"))

        val wrongMethod = endpoint.handle(modern("tools/list", headersOverride = mapOf("mcp-protocol-version" to "2026-07-28", "mcp-method" to "tools/call")))
        assertEquals(-32020, wrongMethod.json()["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())

        val wrongName =
            endpoint.handle(
                modern(
                    "tools/call",
                    params =
                    buildJsonObject {
                        put("name", "device_info")
                        put("arguments", buildJsonObject {})
                    },
                    headersOverride =
                    mapOf(
                        "mcp-protocol-version" to "2026-07-28",
                        "mcp-method" to "tools/call",
                        "mcp-name" to "exec",
                    ),
                ),
            )
        assertEquals(400, wrongName.status)
        assertEquals(-32020, wrongName.json()["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun `a base64-encoded Mcp-Name header matches the decoded body name`() {
        val response =
            endpoint.handle(
                modern(
                    "tools/call",
                    params =
                    buildJsonObject {
                        put("name", "device_info")
                        put("arguments", buildJsonObject {})
                    },
                    headersOverride =
                    mapOf(
                        "mcp-protocol-version" to "2026-07-28",
                        "mcp-method" to "tools/call",
                        "mcp-name" to "=?base64?ZGV2aWNlX2luZm8=?=",
                    ),
                ),
            )

        assertEquals(200, response.status)
        assertEquals(false, response.json()["result"]!!.jsonObject["isError"]!!.jsonPrimitive.content.toBoolean())
    }

    @Test
    fun `an unsupported protocol version lists what the server speaks`() {
        val response = endpoint.handle(modern("tools/list", version = "2026-09-01"))

        assertEquals(400, response.status)
        val error = response.json()["error"]!!.jsonObject
        assertEquals(-32022, error["code"]!!.jsonPrimitive.content.toInt())
        assertEquals(
            listOf("2026-07-28"),
            error["data"]!!.jsonObject["supported"]!!.jsonArray.map { it.jsonPrimitive.content },
        )
    }

    @Test
    fun `browser origins are refused and only POST is served`() {
        val withOrigin =
            endpoint.handle(
                DeviceHttpRequest(
                    "POST",
                    mapOf("origin" to "https://evil.example", "mcp-protocol-version" to "2026-07-28"),
                    "{}",
                ),
            )
        assertEquals(403, withOrigin.status)

        val get = endpoint.handle(DeviceHttpRequest("GET", emptyMap(), ""))
        assertEquals(405, get.status)
        assertEquals("POST", get.headers["Allow"])
    }

    @Test
    fun `unknown methods answer 404 with method not found`() {
        val response = endpoint.handle(modern("resources/list"))
        assertEquals(404, response.status)
        assertEquals(-32601, response.json()["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun `tools list advertises read-only and destructive annotations`() {
        val response = endpoint.handle(modern("tools/list"))

        assertEquals(200, response.status)
        val result = response.json()["result"]!!.jsonObject
        assertEquals("complete", result["resultType"]!!.jsonPrimitive.content)
        assertEquals(
            listOf("device_info", "exec", "files_list", "files_read", "process_list", "network_info"),
            toolNames(response),
        )
        assertNull(result["nextCursor"], "the agent does not paginate its short list")
        val byName = result["tools"]!!.jsonArray.associateBy { it.jsonObject["name"]!!.jsonPrimitive.content }
        val deviceInfoAnnotations = byName.getValue("device_info").jsonObject["annotations"]!!.jsonObject
        assertEquals(true, deviceInfoAnnotations["readOnlyHint"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(false, deviceInfoAnnotations["destructiveHint"]!!.jsonPrimitive.content.toBoolean())
        val execAnnotations = byName.getValue("exec").jsonObject["annotations"]!!.jsonObject
        assertEquals(false, execAnnotations["readOnlyHint"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(true, execAnnotations["destructiveHint"]!!.jsonPrimitive.content.toBoolean())
    }

    @Test
    fun `device_info runs, returns structured content and lands in the audit log`() {
        val response =
            endpoint.handle(
                modern(
                    "tools/call",
                    params =
                    buildJsonObject {
                        put("name", "device_info")
                        put("arguments", buildJsonObject {})
                    },
                    name = "device_info",
                ),
            )

        assertEquals(200, response.status)
        val result = response.json()["result"]!!.jsonObject
        assertEquals("complete", result["resultType"]!!.jsonPrimitive.content)
        assertEquals(false, result["isError"]!!.jsonPrimitive.content.toBoolean())
        val structured = result["structuredContent"]!!.jsonObject
        assertEquals("linux", structured["os"]!!.jsonPrimitive.content)
        assertEquals("user", structured["privilege"]!!.jsonPrimitive.content)
        assertEquals(controller.controllerId, structured["controller_id"]!!.jsonPrimitive.content)
        assertEquals(identity.deviceId, structured["device_id"]!!.jsonPrimitive.content)
        val text = result["content"]!!.jsonArray.first().jsonObject["text"]!!.jsonPrimitive.content
        assertTrue(text.contains("\"os\":\"linux\""), text)

        val entry = audit.entries().single()
        assertEquals("device_info", entry.tool)
        assertEquals(true, entry.ok)
        assertEquals(now, entry.at)
    }

    @Test
    fun `exec runs a real command and a failing tool call is reported as an error result`() {
        val execResponse =
            endpoint.handle(
                modern(
                    "tools/call",
                    params =
                    buildJsonObject {
                        put("name", "exec")
                        put("arguments", buildJsonObject { put("command", "echo pots-agent-ok") })
                    },
                    name = "exec",
                ),
            )
        val execStructured = execResponse.json()["result"]!!.jsonObject["structuredContent"]!!.jsonObject
        assertEquals(0, execStructured["exit_code"]!!.jsonPrimitive.content.toInt())
        assertTrue(execStructured["output"]!!.jsonPrimitive.content.contains("pots-agent-ok"), execStructured.toString())

        val failing =
            endpoint.handle(
                modern(
                    "tools/call",
                    params =
                    buildJsonObject {
                        put("name", "files_read")
                        put("arguments", buildJsonObject { put("path", "/definitely/not/here-${System.nanoTime()}") })
                    },
                    name = "files_read",
                ),
            )
        val failingResult = failing.json()["result"]!!.jsonObject
        assertEquals(true, failingResult["isError"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(false, audit.entries().last().ok)
    }

    @Test
    fun `an unknown tool is a JSON-RPC invalid params error`() {
        val response =
            endpoint.handle(
                modern(
                    "tools/call",
                    params =
                    buildJsonObject {
                        put("name", "no_such_tool")
                        put("arguments", buildJsonObject {})
                    },
                    name = "no_such_tool",
                ),
            )
        assertEquals(200, response.status)
        assertEquals(-32602, response.json()["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun `legacy clients get the initialize handshake and a session id, then tools without resultType`() {
        val initializeBody =
            """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2024-11-05",""" +
                """"capabilities":{},"clientInfo":{"name":"Pots","version":"1.0"}}}"""
        val initialize = endpoint.handle(DeviceHttpRequest("POST", emptyMap(), initializeBody))

        assertEquals(200, initialize.status)
        val session = initialize.headers["Mcp-Session-Id"]
        assertTrue(!session.isNullOrBlank(), "the legacy handshake issues a session id")
        val initResult = initialize.json()["result"]!!.jsonObject
        assertEquals("2024-11-05", initResult["protocolVersion"]!!.jsonPrimitive.content)
        assertTrue(initResult.containsKey("capabilities"))

        val notification =
            endpoint.handle(
                DeviceHttpRequest(
                    "POST",
                    mapOf("mcp-session-id" to session),
                    """{"jsonrpc":"2.0","method":"notifications/initialized"}""",
                ),
            )
        assertEquals(202, notification.status)

        val toolsList =
            endpoint.handle(
                DeviceHttpRequest(
                    "POST",
                    mapOf("mcp-session-id" to session),
                    """{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}""",
                ),
            )
        assertEquals(200, toolsList.status)
        val listResult = toolsList.json()["result"]!!.jsonObject
        assertNull(listResult["resultType"], "legacy results carry no resultType")
        assertTrue(listResult["tools"] is JsonArray)

        val call =
            endpoint.handle(
                DeviceHttpRequest(
                    "POST",
                    mapOf("mcp-session-id" to session),
                    """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"device_info","arguments":{}}}""",
                ),
            )
        assertEquals(200, call.status)
        assertEquals(false, call.json()["result"]!!.jsonObject["isError"]!!.jsonPrimitive.content.toBoolean())

        val unknownSession =
            endpoint.handle(
                DeviceHttpRequest(
                    "POST",
                    mapOf("mcp-session-id" to "not-a-session"),
                    """{"jsonrpc":"2.0","id":4,"method":"tools/list","params":{}}""",
                ),
            )
        assertEquals(400, unknownSession.status)
    }

    @Test
    fun `a legacy client that sends MCP-Protocol-Version after initialize is still served`() {
        val initializeBody =
            """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25",""" +
                """"capabilities":{},"clientInfo":{"name":"Pots","version":"1.0"}}}"""
        val initialize = endpoint.handle(DeviceHttpRequest("POST", emptyMap(), initializeBody))
        assertEquals(200, initialize.status)
        assertEquals("2025-11-25", initialize.json()["result"]!!.jsonObject["protocolVersion"]!!.jsonPrimitive.content)
        val session = initialize.headers["Mcp-Session-Id"]!!

        // 2025-11-25 obliges the client to repeat the negotiated version in MCP-Protocol-Version.
        val toolsList =
            endpoint.handle(
                DeviceHttpRequest(
                    "POST",
                    mapOf("mcp-session-id" to session, "mcp-protocol-version" to "2025-11-25"),
                    """{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}""",
                ),
            )
        assertEquals(200, toolsList.status)
        assertNull(toolsList.json()["result"]!!.jsonObject["resultType"], "still a legacy answer")

        val call =
            endpoint.handle(
                DeviceHttpRequest(
                    "POST",
                    mapOf("mcp-session-id" to session, "mcp-protocol-version" to "2025-11-25"),
                    """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"device_info","arguments":{}}}""",
                ),
            )
        assertEquals(200, call.status)
        assertEquals(false, call.json()["result"]!!.jsonObject["isError"]!!.jsonPrimitive.content.toBoolean())
    }

    @Test
    fun `a legacy client without a session id is refused once handshakes exist`() {
        val initializeBody =
            """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25",""" +
                """"capabilities":{},"clientInfo":{"name":"Pots","version":"1.0"}}}"""
        endpoint.handle(DeviceHttpRequest("POST", emptyMap(), initializeBody))

        val noSession =
            endpoint.handle(
                DeviceHttpRequest(
                    "POST",
                    mapOf("mcp-protocol-version" to "2025-11-25"),
                    """{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}""",
                ),
            )
        assertEquals(400, noSession.status)
        assertEquals(-32600, noSession.json()["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun `an unknown protocol version header answers unsupported with the supported list`() {
        val response =
            endpoint.handle(
                DeviceHttpRequest(
                    "POST",
                    mapOf("mcp-protocol-version" to "2030-01-01", "mcp-method" to "tools/list"),
                    """{"jsonrpc":"2.0","id":1,"method":"tools/list","params":{}}""",
                ),
            )
        assertEquals(400, response.status)
        val error = response.json()["error"]!!.jsonObject
        assertEquals(-32022, error["code"]!!.jsonPrimitive.content.toInt())
        val supported = error["data"]!!.jsonObject["supported"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertTrue("2026-07-28" in supported, supported.toString())
        assertTrue("2025-11-25" in supported, supported.toString())
    }

    @Test
    fun `legacy sessions expire after their ttl and the map stops growing`() {
        var time = now
        val timed = DeviceMcpEndpoint(provisioned.announcement, tools, audit, clock = { time })
        val initializeBody =
            """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25",""" +
                """"capabilities":{},"clientInfo":{"name":"Pots","version":"1.0"}}}"""
        val first = timed.handle(DeviceHttpRequest("POST", emptyMap(), initializeBody)).headers["Mcp-Session-Id"]!!
        time += 31 * 60
        val second = timed.handle(DeviceHttpRequest("POST", emptyMap(), initializeBody)).headers["Mcp-Session-Id"]!!
        assertTrue(first != second)

        val stale =
            timed.handle(
                DeviceHttpRequest(
                    "POST",
                    mapOf("mcp-session-id" to first),
                    """{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}""",
                ),
            )
        assertEquals(400, stale.status, "an idle legacy session is forgotten instead of kept forever")
        val fresh =
            timed.handle(
                DeviceHttpRequest(
                    "POST",
                    mapOf("mcp-session-id" to second),
                    """{"jsonrpc":"2.0","id":3,"method":"tools/list","params":{}}""",
                ),
            )
        assertEquals(200, fresh.status)
    }
}
