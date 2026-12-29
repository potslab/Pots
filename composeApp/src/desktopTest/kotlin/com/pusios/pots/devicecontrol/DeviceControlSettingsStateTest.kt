// The pure state of Settings → Remote («Пульт»): how a stored registry entry becomes the row the
// screen draws, and how the search narrows the list. No Compose, no bridge, no network.

package com.pusios.pots.devicecontrol

import com.pusios.pots.mcp.McpToolAnnotations
import com.pusios.pots.mcp.McpToolDefinition
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DeviceControlSettingsStateTest {

    private fun record(
        id: String = "dev-1",
        name: String = "devbox",
        os: String = "linux",
        host: String = "192.168.1.20",
        privilege: String = "user",
    ) = DeviceRecord(
        host = host,
        port = 47100,
        deviceId = id,
        controllerId = "cid-1",
        fingerprint = "fp-1",
        name = name,
        os = os,
        privilege = privilege,
        agentVersion = "1.0",
        lastSeenAt = 1_800_000_000L,
    )

    private fun tool(name: String) = McpToolDefinition(
        name = name,
        description = name,
        inputSchema = buildJsonObject { put("type", "object") },
        annotations = McpToolAnnotations(readOnlyHint = true, destructiveHint = false),
    )

    @Test
    fun `empty registry has no rows and the filter keeps it empty`() {
        val rows = emptyList<DeviceControlEntry>().map { deviceControlDeviceRow(it) }

        assertTrue(rows.isEmpty())
        assertTrue(filterDeviceControlRows(rows, "dev").isEmpty())
    }

    @Test
    fun `a row carries name os address privilege capabilities and enabled status`() {
        val entry = DeviceControlEntry(record(privilege = "root"), enabled = true, tools = listOf(tool("exec"), tool("device_info")))
        val row = deviceControlDeviceRow(entry)

        assertEquals("dev-1", row.deviceId)
        assertEquals("devbox", row.name)
        assertEquals("linux", row.os)
        assertEquals("192.168.1.20", row.host)
        assertEquals(47100, row.port)
        assertEquals("192.168.1.20:47100", row.address)
        assertEquals("root", row.privilege)
        assertEquals(listOf("exec", "device_info"), row.toolNames)
        assertEquals(DeviceControlDeviceStatus.Enabled, row.status)
        assertEquals("1.0", row.agentVersion)
        assertEquals("fp-1", row.fingerprint)
    }

    @Test
    fun `a disabled device is Disabled even when its tool list is known`() {
        val row = deviceControlDeviceRow(DeviceControlEntry(record(), enabled = false, tools = listOf(tool("exec"))))

        assertEquals(DeviceControlDeviceStatus.Disabled, row.status)
        assertEquals(listOf("exec"), row.toolNames)
    }

    @Test
    fun `an enabled device without a tool list is ToolsUnknown`() {
        val row = deviceControlDeviceRow(DeviceControlEntry(record(), enabled = true, tools = emptyList()))

        assertEquals(DeviceControlDeviceStatus.ToolsUnknown, row.status)
        assertTrue(row.toolNames.isEmpty())
    }

    private val rows = listOf(
        deviceControlDeviceRow(DeviceControlEntry(record(id = "dev-a", name = "devbox", os = "linux", host = "192.168.1.20", privilege = "user"))),
        deviceControlDeviceRow(DeviceControlEntry(record(id = "dev-b", name = "Work-PC", os = "windows", host = "10.0.0.7", privilege = "admin"))),
        deviceControlDeviceRow(DeviceControlEntry(record(id = "dev-c", name = "Кубик", os = "android", host = "192.168.1.55", privilege = "root"))),
    )

    @Test
    fun `blank query returns every row in order`() {
        assertEquals(rows, filterDeviceControlRows(rows, ""))
        assertEquals(rows, filterDeviceControlRows(rows, "   "))
    }

    @Test
    fun `search matches name os host privilege and device id case-insensitively`() {
        assertEquals(listOf("dev-b"), filterDeviceControlRows(rows, "work").map { it.deviceId })
        assertEquals(listOf("dev-b"), filterDeviceControlRows(rows, "WINDOWS").map { it.deviceId })
        assertEquals(listOf("dev-a"), filterDeviceControlRows(rows, "192.168.1.20").map { it.deviceId })
        assertEquals(listOf("dev-b"), filterDeviceControlRows(rows, "admin").map { it.deviceId })
        assertEquals(listOf("dev-c"), filterDeviceControlRows(rows, "кубик").map { it.deviceId })
        assertEquals(listOf("dev-c"), filterDeviceControlRows(rows, "dev-c").map { it.deviceId })
    }

    @Test
    fun `several words must all match`() {
        assertEquals(listOf("dev-b"), filterDeviceControlRows(rows, "work windows").map { it.deviceId })
        assertTrue(filterDeviceControlRows(rows, "work linux").isEmpty())
    }

    @Test
    fun `a query without matches returns an empty list`() {
        assertTrue(filterDeviceControlRows(rows, "nothing-like-this").isEmpty())
    }

    @Test
    fun `every selectable operating system is offered`() {
        assertEquals(DeviceOs.entries, listOf(DeviceOs.Windows, DeviceOs.Linux, DeviceOs.MacOS, DeviceOs.Android))
        assertEquals(listOf("windows", "linux", "macos", "android"), DeviceOs.entries.map { it.wire })
    }

    @Test
    fun `the picker offers Windows, Linux and Android and leaves macOS out`() {
        assertEquals(listOf(DeviceOs.Windows, DeviceOs.Linux, DeviceOs.Android), DeviceOs.selectable)
        assertTrue(DeviceOs.MacOS in DeviceOs.entries, "the protocol still knows the macOS wire value")
        assertTrue(DeviceOs.MacOS !in DeviceOs.selectable, "macOS is deferred and not offered in the picker")
    }

    @Test
    fun `an unsupported bridge reports itself unavailable and shares nothing`() {
        assertTrue(!UnsupportedDeviceControlBridge.available)
        assertTrue(UnsupportedDeviceControlBridge.devices.value.isEmpty())
        assertTrue(UnsupportedDeviceControlBridge.shareInstaller(DeviceOs.Windows).isFailure)
        UnsupportedDeviceControlBridge.stopSharing()
    }
}
