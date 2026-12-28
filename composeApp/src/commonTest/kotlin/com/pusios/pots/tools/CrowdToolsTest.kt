package com.pusios.pots.tools

import com.pusios.pots.crowd.CrowdController
import com.pusios.pots.crowd.CrowdEvent
import com.pusios.pots.crowd.CrowdPriority
import com.pusios.pots.crowd.CrowdResultCard
import com.pusios.pots.crowd.CrowdSettings
import com.pusios.pots.crowd.CrowdSpawnRequest
import com.pusios.pots.crowd.CrowdSpawnResult
import com.pusios.pots.crowd.CrowdTask
import com.pusios.pots.crowd.CrowdTaskStatus
import com.pusios.pots.data.AppSettings
import com.pusios.pots.data.ConversationIdElement
import com.pusios.pots.data.MemoryStore
import com.pusios.pots.data.TaskStore
import com.pusios.pots.data.setCrowdSettings
import com.pusios.pots.mcp.McpServerManager
import com.pusios.pots.ui.potsik.PotsikStage
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CrowdToolsTest {

    /** In-memory queue stub: no dispatcher, no coroutines beyond the interface. */
    private class FakeCrowdController(
        var settings: CrowdSettings = CrowdSettings(enabled = true),
    ) : CrowdController {
        private val taskFlow = MutableStateFlow<List<CrowdTask>>(emptyList())
        private val eventFlow = MutableSharedFlow<CrowdEvent>(extraBufferCapacity = 8)
        var spawnCalls = 0
        var lastRequest: CrowdSpawnRequest? = null
        var now = 1_000L

        override fun getCrowdSettings(): CrowdSettings = settings

        override fun setCrowdSettings(settings: CrowdSettings) {
            this.settings = settings
            enabledFlow.value = settings.enabled
        }

        override fun resetCrowdSubPrompt() {
            settings = settings.copy(subPrompt = CrowdSettings.DEFAULT_SUB_PROMPT)
        }

        override val crowdTasks: StateFlow<List<CrowdTask>> = taskFlow

        private val enabledFlow = MutableStateFlow(settings.enabled)
        override val crowdEnabled: StateFlow<Boolean> = enabledFlow

        override val crowdEvents: SharedFlow<CrowdEvent> = eventFlow

        override suspend fun spawnCrowdTask(request: CrowdSpawnRequest): CrowdSpawnResult {
            spawnCalls++
            lastRequest = request
            if (!settings.enabled) return CrowdSpawnResult.failure("crowd_disabled")
            val task = CrowdTask(
                id = "task-$spawnCalls",
                parentConversationId = request.parentConversationId,
                title = request.title,
                brief = request.task,
                context = request.context,
                priority = request.priority,
                status = CrowdTaskStatus.QUEUED,
                createdAt = now,
                queuedAt = now,
                idempotencyKey = request.idempotencyKey,
                timeoutSeconds = request.timeoutSeconds,
            )
            taskFlow.value = taskFlow.value + task
            return CrowdSpawnResult(
                success = true,
                taskId = task.id,
                status = task.status,
                queuePosition = taskFlow.value.count { it.status == CrowdTaskStatus.QUEUED },
            )
        }

        override fun listCrowdTasks(includeFinished: Boolean): List<CrowdTask> = taskFlow.value.filter { includeFinished || !it.isFinished }

        override suspend fun cancelCrowdTask(taskId: String): Boolean = mutate(taskId) { task ->
            when {
                task.isFinished -> null

                // Cooperative cancel: a running task keeps RUNNING until its run unwinds.
                task.status == CrowdTaskStatus.RUNNING -> task.copy(cancelRequested = true)

                else -> task.copy(status = CrowdTaskStatus.CANCELLED, finishedAt = now + 5)
            }
        }

        fun markRunning(taskId: String) {
            mutate(taskId) { it.copy(status = CrowdTaskStatus.RUNNING, startedAt = now + 1) }
        }

        override suspend fun setCrowdTaskPriority(taskId: String, priority: CrowdPriority): Boolean = mutate(taskId) { task ->
            if (task.isFinished) null else task.copy(priority = priority)
        }

        override suspend fun pendingCrowdResults(): List<CrowdResultCard> = taskFlow.value.filter { it.isFinished && !it.resultDelivered }.map { CrowdResultCard.from(it) }

        override suspend fun consumeCrowdResult(taskId: String): CrowdResultCard? {
            val task = taskFlow.value.firstOrNull { it.id == taskId } ?: return null
            if (!task.isFinished || task.resultDelivered) return null
            val updated = task.copy(resultDelivered = true)
            taskFlow.value = taskFlow.value.map { if (it.id == taskId) updated else it }
            return CrowdResultCard.from(task)
        }

        fun finish(taskId: String, status: CrowdTaskStatus = CrowdTaskStatus.COMPLETED, result: String = "answer") {
            taskFlow.value = taskFlow.value.map {
                if (it.id == taskId) it.copy(status = status, finishedAt = now + 10_000, resultFull = result, resultSummary = result) else it
            }
        }

        private fun mutate(taskId: String, transform: (CrowdTask) -> CrowdTask?): Boolean {
            var changed = false
            taskFlow.value = taskFlow.value.map { task ->
                if (task.id != taskId) return@map task
                val next = transform(task) ?: return@map task
                changed = true
                next
            }
            return changed
        }
    }

    private fun buildAgentTools(appSettings: AppSettings, controller: FakeCrowdController?): List<String> = buildAgentToolSet(
        appSettings = appSettings,
        memoryStore = MemoryStore(appSettings),
        taskStore = TaskStore(appSettings),
        mcpServerManager = McpServerManager(appSettings),
        potsikStage = PotsikStage(),
        crowd = controller,
    ).map { it.schema.name }

    private fun tool(controller: FakeCrowdController, id: String) = CrowdTools.getCrowdTools(controller, AppSettings(MapSettings())).first { it.schema.name == id }

    @Test
    fun `crowd tools are absent while the mode is off even when a controller is wired`() {
        val controller = FakeCrowdController(CrowdSettings(enabled = false))
        val names = buildAgentTools(AppSettings(MapSettings()), controller).toSet()

        assertTrue(CrowdTools.TOOL_NAMES.none { it in names }, "no crowd tools while disabled")
    }

    @Test
    fun `crowd tools appear exactly when the mode is on`() {
        val appSettings = AppSettings(MapSettings())
        appSettings.setCrowdSettings(CrowdSettings(enabled = true))
        val names = buildAgentTools(appSettings, FakeCrowdController()).toSet()

        assertTrue(CrowdTools.TOOL_NAMES.all { it in names }, "missing: ${CrowdTools.TOOL_NAMES.filterNot { it in names }}")
    }

    @Test
    fun `crowd tools are user toggleable and enabled by default`() {
        val definitions = CrowdTools.toolDefinitions
        assertEquals(CrowdTools.TOOL_NAMES, definitions.map { it.id }.toSet())
        assertTrue(definitions.all { it.userToggleable })
        assertTrue(definitions.all { it.isEnabled })
        // Common tools list carries them for the Tools tab even before crowd is wired.
        assertTrue(CrowdTools.TOOL_NAMES.all { id -> CommonTools.commonToolDefinitions.any { it.id == id } })
    }

    @Test
    fun `individual crowd tool switch hides only that tool`() {
        val appSettings = AppSettings(MapSettings())
        appSettings.setToolEnabled(CrowdTools.CANCEL_ID, false)
        val controller = FakeCrowdController()
        val names = CrowdTools.getCrowdTools(controller, appSettings).map { it.schema.name }.toSet()

        assertTrue(CrowdTools.SPAWN_ID in names)
        assertFalse(CrowdTools.CANCEL_ID in names)
    }

    @Test
    fun `spawn accepts the full argument set and returns the receipt immediately`() = runTest {
        val controller = FakeCrowdController()
        val spawned = tool(controller, CrowdTools.SPAWN_ID).execute(
            mapOf(
                "title" to "Проверить цены",
                "task" to "Найди цены на X и сведи в таблицу",
                "profile_id" to "researcher",
                "priority" to "high",
                "timeout_seconds" to "120",
                "context" to "Валюта — рубли",
                "idempotency_key" to "prices-1",
            ),
        ) as Map<*, *>

        assertEquals(true, spawned["success"])
        assertEquals("task-1", spawned["task_id"])
        assertEquals("queued", spawned["status"])
        assertEquals(1, spawned["queue_position"])
        val request = assertNotNull(controller.lastRequest)
        assertEquals("Проверить цены", request.title)
        assertEquals(CrowdPriority.HIGH, request.priority)
        assertEquals("researcher", request.profileId)
        assertEquals(120, request.timeoutSeconds)
        assertEquals("Валюта — рубли", request.context)
        assertEquals("prices-1", request.idempotencyKey)
    }

    @Test
    fun `spawn runs inside the conversation context and defaults priority to normal`() = runTest {
        val controller = FakeCrowdController()
        val spawned = withContext(ConversationIdElement("chat-1")) {
            tool(controller, CrowdTools.SPAWN_ID).execute(mapOf("title" to "T", "task" to "B")) as Map<*, *>
        }

        assertEquals(true, spawned["success"])
        assertEquals(CrowdPriority.NORMAL, controller.lastRequest?.priority)
        assertEquals("chat-1", controller.lastRequest?.parentConversationId)
    }

    @Test
    fun `spawn reports validation errors instead of throwing`() = runTest {
        val controller = FakeCrowdController()
        val spawn = tool(controller, CrowdTools.SPAWN_ID)

        val missingTitle = spawn.execute(mapOf("task" to "B")) as Map<*, *>
        assertEquals(false, missingTitle["success"])
        val badPriority = spawn.execute(mapOf("title" to "T", "task" to "B", "priority" to "urgent")) as Map<*, *>
        assertEquals(false, badPriority["success"])
        assertTrue(badPriority["error"].toString().contains("urgent"))
        assertEquals(0, controller.spawnCalls)
    }

    @Test
    fun `spawn surfaces the dispatcher rejection`() = runTest {
        val controller = FakeCrowdController(CrowdSettings(enabled = false))
        val result = tool(controller, CrowdTools.SPAWN_ID).execute(mapOf("title" to "T", "task" to "B")) as Map<*, *>

        assertEquals(false, result["success"])
        assertEquals("crowd_disabled", result["error"])
    }

    @Test
    fun `list includes active tasks with elapsed seconds and finished ones on request`() = runTest {
        val controller = FakeCrowdController()
        val spawn = tool(controller, CrowdTools.SPAWN_ID)
        val list = tool(controller, CrowdTools.LIST_ID)
        spawn.execute(mapOf("title" to "First", "task" to "A"))
        spawn.execute(mapOf("title" to "Second", "task" to "B"))
        controller.finish("task-1", result = "готово")
        controller.now = 1_060_000L

        val active = list.execute(mapOf("include_finished" to false)) as Map<*, *>
        assertEquals(listOf("task-2"), (active["tasks"] as List<*>).map { (it as Map<*, *>)["task_id"] })

        val all = list.execute(mapOf("include_finished" to true)) as Map<*, *>
        val tasks = (all["tasks"] as List<*>).map { it as Map<*, *> }
        assertEquals(2, all["count"])
        val finished = tasks.first { it["task_id"] == "task-1" }
        assertEquals("completed", finished["status"])
        assertEquals("готово", finished["result_excerpt"])
        assertEquals(10L, finished["elapsed_seconds"], "timer freezes at finish")
    }

    @Test
    fun `cancel and set priority report success and missing tasks`() = runTest {
        val controller = FakeCrowdController()
        tool(controller, CrowdTools.SPAWN_ID).execute(mapOf("title" to "T", "task" to "B"))
        val cancel = tool(controller, CrowdTools.CANCEL_ID)
        val priority = tool(controller, CrowdTools.SET_PRIORITY_ID)

        val changed = priority.execute(mapOf("task_id" to "task-1", "priority" to "high")) as Map<*, *>
        assertEquals(true, changed["success"])
        assertEquals("high", changed["priority"])

        val cancelled = cancel.execute(mapOf("task_id" to "task-1")) as Map<*, *>
        assertEquals(true, cancelled["success"])
        assertEquals("cancelled", cancelled["status"])

        val again = cancel.execute(mapOf("task_id" to "task-1")) as Map<*, *>
        assertEquals(false, again["success"])

        val missing = priority.execute(mapOf("task_id" to "nope", "priority" to "low")) as Map<*, *>
        assertEquals(false, missing["success"])
        val invalid = priority.execute(mapOf("task_id" to "task-1", "priority" to "warp")) as Map<*, *>
        assertEquals(false, invalid["success"])
    }

    @Test
    fun `cancel of a running task reports the current status and the cancel flag`() = runTest {
        val controller = FakeCrowdController()
        tool(controller, CrowdTools.SPAWN_ID).execute(mapOf("title" to "T", "task" to "B"))
        controller.markRunning("task-1")

        val cancelled = tool(controller, CrowdTools.CANCEL_ID).execute(mapOf("task_id" to "task-1")) as Map<*, *>

        assertEquals(true, cancelled["success"])
        assertEquals("task-1", cancelled["task_id"])
        assertEquals("running", cancelled["status"], "the run unwinds later, so the task is still running now")
        assertEquals(true, cancelled["cancel_requested"])
        assertEquals(true, controller.listCrowdTasks(includeFinished = true).single().cancelRequested)
    }
}
