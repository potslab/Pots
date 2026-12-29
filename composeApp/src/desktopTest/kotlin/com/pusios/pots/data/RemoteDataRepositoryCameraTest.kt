package com.pusios.pots.data

import com.pusios.pots.camera.CameraDeadline
import com.pusios.pots.camera.CameraDeliveryInfo
import com.pusios.pots.camera.CameraFrame
import com.pusios.pots.camera.CameraFrameInbox
import com.pusios.pots.camera.CameraFramePolicy
import com.pusios.pots.camera.CameraObservationBuilder
import com.pusios.pots.camera.CameraVisionRoute
import com.pusios.pots.camera.FakeCameraGateway
import com.pusios.pots.camera.HandsFreeCameraController
import com.pusios.pots.camera.testFrame
import com.pusios.pots.email.EmailPoller
import com.pusios.pots.inference.DownloadedModel
import com.pusios.pots.inference.LocalModel
import com.pusios.pots.inference.MODEL_CATALOG
import com.pusios.pots.mcp.McpServerManager
import com.pusios.pots.network.NoConfiguredServiceException
import com.pusios.pots.network.Requests
import com.pusios.pots.network.tools.Tool
import com.pusios.pots.skills.SkillManager
import com.pusios.pots.sms.SmsPoller
import com.pusios.pots.sms.SmsReader
import com.pusios.pots.sms.SmsSender
import com.pusios.pots.testutil.FakeLocalInferenceEngine
import com.pusios.pots.testutil.FakeSandboxController
import com.pusios.pots.tools.AppPermission
import com.pusios.pots.tools.CameraCaptureTool
import com.pusios.pots.tools.NotificationListenerController
import com.pusios.pots.tools.PermissionController
import com.pusios.pots.ui.chat.History
import com.pusios.pots.ui.settings.SettingsModel
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/**
 * The real delivery path of a live-camera frame through [RemoteDataRepository]: which row
 * gets the JPEG, when a local vision description substitutes it, when the observation
 * honestly says the picture was not attached, and how the on-device route drains the tool
 * inbox after the turn. No network, no real model weights — the cloud service has no API
 * key, so the turn stops right after the context rows are built.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RemoteDataRepositoryCameraTest {

    private val frame: CameraFrame = testFrame(id = "frame-7")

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

    private fun visionModel(id: String = "gemma-4-e4b-it") = LocalModel(
        id = id,
        displayName = "Gemma 4 E4B IT",
        fileName = "$id.litertlm",
        sizeBytes = 3_000_000_000L,
        downloadUrl = "https://example.invalid/$id.litertlm",
        gpuMemoryMb = 2048,
        defaultContextTokens = 4096,
        maxContextTokens = 8192,
        kvPerTokenBytes = 1024,
        supportsImages = true,
    )

    private fun textOnlyModel(id: String = "text-local") = LocalModel(
        id = id,
        displayName = "Text only",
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

    private fun settings(): AppSettings = AppSettings(MapSettings()).apply {
        setSoulText("Ты — Потс.")
    }

    private fun buildRepository(
        appSettings: AppSettings,
        engine: FakeLocalInferenceEngine? = null,
        cameraController: HandsFreeCameraController? = null,
        cameraFrameInbox: CameraFrameInbox? = null,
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
            toolExecutor = ToolExecutor { tools(null, false) },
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
            cameraController = cameraController,
            cameraFrameInbox = cameraFrameInbox,
            availableTools = tools,
        )
    }

    /** A cloud instance without an API key: the turn stops at [NoConfiguredServiceException]. */
    private fun AppSettings.configureCloudModel(modelId: String) {
        setConfiguredServiceInstances(listOf(ServiceInstance(instanceId = "polza", serviceId = Service.Polza.id)))
        setInstanceModelId("polza", modelId)
    }

    private fun AppSettings.configurePlusVibeModel(modelId: String) {
        setConfiguredServiceInstances(listOf(ServiceInstance(instanceId = "pv", serviceId = Service.PlusVibe.id)))
        setInstanceModelId("pv", modelId)
    }

    /** Publishes what the PlusVibe catalog declared for [modelId] without touching the network. */
    private fun RemoteDataRepository.publishPlusVibeModel(modelId: String, declaredVision: Boolean?) {
        updateModelsForInstance(
            instanceId = "pv",
            models = listOf(
                SettingsModel(
                    id = modelId,
                    subtitle = "",
                    isSelected = true,
                    supportsVision = declaredVision == true,
                    declaredVision = declaredVision,
                ),
            ),
            service = Service.PlusVibe,
        )
    }

    private fun AppSettings.configureLocalModel(modelId: String) {
        setConfiguredServiceInstances(listOf(ServiceInstance(instanceId = "litert", serviceId = Service.LiteRT.id)))
        setInstanceModelId("litert", modelId)
    }

    private suspend fun RemoteDataRepository.askExpectingNoService(
        question: String,
        frames: List<CameraFrame>,
        deadline: CameraDeadline? = null,
    ) {
        try {
            ask(question = question, files = emptyList(), cameraFrames = frames, cameraDeadline = deadline)
        } catch (_: NoConfiguredServiceException) {
            // Expected: the context rows were written before the provider call.
        }
    }

    private fun cameraController(): HandsFreeCameraController {
        val controller = HandsFreeCameraController(
            scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher()),
            nowMs = { 0L },
        )
        controller.bindGateway(FakeCameraGateway())
        controller.setChatActive(true)
        controller.toggle()
        return controller
    }

    @Test
    fun `cloud vision model gets the send-time frame attached to the user row`() = runTest {
        val settings = settings().apply { configureCloudModel("gpt-4o") }
        val repository = buildRepository(settings)

        repository.askExpectingNoService("что на фото?", listOf(frame))

        val rows = repository.chatHistory.value
        val userRow = rows.single { it.role == History.Role.USER }
        assertEquals("что на фото?", userRow.content)
        val attachment = userRow.attachments.single()
        assertEquals("image/jpeg", attachment.mimeType)
        assertEquals(Base64.encode(frame.jpegBytes), attachment.data)
        assertTrue(rows.none { it.content.startsWith(CameraObservationBuilder.HEADER) }, "no text observation for a vision model")
    }

    @Test
    fun `cloud text-only model gets a local description from an already loaded vision model`() = runTest {
        val vision = visionModel()
        val engine = FakeLocalInferenceEngine(
            available = listOf(vision),
            downloaded = listOf(downloaded(vision)),
        ).apply {
            markReady(vision.id)
            replyText = "На столе стоит чашка."
        }
        val settings = settings().apply { configureCloudModel("deepseek-chat") }
        val repository = buildRepository(settings, engine = engine)

        repository.askExpectingNoService("что на фото?", listOf(frame))

        val rows = repository.chatHistory.value
        val userRow = rows.single { it.role == History.Role.USER && it.content == "что на фото?" }
        assertTrue(userRow.attachments.isEmpty(), "a text-only model must not receive the image")
        val observation = rows.single { it.role == History.Role.USER && it.content.startsWith(CameraObservationBuilder.HEADER) }
        assertTrue("Local vision description: На столе стоит чашка." in observation.content, observation.content)
        assertTrue(observation.attachments.isEmpty())
        assertTrue(engine.initialized.isEmpty(), "the reply path never loads a vision model")
        assertEquals(1, engine.chatCalls.size)
        assertEquals(1, engine.chatCalls.single().single().attachments?.size)
    }

    @Test
    fun `cloud text-only model with an unloaded vision model gets the honest not-attached note`() = runTest {
        val vision = visionModel()
        val engine = FakeLocalInferenceEngine(
            available = listOf(vision),
            downloaded = listOf(downloaded(vision)),
            currentModelId = vision.id,
        )
        val settings = settings().apply { configureCloudModel("deepseek-chat") }
        val repository = buildRepository(settings, engine = engine)

        repository.askExpectingNoService("что на фото?", listOf(frame))

        val observation = repository.chatHistory.value.single { it.content.startsWith(CameraObservationBuilder.HEADER) }
        assertTrue("not attached" in observation.content, observation.content)
        assertTrue("Local vision description" !in observation.content, "must not claim a description: ${observation.content}")
        assertTrue(engine.initialized.isEmpty(), "a cold vision model is never loaded in the reply path")
        assertTrue(engine.chatCalls.isEmpty())
    }

    @Test
    fun `slow local description fits inside the same send budget the shutter used`() = runTest {
        val vision = visionModel()
        val engine = FakeLocalInferenceEngine(
            available = listOf(vision),
            downloaded = listOf(downloaded(vision)),
        ).apply {
            markReady(vision.id)
            replyText = "На столе стоит чашка."
            // A real LiteRT call blocks its thread inside a JNI call and ignores coroutine
            // cancellation; Thread.sleep reproduces that, so this test fails if the send
            // path waits for the description instead of leaving it at the budget deadline.
            chatHook = { withContext(Dispatchers.IO) { Thread.sleep(2_000L) } }
        }
        val settings = settings().apply { configureCloudModel("deepseek-chat") }
        val repository = buildRepository(settings, engine = engine)

        // The send starts: the shutter takes 700 ms of the shared ~1.2 s before the frame
        // reaches the repository, exactly like ChatViewModel does.
        val deadline = CameraDeadline(CameraFramePolicy.SEND_BUDGET_MS)
        val timer = launch { deadline.arm() }
        runCurrent()
        val sendStartedAt = testScheduler.currentTime
        advanceTimeBy(700L)
        val wallStarted = TimeSource.Monotonic.markNow()

        repository.askExpectingNoService("что на фото?", listOf(frame), deadline)

        val wallElapsed = wallStarted.elapsedNow()
        // Provider is reached 1.2 s after the send began, not 1.2 s after the shutter.
        assertEquals(
            CameraFramePolicy.SEND_BUDGET_MS,
            testScheduler.currentTime - sendStartedAt,
            "capture and description must share one deadline",
        )
        assertTrue(
            wallElapsed < 1_500.milliseconds,
            "the reply path waited $wallElapsed for the blocked inference",
        )
        val observation = repository.chatHistory.value.single { it.content.startsWith(CameraObservationBuilder.HEADER) }
        assertTrue("not attached" in observation.content, observation.content)
        assertTrue("Local vision description" !in observation.content, observation.content)
        assertEquals(1, engine.chatCalls.size, "the description started, then was cut by the shared deadline")
        timer.cancel()
    }

    @Test
    fun `a spent send budget skips the describer entirely`() = runTest {
        val vision = visionModel()
        val engine = FakeLocalInferenceEngine(
            available = listOf(vision),
            downloaded = listOf(downloaded(vision)),
        ).apply {
            markReady(vision.id)
            chatDelayMs = 5_000L
            replyText = "На столе стоит чашка."
        }
        val settings = settings().apply { configureCloudModel("deepseek-chat") }
        val repository = buildRepository(settings, engine = engine)

        // The shutter used the whole ~1.2 s (burst timeout that still delivered a suspect
        // frame): there is no time left for a description.
        val deadline = CameraDeadline(CameraFramePolicy.SEND_BUDGET_MS)
        deadline.expire()
        val sendStartedAt = testScheduler.currentTime

        repository.askExpectingNoService("что на фото?", listOf(frame), deadline)

        assertEquals(0L, testScheduler.currentTime - sendStartedAt)
        assertTrue(engine.chatCalls.isEmpty(), "an expired budget must not start a description")
        val observation = repository.chatHistory.value.single { it.content.startsWith(CameraObservationBuilder.HEADER) }
        assertTrue("not attached" in observation.content, observation.content)
    }

    @Test
    fun `local analysis switch off skips the describer entirely`() = runTest {
        val vision = visionModel()
        val engine = FakeLocalInferenceEngine(
            available = listOf(vision),
            downloaded = listOf(downloaded(vision)),
        ).apply { markReady(vision.id) }
        val settings = settings().apply {
            configureCloudModel("deepseek-chat")
            setCameraLocalAnalysisEnabled(false)
        }
        val repository = buildRepository(settings, engine = engine)

        repository.askExpectingNoService("что на фото?", listOf(frame))

        val observation = repository.chatHistory.value.single { it.content.startsWith(CameraObservationBuilder.HEADER) }
        assertTrue("not attached" in observation.content, observation.content)
        assertTrue(engine.chatCalls.isEmpty(), "the switch really disables the local description")
    }

    @Test
    fun `on-device vision chat receives the send-time frame and drains the tool inbox after the turn`() = runTest {
        val model = MODEL_CATALOG.first { it.id == "lfm3-omni-2b-int8" }
        val engine = FakeLocalInferenceEngine(
            available = listOf(model),
            downloaded = listOf(downloaded(model)),
        ).apply {
            markReady(model.id)
            replyText = "Вижу стол."
        }
        val settings = settings().apply { configureLocalModel(model.id) }
        val controller = cameraController()
        val inbox = CameraFrameInbox()
        var delivery: (() -> CameraDeliveryInfo)? = null
        val cameraTool = CameraCaptureTool.create(controller, inbox, delivery = { delivery!!() })
        val repository = buildRepository(
            settings,
            engine = engine,
            cameraController = controller,
            cameraFrameInbox = inbox,
            tools = { _, _ -> listOf(cameraTool) }, // arguments ignored: this test only supplies the camera tool
        )
        delivery = { repository.cameraDeliveryInfo() }
        inbox.add(frame)

        repository.ask(question = "что на фото?", files = emptyList(), cameraFrames = listOf(frame))

        // The send-time frame rode on the user message the engine received.
        val sentUser = engine.chatCalls.single().first { it.role == "user" && it.content == "что на фото?" }
        val sentAttachment = assertNotNull(sentUser.attachments?.single())
        assertEquals("image/jpeg", sentAttachment.mimeType)

        // camera_capture is offered to the on-device model out of the box while the camera is on.
        val toolNames = engine.chatTools.single().map { it.name }
        assertTrue("camera_capture" in toolNames, "local tools were $toolNames")

        // The frame from the tool inbox became an observation row with the JPEG attached.
        val observation = repository.chatHistory.value.single { it.content.startsWith(CameraObservationBuilder.HEADER) }
        val observationAttachment = observation.attachments.single()
        assertEquals("image/jpeg", observationAttachment.mimeType)
        assertEquals(Base64.encode(frame.jpegBytes), observationAttachment.data)

        // Truthful delivery info for the tool result on this route: image, but next turn.
        assertEquals(
            CameraDeliveryInfo(route = CameraVisionRoute.DIRECT_IMAGE, inCurrentTurn = false),
            repository.cameraDeliveryInfo(),
        )
    }

    @Test
    fun `on-device text model receives the frame as a text-only observation and no attachment`() = runTest {
        val model = textOnlyModel()
        val engine = FakeLocalInferenceEngine(
            available = listOf(model),
            downloaded = listOf(downloaded(model)),
        ).apply {
            markReady(model.id)
            replyText = "Кадр не вижу."
        }
        val settings = settings().apply { configureLocalModel(model.id) }
        val repository = buildRepository(settings, engine = engine)

        repository.ask(question = "что на фото?", files = emptyList(), cameraFrames = listOf(frame))

        val sentUser = engine.chatCalls.single().first { it.role == "user" && it.content == "что на фото?" }
        assertTrue(sentUser.attachments.isNullOrEmpty(), "a text-only local model must not be handed an image")
        val observation = engine.chatCalls.single().single { it.content.startsWith(CameraObservationBuilder.HEADER) }
        assertTrue("not attached" in observation.content, observation.content)
        assertEquals(CameraVisionRoute.TEXT_ONLY, repository.cameraDeliveryInfo().route)
        assertEquals(false, repository.cameraDeliveryInfo().inCurrentTurn)
    }

    @Test
    fun `plusvibe deepseek v4_1 flash declared as vision gets the send-time frame as an image`() = runTest {
        // The owner's case: DeepSeek V4.1 Flash on PlusVibe. Its catalog says caps.vision=true,
        // the provider's /v1/models has no modalities, and the old id heuristic treated every
        // DeepSeek as text-only — the frame never reached the model.
        val settings = settings().apply { configurePlusVibeModel("deepseek-v4.1-flash") }
        val repository = buildRepository(settings)
        repository.publishPlusVibeModel("deepseek-v4.1-flash", declaredVision = true)

        assertTrue(repository.remoteModelVisionSupported(Service.PlusVibe, "pv", "deepseek-v4.1-flash"))
        assertTrue("jpg" in repository.supportedFileExtensions(), repository.supportedFileExtensions().toString())
        assertEquals(CameraVisionRoute.DIRECT_IMAGE, repository.cameraDeliveryInfo().route)

        repository.askExpectingNoService("что на фото?", listOf(frame))

        val rows = repository.chatHistory.value
        val userRow = rows.single { it.role == History.Role.USER }
        assertEquals("что на фото?", userRow.content)
        val attachment = userRow.attachments.single()
        assertEquals("image/jpeg", attachment.mimeType)
        assertEquals(Base64.encode(frame.jpegBytes), attachment.data)
        assertTrue(rows.none { it.content.startsWith(CameraObservationBuilder.HEADER) }, "no text observation for a vision model")
    }

    @Test
    fun `plusvibe deepseek v4_1 flash dated variant keeps the declared vision and the agent capture says image_attached`() = runTest {
        val settings = settings().apply { configurePlusVibeModel("deepseek-v4.1-flash-1214") }
        val repository = buildRepository(settings)
        repository.publishPlusVibeModel("deepseek-v4.1-flash-1214", declaredVision = true)

        val controller = cameraController()
        val inbox = CameraFrameInbox()
        val tool = CameraCaptureTool.create(controller, inbox, delivery = { repository.cameraDeliveryInfo() })

        @Suppress("UNCHECKED_CAST")
        val result = tool.execute(mapOf("reason" to "посмотри на объект", "note" to "")) as Map<String, Any>

        assertEquals(true, result["success"])
        assertEquals("direct_image", result["delivery"])
        assertEquals(true, result["image_attached"])
        assertEquals(1, inbox.peek().size)
        assertEquals(CameraVisionRoute.DIRECT_IMAGE, repository.cameraDeliveryInfo().route)
        assertTrue("jpg" in repository.supportedFileExtensions())
    }

    @Test
    fun `deepseek v4 flash 0731 declared vision=false stays text-only and the frame is never attached`() = runTest {
        val settings = settings().apply { configurePlusVibeModel("deepseek/deepseek-v4-flash-0731") }
        val repository = buildRepository(settings)
        repository.publishPlusVibeModel("deepseek/deepseek-v4-flash-0731", declaredVision = false)

        assertFalse(repository.remoteModelVisionSupported(Service.PlusVibe, "pv", "deepseek/deepseek-v4-flash-0731"))
        assertTrue("jpg" !in repository.supportedFileExtensions(), repository.supportedFileExtensions().toString())
        assertEquals(CameraVisionRoute.TEXT_ONLY, repository.cameraDeliveryInfo().route)

        repository.askExpectingNoService("что на фото?", listOf(frame))

        val rows = repository.chatHistory.value
        val userRow = rows.single { it.role == History.Role.USER && it.content == "что на фото?" }
        assertTrue(userRow.attachments.isEmpty(), "a text-only model must not receive the image")
        val observation = rows.single { it.content.startsWith(CameraObservationBuilder.HEADER) }
        assertTrue("not attached" in observation.content, observation.content)
        assertTrue(observation.attachments.isEmpty())

        // The camera_capture tool tells the truth about the text-only route as well.
        val controller = cameraController()
        val tool = CameraCaptureTool.create(controller, CameraFrameInbox(), delivery = { repository.cameraDeliveryInfo() })

        @Suppress("UNCHECKED_CAST")
        val result = tool.execute(mapOf("reason" to "посмотри на объект")) as Map<String, Any>
        assertEquals("text_only", result["delivery"])
        assertEquals(false, result["image_attached"])
    }

    @Test
    fun `deepseek v4_1 flash without any model metadata still falls back to the vision family rule`() = runTest {
        // Catalog fetch can fail; the id rule keeps V4.1 Flash usable when metadata is missing.
        val settings = settings().apply { configurePlusVibeModel("deepseek-v4.1-flash") }
        val repository = buildRepository(settings)

        assertEquals(CameraVisionRoute.DIRECT_IMAGE, repository.cameraDeliveryInfo().route)
        assertTrue("jpg" in repository.supportedFileExtensions())
    }

    @Test
    fun `glm text-only and vision variants keep their routes without metadata`() = runTest {
        val textOnlySettings = settings().apply { configurePlusVibeModel("z-ai/glm-4.6") }
        val textOnlyRepository = buildRepository(textOnlySettings)
        assertEquals(CameraVisionRoute.TEXT_ONLY, textOnlyRepository.cameraDeliveryInfo().route)
        assertTrue("jpg" !in textOnlyRepository.supportedFileExtensions())

        val visionSettings = settings().apply { configurePlusVibeModel("z-ai/glm-4.6v") }
        val visionRepository = buildRepository(visionSettings)
        assertEquals(CameraVisionRoute.DIRECT_IMAGE, visionRepository.cameraDeliveryInfo().route)
        assertTrue("jpg" in visionRepository.supportedFileExtensions())
    }
}
