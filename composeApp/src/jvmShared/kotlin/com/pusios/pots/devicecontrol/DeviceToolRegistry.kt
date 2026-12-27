package com.pusios.pots.devicecontrol

import kotlinx.serialization.json.JsonObject
import java.io.File

const val DEVICE_AGENT_VERSION = "1.0"

/** The agent's audit log: every tool call with what it was and how it went. */
class DeviceAuditLog(private val file: File? = null) {
    private val entries = mutableListOf<DeviceAuditEntry>()

    @Synchronized
    fun record(entry: DeviceAuditEntry) {
        entries += entry
        file?.let { target ->
            target.parentFile?.mkdirs()
            target.appendText(DeviceControlJson.json.encodeToString(DeviceAuditEntry.serializer(), entry) + "\n")
        }
    }

    @Synchronized
    fun entries(): List<DeviceAuditEntry> = entries.toList()
}

/** One tool the agent exposes; annotations drive the controller's confirmation policy. */
class DeviceTool(
    val name: String,
    val description: String,
    val inputSchema: JsonObject,
    val readOnly: Boolean,
    val destructive: Boolean,
    val handler: (JsonObject) -> JsonObject,
)

class DeviceToolRegistry(tools: List<DeviceTool>) {
    private val ordered = tools
    private val byName = tools.associateBy { it.name }

    fun list(): List<DeviceTool> = ordered

    fun find(name: String): DeviceTool? = byName[name]
}

/** Shared helpers for building the small JSON schemas the agent tools expose. */
internal fun objectSchema(): JsonObject = kotlinx.serialization.json.buildJsonObject {
    put("type", kotlinx.serialization.json.JsonPrimitive("object"))
    put("properties", kotlinx.serialization.json.buildJsonObject {})
    put("additionalProperties", kotlinx.serialization.json.JsonPrimitive(false))
}
