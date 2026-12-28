package com.pusios.pots.tools

import com.pusios.pots.crowd.CrowdController
import com.pusios.pots.crowd.CrowdPriority
import com.pusios.pots.crowd.CrowdSpawnRequest
import com.pusios.pots.crowd.CrowdTask
import com.pusios.pots.crowd.CrowdTaskStatus
import com.pusios.pots.data.AgentProfile
import com.pusios.pots.data.AppSettings
import com.pusios.pots.data.currentConversationIdOrNull
import com.pusios.pots.network.tools.ParameterSchema
import com.pusios.pots.network.tools.Tool
import com.pusios.pots.network.tools.ToolInfo
import com.pusios.pots.network.tools.ToolSchema
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.tool_crowd_cancel_description
import pots.composeapp.generated.resources.tool_crowd_cancel_name
import pots.composeapp.generated.resources.tool_crowd_list_description
import pots.composeapp.generated.resources.tool_crowd_list_name
import pots.composeapp.generated.resources.tool_crowd_priority_description
import pots.composeapp.generated.resources.tool_crowd_priority_name
import pots.composeapp.generated.resources.tool_crowd_spawn_description
import pots.composeapp.generated.resources.tool_crowd_spawn_name
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/**
 * Tools of the main agent that drive the «Толпа» queue. They exist only while the crowd mode
 * is enabled and are never handed to a sub-agent (a sub-agent may not spawn sub-agents).
 */
@OptIn(ExperimentalTime::class)
object CrowdTools {

    const val SPAWN_ID = "spawn_subagent"
    const val LIST_ID = "list_subagents"
    const val CANCEL_ID = "cancel_subagent"
    const val SET_PRIORITY_ID = "set_subagent_priority"

    val TOOL_NAMES: Set<String> = setOf(SPAWN_ID, LIST_ID, CANCEL_ID, SET_PRIORITY_ID)

    val toolDefinitions: List<ToolInfo> = listOf(
        ToolInfo(
            id = SPAWN_ID,
            name = "Spawn Sub-agent",
            description = "Delegate a task to an asynchronous sub-agent; returns a task id immediately",
            nameRes = Res.string.tool_crowd_spawn_name,
            descriptionRes = Res.string.tool_crowd_spawn_description,
        ),
        ToolInfo(
            id = LIST_ID,
            name = "List Sub-agents",
            description = "List active and waiting sub-agent tasks (optionally finished ones)",
            nameRes = Res.string.tool_crowd_list_name,
            descriptionRes = Res.string.tool_crowd_list_description,
        ),
        ToolInfo(
            id = CANCEL_ID,
            name = "Cancel Sub-agent",
            description = "Cancel a queued or running sub-agent task",
            nameRes = Res.string.tool_crowd_cancel_name,
            descriptionRes = Res.string.tool_crowd_cancel_description,
        ),
        ToolInfo(
            id = SET_PRIORITY_ID,
            name = "Set Sub-agent Priority",
            description = "Change the queue priority of a sub-agent task",
            nameRes = Res.string.tool_crowd_priority_name,
            descriptionRes = Res.string.tool_crowd_priority_description,
        ),
    )

    private val priorityRawSchema = buildJsonObject {
        put("type", "string")
        put("description", "Queue priority: low, normal or high")
        putJsonArray("enum") {
            CrowdPriority.entries.forEach { add(JsonPrimitive(it.wire)) }
        }
    }

    /** All four tools, filtered by the per-tool switches; callers gate on `crowd_enabled`. */
    fun getCrowdTools(controller: CrowdController, appSettings: AppSettings, profile: AgentProfile? = null): List<Tool> = buildList {
        if (appSettings.isToolEnabledFor(profile, SPAWN_ID, defaultEnabled = true)) add(spawnTool(controller, appSettings))
        if (appSettings.isToolEnabledFor(profile, LIST_ID, defaultEnabled = true)) add(listTool(controller))
        if (appSettings.isToolEnabledFor(profile, CANCEL_ID, defaultEnabled = true)) add(cancelTool(controller))
        if (appSettings.isToolEnabledFor(profile, SET_PRIORITY_ID, defaultEnabled = true)) add(setPriorityTool(controller))
    }

