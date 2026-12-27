package com.pusios.pots.devicecontrol

import com.pusios.pots.mcp.McpConfirmation
import com.pusios.pots.mcp.McpGate
import com.pusios.pots.mcp.McpTool
import com.pusios.pots.mcp.McpToolDefinition
import com.pusios.pots.mcp.uniqueMcpToolName
import com.pusios.pots.network.tools.ParameterSchema
import com.pusios.pots.network.tools.Tool
import com.pusios.pots.network.tools.ToolInfo
import com.pusios.pots.network.tools.ToolSchema
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.tool_device_control_description
import pots.composeapp.generated.resources.tool_device_control_discover_description
import pots.composeapp.generated.resources.tool_device_control_discover_name
import pots.composeapp.generated.resources.tool_device_control_forget_description
import pots.composeapp.generated.resources.tool_device_control_forget_name
import pots.composeapp.generated.resources.tool_device_control_list_description
import pots.composeapp.generated.resources.tool_device_control_list_name
import pots.composeapp.generated.resources.tool_device_control_name
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The agent's view of "Device control": administration tools plus every remote tool of every
 * enabled device this Pots installation provisioned.
 *
 * A device tool keeps the agent's attention on *which* machine it drives (`device_<name>_<tool>`),
 * and destructive tools never run silently: [DeviceToolPolicy] decides from the agent's own
 * annotations whether the owner must confirm on the controller first. Read-only tools go straight
 * through.
 */
object DeviceControlTools {

    /** Master toggle in Settings → Tools; off by default — reaching into another machine is opt-in. */
    const val MASTER_ID = "device_control"

    const val ID_LIST = "device_control_list"
    const val ID_DISCOVER = "device_control_discover"
    const val ID_FORGET = "device_control_forget"

    /** Names of the tool schemas [create] registers. */
    val TOOL_NAMES = listOf(ID_LIST, ID_DISCOVER, ID_FORGET)

    /**
     * Display definitions for Settings and chat. The master switch is the set's single user
     * toggle; `isEnabled = false` is the default the Tools tab starts from, and
     * `buildAgentToolSet` gates the whole set on the same value. The individual admin tools are
     * declared for chat to resolve names, not as separate switches.
     */
    val toolDefinitions: List<ToolInfo> = listOf(
        ToolInfo(
            id = MASTER_ID,
            name = "Device control",
            description = "Master switch for the agent's device-control tools (off by default)",
            nameRes = Res.string.tool_device_control_name,
            descriptionRes = Res.string.tool_device_control_description,
            isEnabled = false,
        ),
        ToolInfo(
            id = ID_LIST,
            name = "Device control: list devices",
            description = "Devices this Pots installation can control",
            nameRes = Res.string.tool_device_control_list_name,
            descriptionRes = Res.string.tool_device_control_list_description,
            userToggleable = false,
        ),
        ToolInfo(
            id = ID_DISCOVER,
            name = "Device control: discover devices",
            description = "Find Pots Device Agents on the local network",
            nameRes = Res.string.tool_device_control_discover_name,
            descriptionRes = Res.string.tool_device_control_discover_description,
            userToggleable = false,
        ),
        ToolInfo(
            id = ID_FORGET,
            name = "Device control: forget device",
            description = "Revoke trust in a controlled device (asks the owner)",
            nameRes = Res.string.tool_device_control_forget_name,
            descriptionRes = Res.string.tool_device_control_forget_description,
            userToggleable = false,
        ),
    )

    /** Tool budget above the confirmation window plus a LAN round trip. */
    private val GATED_TOOL_TIMEOUT: Duration = (McpGate.DEFAULT_CONFIRM_TIMEOUT_SECONDS + 60).seconds

    private val PLAIN_TOOL_TIMEOUT: Duration = 60.seconds

    private val invalidNameChars = Regex("[^A-Za-z0-9_]")

    fun create(
        bridge: DeviceControlBridge,
        confirmation: McpConfirmation,
    ): List<Tool> = buildList {
        addAll(adminTools(bridge, confirmation))
        val taken = mapTo(HashSet()) { it.schema.name }
        for (entry in bridge.devices.value) {
            if (!entry.enabled) continue
            for (definition in bridge.toolsFor(entry.device.deviceId)) {
                val name = remoteToolName(entry.device, definition.name, taken)
                taken += name
                add(remoteTool(bridge, confirmation, entry, definition, name))
            }
        }
    }

    /** Name shown to the model for a device's tool: `device_<device>_<tool>`, made unique. */
    internal fun remoteToolName(
        device: DeviceRecord,
        toolName: String,
        taken: Set<String>,
    ): String {
        val devicePart = device.name.replace(invalidNameChars, "_").ifEmpty { device.deviceId.take(8) }
        val base = "device_${devicePart}_$toolName".replace(invalidNameChars, "_").take(64)
        if (base !in taken) return base
        val withId = "device_${devicePart}_${device.deviceId.take(6)}_$toolName".replace(invalidNameChars, "_").take(64)
        if (withId !in taken) return withId
        return uniqueMcpToolName("device_${device.deviceId.take(6)}", toolName, taken)
    }

