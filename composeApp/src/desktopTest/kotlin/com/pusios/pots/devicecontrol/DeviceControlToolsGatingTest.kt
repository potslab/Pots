// The device_control master toggle in Settings → Tools: off by default, and switching it on/off
// adds and removes the admin tools plus every remote device tool from the real agent tool set.

package com.pusios.pots.devicecontrol

import com.pusios.pots.data.AppSettings
import com.pusios.pots.data.MemoryStore
import com.pusios.pots.data.TaskStore
import com.pusios.pots.getPlatformToolDefinitions
import com.pusios.pots.mcp.McpServerManager
import com.pusios.pots.mcp.McpToolAnnotations
import com.pusios.pots.mcp.McpToolDefinition
import com.pusios.pots.tools.buildAgentToolSet
import com.pusios.pots.ui.potsik.PotsikStage
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DeviceControlToolsGatingTest {

    private val record = DeviceRecord(
        host = "192.168.1.20",
        port = 47100,
        deviceId = "dev-1",
        controllerId = "cid-1",
        fingerprint = "fp-1",
        name = "devbox",
        os = "linux",
        privilege = "user",
    )

    private val remoteTools = listOf(
        McpToolDefinition(
            name = "device_info",
            description = "Device info",
            inputSchema = buildJsonObject { put("type", "object") },
            annotations = McpToolAnnotations(readOnlyHint = true, destructiveHint = false),
        ),
    )

    private class FakeDeviceBridge(
        entry: DeviceControlEntry,
        private val tools: List<McpToolDefinition>,
    ) : DeviceControlBridge {
        private val _devices = MutableStateFlow(listOf(entry))
        override val devices: StateFlow<List<DeviceControlEntry>> = _devices
        override suspend fun discover(hosts: List<String>?): List<DeviceControlEntry> = _devices.value
        override suspend fun connect(deviceId: String): Result<List<McpToolDefinition>> = Result.success(tools)
        override suspend fun callTool(deviceId: String, toolName: String, arguments: JsonObject): String = "ok"
        override fun toolsFor(deviceId: String): List<McpToolDefinition> = tools
        override fun setEnabled(deviceId: String, enabled: Boolean) = Unit
        override fun forget(deviceId: String) = Unit
    }

    private fun toolNames(appSettings: AppSettings, bridge: DeviceControlBridge): Set<String> = buildAgentToolSet(
        appSettings = appSettings,
        memoryStore = MemoryStore(appSettings),
        taskStore = TaskStore(appSettings),
        mcpServerManager = McpServerManager(appSettings),
        potsikStage = PotsikStage(),
        deviceControl = bridge,
    ).map { it.schema.name }.toSet()

    @Test
    fun `device control is off by default and contributes no tools`() {
        val appSettings = AppSettings(MapSettings())
        val bridge = FakeDeviceBridge(DeviceControlEntry(record, tools = remoteTools), remoteTools)

        assertFalse(appSettings.isToolEnabled(DeviceControlTools.MASTER_ID, defaultEnabled = false))
        val names = toolNames(appSettings, bridge)
        assertTrue(DeviceControlTools.TOOL_NAMES.none { it in names }, names.toString())
        assertTrue("device_devbox_device_info" !in names, names.toString())
    }

    @Test
    fun `switching the master toggle on adds admin tools and remote device tools`() {
        val appSettings = AppSettings(MapSettings())
        appSettings.setToolEnabled(DeviceControlTools.MASTER_ID, true)
        val bridge = FakeDeviceBridge(DeviceControlEntry(record, tools = remoteTools), remoteTools)

        val names = toolNames(appSettings, bridge)
        assertTrue(DeviceControlTools.TOOL_NAMES.all { it in names }, names.toString())
        assertTrue("device_devbox_device_info" in names, names.toString())
    }

    @Test
    fun `switching the master toggle off again removes every device tool`() {
        val appSettings = AppSettings(MapSettings())
        val bridge = FakeDeviceBridge(DeviceControlEntry(record, tools = remoteTools), remoteTools)
        appSettings.setToolEnabled(DeviceControlTools.MASTER_ID, true)
        appSettings.setToolEnabled(DeviceControlTools.MASTER_ID, false)

        val names = toolNames(appSettings, bridge)
        assertTrue(DeviceControlTools.TOOL_NAMES.none { it in names }, names.toString())
        assertTrue("device_devbox_device_info" !in names, names.toString())
    }

    @Test
    fun `an unavailable bridge contributes no tools even with the toggle on`() {
        val appSettings = AppSettings(MapSettings())
        appSettings.setToolEnabled(DeviceControlTools.MASTER_ID, true)

        val names = toolNames(appSettings, UnsupportedDeviceControlBridge)
        assertTrue(DeviceControlTools.TOOL_NAMES.none { it in names }, names.toString())
    }

    @Test
    fun `tools tab offers one user-toggleable device_control switch plus its admin tools`() {
        val definitions = getPlatformToolDefinitions()
        val master = definitions.singleOrNull { it.id == DeviceControlTools.MASTER_ID }
        assertEquals(true, master?.userToggleable, "the master switch is the only Tools-tab toggle")
        assertFalse(master?.isEnabled ?: true, "the switch starts off")
        for (id in DeviceControlTools.TOOL_NAMES) {
            val info = definitions.singleOrNull { it.id == id }
            assertEquals(false, info?.userToggleable, "$id is declared for chat but is not its own switch")
        }
    }
}