    fun spawnTool(controller: CrowdController, appSettings: AppSettings): Tool = object : Tool {
        override val schema = ToolSchema(
            name = SPAWN_ID,
            description = "Start a sub-agent on a self-contained task and return immediately with its task_id. " +
                "The sub-agent has no history of this conversation: put everything it needs into `task` " +
                "(and optional explicit `context`, up to ${com.pusios.pots.crowd.CrowdSettings.MAX_CONTEXT_CHARS} chars). " +
                "After spawning, reply to the user briefly; the result arrives later as `subagent_result`. " +
                "Use `profile_id` to run under another configured profile's character/model/tools. " +
                "Pass `idempotency_key` when retrying so a duplicate is not created.",
            parameters = mapOf(
                "title" to ParameterSchema(type = "string", description = "Short human-readable task title", required = true),
                "task" to ParameterSchema(type = "string", description = "Full self-contained brief for the sub-agent; no chat history is passed along", required = true),
                "profile_id" to ParameterSchema(type = "string", description = "Optional id of a configured agent profile to run under", required = false),
                "priority" to ParameterSchema(type = "string", description = "Queue priority: low, normal (default) or high", required = false, rawSchema = priorityRawSchema),
                "timeout_seconds" to ParameterSchema(type = "integer", description = "Optional timeout in seconds; capped by the crowd timeout setting", required = false),
                "context" to ParameterSchema(type = "string", description = "Optional explicit facts/excerpts to pass; never the chat history", required = false),
                "idempotency_key" to ParameterSchema(type = "string", description = "Optional key that makes a retried spawn return the existing task", required = false),
            ),
        )

        override suspend fun execute(args: Map<String, Any>): Any {
            val title = args.str("title") ?: return mapOf("success" to false, "error" to "Missing title")
            val task = args.str("task") ?: return mapOf("success" to false, "error" to "Missing task")
            val priorityText = args.str("priority")
            val priority = if (priorityText == null) {
                CrowdPriority.NORMAL
            } else {
                CrowdPriority.fromWire(priorityText)
                    ?: return mapOf("success" to false, "error" to "Invalid priority '$priorityText': use low, normal or high")
            }
            val result = controller.spawnCrowdTask(
                CrowdSpawnRequest(
                    title = title,
                    task = task,
                    profileId = args.str("profile_id"),
                    priority = priority,
                    timeoutSeconds = args.intOrNull("timeout_seconds")?.takeIf { it > 0 },
                    context = args.str("context"),
                    idempotencyKey = args.str("idempotency_key"),
                    parentConversationId = currentConversationIdOrNull(),
                ),
            )
            if (!result.success) {
                return buildMap {
                    put("success", false)
                    put("error", result.error ?: "spawn_failed")
                }
            }
            return buildMap {
                put("success", true)
                result.taskId?.let { put("task_id", it) }
                result.status?.let { put("status", it.wire) }
                result.queuePosition?.let { put("queue_position", it) }
                if (result.deduplicated) put("deduplicated", true)
            }
        }
    }

    fun listTool(controller: CrowdController): Tool = object : Tool {
        override val schema = ToolSchema(
            name = LIST_ID,
            description = "List sub-agent tasks with id, title, status, priority, elapsed seconds and a short result excerpt. " +
                "By default only active/queued tasks are shown; pass include_finished=true for recently finished ones.",
            parameters = mapOf(
                "include_finished" to ParameterSchema(type = "boolean", description = "Include finished tasks (default false)", required = false),
            ),
        )

        override suspend fun execute(args: Map<String, Any>): Any {
            val includeFinished = args.bool("include_finished")
            val now = Clock.System.now().toEpochMilliseconds()
            val tasks = controller.listCrowdTasks(includeFinished)
            return mapOf(
                "success" to true,
                "tasks" to tasks.map { it.toToolMap(now) },
                "count" to tasks.size,
            )
        }
    }

