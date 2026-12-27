// The socket-based mTLS server used by the Android agent is exercised on loopback: the JVM's
// DeviceAgentSocketServer must accept the controller that provisioned the agent, refuse every other
// Pots installation at the TLS handshake, refuse a wrong pin, and serve the same MCP endpoint.

package com.pusios.pots.devicecontrol

import com.pusios.pots.mcp.McpException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.HttpURLConnection
import java.net.URL
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeviceAgentSocketServerTest {
    private val now = 1_800_000_000L
    private val controller = ControllerIdentity.create()
    private val identity = AgentIdentity.generate()
    private val provisioned =
        DeviceAgentProvisioning.provision(
            provisioning = controller.issueProvisioning(nowSeconds = now),
            os = DeviceOs.Android,
            name = "Pixel 9",
            privilege = PrivilegeLevel.User,
            nowSeconds = now,
            identity = identity,
        )
    private val audit = DeviceAuditLog()
    private val tools =
        DeviceToolRegistry(
            listOf(
                DeviceTool(
                    name = "device_info",
                    description = "Android facts",
                    inputSchema = buildJsonObject {
                        put("type", JsonPrimitive("object"))
                        put("properties", buildJsonObject {})
                    },
                    readOnly = true,
                    destructive = false,
                    handler = { buildJsonObject { put("os", JsonPrimitive("android")) } },
                ),
                DeviceTool(
                    name = "exec",
                    description = "Shell",
                    inputSchema = buildJsonObject {
                        put("type", JsonPrimitive("object"))
                        put("properties", buildJsonObject {})
                    },
                    readOnly = false,
                    destructive = true,
                    handler = { throw IllegalStateException("exec is unavailable on this Android device") },
                ),
            ),
        )

    private val server =
        DeviceAgentSocketServer(
            identity = identity,
            provisioning = provisioned.provisioning,
            announcement = provisioned.announcement,
            tools = tools,
            audit = audit,
            host = "127.0.0.1",
            port = 0,
            clock = { now },
        )

    private fun startServer(): Int {
        server.start()
        return server.boundPort
    }

    @AfterTest
    fun tearDown() {
        server.stop()
    }

    @Test
    fun `the provisioning controller discovers, lists and calls tools over the socket server`() {
        val port = startServer()
        assertTrue(port > 0)
        runBlocking {
            val record = DeviceDiscovery(controller) { now }.probe("127.0.0.1", port)
            assertNotNull(record, "the controller that provisioned the agent must find it")
            assertEquals(identity.deviceId, record.deviceId)
            assertEquals(controller.controllerId, record.controllerId)
            assertEquals(identity.fingerprint, record.fingerprint)
            assertEquals("android", record.os)

            val connector = DeviceMcpConnector(controller, record, timeoutMillis = 5_000)
            try {
                val listed = connector.connect()
                assertEquals(listOf("device_info", "exec"), listed.map { it.name })
                val result = connector.callTool("device_info")
                assertTrue(result.contains("android"), result)
                val error = assertFailsWith<McpException> { connector.callTool("exec") }
                assertTrue(error.message!!.contains("exec is unavailable on this Android device"), error.message)
            } finally {
                connector.close()
            }
        }
        assertEquals(2, audit.entries().size)
        assertTrue(!audit.entries()[0].destructive)
        assertTrue(audit.entries()[1].destructive)
        assertTrue(!audit.entries()[1].ok)
    }

    @Test
    fun `another Pots installation is refused during the TLS handshake`() {
        val port = startServer()
        val foreign = ControllerIdentity.create()
        runBlocking {
            assertNull(
                DeviceDiscovery(foreign) { now }.probe("127.0.0.1", port, timeoutMillis = 2_000),
                "a foreign controller certificate must never reach the MCP endpoint",
            )
        }
        assertTrue(audit.entries().isEmpty(), "no tool call happened for the foreign controller")
    }

    @Test
    fun `a wrong pin refuses the agent even for the right controller`() {
        val port = startServer()
        runBlocking {
            assertNull(DeviceDiscovery(controller) { now }.probe("127.0.0.1", port, expectedFingerprint = "00".repeat(32)))
        }
    }

    @Test
    fun `plain HTTP without a client certificate is not served`() {
        val port = startServer()
        val connection = URL("http://127.0.0.1:$port/mcp").openConnection() as HttpURLConnection
        connection.connectTimeout = 2_000
        connection.readTimeout = 2_000
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.outputStream.use { it.write("{}".encodeToByteArray()) }
        val status = runCatching { connection.responseCode }.getOrElse { -1 }
        connection.disconnect()
        assertTrue(status == -1 || status >= 400, "plain HTTP must not be answered with a tool result, got $status")
        assertTrue(audit.entries().isEmpty())
    }

    @Test
    fun `a request to a path other than mcp is 404 and the endpoint is never called`() {
        val port = startServer()
        val transport = PinnedMtlsTransport(controller, identity.fingerprint, timeoutMillis = 5_000)
        try {
            runBlocking {
                val response = transport.post("https://127.0.0.1:$port/other", listOf("Content-Type" to "application/json"), "{}")
                assertEquals(404, response.status, response.body)
            }
        } finally {
            transport.close()
        }
        assertTrue(audit.entries().isEmpty(), "a request outside /mcp must never reach the MCP endpoint")
    }

    @Test
    fun `a non-LAN bind host is refused at start`() {
        val bad =
            DeviceAgentSocketServer(
                identity = identity,
                provisioning = provisioned.provisioning,
                announcement = provisioned.announcement,
                tools = tools,
                host = "8.8.8.8",
                port = 0,
                clock = { now },
            )
        val error = assertFailsWith<IllegalArgumentException> { bad.start() }
        assertTrue(error.message!!.contains("LAN or loopback"), error.message)
    }
}
