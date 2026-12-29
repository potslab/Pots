// Regression tests for the round-1 review of card A (Pots 3.27 «Толпа»: ядро).
// Pinned bugs:
//  1. the runner's coroutine context had no HeadlessRunElement → owner gates pushed a confirm
//     dialog into the chat UI and blocked the background task until timeout;
//  2. the profile snapshot only supplied soul/model — persona, skills, tools, MCP, backend were
//     taken from the active chat profile;
//  3. cancel() arriving while the RUNNING transition was being persisted was lost and the task
//     finished COMPLETED with cancelRequested=true.
package com.pusios.pots.crowd

import com.pusios.pots.data.AgentBackend
import com.pusios.pots.data.AgentPersonaPresets
import com.pusios.pots.data.AgentProfile
import com.pusios.pots.data.AppSettings
import com.pusios.pots.data.BackendConnection
import com.pusios.pots.data.ConversationPersistence
import com.pusios.pots.data.ConversationStorage
import com.pusios.pots.data.DEFAULT_SYSADMIN_SECTION
import com.pusios.pots.data.EmailStore
import com.pusios.pots.data.HeartbeatManager
import com.pusios.pots.data.MemoryStore
import com.pusios.pots.data.RemoteDataRepository
import com.pusios.pots.data.Service
import com.pusios.pots.data.ServiceInstance
import com.pusios.pots.data.SmsDraftStore
import com.pusios.pots.data.SmsStore
import com.pusios.pots.data.TaskStore
import com.pusios.pots.data.ToolExecutor
import com.pusios.pots.data.currentConversationIdOrNull
import com.pusios.pots.data.currentIsHeadlessRun
import com.pusios.pots.data.setConfiguredServiceInstances
import com.pusios.pots.data.setCrowdSettings
import com.pusios.pots.data.setInstanceModelId
import com.pusios.pots.data.vault.VaultGate
import com.pusios.pots.email.EmailPoller
import com.pusios.pots.inference.DownloadedModel
import com.pusios.pots.inference.LocalModel
import com.pusios.pots.inference.LocalModelCapabilities
import com.pusios.pots.mcp.McpServerManager
import com.pusios.pots.network.Requests
import com.pusios.pots.network.tools.Tool
import com.pusios.pots.network.tools.ToolSchema
import com.pusios.pots.skills.DownloadedSkill
import com.pusios.pots.skills.SkillManager
import com.pusios.pots.sms.SmsPoller
import com.pusios.pots.sms.SmsReader
import com.pusios.pots.sms.SmsSender
import com.pusios.pots.testutil.FakeLocalInferenceEngine
import com.pusios.pots.testutil.FakeSandboxController
import com.pusios.pots.tools.AppPermission
import com.pusios.pots.tools.NotificationListenerController
import com.pusios.pots.tools.PermissionController
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class CrowdCoreRegressionTest {

    private class MemoryConversationPersistence : ConversationPersistence {
        private var stored: List<com.pusios.pots.data.Conversation> = emptyList()

        override fun loadAll(): List<com.pusios.pots.data.Conversation> = stored

        override fun replaceAll(conversations: List<com.pusios.pots.data.Conversation>) {
            stored = conversations
        }

        override fun save(conversation: com.pusios.pots.data.Conversation, snapshot: List<com.pusios.pots.data.Conversation>) {
            stored = snapshot
        }

        override fun delete(id: String, snapshot: List<com.pusios.pots.data.Conversation>) {
            stored = snapshot
        }

        override fun saveShellTranscript(conversation: com.pusios.pots.data.Conversation, snapshot: List<com.pusios.pots.data.Conversation>) {
            stored = snapshot
        }
    }

    private fun localModel(id: String = "local-crowd") = LocalModel(
        id = id,
        displayName = "Local crowd",
        fileName = "$id.litertlm",
        sizeBytes = 100_000_000L,
        downloadUrl = "https://example.invalid/$id.litertlm",
        gpuMemoryMb = 512,
        defaultContextTokens = 4096,
        maxContextTokens = 8192,
        kvPerTokenBytes = 512,
        supportsImages = false,
    )

    private fun downloaded(model: LocalModel) = DownloadedModel(
        id = model.id,
        displayName = model.displayName,
        filePath = "/models/${model.fileName}",
        sizeBytes = model.sizeBytes,
    )

    private fun fakeTool(name: String) = object : Tool {
        override val schema = ToolSchema(name = name, description = "fake $name", parameters = emptyMap())

        override suspend fun execute(args: Map<String, Any>): Any = mapOf("ok" to true)
    }

    private fun AppSettings.configureLocalModel(modelId: String) {
        setConfiguredServiceInstances(listOf(ServiceInstance(instanceId = "litert", serviceId = Service.LiteRT.id)))
        setInstanceModelId("litert", modelId)
    }

    private fun buildRepository(
        appSettings: AppSettings,
        engine: FakeLocalInferenceEngine,
        sandbox: FakeSandboxController = FakeSandboxController(),
        skillManager: SkillManager = SkillManager(sandbox, backgroundDispatcher = kotlinx.coroutines.test.UnconfinedTestDispatcher()),
        tools: (AgentProfile?, Boolean) -> List<Tool> = { _, _ -> emptyList() },
    ): RemoteDataRepository {
        val memoryStore = MemoryStore(appSettings)
        val taskStore = TaskStore(appSettings)
        val emailStore = EmailStore(appSettings)
        val smsStore = SmsStore(appSettings)
        val smsReader = SmsReader()
        return RemoteDataRepository(
            requests = Requests(),
            appSettings = appSettings,
            conversationStorage = ConversationStorage(appSettings, MemoryConversationPersistence()),
            toolExecutor = ToolExecutor { emptyList() },
            memoryStore = memoryStore,
            taskStore = taskStore,
            heartbeatManager = HeartbeatManager(appSettings, memoryStore, taskStore),
            emailStore = emailStore,
            emailPoller = EmailPoller(emailStore),
            smsStore = smsStore,
            smsPoller = SmsPoller(smsStore, smsReader),
            smsReader = smsReader,
            smsPermissionController = PermissionController(AppPermission.READ_SMS),
            smsSendPermissionController = PermissionController(AppPermission.SEND_SMS),
            smsSender = SmsSender(),
            smsDraftStore = SmsDraftStore(appSettings),
            notificationStore = com.pusios.pots.data.NotificationStore(appSettings),
            notificationListenerController = NotificationListenerController(),
            mcpServerManager = McpServerManager(appSettings),
            skillManager = skillManager,
            sandboxController = sandbox,
            localInferenceEngine = engine,
            availableTools = tools,
        )
    }

    @Test
    fun `subagent run is headless so owner gates refuse at once without a UI confirm`() = runBlocking {
        val appSettings = AppSettings(MapSettings()).apply {
            setSoulText("Ты — основной агент.")
            setCrowdSettings(CrowdSettings(enabled = false, subPrompt = "SUB-PROMPT-MARKER"))
            configureLocalModel("local-crowd")
        }
        val engine = FakeLocalInferenceEngine(downloaded = listOf(downloaded(localModel()))).apply {
            replyText = "Сделано."
        }
        val gate = VaultGate(confirmTimeout = 1.seconds)
        var headless = false
        var conversationId: String? = null
        var gateAllowed: Boolean? = null
        var gatePending = false
        var gateElapsedMs = 0L
        engine.chatHook = {
            headless = currentIsHeadlessRun()
            conversationId = currentConversationIdOrNull()
            val startedAt = System.nanoTime()
            gateAllowed = gate.confirm("vault_http_request", "probe")
            gateElapsedMs = (System.nanoTime() - startedAt) / 1_000_000
            gatePending = gate.pending.value != null
        }
        val repository = buildRepository(appSettings, engine)

        val result = repository.repositoryAgentRunner.run(
            AgentRunRequest(taskId = "t-1", title = "Probe", brief = "Найди факт"),
        )

        assertEquals("Сделано.", result.content)
        assertTrue(headless, "sub-agent run must carry HeadlessRunElement")
        assertEquals("subagent-t-1", conversationId)
        assertEquals(false, gateAllowed, "headless gate must refuse the secret-touching tool")
        assertFalse(gatePending, "no confirm request may be pushed into the chat UI")
        assertTrue(gateElapsedMs < 300, "headless gate must refuse at once ($gateElapsedMs ms)")
    }

    @Test
    fun `profile snapshot drives soul persona skill tools and prompt of the sub-agent`() = runBlocking {
        val appSettings = AppSettings(MapSettings()).apply {
            setSoulText("Ты — основной агент.")
            setSoulPresetId(AgentPersonaPresets.ASSISTANT)
            setToolEnabled("tool_a", enabled = false)
            setToolEnabled("tool_b", enabled = true)
            setCrowdSettings(CrowdSettings(enabled = false, subPrompt = "SUB-PROMPT-MARKER"))
            configureLocalModel("local-crowd")
        }
        val sandbox = FakeSandboxController()
        val skillManager = SkillManager(sandbox, backgroundDispatcher = kotlinx.coroutines.test.UnconfinedTestDispatcher())
        skillManager.install(
            DownloadedSkill(
                id = "snap-skill",
                description = "desc",
                rawSkillMd = "---\nname: snap-skill\ndescription: desc\n---\nSKILL-BODY-MARKER\n",
                files = emptyMap(),
            ),
        )

        // A second profile: different soul, persona, tool switches and skill selection.
        val original = appSettings.getActiveAgentProfile()
        val created = appSettings.createAgentProfile("Sub")!!
        assertTrue(appSettings.activateAgentProfile(created.id))
        appSettings.setSoulText("Ты — суб-профиль.")
        appSettings.setSoulPresetId(AgentPersonaPresets.SYSADMIN)
        appSettings.setToolEnabled("tool_a", enabled = true)
        appSettings.setToolEnabled("tool_b", enabled = false)
        appSettings.setAgentProfileSkillIds(created.id, setOf("snap-skill"))
        val snapshotProfile = appSettings.getActiveAgentProfile()
        assertTrue(appSettings.activateAgentProfile(original.id))

        val engine = FakeLocalInferenceEngine(downloaded = listOf(downloaded(localModel()))).apply {
            replyText = "Готово."
            capabilities = LocalModelCapabilities(
                supportsFunctionCalling = true,
                supportsThinking = false,
                supportsVision = false,
                supportsAudio = false,
                sampler = null,
            )
        }
        val candidateTools: (AgentProfile?, Boolean) -> List<Tool> = { profile, _ ->
            listOf(
                fakeTool("tool_a"),
                fakeTool("tool_b"),
                fakeTool("potsik"),
                fakeTool("spawn_subagent"),
                fakeTool("mcp_refresh"),
            ).filter { appSettings.isToolEnabledFor(profile, it.schema.name, defaultEnabled = true) }
        }
        val repository = buildRepository(appSettings, engine, sandbox = sandbox, skillManager = skillManager, tools = candidateTools)

        repository.repositoryAgentRunner.run(
            AgentRunRequest(
                taskId = "t-2",
                title = "Sub",
                brief = "/snap-skill Найди факт",
                context = "контекст от main",
                profileSnapshot = CrowdProfileSnapshot.from(snapshotProfile, null),
            ),
        )

        val prompt = engine.chatSystemPrompts.single().orEmpty()
        assertTrue(prompt.contains("Ты — суб-профиль."), "snapshot soul must be used")
        assertFalse(prompt.contains("Ты — основной агент."), "active profile soul must not leak in")
        assertTrue(prompt.contains("SUB-PROMPT-MARKER"), "crowd sub-prompt must be included")
        assertTrue(prompt.contains(DEFAULT_SYSADMIN_SECTION), "snapshot persona section must be included")
        assertTrue(prompt.contains("SKILL-BODY-MARKER"), "enabled profile skill body must be loaded via /skill")

        val userMessage = engine.chatCalls.single().single { it.role == "user" }.content
        assertTrue(userMessage.contains("Найди факт"), "brief loses the /skill command")
        assertFalse(userMessage.contains("/snap-skill"))
        assertTrue(userMessage.contains("контекст от main"), "explicit context must be passed")

        assertEquals(listOf("tool_a"), engine.chatTools.single().map { it.name })
        // The main chat history stays untouched by a background run.
        assertTrue(repository.chatHistory.value.isEmpty(), "sub-agent run must not write the main chat history")
    }

    @Test
    fun `profile skill selection disables a skill the brief asks for`() = runBlocking {
        val appSettings = AppSettings(MapSettings()).apply {
            setCrowdSettings(CrowdSettings(enabled = false, subPrompt = "SUB"))
            configureLocalModel("local-crowd")
        }
        val sandbox = FakeSandboxController()
        val skillManager = SkillManager(sandbox, backgroundDispatcher = kotlinx.coroutines.test.UnconfinedTestDispatcher())
        skillManager.install(
            DownloadedSkill(
                id = "snap-skill",
                description = "desc",
                rawSkillMd = "---\nname: snap-skill\ndescription: desc\n---\nSKILL-BODY-MARKER\n",
                files = emptyMap(),
            ),
        )
        val original = appSettings.getActiveAgentProfile()
        val created = appSettings.createAgentProfile("NoSkills")!!
        assertTrue(appSettings.activateAgentProfile(created.id))
        appSettings.setAgentProfileSkillIds(created.id, emptySet())
        val snapshotProfile = appSettings.getActiveAgentProfile()
        assertTrue(appSettings.activateAgentProfile(original.id))

        val engine = FakeLocalInferenceEngine(downloaded = listOf(downloaded(localModel()))).apply { replyText = "Ок." }
        val repository = buildRepository(appSettings, engine, sandbox = sandbox, skillManager = skillManager)

        repository.repositoryAgentRunner.run(
            AgentRunRequest(
                taskId = "t-3",
                title = "NoSkill",
                brief = "/snap-skill Найди факт",
                profileSnapshot = CrowdProfileSnapshot.from(snapshotProfile, null),
            ),
        )

        val prompt = engine.chatSystemPrompts.single().orEmpty()
        assertFalse(prompt.contains("SKILL-BODY-MARKER"), "disabled skill must not load")
    }

    @Test
    fun `hermes profile snapshot fails with subagent_backend_unsupported instead of another engine`() = runBlocking {
        val appSettings = AppSettings(MapSettings()).apply {
            setCrowdSettings(CrowdSettings(enabled = false, subPrompt = "SUB"))
            configureLocalModel("local-crowd")
        }
        val engine = FakeLocalInferenceEngine(downloaded = listOf(downloaded(localModel()))).apply { replyText = "x" }
        val original = appSettings.getActiveAgentProfile()
        val created = appSettings.createAgentProfile("HermesSub")!!
        assertTrue(
            appSettings.setAgentProfileBackend(
                created.id,
                AgentBackend.HERMES,
                BackendConnection(baseUrl = "http://127.0.0.1:8080", username = "al", auth = com.pusios.pots.data.BackendAuth.BASIC),
            ),
        )
        val hermesProfile = appSettings.getAgentProfiles().first { it.id == created.id }
        assertTrue(appSettings.activateAgentProfile(original.id))

        val repository = buildRepository(appSettings, engine)
        val failure = assertFailsWith<SubagentBackendUnsupportedException> {
            repository.repositoryAgentRunner.run(
                AgentRunRequest(
                    taskId = "t-4",
                    title = "Hermes",
                    brief = "brief",
                    profileSnapshot = CrowdProfileSnapshot.from(hermesProfile, null),
                ),
            )
        }
        assertTrue(failure.message.orEmpty().contains("subagent_backend_unsupported"))
        assertTrue(engine.chatCalls.isEmpty(), "no other engine may silently answer")

        // Through the real dispatcher the failure becomes a failed task with the code.
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val dispatcher = CrowdDispatcher(
            store = CrowdTaskStore(FakePersistence(), clock = { 1_000L }),
            runner = repository.repositoryAgentRunner,
            settings = { CrowdSettings(enabled = true, useProfiles = true, maxConcurrent = 1) },
            scope = scope,
            clock = { 1_000L },
            persistenceDispatcher = Dispatchers.IO,
            profilesProvider = { appSettings.getAgentProfiles() },
            activeProfileProvider = { appSettings.getActiveAgentProfile() },
            modelSnapshotProvider = { null },
        )
        val spawned = dispatcher.spawn(
            CrowdSpawnRequest(title = "Hermes task", task = "brief", profileId = hermesProfile.id, parentConversationId = "chat-1"),
        )
        assertTrue(spawned.success)
        val task = withTimeout(5_000) {
            var current = dispatcher.tasks.value.first { it.id == spawned.taskId }
            while (!current.status.isTerminal) {
                delay(20)
                current = dispatcher.tasks.value.first { it.id == spawned.taskId }
            }
            current
        }
        assertEquals(CrowdTaskStatus.FAILED, task.status)
        assertTrue(task.error.orEmpty().contains("subagent_backend_unsupported"), "error was ${task.error}")
    }

    @Test
    fun `mcp tools of a sub-agent follow the snapshot profile server selection`() = runBlocking {
        val appSettings = AppSettings(MapSettings())
        val manager = McpServerManager(
            appSettings = appSettings,
            sessionFactory = { server ->
                object : com.pusios.pots.mcp.McpSession {
                    override suspend fun initialize() = Unit

                    override suspend fun listTools(): List<com.pusios.pots.mcp.McpToolDefinition> = listOf(
                        com.pusios.pots.mcp.McpToolDefinition(name = "ping", description = "ping"),
                    )

                    override suspend fun callTool(name: String, arguments: kotlinx.serialization.json.JsonObject): String = "pong"

                    override fun close() = Unit
                }
            },
            openBrowser = { true },
            authListenerFactory = { null },
        )
        val alpha = manager.addServer("Alpha", "https://mcp.example.invalid/alpha", emptyMap())
        val beta = manager.addServer("Beta", "https://mcp.example.invalid/beta", emptyMap())
        assertTrue(manager.connect(alpha.id).isSuccess)
        assertTrue(manager.connect(beta.id).isSuccess)
        val allNames = manager.getEnabledMcpTools().map { it.schema.name }
        assertEquals(2, allNames.size, "both connected servers advertise a tool: $allNames")
        val alphaTool = allNames.single { !it.contains("beta") }

        val original = appSettings.getActiveAgentProfile()
        val created = appSettings.createAgentProfile("OnlyAlpha")!!
        assertTrue(appSettings.activateAgentProfile(created.id))
        appSettings.setProfileEnabledMcpServerIds(setOf(alpha.id))
        val snapshotProfile = appSettings.getActiveAgentProfile()
        assertEquals(listOf(alpha.id), snapshotProfile.enabledMcpServerIds, "profile selection not saved")
        assertTrue(appSettings.activateAgentProfile(original.id))

        val names = manager.getEnabledMcpTools(reservedNames = emptySet(), profile = snapshotProfile).map { it.schema.name }
        assertEquals(listOf(alphaTool), names)
    }

    /** Fake persistence that stalls the RUNNING transition, opening the cancel() race window. */
    private class SlowRunningPersistence : CrowdTaskPersistence {
        @Volatile
        var runningSaveStarted = false

        @Volatile
        private var raw: String? = null

        override fun loadRaw(): String? = raw

        override fun saveRaw(raw: String) {
            if (raw.contains("\"status\":\"running\"")) {
                runningSaveStarted = true
                Thread.sleep(200)
            }
            this.raw = raw
        }
    }

    @Test
    fun `cancelling a running task starts the next queued task at maxConcurrent one`() = runBlocking<Unit> {
        val runner = object : AgentRunner {
            override suspend fun run(request: AgentRunRequest, onProgress: (AgentRunProgress) -> Unit): AgentRunResult = awaitCancellation()
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val dispatcher = CrowdDispatcher(
            store = CrowdTaskStore(FakePersistence(), clock = { 1_000L }),
            runner = runner,
            settings = { CrowdSettings(enabled = true, maxConcurrent = 1) },
            scope = scope,
            clock = { 1_000L },
            persistenceDispatcher = Dispatchers.IO,
        )
        val a = dispatcher.spawn(CrowdSpawnRequest(title = "A", task = "brief", parentConversationId = "chat-1")).taskId!!
        val b = dispatcher.spawn(CrowdSpawnRequest(title = "B", task = "brief", parentConversationId = "chat-1")).taskId!!
        withTimeout(5_000) {
            while (dispatcher.tasks.value.first { it.id == a }.status != CrowdTaskStatus.RUNNING) delay(10)
        }

        assertTrue(dispatcher.cancel(a))

        val tasks = withTimeout(5_000) {
            var taskA = dispatcher.tasks.value.first { it.id == a }
            var taskB = dispatcher.tasks.value.first { it.id == b }
            while (taskA.status != CrowdTaskStatus.CANCELLED || taskB.status != CrowdTaskStatus.RUNNING) {
                delay(10)
                taskA = dispatcher.tasks.value.first { it.id == a }
                taskB = dispatcher.tasks.value.first { it.id == b }
            }
            taskA to taskB
        }
        assertEquals(CrowdTaskStatus.CANCELLED, tasks.first.status)
        assertEquals(CrowdTaskStatus.RUNNING, tasks.second.status, "a cancelled run must wake the queue for the next task")
        dispatcher.cancel(b)
    }

    @Test
    fun `cancel arriving while the running transition is persisted ends cancelled`() = runBlocking {
        val persistence = SlowRunningPersistence()
        val runner = object : AgentRunner {
            override suspend fun run(request: AgentRunRequest, onProgress: (AgentRunProgress) -> Unit): AgentRunResult = AgentRunResult(content = "done", iterations = 1)
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val dispatcher = CrowdDispatcher(
            store = CrowdTaskStore(persistence, clock = { 1_000L }),
            runner = runner,
            settings = { CrowdSettings(enabled = true, maxConcurrent = 1) },
            scope = scope,
            clock = { 1_000L },
            persistenceDispatcher = Dispatchers.IO,
        )
        val spawned = dispatcher.spawn(CrowdSpawnRequest(title = "Race", task = "brief", parentConversationId = "chat-1"))
        val id = spawned.taskId!!
        val cancelJob = scope.launch {
            while (!persistence.runningSaveStarted) delay(5)
            dispatcher.cancel(id)
        }
        val task = withTimeout(5_000) {
            var current = dispatcher.tasks.value.first { it.id == id }
            while (!current.status.isTerminal) {
                delay(20)
                current = dispatcher.tasks.value.first { it.id == id }
            }
            current
        }
        cancelJob.join()

        assertTrue(task.cancelRequested, "cancel() was accepted while RUNNING")
        assertEquals(CrowdTaskStatus.CANCELLED, task.status)
    }
}

/** In-memory persistence for dispatcher tests that do not exercise disk layout. */
private class FakePersistence : CrowdTaskPersistence {
    private var raw: String? = null

    override fun loadRaw(): String? = raw

    override fun saveRaw(raw: String) {
        this.raw = raw
    }
}
