// The agent-facing side of device control: remote tools of an enabled device join the agent set
// with device-prefixed names; read-only tools run straight away, destructive ones ask the owner
// through the confirmation gate and never run when declined.

package com.pusios.pots.devicecontrol

import com.pusios.pots.mcp.McpConfirmation
import com.pusios.pots.mcp.McpToolAnnotations
import com.pusios.pots.mcp.McpToolDefinition
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DeviceControlToolsTest {

    private val record =
        DeviceRecord(
            host = "192.168.1.20",
            port = 47100,
            deviceId = "dev-1",
            controllerId = "cid-1",
            fingerprint = "fp-1",
            name = "devbox",
            os = "linux",
            privilege = "user",
        )

    private val tools =
        listOf(
            McpToolDefinition(
                name = "device_info",
                description = "Device info",
                inputSchema = buildJsonObject { put("type", "object") },
                annotations = McpToolAnnotations(readOnlyHint = true, destructiveHint = false),
            ),
            McpToolDefinition(
                name = "exec",
                description = "Run a shell command",
                inputSchema =
                buildJsonObject {
                    put("type", "object")
                    put(
                        "properties",
                        buildJsonObject {
                            put("command", buildJsonObject { put("type", "string") })
                        },
                    )
                },
                annotations = McpToolAnnotations(readOnlyHint = false, destructiveHint = true),
            ),
        )

    private class FakeBridge(
        entry: DeviceControlEntry?,
        private val toolList: List<McpToolDefinition>,
    ) : DeviceControlBridge {
        private val _devices = MutableStateFlow(listOfNotNull(entry))
        override val devices: StateFlow<List<DeviceControlEntry>> = _devices
        val calls = mutableListOf<Pair<String, String>>()

        override suspend fun discover(hosts: List<String>?): List<DeviceControlEntry> = _devices.value

        override suspend fun connect(deviceId: String): Result<List<McpToolDefinition>> = Result.success(toolList)

        override suspend fun callTool(
            deviceId: String,
            toolName: String,
            arguments: JsonObject,
        ): String {
            calls += deviceId to toolName
            return "ok:$toolName"
        }

        override fun toolsFor(deviceId: String): List<McpToolDefinition> = if (deviceId == "dev-1") toolList else emptyList()

        var forgotten: String? = null

        override fun setEnabled(deviceId: String, enabled: Boolean) = Unit

        override fun forget(deviceId: String) {
            forgotten = deviceId
            _devices.value = emptyList()
        }
    }

    private val deny = McpConfirmation { _, _ -> false }
    private val allow = McpConfirmation { _, _ -> true }

    @Test
    fun `device tools are prefixed with the device and admin tools are always present`() {
        val bridge = FakeBridge(DeviceControlEntry(record), tools)
        val created = DeviceControlTools.create(bridge, allow)
        val names = created.map { it.schema.name }

        assertTrue(DeviceControlTools.ID_LIST in names)
        assertTrue(DeviceControlTools.ID_DISCOVER in names)
        assertTrue(DeviceControlTools.ID_FORGET in names)
        assertTrue("device_devbox_device_info" in names, names.toString())
        assertTrue("device_devbox_exec" in names, names.toString())
    }

    @Test
    fun `device tools are grouped under the devices category`() {
        val bridge = FakeBridge(DeviceControlEntry(record), tools)
        val created = DeviceControlTools.create(bridge, allow)
        assertTrue(
            created.all { com.pusios.pots.tools.categoryOf(it) == com.pusios.pots.tools.ToolCategory.DEVICES },
            created.map { it.schema.name to com.pusios.pots.tools.categoryOf(it) }.toString(),
        )
    }

    @Test
    fun `a disabled device contributes no remote tools`() {
        val bridge = FakeBridge(DeviceControlEntry(record, enabled = false), tools)
        val names = DeviceControlTools.create(bridge, allow).map { it.schema.name }
        assertFalse(names.any { it.startsWith("device_devbox_") }, names.toString())
    }

    @Test
    fun `a read-only remote tool runs without asking the owner`() = runBlocking {
        val bridge = FakeBridge(DeviceControlEntry(record), tools)
        var asked = false
        val created = DeviceControlTools.create(
            bridge,
            McpConfirmation { _, _ ->
                asked = true
                true
            },
        )
        val deviceInfo = created.first { it.schema.name == "device_devbox_device_info" }

        val result = deviceInfo.execute(emptyMap()) as Map<*, *>

        assertEquals(true, result["success"])
        assertEquals("ok:device_info", result["result"])
        assertFalse(asked, "read-only tools never reach the confirmation gate")
    }

    @Test
    fun `a destructive remote tool does not run when the owner declines`() = runBlocking {
        val bridge = FakeBridge(DeviceControlEntry(record), tools)
        val created = DeviceControlTools.create(bridge, deny)
        val exec = created.first { it.schema.name == "device_devbox_exec" }

        val result = exec.execute(mapOf("command" to "reboot")) as Map<*, *>

        assertEquals(false, result["success"])
        assertTrue(result["error"].toString().contains("did not confirm"), result.toString())
        assertTrue(bridge.calls.isEmpty(), "a declined destructive call must never reach the device")
    }

    @Test
    fun `a destructive remote tool runs once the owner confirms`() = runBlocking {
        val bridge = FakeBridge(DeviceControlEntry(record), tools)
        var summary: String? = null
        val created = DeviceControlTools.create(
            bridge,
            McpConfirmation { _, text ->
                summary = text
                true
            },
        )
        val exec = created.first { it.schema.name == "device_devbox_exec" }

        val result = exec.execute(mapOf("command" to "uptime")) as Map<*, *>

        assertEquals(true, result["success"])
        assertEquals("ok:exec", result["result"])
        assertEquals(listOf("dev-1" to "exec"), bridge.calls)
        assertTrue(summary!!.contains("devbox"), summary)
    }

    @Test
    fun `forget asks the owner and drops the device only when confirmed`() = runBlocking {
        val declined = FakeBridge(DeviceControlEntry(record), tools)
        val forget = DeviceControlTools.create(declined, deny).first { it.schema.name == DeviceControlTools.ID_FORGET }
        val refused = forget.execute(mapOf("device" to "devbox")) as Map<*, *>
        assertEquals(false, refused["success"])
        assertEquals(null, declined.forgotten)

        val accepted = FakeBridge(DeviceControlEntry(record), tools)
        val forgetAccepted = DeviceControlTools.create(accepted, allow).first { it.schema.name == DeviceControlTools.ID_FORGET }
        val ok = forgetAccepted.execute(mapOf("device" to "devbox")) as Map<*, *>
        assertEquals(true, ok["success"])
        assertEquals("dev-1", accepted.forgotten)
    }

    @Test
    fun `the tools tab calls the section Remote everywhere`() {
        val definitions = DeviceControlTools.toolDefinitions

        assertEquals(
            listOf("Remote", "Remote: list devices", "Remote: discover devices", "Remote: forget device"),
            definitions.map { it.name },
        )
        val master = definitions.single { it.id == DeviceControlTools.MASTER_ID }
        assertEquals("Master switch for the agent's remote-control tools (off by default)", master.description)
        assertTrue(
            definitions.none { it.name.contains("Device control") || it.description.contains("Device control") },
            definitions.toString(),
        )
        assertTrue(
            definitions.none { it.description.contains("device-control") },
            definitions.map { it.description }.toString(),
        )
    }

    @Test
    fun `an empty device list points the agent at Settings Remote`() = runBlocking {
        val bridge = FakeBridge(null, emptyList())
        val list = DeviceControlTools.create(bridge, allow).first { it.schema.name == DeviceControlTools.ID_LIST }

        val result = list.execute(emptyMap()) as Map<*, *>

        val note = result["note"].toString()
        assertTrue(note.contains("Settings → Remote"), note)
        assertFalse(note.contains("Device control"), note)
    }
}
