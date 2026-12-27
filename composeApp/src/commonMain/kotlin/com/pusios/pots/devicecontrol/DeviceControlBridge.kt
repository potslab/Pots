package com.pusios.pots.devicecontrol

import com.pusios.pots.mcp.McpToolDefinition
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** One device this Pots installation controls, as the UI and the agent tools see it. */
@Serializable
data class DeviceControlEntry(
    val device: DeviceRecord,
    val enabled: Boolean = true,
    /** Last known `tools/list` of the device (public metadata only); survives an app restart. */
    val tools: List<McpToolDefinition> = emptyList(),
)

/**
 * Controller-side device control: the persisted list of devices this installation provisioned, LAN
 * discovery, the pinned mTLS connection and tool calls. Implemented on the JVM (desktop) first;
 * other platforms fall back to [UnsupportedDeviceControlBridge] until their agents exist.
 */
interface DeviceControlBridge {
    /** Devices known to this installation; changes on discovery, enable/disable and forget. */
    val devices: StateFlow<List<DeviceControlEntry>>

    /** False on platforms without a device-control implementation. */
    val available: Boolean get() = true

    /** Scans LAN addresses (or [hosts]) for agents bound to this installation and remembers them. */
    suspend fun discover(hosts: List<String>? = null): List<DeviceControlEntry>

    /** Connects over pinned mTLS, lists the device's MCP tools and caches them. */
    suspend fun connect(deviceId: String): Result<List<McpToolDefinition>>

    /** Calls one tool of one device through a fresh pinned connection. */
    suspend fun callTool(
        deviceId: String,
        toolName: String,
        arguments: JsonObject = JsonObject(emptyMap()),
    ): String

    /**
     * Last known tool list of a device: from a connection made in this session, or from the
     * persisted registry when the app restarted. Empty before the first discovery and while the
     * device is disabled.
     */
    fun toolsFor(deviceId: String): List<McpToolDefinition> = emptyList()

    fun setEnabled(deviceId: String, enabled: Boolean)

    /** Revokes trust: the device is dropped from the list and its cached tools disappear. */
    fun forget(deviceId: String)
}

/** Placeholder for platforms without device control: nothing to discover, nothing to call. */
object UnsupportedDeviceControlBridge : DeviceControlBridge {
    private val empty = MutableStateFlow(emptyList<DeviceControlEntry>())

    override val devices: StateFlow<List<DeviceControlEntry>> = empty

    override val available: Boolean get() = false

    override suspend fun discover(hosts: List<String>?): List<DeviceControlEntry> = emptyList()

    override suspend fun connect(deviceId: String): Result<List<McpToolDefinition>> = Result.failure(IllegalStateException("Device control is not available on this platform"))

    override suspend fun callTool(
        deviceId: String,
        toolName: String,
        arguments: JsonObject,
    ): String = throw IllegalStateException("Device control is not available on this platform")

    override fun setEnabled(deviceId: String, enabled: Boolean) = Unit

    override fun forget(deviceId: String) = Unit
}

/** Platform factory; null means "no implementation on this platform yet". */
expect fun createDeviceControlBridge(): DeviceControlBridge?
