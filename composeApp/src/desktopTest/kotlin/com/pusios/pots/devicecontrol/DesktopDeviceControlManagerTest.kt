// Controller-side device control as the app uses it: a device provisioned by this installation is
// discovered over pinned mTLS, remembered in the registry on disk, driven tool by tool, switched
// off and forgotten.

package com.pusios.pots.devicecontrol

import com.pusios.pots.mcp.McpConfirmation
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DesktopDeviceControlManagerTest {
    private val now = 1_800_000_000L
    private val directory: File = Files.createTempDirectory("pots-device-control").toFile()
    private var server: DeviceAgentServer? = null
    private var agentFingerprint: String? = null

    @AfterTest
    fun tearDown() {
        server?.stop()
        directory.deleteRecursively()
    }

    private fun startOwnAgent(controller: ControllerIdentity): DeviceAgentServer {
        val enrolled =
            DeviceAgentProvisioning.enroll(
                store = AgentIdentityStore(File(directory, "agent-identity.json")),
                provisioning = controller.issueProvisioning(nowSeconds = now),
                os = DeviceOs.Linux,
                name = "devbox",
                privilege = PrivilegeLevel.User,
                nowSeconds = now,
            )
        agentFingerprint = enrolled.identity.fingerprint
        val created =
            DeviceAgentServer(
                identity = enrolled.identity,
                provisioning = enrolled.provisioning,
                announcement = enrolled.announcement,
                tools =
                DeviceTools.default(
                    deviceId = enrolled.identity.deviceId,
                    controllerId = controller.controllerId,
                    osName = "Linux",
                    osVersion = "6.9",
                    arch = "amd64",
                    user = "alice",
                    privilege = PrivilegeLevel.User,
                    hostname = "devbox",
                ),
                audit = DeviceAuditLog(),
                host = "127.0.0.1",
                port = 0,
                clock = { now },
            )
        created.start()
        server = created
        return created
    }

    @Test
    fun `discover connects drives and persists the device across restarts`() {
        runBlocking {
            val manager = DesktopDeviceControlManager(directory, { now }, port = 0)
            val agent = startOwnAgent(manager.controllerIdentity)
            val controller = DesktopDeviceControlManager(directory, { now }, port = agent.boundPort)

            val discovered = controller.discover(listOf("127.0.0.1"))
            assertEquals(1, discovered.size)
            val device = discovered.single().device
            assertEquals("devbox", device.name)
            assertEquals("linux", device.os)
            assertEquals(agentFingerprint, device.fingerprint)

            val tools = controller.connect(device.deviceId).getOrThrow()
            assertTrue(tools.any { it.name == "device_info" })
            assertTrue(controller.toolsFor(device.deviceId).isNotEmpty())

            val info = controller.callTool(device.deviceId, "device_info")
            assertTrue(info.contains("\"os\":\"linux\""), info)

            // A fresh manager on the same directory sees the remembered device without discovery.
            val restarted = DesktopDeviceControlManager(directory, { now }, port = agent.boundPort)
            assertEquals(listOf("devbox"), restarted.devices.value.map { it.device.name })
            assertEquals(device.deviceId, restarted.devices.value.single().device.deviceId)
            assertTrue(File(directory, "devices.json").isFile)
        }
    }

    @Test
    fun `discover alone makes the device tools reachable for the agent, also after a restart`() = runBlocking {
        val manager = DesktopDeviceControlManager(directory, { now }, port = 0)
        val agent = startOwnAgent(manager.controllerIdentity)
        val controller = DesktopDeviceControlManager(directory, { now }, port = agent.boundPort)
        val allow = McpConfirmation { _, _ -> true }

        controller.discover(listOf("127.0.0.1"))

        val names = DeviceControlTools.create(controller, allow).map { it.schema.name }
        assertTrue("device_devbox_device_info" in names, "discover alone must publish the device tools: $names")
        assertTrue("device_devbox_exec" in names, names.toString())

        // A fresh manager on the same directory (app restart) still publishes them without discovery.
        val restarted = DesktopDeviceControlManager(directory, { now }, port = agent.boundPort)
        val restartedNames = DeviceControlTools.create(restarted, allow).map { it.schema.name }
        assertTrue("device_devbox_device_info" in restartedNames, "device tools must survive a restart: $restartedNames")
    }

    @Test
    fun `a disabled device refuses calls and forgetting removes it for good`() = runBlocking {
        val manager = DesktopDeviceControlManager(directory, { now }, port = 0)
        val agent = startOwnAgent(manager.controllerIdentity)
        val controller = DesktopDeviceControlManager(directory, { now }, port = agent.boundPort)
        val device = controller.discover(listOf("127.0.0.1")).single().device
        controller.connect(device.deviceId).getOrThrow()

        controller.setEnabled(device.deviceId, false)
        assertTrue(controller.connect(device.deviceId).isFailure)
        assertFailsWith<IllegalStateException> { controller.callTool(device.deviceId, "device_info") }
        assertTrue(controller.toolsFor(device.deviceId).isEmpty())

        controller.setEnabled(device.deviceId, true)
        assertTrue(controller.connect(device.deviceId).isSuccess)

        controller.forget(device.deviceId)
        assertTrue(controller.devices.value.isEmpty())
        assertFalse(DesktopDeviceControlManager(directory, { now }, port = agent.boundPort).devices.value.any { it.device.deviceId == device.deviceId })
    }

    @Test
    fun `a foreign installation's agent is not discovered`() = runBlocking {
        val manager = DesktopDeviceControlManager(directory, { now }, port = 0)
        val foreignController = ControllerIdentity.create()
        // Our directory starts with our identity, the agent belongs to another installation.
        manager.controllerIdentity
        val agent = startOwnAgent(foreignController)
        val prober = DesktopDeviceControlManager(directory, { now }, port = agent.boundPort)

        assertTrue(prober.discover(listOf("127.0.0.1")).isEmpty(), "another Pots installation's agent must stay invisible")
    }
}