    fun cancelTool(controller: CrowdController): Tool = object : Tool {
        override val schema = ToolSchema(
            name = CANCEL_ID,
            description = "Cancel a queued or running sub-agent task by task_id. A running task is cancelled " +
                "cooperatively; its partial result is kept.",
            parameters = mapOf(
                "task_id" to ParameterSchema(type = "string", description = "Task id returned by spawn_subagent", required = true),
            ),
        )

        override suspend fun execute(args: Map<String, Any>): Any {
            val taskId = args.str("task_id") ?: return mapOf("success" to false, "error" to "Missing task_id")
            val cancelled = controller.cancelCrowdTask(taskId)
            if (!cancelled) return mapOf("success" to false, "task_id" to taskId, "error" to "Task not found or already finished")
            // A running task stops on the next suspension point, so report the status the
            // queue actually holds now plus the flag when the stop is still in flight.
            val current = controller.listCrowdTasks(includeFinished = true).firstOrNull { it.id == taskId }
            val status = current?.status ?: CrowdTaskStatus.CANCELLED
            return buildMap {
                put("success", true)
                put("task_id", taskId)
                put("status", status.wire)
                if (current?.cancelRequested == true && !status.isTerminal) put("cancel_requested", true)
            }
        }
    }

    fun setPriorityTool(controller: CrowdController): Tool = object : Tool {
        override val schema = ToolSchema(
            name = SET_PRIORITY_ID,
            description = "Change the queue priority of a queued sub-agent task.",
            parameters = mapOf(
                "task_id" to ParameterSchema(type = "string", description = "Task id returned by spawn_subagent", required = true),
                "priority" to ParameterSchema(type = "string", description = "New priority: low, normal or high", required = true, rawSchema = priorityRawSchema),
            ),
        )

        override suspend fun execute(args: Map<String, Any>): Any {
            val taskId = args.str("task_id") ?: return mapOf("success" to false, "error" to "Missing task_id")
            val priorityText = args.str("priority") ?: return mapOf("success" to false, "error" to "Missing priority")
            val priority = CrowdPriority.fromWire(priorityText)
                ?: return mapOf("success" to false, "error" to "Invalid priority '$priorityText': use low, normal or high")
            val updated = controller.setCrowdTaskPriority(taskId, priority)
            return if (updated) {
                mapOf("success" to true, "task_id" to taskId, "priority" to priority.wire)
            } else {
                mapOf("success" to false, "task_id" to taskId, "error" to "Task not found or already finished")
            }
        }
    }

    private fun CrowdTask.toToolMap(now: Long): Map<String, Any> = buildMap {
        put("task_id", id)
        put("title", title)
        put("status", status.wire)
        put("priority", priority.wire)
        put("profile_id", profileId.orEmpty())
        put("elapsed_seconds", elapsedSeconds(now))
        resultSummary?.takeIf { it.isNotBlank() }?.let { put("result_excerpt", it.take(RESULT_EXCERPT_CHARS)) }
        error?.takeIf { it.isNotBlank() }?.let { put("error", it) }
    }

    private const val RESULT_EXCERPT_CHARS = 600
}

private fun Map<String, Any>.str(key: String): String? = this[key]?.toString()?.trim()?.takeIf { it.isNotEmpty() }

private fun Map<String, Any>.intOrNull(key: String): Int? = when (val value = this[key]) {
    is Int -> value
    is Long -> value.toInt()
    is Double -> value.toInt()
    is String -> value.trim().toIntOrNull()
    else -> null
}

private fun Map<String, Any>.bool(key: String): Boolean = when (val value = this[key]) {
    is Boolean -> value
    is String -> value.trim().equals("true", ignoreCase = true)
    else -> false
}
