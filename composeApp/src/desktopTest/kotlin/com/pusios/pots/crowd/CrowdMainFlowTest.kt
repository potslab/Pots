// «Толпа» 3.27.1: the main agent is an orchestrator, not a worker.
//
// Drives the real RemoteDataRepository with the real buildAgentToolSet and a scripted on-device
// engine (no network, no paid calls): the main request carries only the four crowd tools and an
// orchestrator prompt, a sub-agent run under the same mode keeps the ordinary tools, and toggling
// the mode changes the very next request of the same repository and chat.
package com.pusios.pots.crowd

import com.pusios.pots.data.AgentProfile
import com.pusios.pots.data.AppSettings
import com.pusios.pots.data.ConversationPersistence
import com.pusios.pots.data.ConversationStorage
import com.pusios.pots.data.EmailStore
import com.pusios.pots.data.HeadlessRunElement
import com.pusios.pots.data.HeartbeatManager
import com.pusios.pots.data.MemoryStore
import com.pusios.pots.data.NotificationStore
import com.pusios.pots.data.RemoteDataRepository
import com.pusios.pots.data.Service
import com.pusios.pots.data.ServiceInstance
import com.pusios.pots.data.SmsDraftStore
import com.pusios.pots.data.SmsStore
import com.pusios.pots.data.SystemPromptVariant
import com.pusios.pots.data.TaskStore
import com.pusios.pots.data.ToolExecutor
import com.pusios.pots.data.setConfiguredServiceInstances
import com.pusios.pots.data.setCrowdSettings
import com.pusios.pots.data.setInstanceModelId
import com.pusios.pots.email.EmailPoller
import com.pusios.pots.inference.DownloadedModel
import com.pusios.pots.inference.LocalModel
import com.pusios.pots.inference.LocalModelCapabilities
import com.pusios.pots.mcp.McpServerManager
import com.pusios.pots.network.Requests
import com.pusios.pots.network.tools.Tool
import com.pusios.pots.skills.SkillManager
import com.pusios.pots.sms.SmsPoller
import com.pusios.pots.sms.SmsReader
import com.pusios.pots.sms.SmsSender
import com.pusios.pots.testutil.FakeLocalInferenceEngine
import com.pusios.pots.testutil.FakeSandboxController
import com.pusios.pots.testutil.StubCrowdController
import com.pusios.pots.tools.AppPermission
import com.pusios.pots.tools.CrowdTools
import com.pusios.pots.tools.NotificationListenerController
import com.pusios.pots.tools.PermissionController
import com.pusios.pots.tools.buildAgentToolSet
import com.pusios.pots.ui.potsik.PotsikStage
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CrowdMainFlowTest {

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
        defaultContextTokens = 8192,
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

    private fun AppSettings.configureLocalModel(modelId: String = "local-crowd") {
        setConfiguredServiceInstances(listOf(ServiceInstance(instanceId = "litert", serviceId = Service.LiteRT.id)))
        setInstanceModelId("litert", modelId)
    }

    private fun scriptedEngine(): FakeLocalInferenceEngine = FakeLocalInferenceEngine(
        downloaded = listOf(downloaded(localModel())),
    ).apply {
        replyText = "Взял в работу."
        capabilities = LocalModelCapabilities(
            supportsFunctionCalling = true,
            supportsThinking = false,
            supportsVision = false,
            supportsAudio = false,
            sampler = null,
        )
    }

    /** Real tool set: buildAgentToolSet decides main vs sub-agent from [AppSettings] and the flag. */
    private fun buildRepository(
        appSettings: AppSettings,
        engine: FakeLocalInferenceEngine,
        controller: StubCrowdController = StubCrowdController(),
    ): RemoteDataRepository {
        val memoryStore = MemoryStore(appSettings)
        val taskStore = TaskStore(appSettings)
        val emailStore = EmailStore(appSettings)
        val smsStore = SmsStore(appSettings)
        val smsReader = SmsReader()
        val mcpServerManager = McpServerManager(appSettings)
        val sandbox = FakeSandboxController()
        val tools: (AgentProfile?, Boolean) -> List<Tool> = { profile, forSubagent ->
            buildAgentToolSet(
                appSettings = appSettings,
                memoryStore = memoryStore,
                taskStore = taskStore,
                mcpServerManager = mcpServerManager,
                profile = profile,
                potsikStage = PotsikStage(),
                crowd = controller,
                forSubagent = forSubagent,
            )
        }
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
            notificationStore = NotificationStore(appSettings),
            notificationListenerController = NotificationListenerController(),
            mcpServerManager = mcpServerManager,
            skillManager = SkillManager(sandbox, backgroundDispatcher = UnconfinedTestDispatcher()),
            sandboxController = sandbox,
            localInferenceEngine = engine,
            availableTools = tools,
        )
    }

    @Test
    fun `crowd on - the local main request carries only the crowd tools and the orchestrator prompt`() = runBlocking {
        val appSettings = AppSettings(MapSettings()).apply {
            setCrowdSettings(CrowdSettings(enabled = true))
            configureLocalModel()
        }
        val engine = scriptedEngine()
        val repository = buildRepository(appSettings, engine)

        repository.ask(question = "сделай отчёт по ценам", files = emptyList())

        val tools = engine.chatTools.single().map { it.name }
        assertEquals(CrowdTools.TOOL_NAMES, tools.toSet(), "only the four orchestration tools: $tools")
        val prompt = engine.chatSystemPrompts.single().orEmpty()
        assertTrue(prompt.contains("## Толпа"), "orchestrator section missing from the local prompt")
        assertTrue(prompt.contains("оркестратор"))
    }

    @Test
    fun `crowd off - the local main request keeps the ordinary tools and no crowd prompt`() = runBlocking {
        val appSettings = AppSettings(MapSettings()).apply { configureLocalModel() }
        val engine = scriptedEngine()
        val repository = buildRepository(appSettings, engine)

        repository.ask(question = "сделай отчёт по ценам", files = emptyList())

        val tools = engine.chatTools.single().map { it.name }
        assertTrue("get_local_time" in tools, "ordinary local tools missing: $tools")
        assertFalse(CrowdTools.TOOL_NAMES.any { it in tools }, "crowd tools leaked while off: $tools")
        val prompt = engine.chatSystemPrompts.single().orEmpty()
        assertFalse(prompt.contains("## Толпа"))
    }

    @Test
    fun `toggling the mode changes the very next request of the same chat without a restart`() = runBlocking {
        val appSettings = AppSettings(MapSettings()).apply { configureLocalModel() }
        val engine = scriptedEngine()
        val repository = buildRepository(appSettings, engine)

        repository.ask(question = "первый запрос", files = emptyList())
        val first = engine.chatTools.last().map { it.name }.toSet()
        assertTrue("get_local_time" in first)
        assertFalse(CrowdTools.TOOL_NAMES.any { it in first })

        appSettings.setCrowdSettings(CrowdSettings(enabled = true))
        repository.ask(question = "второй запрос", files = emptyList())
        val second = engine.chatTools.last().map { it.name }.toSet()
        assertEquals(CrowdTools.TOOL_NAMES, second, "the very next turn after the switch must be the orchestrator")
        assertTrue(engine.chatSystemPrompts.last().orEmpty().contains("## Толпа"))

        appSettings.setCrowdSettings(CrowdSettings(enabled = false))
        repository.ask(question = "третий запрос", files = emptyList())
        val third = engine.chatTools.last().map { it.name }.toSet()
        assertEquals(first, third, "switching off restores the exact pre-crowd tool set")
        assertFalse(engine.chatSystemPrompts.last().orEmpty().contains("## Толпа"))
    }

    @Test
    fun `crowd on - the remote prompt loses every tool section the orchestrator cannot use`() = runBlocking {
        val appSettings = AppSettings(MapSettings()).apply {
            setCrowdSettings(CrowdSettings(enabled = true))
            configureLocalModel()
        }
        val repository = buildRepository(appSettings, scriptedEngine())

        val prompt = repository.getActiveSystemPrompt(SystemPromptVariant.CHAT_REMOTE).orEmpty()

        assertTrue(prompt.contains("## Толпа"))
        assertTrue(prompt.contains("только оркестрация суб-агентами"))
        assertFalse(prompt.contains("## Media Generation"), "main has no generate_image in crowd mode")
        assertFalse(prompt.contains("## Network & Security Tools"), "main has no network tools in crowd mode")

        appSettings.setCrowdSettings(CrowdSettings(enabled = false))
        val off = repository.getActiveSystemPrompt(SystemPromptVariant.CHAT_REMOTE).orEmpty()

        assertFalse(off.contains("## Толпа"))
        assertTrue(off.contains("## Media Generation"), "with the mode off the sections come back")
        assertTrue(off.contains("## Network & Security Tools"))
    }

    @Test
    fun `crowd on - a background run keeps the ordinary tools and the ordinary prompt`() = runBlocking {
        val appSettings = AppSettings(MapSettings()).apply {
            setCrowdSettings(CrowdSettings(enabled = true))
            configureLocalModel()
        }
        val engine = scriptedEngine()
        val repository = buildRepository(appSettings, engine)

        // Heartbeat / scheduled task path: headless, no user in the dialogue.
        repository.askWithTools(prompt = "Проверь почту и напомни", instanceId = "litert")

        val tools = engine.chatTools.single().map { it.name }
        assertTrue("get_local_time" in tools, "background run lost its ordinary tools: $tools")
        assertTrue(CrowdTools.TOOL_NAMES.none { it in tools }, "background run must not become an orchestrator: $tools")
        val prompt = engine.chatSystemPrompts.single().orEmpty()
        assertFalse(prompt.contains("## Толпа"), "background run must keep the ordinary prompt")

        // The remote prompt mirrors the same audience: a headless build keeps the tool sections
        // a visible main-chat turn loses in crowd mode, while the visible chat stays orchestrator.
        val remoteHeadless = withContext(HeadlessRunElement()) {
            repository.getActiveSystemPrompt(SystemPromptVariant.CHAT_REMOTE)
        }.orEmpty()
        assertFalse(remoteHeadless.contains("## Толпа"))
        assertTrue(remoteHeadless.contains("## Media Generation"))
        val remoteMain = repository.getActiveSystemPrompt(SystemPromptVariant.CHAT_REMOTE).orEmpty()
        assertTrue(remoteMain.contains("## Толпа"), "the visible main chat is still the orchestrator")
    }

    @Test
    fun `crowd on - a silent helper call keeps the ordinary prompt and tools`() = runBlocking {
        val appSettings = AppSettings(MapSettings()).apply {
            setCrowdSettings(CrowdSettings(enabled = true))
            configureLocalModel()
        }
        val engine = scriptedEngine()
        val repository = buildRepository(appSettings, engine)

        repository.askSilently("улучши текст")

        val tools = engine.chatTools.single().map { it.name }
        assertTrue("get_local_time" in tools, "silent helper lost its ordinary tools: $tools")
        assertTrue(CrowdTools.TOOL_NAMES.none { it in tools }, "silent helper got crowd tools: $tools")
        assertFalse(engine.chatSystemPrompts.single().orEmpty().contains("## Толпа"))

        // The silent-with-instance helper (summarizer, battle runner) is the same ordinary audience.
        repository.askSilentlyWithInstance("litert", "суммаризируй разговор")
        val helperTools = engine.chatTools.last().map { it.name }
        assertTrue("get_local_time" in helperTools, "silent helper lost its ordinary tools: $helperTools")
        assertTrue(CrowdTools.TOOL_NAMES.none { it in helperTools }, "silent helper got crowd tools: $helperTools")

        // The visible chat is still the orchestrator.
        repository.ask(question = "привет", files = emptyList())
        assertEquals(CrowdTools.TOOL_NAMES, engine.chatTools.last().map { it.name }.toSet())
        assertTrue(engine.chatSystemPrompts.last().orEmpty().contains("## Толпа"))
    }

    @Test
    fun `crowd on - a sub-agent run still gets the ordinary tools and never the orchestration ones`() = runBlocking {
        val appSettings = AppSettings(MapSettings()).apply {
            setCrowdSettings(CrowdSettings(enabled = true))
            configureLocalModel()
        }
        val engine = scriptedEngine()
        val repository = buildRepository(appSettings, engine)

        repository.repositoryAgentRunner.run(
            AgentRunRequest(taskId = "t-crowd-1", title = "Отчёт", brief = "Найди факты и верни итог"),
        )

        val tools = engine.chatTools.single().map { it.name }
        assertTrue("get_local_time" in tools, "sub-agent lost its ordinary tools: $tools")
        assertTrue(CrowdTools.TOOL_NAMES.none { it in tools }, "crowd tools leaked to the sub-agent: $tools")
    }
}
