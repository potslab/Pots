// Regression tests for the D1 rework (card t_4ffc09ad): the chat reads the mode switch from
// CrowdController.crowdEnabled, so every writer of `crowd_enabled` must sync that flow.
// Settings import writes AppSettings directly (AppSettingsImportExport.importFromJson) and did
// not tell the dispatcher: after importing `crowd_enabled=true` the mode flow stayed false and
// the chat silently discarded delivered result cards; after importing `crowd_enabled=false`
// while the mode was on, the flow stayed true and the queue kept running.
package com.pusios.pots.crowd

import com.pusios.pots.data.AgentProfile
import com.pusios.pots.data.AppSettings
import com.pusios.pots.data.Conversation
import com.pusios.pots.data.ConversationPersistence
import com.pusios.pots.data.ConversationStorage
import com.pusios.pots.data.EmailStore
import com.pusios.pots.data.HeartbeatManager
import com.pusios.pots.data.ImportSection
import com.pusios.pots.data.MemoryStore
import com.pusios.pots.data.NotificationStore
import com.pusios.pots.data.RemoteDataRepository
import com.pusios.pots.data.Service
import com.pusios.pots.data.ServiceInstance
import com.pusios.pots.data.SmsDraftStore
import com.pusios.pots.data.SmsStore
import com.pusios.pots.data.TaskStore
import com.pusios.pots.data.ToolExecutor
import com.pusios.pots.data.isCrowdEnabled
import com.pusios.pots.data.setConfiguredServiceInstances
import com.pusios.pots.data.setInstanceModelId
import com.pusios.pots.email.EmailPoller
import com.pusios.pots.inference.DownloadedModel
import com.pusios.pots.inference.LocalModel
import com.pusios.pots.mcp.McpServerManager
import com.pusios.pots.network.Requests
import com.pusios.pots.network.tools.Tool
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
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CrowdSettingsImportSyncTest {

    private class MemoryConversationPersistence : ConversationPersistence {
        private var stored: List<Conversation> = emptyList()

        override fun loadAll(): List<Conversation> = stored

        override fun replaceAll(conversations: List<Conversation>) {
            stored = conversations
        }

        override fun save(conversation: Conversation, snapshot: List<Conversation>) {
            stored = snapshot
        }

        override fun delete(id: String, snapshot: List<Conversation>) {
            stored = snapshot
        }

        override fun saveShellTranscript(conversation: Conversation, snapshot: List<Conversation>) {
            stored = snapshot
        }
    }

    /** In-memory queue store: the test must never write `~/.pots/crowd/tasks.json`. */
    private class MemoryCrowdPersistence : CrowdTaskPersistence {
        private var raw: String? = null

        override fun loadRaw(): String? = raw

        override fun saveRaw(raw: String) {
            this.raw = raw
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

    private fun AppSettings.configureLocalModel(modelId: String) {
        setConfiguredServiceInstances(listOf(ServiceInstance(instanceId = "litert", serviceId = Service.LiteRT.id)))
        setInstanceModelId("litert", modelId)
    }

    private fun buildRepository(
        appSettings: AppSettings,
        engine: FakeLocalInferenceEngine? = null,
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
            notificationStore = NotificationStore(appSettings),
            notificationListenerController = NotificationListenerController(),
            mcpServerManager = McpServerManager(appSettings),
            skillManager = SkillManager(FakeSandboxController(), backgroundDispatcher = UnconfinedTestDispatcher()),
            sandboxController = FakeSandboxController(),
            localInferenceEngine = engine,
            availableTools = { _: AgentProfile?, _: Boolean -> emptyList<Tool>() },
            crowdPersistenceOverride = MemoryCrowdPersistence(),
        )
    }

    /** The dispatcher reacts on its own scope, so the assertion waits for the published switch. */
    private suspend fun awaitMode(repository: RemoteDataRepository, expected: Boolean) {
        withTimeoutOrNull(5_000) {
            while (repository.crowdEnabled.value != expected) delay(10)
        }
        assertEquals(
            expected,
            repository.crowdEnabled.value,
            "the mode flow the chat reads must follow the imported crowd_enabled",
        )
    }

    @Test
    fun `importing crowd enabled notifies the dispatcher mode flow`() = runBlocking {
        val appSettings = AppSettings(MapSettings())
        assertFalse(appSettings.isCrowdEnabled(), "the crowd mode starts off")
        val repository = buildRepository(appSettings)
        // Touch the flow first: in the app the chat is subscribed long before an import runs,
        // and only an already-published flow proves the import notifies the dispatcher.
        assertFalse(repository.crowdEnabled.value, "the crowd mode starts off")

        val errors = repository.importSettingsFromJson(
            """{"crowd_enabled":true,"crowd_sub_prompt":"IMPORTED-PROMPT"}""",
            setOf(ImportSection.CROWD),
            replace = true,
        )

        assertEquals(0, errors)
        assertTrue(repository.getCrowdSettings().enabled, "the import writes the setting")
        assertEquals("IMPORTED-PROMPT", repository.getCrowdSettings().subPrompt)
        awaitMode(repository, expected = true)
    }

    @Test
    fun `importing crowd disabled while the mode is on switches the flow off and kills the queue`() = runBlocking {
        val appSettings = AppSettings(MapSettings()).apply {
            setSoulText("Ты — основной агент.")
            configureLocalModel("local-crowd")
        }
        val engine = FakeLocalInferenceEngine(downloaded = listOf(downloaded(localModel()))).apply {
            replyText = "результат не должен дойти"
            chatHook = { awaitCancellation() }
        }
        val repository = buildRepository(appSettings, engine)
        repository.setCrowdSettings(CrowdSettings(enabled = true, subPrompt = "PROMPT", maxConcurrent = 1))
        awaitMode(repository, expected = true)

        val running = repository.spawnCrowdTask(
            CrowdSpawnRequest(title = "A", task = "brief", parentConversationId = "chat-1"),
        )
        val queued = repository.spawnCrowdTask(
            CrowdSpawnRequest(title = "B", task = "brief", parentConversationId = "chat-1"),
        )
        assertTrue(running.success && queued.success)
        withTimeoutOrNull(5_000) {
            while (repository.crowdTasks.value.firstOrNull { it.id == running.taskId }?.status != CrowdTaskStatus.RUNNING) delay(10)
        }
        assertEquals(CrowdTaskStatus.RUNNING, repository.crowdTasks.value.first { it.id == running.taskId }.status)
        assertEquals(CrowdTaskStatus.QUEUED, repository.crowdTasks.value.first { it.id == queued.taskId }.status)

        val errors = repository.importSettingsFromJson(
            """{"crowd_enabled":false,"crowd_sub_prompt":"PROMPT"}""",
            setOf(ImportSection.CROWD),
            replace = true,
        )

        assertEquals(0, errors)
        assertFalse(repository.getCrowdSettings().enabled, "the import writes the setting")
        awaitMode(repository, expected = false)

        withTimeoutOrNull(5_000) {
            while (true) {
                val snapshot = repository.crowdTasks.value
                val a = snapshot.firstOrNull { it.id == running.taskId }?.status
                val b = snapshot.firstOrNull { it.id == queued.taskId }?.status
                if (a?.isTerminal == true && b?.isTerminal == true) return@withTimeoutOrNull
                delay(10)
            }
        }
        val tasks = repository.crowdTasks.value
        assertEquals(
            CrowdTaskStatus.CANCELLED,
            tasks.firstOrNull { it.id == running.taskId }?.status,
            "the kill switch must cancel the running task",
        )
        assertEquals(
            CrowdTaskStatus.CANCELLED,
            tasks.firstOrNull { it.id == queued.taskId }?.status,
            "the kill switch must drop the queued task",
        )
    }
}
