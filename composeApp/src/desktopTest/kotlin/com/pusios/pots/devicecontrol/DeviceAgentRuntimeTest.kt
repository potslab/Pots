// The standalone agent runtime: enroll once from provisioning.json, then restart from the stored
// identity long after the provisioning TTL with the same pinned fingerprint.

package com.pusios.pots.devicecontrol

import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DeviceAgentRuntimeTest {
    private val now = 1_800_000_000L
    private val controller = ControllerIdentity.create()
    private val dataDir: File = Files.createTempDirectory("pots-agent-runtime").toFile()
    private var runtime: DeviceAgentRuntime? = null

    @AfterTest
    fun tearDown() {
        runtime?.stop()
        dataDir.deleteRecursively()
    }

    @Test
    fun `the runtime enrolls from provisioning json and restarts after the ttl with the same fp`() {
        DeviceAgentRuntime.writeProvisioning(dataDir, controller.issueProvisioning(nowSeconds = now, ttlSeconds = 60))
        assertTrue(File(dataDir, DeviceAgentRuntime.PROVISIONING_FILE).isFile)
        assertTrue(!File(dataDir, DeviceAgentRuntime.AGENT_IDENTITY_FILE).isFile)

        val first =
            DeviceAgentRuntime(
                dataDir = dataDir,
                host = "127.0.0.1",
                port = 0,
                clock = { now },
                name = "devbox",
                privilege = PrivilegeLevel.User,
                enableMdns = false,
            )
        runtime = first
        val firstServer = first.start()
        val firstPort = firstServer.boundPort
        val firstFingerprint =
            runBlocking {
                val record = DeviceDiscovery(controller) { now }.probe("127.0.0.1", firstPort)
                assertNotNull(record, "the enrolled agent must be discoverable by its controller")
                record.fingerprint
            }
        assertTrue(File(dataDir, DeviceAgentRuntime.AGENT_IDENTITY_FILE).isFile)
        first.stop()
        runtime = null

        val afterTtl = now + 30 * 24 * 3600L
        val second =
            DeviceAgentRuntime(
                dataDir = dataDir,
                host = "127.0.0.1",
                port = 0,
                clock = { afterTtl },
                name = "devbox",
                privilege = PrivilegeLevel.User,
                enableMdns = false,
            )
        runtime = second
        val secondServer = second.start()
        val secondPort = secondServer.boundPort
        val secondFingerprint =
            runBlocking {
                val record = DeviceDiscovery(controller) { afterTtl }.probe("127.0.0.1", secondPort)
                assertNotNull(record, "a restart after the provisioning TTL must still serve the same identity")
                record.fingerprint
            }
        assertEquals(firstFingerprint, secondFingerprint, "the controller's pin must survive restarts")
    }

    @Test
    fun `a start without any provisioning fails with a clear message and enrols nothing`() {
        val freshDir = Files.createTempDirectory("pots-agent-empty").toFile()
        try {
            val bare =
                DeviceAgentRuntime(
                    dataDir = freshDir,
                    host = "127.0.0.1",
                    port = 0,
                    clock = { now },
                    name = "devbox",
                    privilege = PrivilegeLevel.User,
                    enableMdns = false,
                )
            val failure = assertFailsWith<ProvisioningRejected> { bare.start() }
            assertTrue(failure.message!!.contains("provisioning.json"), failure.message)
            assertTrue(!File(freshDir, DeviceAgentRuntime.AGENT_IDENTITY_FILE).isFile)
        } finally {
            freshDir.deleteRecursively()
        }
    }

    @Test
    fun `cli arguments parse flags with and without values`() {
        val parsed =
            DeviceAgentMain.parseArgs(
                arrayOf("--data-dir", "/tmp/x", "--port", "47101", "--no-mdns", "--name", "dev box"),
            )
        assertEquals("/tmp/x", parsed["data-dir"])
        assertEquals("47101", parsed["port"])
        assertEquals("true", parsed["no-mdns"])
        assertEquals("dev box", parsed["name"])
    }
}
