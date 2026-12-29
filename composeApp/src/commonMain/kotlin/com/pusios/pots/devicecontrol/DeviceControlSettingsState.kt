package com.pusios.pots.devicecontrol

/**
 * Pure view of the device registry for Settings → Remote («Пульт»): one row per known device and
 * the search over those rows. Kept out of Compose so the search/status rules are tested without a
 * window, a bridge or a network.
 */
enum class DeviceControlDeviceStatus {
    /** Control is on and the device's tool list is known. */
    Enabled,

    /** The owner switched control off for this device. */
    Disabled,

    /** Control is on, but no tool list has been fetched yet. */
    ToolsUnknown,
}

data class DeviceControlDeviceRow(
    val deviceId: String,
    val name: String,
    val os: String,
    val host: String,
    val port: Int,
    val privilege: String,
    val status: DeviceControlDeviceStatus,
    val agentVersion: String,
    val fingerprint: String,
    val toolNames: List<String>,
) {
    val address: String get() = "$host:$port"
}

/** Maps a registry entry to what the list shows; capabilities are its last known tool list. */
fun deviceControlDeviceRow(entry: DeviceControlEntry): DeviceControlDeviceRow {
    val tools = entry.tools.map { it.name }
    val status = when {
        !entry.enabled -> DeviceControlDeviceStatus.Disabled
        tools.isEmpty() -> DeviceControlDeviceStatus.ToolsUnknown
        else -> DeviceControlDeviceStatus.Enabled
    }
    return DeviceControlDeviceRow(
        deviceId = entry.device.deviceId,
        name = entry.device.name,
        os = entry.device.os,
        host = entry.device.host,
        port = entry.device.port,
        privilege = entry.device.privilege,
        status = status,
        agentVersion = entry.device.agentVersion,
        fingerprint = entry.device.fingerprint,
        toolNames = tools,
    )
}

/** Case-insensitive search over name, OS, address, device id and privilege; all words must hit. */
fun filterDeviceControlRows(
    rows: List<DeviceControlDeviceRow>,
    query: String,
): List<DeviceControlDeviceRow> {
    val terms = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (terms.isEmpty()) return rows
    return rows.filter { row ->
        val haystack = listOf(
            row.name,
            row.os,
            row.host,
            row.port.toString(),
            row.address,
            row.privilege,
            row.deviceId,
        ).joinToString(" ").lowercase()
        terms.all { it in haystack }
    }
}
