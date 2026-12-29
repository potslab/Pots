package com.pusios.pots.data

import com.pusios.pots.getAvailableTools
import com.pusios.pots.getPlatformToolDefinitions
import com.pusios.pots.network.tools.Tool
import com.pusios.pots.smartTruncate
import com.pusios.pots.tools.CrowdTools
import com.pusios.pots.tools.META_TOOL_NAMES
import com.pusios.pots.tools.ToolActivation
import com.pusios.pots.tools.callableTools
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.jetbrains.compose.resources.getString
import kotlin.coroutines.coroutineContext

private const val MAX_TOOL_RESULT_LENGTH = 20_000

/**
 * `{"success": false, "error": message}`, built as JSON rather than by string interpolation —
 * error messages routinely contain quotes and newlines that would otherwise produce invalid JSON.
 */
internal fun toolErrorJson(message: String): String = buildJsonObject {
    put("success", false)
    put("error", message)
}.toString()

class ToolExecutor(
    // «Толпа»: while the mode is on, a main-chat call (no sub-agent allowlist in the coroutine
    // context) may only use the crowd orchestration tools. Everything else is refused with a
    // pointer to spawn_subagent before the lazy gate could activate it for the next round.
    // Kept before [toolsProvider] so `ToolExecutor { ... }` trailing lambdas still name the tools.
    private val crowdMainMode: () -> Boolean = { false },
    // The universe of callable names, not just `getAvailableTools()`: the three meta-tools
    // (`list_tools`, `find_tools`, `describe_tool`) are built over that list rather than being in
    // it, and a request in lazy mode carries them. Looking them up in the raw list is what made
    // 3.21.1 answer "Unknown tool" to the very tools it told it to use. Null resolves the
    // platform set for the audience of the call (see [platformTools]).
    private val toolsProvider: (() -> List<Tool>)? = null,
    // The platform set for the call's audience: true for a sub-agent allowlist or a headless
    // background run (heartbeat / scheduled task), which keep the ordinary working tools while
    // «Толпа» is on; false for the main chat agent, which carries only the queue tools. Injected
    // so a test can prove the audience without starting Koin.
    private val platformTools: (ordinary: Boolean) -> List<Tool> = { ordinary -> getAvailableTools(null, ordinary) },
) {

    private val jsonParser = Json { ignoreUnknownKeys = true }

    suspend fun executeTool(
        name: String,
        arguments: String,
        conversationId: String? = null,
    ): String {
        // A sub-agent run carries an allowlist: tools outside it (spawn_subagent, UI-interactive
        // tools) are refused before the lazy gate could activate them.
        val allowlist = coroutineContext[ToolAllowlistElement]
        if (allowlist != null && name !in allowlist.names) {
            return toolErrorJson(
                "Tool '$name' is not available to a sub-agent. If you need a user decision, return it to the main agent instead.",
            )
        }
        // The main agent in «Толпа» mode is an orchestrator: no working tool, no meta-tool and no
        // tool activated before the switch may run for it — only the four crowd queue tools.
        // Same audience rule as the prompt and the tool set: a sub-agent allowlist and a headless
        // background run (heartbeat / scheduled task / silent helper) are ordinary agents; only
        // the main chat agent is an orchestrator.
        val ordinaryAudience = currentIsOrdinaryAudience()
        if (!ordinaryAudience && crowdMainMode() && name !in CrowdTools.TOOL_NAMES) {
            return toolErrorJson(
                "Tool '$name' is not available to the main agent while «Толпа» is on. " +
                    "Delegate the work with spawn_subagent(title=..., task=...) and tell the user briefly that you took it.",
            )
        }

        val tools = toolsProvider?.invoke() ?: callableTools(platformTools(ordinaryAudience))
        val tool = tools.find { it.schema.name == name }
            ?: return toolErrorJson(
                "Unknown tool: $name. Call find_tools to search the enabled tools, " +
                    "or list_tools for the whole index.",
            )

        // Lazy delivery ships an index, not every schema: a tool the model never saw must be
        // described first. Without this gate a hallucinated call would run a tool the user's
        // request never exposed — and the model would never learn it needs the schema.
        //
        // Meta-tools are exempt: they are the way out of this state, they cost three small
        // schemas, and in eager mode no delivery record mentions them.
        if (name !in META_TOOL_NAMES && !ToolActivation.canExecute(conversationId, name)) {
            // Refusing alone would never reach the model: the refusal is a `tool` message paired
            // with the model's own call, and every round re-plans the declared set — a name that
            // is neither delivered nor activated is stripped by `sanitizeToolMessages`, so the
            // model sees its call vanish, repeats it, and hits the REPEATING bailout. Activating
            // on refusal keeps the pair alive on the next round and ships the schema with it, so
            // the model reads the error and can retry successfully. A parallel batch that also
            // carries `describe_tool` for the same tool is harmless: both paths activate.
            ToolActivation.activate(conversationId, name)
            return toolErrorJson(
                "Tool '$name' was not loaded when this call was made, so it did not run. " +
                    "It is enabled for this conversation now: call it again, or call " +
                    "describe_tool with name=\"$name\" to see its schema first.",
            )
        }

        val args = try {
            parseJsonToMap(arguments)
        } catch (e: Exception) {
            return toolErrorJson("Failed to parse arguments: ${e.message}")
        }

        return try {
            val result = withTimeout(tool.timeout) {
                if (conversationId != null) {
                    withContext(ConversationIdElement(conversationId)) { tool.execute(args) }
                } else {
                    tool.execute(args)
                }
            }
            val resultString = when (result) {
                is Map<*, *> -> {
                    val jsonObject = JsonObject(
                        result.entries.associate { (k, v) ->
                            k.toString() to anyToJsonElement(v)
                        },
                    )
                    jsonParser.encodeToString(JsonElement.serializer(), jsonObject)
                }

                is String -> result

                else -> buildJsonObject { put("result", result.toString()) }.toString()
            }
            truncateResult(resultString)
        } catch (e: TimeoutCancellationException) {
            toolErrorJson("Tool '$name' timed out after ${tool.timeout}")
        } catch (e: CancellationException) {
            // Cooperative cancellation (user pressed stop) must propagate, not become a
            // fake tool result the loop would keep reasoning about.
            throw e
        } catch (e: Exception) {
            toolErrorJson("Tool execution failed: ${e.message}")
        } catch (e: Throwable) {
            // An Error (StackOverflowError, OutOfMemoryError, ...) is not an Exception, so without
            // this branch it unwinds out of the agent loop and kills the process. A tool has no
            // right to take the app down with it: the failure becomes a tool result the model can
            // read and the user can see.
            val kind = e::class.simpleName ?: "error"
            println("ToolExecutor: tool '$name' threw $kind: ${e.message}")
            toolErrorJson("Tool '$name' failed with $kind: ${e.message ?: "no message"}")
        }
    }

    private fun truncateResult(result: String): String = result.smartTruncate(MAX_TOOL_RESULT_LENGTH)

    private fun anyToJsonElement(value: Any?): JsonElement = when (value) {
        null -> JsonNull

        is String -> JsonPrimitive(value)

        is Boolean -> JsonPrimitive(value)

        is Number -> JsonPrimitive(value)

        is Map<*, *> -> JsonObject(
            value.entries.associate { (k, v) -> k.toString() to anyToJsonElement(v) },
        )

        is List<*> -> JsonArray(value.map { anyToJsonElement(it) })

        else -> JsonPrimitive(value.toString())
    }

    private fun parseJsonToMap(json: String): Map<String, Any> {
        val jsonObject = jsonParser.parseToJsonElement(json).jsonObject
        return jsonObject.toMap()
    }

    // An explicit JSON null means "not provided": dropping the key lets tools fall back to their
    // defaults instead of receiving the string "null".
    private fun JsonObject.toMap(): Map<String, Any> = entries
        .filter { (_, value) -> value !is JsonNull }
        .associate { (key, value) -> key to jsonElementToAny(value) }

    private fun jsonElementToAny(element: JsonElement): Any = when (element) {
        JsonNull -> "null"

        is JsonPrimitive -> when {
            element.isString -> element.content
            element.booleanOrNull != null -> element.boolean
            element.intOrNull != null -> element.int
            element.doubleOrNull != null -> element.double
            else -> element.content
        }

        is JsonObject -> element.toMap()

        is JsonArray -> element.map { jsonElementToAny(it) }
    }

    suspend fun getToolDisplayName(toolId: String): String {
        val toolInfo = getPlatformToolDefinitions().find { it.id == toolId } ?: return toolId
        return toolInfo.nameRes?.let { getString(it) } ?: toolInfo.name
    }
}