    private fun remoteTool(
        bridge: DeviceControlBridge,
        confirmation: McpConfirmation,
        entry: DeviceControlEntry,
        definition: McpToolDefinition,
        advertisedName: String,
    ): Tool {
        val needsConfirmation = DeviceToolPolicy.requiresConfirmation(definition)
        return object : Tool {
            override val timeout: Duration = if (needsConfirmation) GATED_TOOL_TIMEOUT else PLAIN_TOOL_TIMEOUT

            override val schema: ToolSchema = ToolSchema(
                name = advertisedName,
                description = "[${entry.device.name} · ${entry.device.os}] ${definition.description.orEmpty()}".trim(),
                parameters = McpTool.convertInputSchema(definition.inputSchema),
            )

            override suspend fun execute(args: Map<String, Any>): Any {
                val arguments = argsToJson(args)
                if (needsConfirmation) {
                    val summary = "${entry.device.name} (${entry.device.os}): ${definition.name} ${arguments.toString().take(160)}"
                    val allowed = confirmation.confirm(advertisedName, summary)
                    if (!allowed) {
                        return mapOf(
                            "success" to false,
                            "error" to "Owner did not confirm ${definition.name} on ${entry.device.name}.",
                        )
                    }
                }
                return try {
                    val result = bridge.callTool(entry.device.deviceId, definition.name, arguments)
                    mapOf("success" to true, "device" to entry.device.name, "result" to result)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    mapOf(
                        "success" to false,
                        "device" to entry.device.name,
                        "error" to (e.message ?: "device tool call failed"),
                    )
                }
            }
        }
    }

    private fun adminTools(
        bridge: DeviceControlBridge,
        confirmation: McpConfirmation,
    ): List<Tool> = listOf(
        listTool(bridge),
        discoverTool(bridge),
        forgetTool(bridge, confirmation),
    )

    private fun listTool(bridge: DeviceControlBridge): Tool = object : Tool {
        override val schema = ToolSchema(
            name = ID_LIST,
            description = "List the devices this Pots installation can control: name, OS, address, " +
                "privilege level, whether control is enabled and the last known tool count.",
            parameters = emptyMap(),
        )

        override suspend fun execute(args: Map<String, Any>): Any {
            val entries = bridge.devices.value
            if (entries.isEmpty()) {
                return mapOf(
                    "success" to true,
                    "devices" to emptyList<Any>(),
                    "note" to "No devices yet. Run $ID_DISCOVER or open Settings → Device control to install an agent.",
                )
            }
            return mapOf(
                "success" to true,
                "devices" to entries.map { entry ->
                    mapOf(
                        "id" to entry.device.deviceId,
                        "name" to entry.device.name,
                        "os" to entry.device.os,
                        "host" to entry.device.host,
                        "port" to entry.device.port,
                        "privilege" to entry.device.privilege,
                        "enabled" to entry.enabled,
                        "tools" to bridge.toolsFor(entry.device.deviceId).size,
                        "last_seen_at" to entry.device.lastSeenAt,
                    )
                },
            )
        }
    }

    private fun discoverTool(bridge: DeviceControlBridge): Tool = object : Tool {
        override val schema = ToolSchema(
            name = ID_DISCOVER,
            description = "Find Pots Device Agents on the local network that belong to THIS Pots " +
                "installation (other installations' agents are invisible and refuse us at TLS). " +
                "New devices are remembered and their tools become available.",
            parameters = emptyMap(),
        )

        override suspend fun execute(args: Map<String, Any>): Any = try {
            val entries = bridge.discover()
            mapOf(
                "success" to true,
                "found" to entries.size,
                "devices" to entries.map { it.device.name to it.device.host },
            )
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            mapOf("success" to false, "error" to (e.message ?: "discovery failed"))
        }
    }

    private fun forgetTool(
        bridge: DeviceControlBridge,
        confirmation: McpConfirmation,
    ): Tool = object : Tool {
        override val timeout: Duration = GATED_TOOL_TIMEOUT

        override val schema = ToolSchema(
            name = ID_FORGET,
            description = "Forget (revoke trust in) a controlled device by name or id. Its tools " +
                "stop being available to the agent immediately. Asks the owner first.",
            parameters = mapOf(
                "device" to ParameterSchema(
                    type = "string",
                    description = "Device name or id as shown by $ID_LIST",
                    required = true,
                ),
            ),
        )

        override suspend fun execute(args: Map<String, Any>): Any {
            val query = args["device"]?.toString()?.trim().orEmpty()
            val entry =
                bridge.devices.value.firstOrNull {
                    it.device.name.equals(query, ignoreCase = true) || it.device.deviceId == query
                } ?: return mapOf("success" to false, "error" to "Device '$query' is not in the list")
            val allowed = confirmation.confirm(schema.name, "Forget device ${entry.device.name} (${entry.device.host})")
            if (!allowed) return mapOf("success" to false, "error" to "Owner did not confirm forgetting ${entry.device.name}.")
            bridge.forget(entry.device.deviceId)
            return mapOf("success" to true, "forgotten" to entry.device.name)
        }
    }

    private fun argsToJson(args: Map<String, Any>): JsonObject = buildJsonObject {
        for ((key, value) in args) put(key, toJson(value))
    }

    private fun toJson(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        is String -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        is Int -> JsonPrimitive(value)
        is Long -> JsonPrimitive(value)
        is Double -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        is Map<*, *> -> JsonObject(value.entries.associate { (k, v) -> k.toString() to toJson(v) })
        is List<*> -> JsonArray(value.map { toJson(it) })
        else -> JsonPrimitive(value.toString())
    }
}
