// An installed agent keeps its identity: enrolment accepts a provisioning block within its TTL
// once, stores the device key and the accepted block in a 0600 file, and later starts reload the
// same did/fp and only re-check the anchor — not the 30-minute enrolment expiry. Also the 3.26
// LAN-only guard: the agent listens and answers on private/loopback addresses only.

package com.pusios.pots.devicecontrol

import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.InetAddress
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DeviceAgentEnrollmentTest {
    private val now = 1_800_000_000L
    private val controller = ControllerIdentity.create()

    private fun tempStore(): Pair<File, AgentIdentityStore> {
        val directory = Files.createTempDirectory("pots-agent-identity").toFile()
        directory.deleteOnExit()
        return directory to AgentIdentityStore(File(directory, "agent-identity.json"))
    }

    private fun tools(identity: AgentIdentity) = DeviceTools.default(
        deviceId = identity.deviceId,
        controllerId = controller.controllerId,
        osName = "Linux",
        osVersion = "6.9",
        arch = "amd64",
        user = "alice",
        privilege = PrivilegeLevel.User,
        hostname = "devbox",
    )

    @Test
    fun `enrolment persists identity and a restart after the provisioning ttl keeps the same fp`() {
        val (directory, store) = tempStore()
        try {
            val provisioning = controller.issueProvisioning(nowSeconds = now, ttlSeconds = 60)
            val first =
                DeviceAgentProvisioning.enroll(
                    store = store,
                    provisioning = provisioning,
                    os = DeviceOs.Linux,
                    name = "devbox",
                    privilege = PrivilegeLevel.User,
                    nowSeconds = now,
                )
            assertTrue(store.exists(), "the enrolled identity is on disk")

            val second =
                DeviceAgentProvisioning.enroll(
                    store = store,
                    provisioning = provisioning,
                    os = DeviceOs.Linux,
                    name = "devbox",
                    privilege = PrivilegeLevel.User,
                    nowSeconds = now + 86_400,
                )

            assertEquals(first.identity.deviceId, second.identity.deviceId)
            assertEquals(first.identity.fingerprint, second.identity.fingerprint, "the controller's pin must still match")
            assertEquals(first.announcement, second.announcement)

            val file = File(directory, "agent-identity.json")
            try {
                assertEquals(
                    "rw-------",
                    PosixFilePermissions.toString(Files.getPosixFilePermissions(file.toPath())),
                    "the device private key must not be group/world readable",
                )
            } catch (_: UnsupportedOperationException) {
                // Non-POSIX file system.
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun `a first enrolment past the ttl is still refused`() {
        val (directory, store) = tempStore()
        try {
            val provisioning = controller.issueProvisioning(nowSeconds = now, ttlSeconds = 30)
            assertFailsWith<ProvisioningRejected> {
                DeviceAgentProvisioning.enroll(
                    store = store,
                    provisioning = provisioning,
                    os = DeviceOs.Linux,
                    name = "devbox",
                    privilege = PrivilegeLevel.User,
                    nowSeconds = now + 31,
                )
            }
            assertTrue(!store.exists(), "a rejected block enrols nothing")
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun `a tampered stored anchor is rejected on restart`() {
        val (directory, store) = tempStore()
        try {
            val provisioning = controller.issueProvisioning(nowSeconds = now)
            DeviceAgentProvisioning.enroll(
                store = store,
                provisioning = provisioning,
                os = DeviceOs.Linux,
                name = "devbox",
                privilege = PrivilegeLevel.User,
                nowSeconds = now,
            )
            val file = File(directory, "agent-identity.json")
            file.writeText(file.readText().replace(provisioning.nonce, "f".repeat(provisioning.nonce.length)))
            val loaded = store.load()
            assertNotNull(loaded)
            assertFailsWith<ProvisioningRejected> {
                DeviceAgentProvisioning.enroll(
                    store = store,
                    provisioning = provisioning,
                    os = DeviceOs.Linux,
                    name = "devbox",
                    privilege = PrivilegeLevel.User,
                    nowSeconds = now + 1,
                )
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun `an enrolled agent starts and is discovered long after the provisioning ttl`() = runBlocking {
        val (directory, store) = tempStore()
        val afterTtl = now + 10 * 24 * 3600L
        try {
            val provisioning = controller.issueProvisioning(nowSeconds = now, ttlSeconds = 60)
            val enrolled =
                DeviceAgentProvisioning.enroll(
                    store = store,
                    provisioning = provisioning,
                    os = DeviceOs.Linux,
                    name = "devbox",
                    privilege = PrivilegeLevel.User,
                    nowSeconds = now,
                )
            // Restart: reload from the store with the clock far beyond the enrolment TTL.
            val restarted =
                DeviceAgentProvisioning.enroll(
                    store = store,
                    provisioning = provisioning,
                    os = DeviceOs.Linux,
                    name = "devbox",
                    privilege = PrivilegeLevel.User,
                    nowSeconds = afterTtl,
                )
            val server =
                DeviceAgentServer(
                    identity = restarted.identity,
                    provisioning = restarted.provisioning,
                    announcement = restarted.announcement,
                    tools = tools(restarted.identity),
                    audit = DeviceAuditLog(),
                    host = "127.0.0.1",
                    port = 0,
                    clock = { afterTtl },
                )
            server.start()
            try {
                val record = DeviceDiscovery(controller) { afterTtl }.probe("127.0.0.1", server.boundPort)
                assertNotNull(record, "the restarted agent must be discoverable with its stored pin")
                assertEquals(enrolled.identity.fingerprint, record.fingerprint)
            } finally {
                server.stop()
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun `the agent binds and serves loopback and private addresses only`() {
        assertTrue(DeviceLanGuard.isLanOrLoopback(InetAddress.getByName("127.0.0.1")))
        assertTrue(DeviceLanGuard.isLanOrLoopback(InetAddress.getByName("10.1.2.3")))
        assertTrue(DeviceLanGuard.isLanOrLoopback(InetAddress.getByName("172.16.5.4")))
        assertTrue(DeviceLanGuard.isLanOrLoopback(InetAddress.getByName("192.168.1.10")))
        assertTrue(DeviceLanGuard.isLanOrLoopback(InetAddress.getByName("fd00::1")))
        assertTrue(DeviceLanGuard.isLanOrLoopback(InetAddress.getByName("fe80::1")))
        assertTrue(!DeviceLanGuard.isLanOrLoopback(InetAddress.getByName("8.8.8.8")))
        assertTrue(!DeviceLanGuard.isLanOrLoopback(InetAddress.getByName("2001:4860:4860::8888")))
        assertTrue(DeviceLanGuard.isBindableHost(InetAddress.getByName("0.0.0.0")))
        assertTrue(!DeviceLanGuard.isBindableHost(InetAddress.getByName("8.8.8.8")))

        val (directory, store) = tempStore()
        try {
            val enrolled =
                DeviceAgentProvisioning.enroll(
                    store = store,
                    provisioning = controller.issueProvisioning(nowSeconds = now),
                    os = DeviceOs.Linux,
                    name = "devbox",
                    privilege = PrivilegeLevel.User,
                    nowSeconds = now,
                )
            val server =
                DeviceAgentServer(
                    identity = enrolled.identity,
                    provisioning = enrolled.provisioning,
                    announcement = enrolled.announcement,
                    tools = tools(enrolled.identity),
                    host = "8.8.8.8",
                    port = 0,
                    clock = { now },
                )
            val failure = assertFailsWith<IllegalArgumentException> { server.start() }
            assertTrue(failure.message!!.contains("LAN or loopback"), failure.message)
        } finally {
            directory.deleteRecursively()
        }
    }
}
