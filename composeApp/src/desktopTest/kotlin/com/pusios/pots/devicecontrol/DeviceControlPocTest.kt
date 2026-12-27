// Phase 0 proof of concept for "Device control": a phone-side controller identity provisions an
// agent, finds it on the loopback network over pinned mutual TLS, calls device_info through the
// shared MCP 2026-07-28 client — and a second, foreign Pots installation can neither discover
// nor manage the agent.

package com.pusios.pots.devicecontrol

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeviceControlPocTest {
    private val now = 1_800_000_000L
    private val controllerA = ControllerIdentity.create()
    private val controllerB = ControllerIdentity.create()

    private lateinit var identity: AgentIdentity
    private lateinit var audit: DeviceAuditLog
    private lateinit var server: DeviceAgentServer
    private lateinit var foreignServer: DeviceAgentServer

    @BeforeTest
    fun setUp() {
        val provisioned =
            DeviceAgentProvisioning.provision(
                provisioning = controllerA.issueProvisioning(nowSeconds = now),
                os = DeviceOs.Linux,
                name = "devbox",
                privilege = PrivilegeLevel.User,
                nowSeconds = now,
            )
        identity = provisioned.identity
        audit = DeviceAuditLog()
        server =
            DeviceAgentServer(
                identity = identity,
                provisioning = provisioned.provisioning,
                announcement = provisioned.announcement,
                tools =
                DeviceTools.default(
                    deviceId = identity.deviceId,
                    controllerId = controllerA.controllerId,
                    osName = "Linux",
                    osVersion = "6.9",
                    arch = "amd64",
                    user = "alice",
                    privilege = PrivilegeLevel.User,
                    hostname = "devbox",
                ),
                audit = audit,
                host = "127.0.0.1",
                port = 0,
                clock = { now },
            )
        server.start()

        // A second Pots installation with its own agent: it must stay invisible to controller A.
        val foreignProvisioned =
            DeviceAgentProvisioning.provision(
                provisioning = controllerB.issueProvisioning(nowSeconds = now),
                os = DeviceOs.Linux,
                name = "other-phone-pc",
                privilege = PrivilegeLevel.User,
                nowSeconds = now,
            )
        foreignServer =
            DeviceAgentServer(
                identity = foreignProvisioned.identity,
                provisioning = foreignProvisioned.provisioning,
                announcement = foreignProvisioned.announcement,
                tools =
                DeviceTools.default(
                    deviceId = foreignProvisioned.identity.deviceId,
                    controllerId = controllerB.controllerId,
                    hostname = "other-phone-pc",
                ),
                audit = DeviceAuditLog(),
                host = "127.0.0.2",
                port = server.boundPort,
                clock = { now },
            )
        foreignServer.start()
    }

    @AfterTest
    fun tearDown() {
        server.stop()
        foreignServer.stop()
    }

    @Test
    fun `own controller discovers the agent, sees its tools and calls device_info`() = runBlocking {
        val discovery = DeviceDiscovery(controllerA) { now }
        val record = discovery.probe("127.0.0.1", server.boundPort)

        assertNotNull(record, "the provisioned agent must be discoverable by its own controller")
        assertEquals(identity.fingerprint, record.fingerprint)
        assertEquals(controllerA.controllerId, record.controllerId)
        assertEquals(identity.deviceId, record.deviceId)
        assertEquals("devbox", record.name)
        assertEquals("linux", record.os)
        assertEquals("user", record.privilege)

        val connector = DeviceMcpConnector(controllerA, record)
        try {
            val tools = connector.connect()
            val deviceInfo = tools.first { it.name == "device_info" }
            assertEquals(true, deviceInfo.annotations?.readOnlyHint)
            assertEquals(false, DeviceToolPolicy.requiresConfirmation(deviceInfo))
            val exec = tools.first { it.name == "exec" }
            assertEquals(true, DeviceToolPolicy.requiresConfirmation(exec), "exec is destructive")

            val answer = connector.callTool("exec", buildJsonObject { put("command", "echo poc-ok") })
            assertTrue(answer.contains("poc-ok"), answer)

            val info = connector.callTool("device_info")
            assertTrue(info.contains("\"os\":\"linux\""), info)
            assertTrue(info.contains(controllerA.controllerId), info)
        } finally {
            connector.close()
        }

        assertTrue(audit.entries().any { it.tool == "device_info" && it.ok })
        assertTrue(audit.entries().any { it.tool == "exec" && it.ok })
    }

    @Test
    fun `a foreign Pots installation neither discovers nor manages the agent`() = runBlocking {
        val foreignDiscovery = DeviceDiscovery(controllerB) { now }

        assertNull(
            foreignDiscovery.probe("127.0.0.1", server.boundPort),
            "the agent must not show up for another Pots installation",
        )

        val foreignRecord =
            DeviceRecord(
                host = "127.0.0.1",
                port = server.boundPort,
                deviceId = identity.deviceId,
                controllerId = controllerA.controllerId,
                fingerprint = identity.fingerprint,
                name = "devbox",
                os = "linux",
                privilege = "user",
            )
        val connector = DeviceMcpConnector(controllerB, foreignRecord)
        assertFailsWith<DeviceTlsException> {
            connector.connect()
        }
        connector.close()

        assertTrue(
            audit.entries().isEmpty(),
            "a foreign client is refused at TLS, so no MCP tool call reaches the agent: ${audit.entries()}",
        )
    }

    @Test
    fun `a pin that disagrees with the presented certificate refuses the connection`() = runBlocking {
        val wrongPin = "00".repeat(32)
        val discovery = DeviceDiscovery(controllerA) { now }

        assertNull(discovery.probe("127.0.0.1", server.boundPort, expectedFingerprint = wrongPin))

        val record =
            DeviceRecord(
                host = "127.0.0.1",
                port = server.boundPort,
                deviceId = identity.deviceId,
                controllerId = controllerA.controllerId,
                fingerprint = wrongPin,
                name = "devbox",
                os = "linux",
                privilege = "user",
            )
        val connector = DeviceMcpConnector(controllerA, record)
        val failure = assertFailsWith<DeviceTlsException> { connector.connect() }
        assertTrue(failure.message!!.contains("TLS handshake refused"), failure.message)
        connector.close()
        assertTrue(audit.entries().isEmpty())
    }

    @Test
    fun `a scan of the subnet finds only agents provisioned by this installation`() = runBlocking {
        val discovery = DeviceDiscovery(controllerA) { now }
        val port = server.boundPort

        val found = discovery.scan(listOf("127.0.0.1", "127.0.0.2", "127.0.0.3"), port)

        assertEquals(listOf("127.0.0.1"), found.map { it.host }, "the foreign agent on 127.0.0.2 is rejected")
        assertFalse(found.any { it.controllerId == controllerB.controllerId })
    }

    @Test
    fun `a legacy initialize still works over the pinned mTLS transport`() = runBlocking {
        val transport = PinnedMtlsTransport(controllerA, identity.fingerprint)
        val url = "https://127.0.0.1:${server.boundPort}/mcp"
        val initialize =
            transport.post(
                url,
                listOf("Content-Type" to "application/json"),
                """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2024-11-05","capabilities":{},"clientInfo":{"name":"Pots","version":"1.0"}}}""",
            )
        assertEquals(200, initialize.status)
        assertEquals(identity.fingerprint, transport.seenFingerprint)
        val session = initialize.header("mcp-session-id")
        assertNotNull(session)

        val toolsList =
            transport.post(
                url,
                listOf("Content-Type" to "application/json", "Mcp-Session-Id" to session),
                """{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}""",
            )
        assertEquals(200, toolsList.status)
        assertTrue(toolsList.body.contains("device_info"), toolsList.body.take(300))
    }
}
