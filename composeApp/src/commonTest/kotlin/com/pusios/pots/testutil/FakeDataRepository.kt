package com.pusios.pots.testutil

import com.pusios.pots.build.SandboxHermes
import com.pusios.pots.build.SandboxHermesApi
import com.pusios.pots.build.WebPanelPreferences
import com.pusios.pots.camera.asAttachment
import com.pusios.pots.crowd.CrowdEvent
import com.pusios.pots.crowd.CrowdPriority
import com.pusios.pots.crowd.CrowdResultCard
import com.pusios.pots.crowd.CrowdSettings
import com.pusios.pots.crowd.CrowdSpawnRequest
import com.pusios.pots.crowd.CrowdSpawnResult
import com.pusios.pots.crowd.CrowdTask
import com.pusios.pots.data.AgentBackend
import com.pusios.pots.data.AgentProfile
import com.pusios.pots.data.AgentTuning
import com.pusios.pots.data.AppLanguage
import com.pusios.pots.data.BackendApprovalRequest
import com.pusios.pots.data.BackendConnection
import com.pusios.pots.data.Conversation
import com.pusios.pots.data.DataRepository
import com.pusios.pots.data.EmailAccount
import com.pusios.pots.data.EmailSyncState
import com.pusios.pots.data.FallbackStatus
import com.pusios.pots.data.HeartbeatConfig
import com.pusios.pots.data.HeartbeatLogEntry
import com.pusios.pots.data.ImportSection
import com.pusios.pots.data.LocalToolSelection
import com.pusios.pots.data.MemoryEntry
import com.pusios.pots.data.ScheduledTask
import com.pusios.pots.data.Service
import com.pusios.pots.data.ServiceEntry
import com.pusios.pots.data.ServiceInstance
import com.pusios.pots.data.SmsDraft
import com.pusios.pots.data.SmsSyncState
import com.pusios.pots.data.SystemPromptVariant
import com.pusios.pots.data.TaskStatus
import com.pusios.pots.data.TaskTrigger
import com.pusios.pots.data.ThemeMode
import com.pusios.pots.data.ensureSelectedModelPresent
import com.pusios.pots.inference.DownloadError
import com.pusios.pots.inference.DownloadedModel
import com.pusios.pots.inference.EngineState
import com.pusios.pots.inference.LocalInferenceEngine
import com.pusios.pots.inference.LocalModel
import com.pusios.pots.inference.ModelImportError
import com.pusios.pots.inference.ModelImportResult
import com.pusios.pots.linux.LinuxDistro
import com.pusios.pots.mcp.McpConfirmRequest
import com.pusios.pots.mcp.McpFailure
import com.pusios.pots.mcp.McpFailureKind
import com.pusios.pots.mcp.McpServerConfig
import com.pusios.pots.mcp.McpServerStateKind
import com.pusios.pots.mcp.McpServerStatus
import com.pusios.pots.network.tools.ToolInfo
import com.pusios.pots.tools.CommonTools
import com.pusios.pots.ui.chat.History
import com.pusios.pots.ui.potsik.PotsikLook
import com.pusios.pots.ui.settings.SettingsModel
import io.github.vinceglb.filekit.PlatformFile
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

class FakeDataRepository : DataRepository {

    private var currentService: Service? = null

    override val chatHistory: MutableStateFlow<List<History>> = MutableStateFlow(emptyList())
    override val agentProfiles: MutableStateFlow<List<AgentProfile>> = MutableStateFlow(listOf(AgentProfile(id = "default", name = "Потсик")))
    override val activeAgentProfileId: MutableStateFlow<String> = MutableStateFlow("default")
    override val currentConversationId: MutableStateFlow<String?> = MutableStateFlow(null)
    override val fallbackStatus: MutableStateFlow<FallbackStatus?> = MutableStateFlow(null)

    val askCalls = mutableListOf<Pair<String?, List<PlatformFile>>>()

    /** Origin of each [ask]: the companion dialogue must be visible as such. */
    val askOrigins = mutableListOf<com.pusios.pots.data.TurnOrigin>()
    var clearHistoryCalls = 0
    var askException: Exception? = null

    /**
     * When non-null, [ask] suspends on this gate before doing any work. Tests can use this
     * to keep an in-flight ask in progress while inspecting state (e.g., to verify
     * concurrent ask prevention or to test cancel behavior).
     */
    var askGate: CompletableDeferred<Unit>? = null
    var regenerateCalls = 0

    fun setCurrentService(service: Service) {
        currentService = service
    }

    // Configured services management (instance-based)
    private val configuredInstances = mutableListOf<ServiceInstance>()
    private val instanceApiKeys = mutableMapOf<String, String>()
    private val instanceBaseUrls = mutableMapOf<String, String>()
    private val instanceModels = mutableMapOf<String, MutableStateFlow<List<SettingsModel>>>()
    private var instanceCounter = 0

    override fun getConfiguredServiceInstances(): List<ServiceInstance> = configuredInstances.toList()

    override fun addConfiguredService(serviceId: String): ServiceInstance {
        val existingIds = configuredInstances.map { it.instanceId }.toSet()
        val instanceId = if (serviceId !in existingIds) {
            serviceId
        } else {
            var counter = 2
            while ("${serviceId}_$counter" in existingIds) counter++
            "${serviceId}_$counter"
        }
        val instance = ServiceInstance(instanceId = instanceId, serviceId = serviceId)
        configuredInstances.add(instance)
        return instance
    }

    override fun removeConfiguredService(instanceId: String) {
        configuredInstances.removeAll { it.instanceId == instanceId }
        instanceApiKeys.remove(instanceId)
        instanceBaseUrls.remove(instanceId)
        instanceModels.remove(instanceId)
    }

    override fun reorderConfiguredServices(orderedInstanceIds: List<String>) {
        val byId = configuredInstances.associateBy { it.instanceId }
        val reordered = orderedInstanceIds.mapNotNull { byId[it] }
        configuredInstances.clear()
        configuredInstances.addAll(reordered)
    }

    /** Explicit override; null derives entries from [configuredInstances] like the real repository. */
    var fakeServiceEntries: List<ServiceEntry>? = null

    override fun getServiceEntries(): List<ServiceEntry> = fakeServiceEntries
        ?: configuredInstances.mapNotNull { instance ->
            val service = Service.fromId(instance.serviceId) ?: return@mapNotNull null
            ServiceEntry(
                instanceId = instance.instanceId,
                serviceId = service.id,
                serviceName = service.displayName,
                modelId = instanceModels[instance.instanceId]?.value?.firstOrNull { it.isSelected }?.id.orEmpty(),
                icon = service.icon,
            )
        }

    private var onboardingDone = false

    override fun isOnboardingDone(): Boolean = onboardingDone

    override fun setOnboardingDone(done: Boolean) {
        onboardingDone = done
    }

    private var onboardingStep = 1

    override fun getOnboardingStep(): Int = onboardingStep

    override fun setOnboardingStep(step: Int) {
        onboardingStep = step
    }

    private var onboardingFinishedStep = false

    override fun isOnboardingFinishedStep(): Boolean = onboardingFinishedStep

    override fun setOnboardingFinishedStep(finished: Boolean) {
        onboardingFinishedStep = finished
    }

    // Per-instance settings
    override fun getInstanceApiKey(instanceId: String): String = instanceApiKeys[instanceId] ?: ""

    override fun updateInstanceApiKey(instanceId: String, apiKey: String) {
        instanceApiKeys[instanceId] = apiKey
    }

    override fun getInstanceBaseUrl(instanceId: String, service: Service): String = instanceBaseUrls[instanceId] ?: if (service is Service.OpenAICompatible) Service.DEFAULT_OPENAI_COMPATIBLE_BASE_URL else ""

    override fun updateInstanceBaseUrl(instanceId: String, baseUrl: String) {
        instanceBaseUrls[instanceId] = baseUrl
    }

    override fun getInstanceModels(instanceId: String, service: Service): StateFlow<List<SettingsModel>> = instanceModels.getOrPut(instanceId) {
        MutableStateFlow(
            service.defaultModels.map {
                SettingsModel(
                    id = it.id,
                    subtitle = it.subtitle,
                    descriptionRes = it.descriptionRes,
                )
            },
        )
    }

    override fun updateInstanceSelectedModel(instanceId: String, service: Service, modelId: String) {
        instanceModels[instanceId]?.update { models ->
            ensureSelectedModelPresent(models, modelId)
        }
    }

    private val instanceUseCustomModel = mutableMapOf<String, Boolean>()
    private val instanceCustomModelIds = mutableMapOf<String, String>()

    override fun getInstanceUseCustomModel(instanceId: String): Boolean = instanceUseCustomModel[instanceId] ?: false

    override fun updateInstanceUseCustomModel(instanceId: String, useCustom: Boolean) {
        if (useCustom && instanceCustomModelIds[instanceId].isNullOrBlank()) {
            // Prefill is handled by callers via updateInstanceCustomModelId in production;
            // tests rarely need it — leave blank unless set.
        }
        instanceUseCustomModel[instanceId] = useCustom
    }

    override fun getInstanceCustomModelId(instanceId: String): String = instanceCustomModelIds[instanceId] ?: ""

    override fun updateInstanceCustomModelId(instanceId: String, modelId: String) {
        instanceCustomModelIds[instanceId] = modelId
    }

    var clearInstanceModelsCalls = 0

    override fun clearInstanceModels(instanceId: String, service: Service) {
        clearInstanceModelsCalls += 1
        instanceModels[instanceId]?.value = emptyList()
    }

    var validateConnectionException: Exception? = null

    /** When > 0, validateConnection suspends this many (virtual) milliseconds before returning. */
    var validateConnectionDelayMs: Long = 0

    /**
     * When non-null, validateConnection (on success) writes these models into the instance's
     * catalog — mirroring the real repository, where validateConnection is what populates
     * instanceModels after a key check. Seed this, not the flow directly: the add-key flow
     * clears cached models before validating.
     */
    var modelsFetchedOnValidate: List<SettingsModel>? = null

    override suspend fun validateConnection(service: Service, instanceId: String) {
        if (validateConnectionDelayMs > 0) delay(validateConnectionDelayMs)
        validateConnectionException?.let { throw it }
        modelsFetchedOnValidate?.let { models ->
            val flow = getInstanceModels(instanceId, service) as? MutableStateFlow ?: return@let
            flow.update { models }
        }
    }

    fun setConfiguredServices(vararg services: Service) {
        configuredInstances.clear()
        val usedIds = mutableSetOf<String>()
        for (service in services) {
            val instanceId = if (service.id !in usedIds) {
                service.id
            } else {
                var counter = 2
                while ("${service.id}_$counter" in usedIds) counter++
                "${service.id}_$counter"
            }
            usedIds.add(instanceId)
            configuredInstances.add(ServiceInstance(instanceId = instanceId, serviceId = service.id))
        }
    }

    fun setInstanceApiKey(instanceId: String, apiKey: String) {
        instanceApiKeys[instanceId] = apiKey
    }

    fun setInstanceModels(instanceId: String, models: List<SettingsModel>) {
        instanceModels.getOrPut(instanceId) { MutableStateFlow(emptyList()) }.value = models
    }

    override suspend fun ask(
        question: String?,
        files: List<PlatformFile>,
        uiSubmission: com.pusios.pots.data.UiSubmission?,
        activeSkillId: String?,
        origin: com.pusios.pots.data.TurnOrigin,
        cameraFrames: List<com.pusios.pots.camera.CameraFrame>,
        cameraDeadline: com.pusios.pots.camera.CameraDeadline?,
    ) {
        askOrigins.add(origin)
        askCalls.add(question to files)
        lastActiveSkillId = activeSkillId
        lastAskCameraFrames = cameraFrames
        lastAskCameraDeadline = cameraDeadline
        askGate?.await()
        askException?.let { throw it }
        if (question != null) {
            chatHistory.update { history ->
                history + History(
                    role = History.Role.USER,
                    content = question,
                    uiSubmission = uiSubmission,
                    attachments = cameraFrames.map { it.asAttachment() }.toImmutableList(),
                )
            }
        }
        chatHistory.update { history ->
            history + History(role = History.Role.ASSISTANT, content = "Test response")
        }
    }

    override fun clearHistory() {
        clearHistoryCalls++
        chatHistory.value = emptyList()
    }

    override fun currentService(): Service? = currentService

    override fun supportedFileExtensions(): List<String> = if (fileAttachmentSupported) listOf("txt", "pdf", "png") else emptyList()

    var fileAttachmentSupported = true

    // Conversation management
    override val savedConversations: MutableStateFlow<List<Conversation>> = MutableStateFlow(emptyList())

    override fun loadConversations() {
        // No-op in tests
    }

    override fun loadConversation(id: String) {
        val conversation = savedConversations.value.find { it.id == id } ?: return
        currentConversationId.value = id
        chatHistory.value = conversation.messages.map { m ->
            History(
                id = m.id,
                role = when (m.role) {
                    "user" -> History.Role.USER
                    "tool" -> History.Role.TOOL
                    "subagent_result" -> History.Role.SUBAGENT_RESULT
                    else -> History.Role.ASSISTANT
                },
                content = m.content,
            )
        }
    }

    override suspend fun deleteConversation(id: String) {
        if (currentConversationId.value == id) {
            currentConversationId.value = null
            chatHistory.value = emptyList()
        }
        savedConversations.update { it.filter { c -> c.id != id } }
    }

    override fun regenerate() {
        regenerateCalls++
        chatHistory.update { history ->
            val lastUserIndex = history.indexOfLast { it.role == History.Role.USER }
            if (lastUserIndex >= 0) {
                history.subList(0, lastUserIndex + 1)
            } else {
                history
            }
        }
    }

    override fun startNewChat() {
        currentConversationId.value = null
        chatHistory.value = emptyList()
    }

    override fun popLastExchange() {
        chatHistory.update { history ->
            val lastUserIndex = history.indexOfLast { it.role == History.Role.USER }
            if (lastUserIndex >= 0) history.subList(0, lastUserIndex) else history
        }
    }

    override fun truncateFrom(messageId: String) {
        chatHistory.update { history ->
            val index = history.indexOfFirst { it.id == messageId }
            if (index >= 0) history.subList(0, index) else history
        }
    }

    override fun restoreCurrentConversation() {
        restoreCurrentConversationCalls++
    }

    override fun getToolDefinitions(): List<ToolInfo> = CommonTools.commonToolDefinitions
        .filter { it.userToggleable }

    override fun setToolEnabled(toolId: String, enabled: Boolean) {
    }

    // Tools available to the on-device model
    override fun getLocalToolSelection(): LocalToolSelection = LocalToolSelection()

    override fun setLocalToolSelection(selection: LocalToolSelection) {
    }

    // MCP servers
    private val mcpServers = mutableListOf<McpServerConfig>()
    private val mcpConnected = mutableSetOf<String>()
    private val mcpTools = mutableMapOf<String, List<ToolInfo>>()
    private val mcpStatuses = MutableStateFlow<Map<String, McpServerStatus>>(emptyMap())
    private val mcpPendingAuthorization = mutableMapOf<String, String>()
    private val mcpConfirmation = MutableStateFlow<McpConfirmRequest?>(null)
    private val mcpTokens = mutableSetOf<String>()

    /** Server ids passed to [authorizeMcpServer], so a test can see the button reach the manager. */
    val authorizeMcpCalls = mutableListOf<String>()

    /** Presets the state the manager would have published — e.g. a 401 before the card is shown. */
    fun setMcpServerStatus(serverId: String, status: McpServerStatus) {
        mcpStatuses.update { it + (serverId to status) }
    }

    override fun getMcpServers(): List<McpServerConfig> = mcpServers.toList()

    override suspend fun addMcpServer(name: String, url: String, headers: Map<String, String>): McpServerConfig {
        val id = name.lowercase().replace(Regex("[^a-z0-9]"), "_").take(30)
        val config = McpServerConfig(id = id, name = name, url = url, headers = headers)
        mcpServers.add(config)
        return config
    }

    override suspend fun removeMcpServer(serverId: String) {
        mcpServers.removeAll { it.id == serverId }
        mcpConnected.remove(serverId)
        mcpTools.remove(serverId)
    }

    override suspend fun setMcpServerEnabled(serverId: String, enabled: Boolean) {
        val index = mcpServers.indexOfFirst { it.id == serverId }
        if (index >= 0) {
            mcpServers[index] = mcpServers[index].copy(isEnabled = enabled)
        }
        if (!enabled) {
            mcpConnected.remove(serverId)
            mcpTools.remove(serverId)
        }
    }

    override suspend fun connectMcpServer(serverId: String): Result<List<ToolInfo>> {
        mcpConnected.add(serverId)
        // A preset refusal (401, 5xx) is what the real manager would meet again, so a test can
        // describe a broken server; only a server without a verdict yet becomes connected.
        val preset = mcpStatuses.value[serverId]?.state
        if (preset == null || preset == McpServerStateKind.Unknown) {
            setMcpServerStatus(serverId, McpServerStatus(state = McpServerStateKind.Connected))
        }
        return Result.success(mcpTools[serverId] ?: emptyList())
    }

    override fun getMcpToolsForServer(serverId: String): List<ToolInfo> = mcpTools[serverId] ?: emptyList()

    override fun isMcpServerConnected(serverId: String): Boolean = serverId in mcpConnected

    override fun getMcpServerStatuses(): Map<String, McpServerStatus> = mcpStatuses.value

    override fun observeMcpStatuses(): Flow<Map<String, McpServerStatus>> = mcpStatuses

    override fun observeMcpConfirmation(): Flow<McpConfirmRequest?> = mcpConfirmation

    override fun respondMcpConfirmation(requestId: String, allowed: Boolean) {
        if (mcpConfirmation.value?.id == requestId) mcpConfirmation.value = null
    }

    override fun hasMcpToken(serverId: String): Boolean = serverId in mcpTokens

    override suspend fun authorizeMcpServer(serverId: String): Result<String> {
        authorizeMcpCalls += serverId
        // Mirrors McpServerManager.beginAuthorization: the flow is kept, the state becomes
        // needs-auth with a "waiting for the browser" reason, and the URL is published for the UI.
        val url = "https://example.test/authorize?server=$serverId"
        mcpPendingAuthorization[serverId] = url
        setMcpServerStatus(
            serverId,
            McpServerStatus(
                state = McpServerStateKind.NeedsAuth,
                failure = McpFailure(McpFailureKind.NeedsAuth, null, "Ожидаем подтверждение в браузере", 1L),
            ),
        )
        return Result.success(url)
    }

    override fun getMcpPendingAuthorizationUrl(serverId: String): String? = mcpPendingAuthorization[serverId]

    override suspend fun setMcpManualToken(serverId: String, token: String) {
        mcpTokens.add(serverId)
    }

    override suspend fun clearMcpToken(serverId: String) {
        mcpTokens.remove(serverId)
    }

    var lastActiveSkillId: String? = null
    var lastAskCameraFrames: List<com.pusios.pots.camera.CameraFrame> = emptyList()
    var lastAskCameraDeadline: com.pusios.pots.camera.CameraDeadline? = null
    var skills: List<com.pusios.pots.skills.SkillManifest> = emptyList()

    override fun getInstalledSkills(): List<com.pusios.pots.skills.SkillManifest> = skills
    override suspend fun uninstallSkill(id: String) {}
    override suspend fun browseSkillMarketplaces(): Result<List<com.pusios.pots.skills.RegistrySkillEntry>> = Result.success(emptyList())
    override suspend fun installBrowsedSkill(entry: com.pusios.pots.skills.RegistrySkillEntry): Result<com.pusios.pots.skills.SkillManifest> = Result.failure(NotImplementedError())
    override suspend fun installGitHubSkill(owner: String, repo: String, ref: String, path: String): Result<com.pusios.pots.skills.SkillManifest> = Result.failure(NotImplementedError())

    override suspend fun connectEnabledMcpServers() {
        mcpServers.filter { it.isEnabled }.forEach { mcpConnected.add(it.id) }
    }

    override fun getAgentProfiles(): List<AgentProfile> = agentProfiles.value
    override fun getActiveAgentProfile(): AgentProfile = agentProfiles.value.first { it.id == activeAgentProfileId.value }
    override fun createAgentProfile(name: String): AgentProfile? {
        if (name.isBlank()) return null
        val profile = getActiveAgentProfile().copy(id = "profile_${agentProfiles.value.size}", name = name.trim())
        agentProfiles.value += profile
        return profile
    }
    override fun renameAgentProfile(id: String, name: String): Boolean {
        val index = agentProfiles.value.indexOfFirst { it.id == id }
        if (index < 0 || name.isBlank()) return false
        agentProfiles.value = agentProfiles.value.mapIndexed { i, profile -> if (i == index) profile.copy(name = name) else profile }
        return true
    }
    override fun deleteAgentProfile(id: String): Boolean {
        if (id == "default") return false
        if (agentProfiles.value.size <= 1) return false
        val removed = agentProfiles.value.any { it.id == id }
        agentProfiles.value = agentProfiles.value.filterNot { it.id == id }
        if (activeAgentProfileId.value == id) activeAgentProfileId.value = agentProfiles.value.first().id
        return removed
    }
    override suspend fun activateAgentProfile(id: String): Boolean {
        if (agentProfiles.value.none { it.id == id }) return false
        activeAgentProfileId.value = id
        startNewChat()
        return true
    }
    override fun setActiveProfileSkillIds(ids: Set<String>) {
        agentProfiles.value = agentProfiles.value.map { profile ->
            if (profile.id == activeAgentProfileId.value) profile.copy(enabledSkillIds = ids.toList(), skillSelectionConfigured = true) else profile
        }
    }
    override fun setAgentProfileSkillIds(id: String, ids: Set<String>) {
        agentProfiles.value = agentProfiles.value.map { profile ->
            if (profile.id == id) profile.copy(enabledSkillIds = ids.toList(), skillSelectionConfigured = true) else profile
        }
    }
    override fun setAgentProfileBackend(id: String, backend: AgentBackend, connection: BackendConnection?): Boolean {
        if (agentProfiles.value.none { it.id == id }) return false
        agentProfiles.value = agentProfiles.value.map { profile ->
            if (profile.id == id) profile.copy(backend = backend, connection = connection) else profile
        }
        return true
    }
    override fun getAgentBackendSecret(id: String): String = backendSecrets[id].orEmpty()
    override fun setAgentBackendSecret(id: String, secret: String) {
        if (secret.isBlank()) backendSecrets.remove(id) else backendSecrets[id] = secret
    }
    private val backendSecrets = mutableMapOf<String, String>()

    private val backendApproval = MutableStateFlow<BackendApprovalRequest?>(null)

    /** Every approval answer this fake was given, in order: (requestId, choice). */
    val approvalAnswers = mutableListOf<Pair<String, String>>()

    private val hermesSessions = mutableMapOf<String, String>()

    override fun setAgentProfileHermesSession(id: String, sessionId: String) {
        hermesSessions[id] = sessionId
    }

    override fun observeBackendApproval(): Flow<BackendApprovalRequest?> = backendApproval

    override suspend fun respondBackendApproval(requestId: String, choice: String): Boolean {
        approvalAnswers += requestId to choice
        backendApproval.value = null
        return true
    }

    // Agent loop tuning
    private var agentTuning = AgentTuning.Default

    override fun getAgentTuning(): AgentTuning = agentTuning

    override fun setAgentTuning(tuning: AgentTuning) {
        agentTuning = tuning
    }

    // Soul (system prompt)
    private var soulText = ""

    override fun getSoulText(): String = soulText

    override fun setSoulText(text: String) {
        soulText = text
    }

    override suspend fun getActiveSystemPrompt(variant: SystemPromptVariant): String? = soulText.ifEmpty { null }

    // Memory management
    private var dynamicUiEnabled = true

    override fun getPendingEmailCount(): Int = 0

    override fun getEmailSyncStates(): Map<String, EmailSyncState> = emptyMap()

    override suspend fun pollEmailAccount(accountId: String) {}

    override fun isDynamicUiEnabled(): Boolean = dynamicUiEnabled

    override fun setDynamicUiEnabled(enabled: Boolean) {
        dynamicUiEnabled = enabled
    }

    var cameraLocalAnalysis: Boolean = true
    override fun isCameraLocalAnalysisEnabled(): Boolean = cameraLocalAnalysis
    override fun setCameraLocalAnalysisEnabled(enabled: Boolean) {
        cameraLocalAnalysis = enabled
    }

    var cameraDelivery: com.pusios.pots.camera.CameraDeliveryInfo = com.pusios.pots.camera.CameraDeliveryInfo(
        route = com.pusios.pots.camera.CameraVisionRoute.DIRECT_IMAGE,
        inCurrentTurn = true,
    )
    override fun cameraDeliveryInfo(): com.pusios.pots.camera.CameraDeliveryInfo = cameraDelivery

    private var themeMode: ThemeMode = ThemeMode.System

    override fun getThemeMode(): ThemeMode = themeMode

    private var appLanguage: AppLanguage = AppLanguage.System

    override fun getAppLanguage(): AppLanguage = appLanguage

    override fun setAppLanguage(mode: AppLanguage) {
        appLanguage = mode
    }

    private var ttsEngine: com.pusios.pots.data.TtsEngine = com.pusios.pots.data.TtsEngine.Piper
    override fun getTtsEngine(): com.pusios.pots.data.TtsEngine = ttsEngine
    override fun setTtsEngine(engine: com.pusios.pots.data.TtsEngine) {
        ttsEngine = engine
    }

    private var ttsSystemVoice: String = ""
    override fun getTtsSystemVoice(): String = ttsSystemVoice
    override fun setTtsSystemVoice(voiceName: String) {
        ttsSystemVoice = voiceName
    }

    private var ttsPiperVoice: String = ""
    override fun getTtsPiperVoice(): String = ttsPiperVoice
    override fun setTtsPiperVoice(voiceId: String) {
        ttsPiperVoice = voiceId
    }

    private var ttsRate: Float = 1.0f
    override fun getTtsRate(): Float = ttsRate
    override fun setTtsRate(rate: Float) {
        ttsRate = rate
    }

    private var ttsPitch: Float = 1.0f
    override fun getTtsPitch(): Float = ttsPitch
    override fun setTtsPitch(pitch: Float) {
        ttsPitch = pitch
    }

    private var ttsCloudServiceInstanceId: String = ""
    override fun getTtsCloudServiceInstanceId(): String = ttsCloudServiceInstanceId
    override fun setTtsCloudServiceInstanceId(instanceId: String) {
        ttsCloudServiceInstanceId = instanceId
    }

    private var ttsCloudModel: String = ""
    override fun getTtsCloudModel(): String = ttsCloudModel
    override fun setTtsCloudModel(model: String) {
        ttsCloudModel = model
    }

    private var ttsCloudVoice: String = ""
    override fun getTtsCloudVoice(): String = ttsCloudVoice
    override fun setTtsCloudVoice(voice: String) {
        ttsCloudVoice = voice
    }

    private var sttEngine: com.pusios.pots.data.SttEngine = com.pusios.pots.data.SttEngine.Vosk
    override fun getSttEngine(): com.pusios.pots.data.SttEngine = sttEngine
    override fun setSttEngine(engine: com.pusios.pots.data.SttEngine) {
        sttEngine = engine
    }

    private var sttVoskModel: String = com.pusios.pots.data.AppSettings.DEFAULT_STT_VOSK_MODEL
    override fun getSttVoskModel(): String = sttVoskModel
    override fun setSttVoskModel(modelId: String) {
        sttVoskModel = modelId
    }

    private var sttNeuralModel: String = com.pusios.pots.data.AppSettings.DEFAULT_STT_NEURAL_MODEL
    override fun getSttNeuralModel(): String = sttNeuralModel
    override fun setSttNeuralModel(modelId: String) {
        sttNeuralModel = modelId
    }

    private var animatedBackground: com.pusios.pots.ui.background.AnimatedBackground =
        com.pusios.pots.ui.background.AnimatedBackground.NONE

    override fun getAnimatedBackground() = animatedBackground

    override fun setAnimatedBackground(kind: com.pusios.pots.ui.background.AnimatedBackground) {
        animatedBackground = kind
    }

    override fun setThemeMode(mode: ThemeMode) {
        themeMode = mode
    }

    override val potsikLookFlow: MutableStateFlow<PotsikLook> = MutableStateFlow(PotsikLook.Default)

    override fun getPotsikLook(): PotsikLook = potsikLookFlow.value

    override fun setPotsikLook(look: PotsikLook) {
        potsikLookFlow.value = look
    }

    private var interactiveMode = false

    override fun setInteractiveMode(enabled: Boolean) {
        interactiveMode = enabled
    }

    override fun isInteractiveModeActive(): Boolean = interactiveMode

    private var memoryEnabled = true
    private val memories = mutableListOf<MemoryEntry>()

    override fun isMemoryEnabled(): Boolean = memoryEnabled

    override fun setMemoryEnabled(enabled: Boolean) {
        memoryEnabled = enabled
    }

    override fun getMemories(): List<MemoryEntry> = memories.toList()

    override suspend fun deleteMemory(key: String) {
        memories.removeAll { it.key == key }
    }

    override suspend fun updateMemoryContent(key: String, content: String) {
        val index = memories.indexOfFirst { it.key == key }
        if (index >= 0) {
            memories[index] = memories[index].copy(content = content)
        }
    }

    // Scheduling management
    private var schedulingEnabled = true
    private val scheduledTasksFlowInternal = MutableStateFlow<List<ScheduledTask>>(emptyList())

    override val scheduledTasksFlow: StateFlow<List<ScheduledTask>> = scheduledTasksFlowInternal

    /** Test hook: seed the task list as if the agent had scheduled something. */
    fun setScheduledTasks(tasks: List<ScheduledTask>) {
        scheduledTasksFlowInternal.value = tasks
    }

    override fun isSchedulingEnabled(): Boolean = schedulingEnabled

    override fun setSchedulingEnabled(enabled: Boolean) {
        schedulingEnabled = enabled
    }

    override fun getScheduledTasks(): List<ScheduledTask> = scheduledTasksFlowInternal.value.toList()

    override suspend fun cancelScheduledTask(id: String) {
        scheduledTasksFlowInternal.value = scheduledTasksFlowInternal.value.filterNot { it.id == id }
    }

    override suspend fun pauseScheduledTask(id: String) {
        scheduledTasksFlowInternal.value = scheduledTasksFlowInternal.value.map {
            if (it.id == id) it.copy(status = TaskStatus.PAUSED) else it
        }
    }

    override suspend fun resumeScheduledTask(id: String) {
        scheduledTasksFlowInternal.value = scheduledTasksFlowInternal.value.map {
            if (it.id == id) it.copy(status = TaskStatus.PENDING) else it
        }
    }

    override suspend fun updateScheduledTask(task: ScheduledTask) {
        scheduledTasksFlowInternal.value = scheduledTasksFlowInternal.value.map {
            if (it.id == task.id) task else it
        }
    }

    override suspend fun createScheduledTask(
        description: String,
        prompt: String,
        scheduledAtEpochMs: Long,
        cron: String?,
        trigger: TaskTrigger,
    ): ScheduledTask {
        val task = ScheduledTask(
            id = "fake-task-${scheduledTasksFlowInternal.value.size + 1}",
            description = description,
            prompt = prompt,
            scheduledAtEpochMs = scheduledAtEpochMs,
            createdAtEpochMs = 0L,
            cron = cron,
            trigger = trigger,
        )
        scheduledTasksFlowInternal.value = scheduledTasksFlowInternal.value + task
        return task
    }

    // Daemon mode
    private var daemonEnabled = false

    override fun isDaemonEnabled(): Boolean = daemonEnabled

    override fun setDaemonEnabled(enabled: Boolean) {
        daemonEnabled = enabled
    }

    override fun isSandboxEnabled(): Boolean = true

    override fun setSandboxEnabled(enabled: Boolean) {
    }

    var storedSandboxDistro: LinuxDistro = LinuxDistro.DEFAULT

    override fun getSandboxDistro(): LinuxDistro = storedSandboxDistro

    override fun setSandboxDistro(distro: LinuxDistro) {
        storedSandboxDistro = distro
    }

    var storedPotsBuildLaunchAgent: String? = null

    override fun getPotsBuildLaunchAgent(): String? = storedPotsBuildLaunchAgent

    override fun setPotsBuildLaunchAgent(agentId: String?) {
        storedPotsBuildLaunchAgent = agentId
    }

    val storedWebPanelPreferences = mutableMapOf<String, WebPanelPreferences>()

    /** The sandbox's api_server as [ensureSandboxHermesApi] left it; null before the first call. */
    var storedSandboxHermesApi: SandboxHermesApi? = null

    override fun getWebPanelPreferences(panelId: String): WebPanelPreferences = storedWebPanelPreferences[panelId] ?: WebPanelPreferences()

    override fun setWebPanelPreferences(panelId: String, prefs: WebPanelPreferences) {
        storedWebPanelPreferences[panelId] = prefs
    }

    override fun getSandboxHermesApi(): SandboxHermesApi? = storedSandboxHermesApi

    override fun setSandboxHermesApi(api: SandboxHermesApi) {
        storedSandboxHermesApi = api
    }

    override fun ensureSandboxHermesApi(port: Int?): SandboxHermesApi {
        val stored = storedSandboxHermesApi
        val api = SandboxHermesApi(
            port = port ?: stored?.port ?: SandboxHermes.PREFERRED_API_PORT,
            key = stored?.key ?: SandboxHermes.generateKey(),
        )
        storedSandboxHermesApi = api
        return api
    }

    override fun getHeartbeatConfig(): HeartbeatConfig = HeartbeatConfig()

    override fun setHeartbeatEnabled(enabled: Boolean) {
    }

    override fun setHeartbeatIntervalMinutes(minutes: Int) {
    }

    override fun setHeartbeatActiveHours(start: Int, end: Int) {
    }

    override fun getHeartbeatPrompt(): String = ""

    override fun setHeartbeatPrompt(text: String) {
    }

    override fun getHeartbeatLog(): List<HeartbeatLogEntry> = emptyList()

    override fun getHeartbeatInstanceId(): String? = null
    override fun setHeartbeatInstanceId(instanceId: String?) {}
    override fun getHeartbeatFallbackInstanceId(): String? = null
    override fun setHeartbeatFallbackInstanceId(instanceId: String?) {}

    override suspend fun askWithTools(
        prompt: String,
        instanceId: String?,
        conversationIdOverride: String?,
        modelIdOverride: String?,
    ): String {
        askWithToolsCalls += instanceId
        // Lets a test hold the call open and act on the task while the run is in flight.
        askWithToolsGate?.await()
        askWithToolsFailures[instanceId]?.let { throw it }
        return askWithToolsResponse
    }

    /** Instance ids [askWithTools] was called with, in order — proves who was (not) tried. */
    val askWithToolsCalls = mutableListOf<String?>()

    /** Completing it lets a held [askWithTools] call return; null = answer immediately. */
    var askWithToolsGate: CompletableDeferred<Unit>? = null

    /** Instance id (null = any) → the exception that instance should fail with. */
    var askWithToolsFailures: Map<String?, Exception> = emptyMap()
    var askWithToolsResponse: String = "HEARTBEAT_OK"
    override suspend fun askSilently(question: String): String = ""
    override suspend fun askSilentlyWithInstance(instanceId: String, prompt: String, timeoutMs: Long): String = ""

    /** Answers of [askOnce] in order; the last one repeats, an empty list means «no answer». */
    val askOnceAnswers = mutableListOf<String>()
    var askOnceSystem: String? = null
    var askOnceUser: String? = null
    var askOnceInstanceId: String? = null
    var askOnceModelIdOverride: String? = null
    override suspend fun askOnce(
        system: String,
        user: String,
        instanceId: String?,
        modelIdOverride: String?,
    ): String? {
        askOnceSystem = system
        askOnceUser = user
        askOnceInstanceId = instanceId
        askOnceModelIdOverride = modelIdOverride
        return if (askOnceAnswers.isEmpty()) null else askOnceAnswers.removeAt(0)
    }

    /** Messages the overlay appended without a model request, in order. */
    val appendedMessages = mutableListOf<String>()
    override suspend fun appendAssistantMessage(content: String) {
        appendedMessages += content
    }
    override suspend fun addAssistantMessage(content: String) {}
    override suspend fun getOrCreateHeartbeatConversationId(): String = "fake-heartbeat-conversation"

    override val hasUnreadHeartbeat: MutableStateFlow<Boolean> = MutableStateFlow(false)
    override fun clearUnreadHeartbeat() {
        hasUnreadHeartbeat.value = false
    }

    override val openHeartbeatRequested: MutableStateFlow<Boolean> = MutableStateFlow(false)
    override fun requestOpenHeartbeat() {
        openHeartbeatRequested.value = true
    }
    override fun consumeOpenHeartbeatRequest() {
        openHeartbeatRequested.value = false
    }

    override val openAssistRequested: MutableStateFlow<Boolean> = MutableStateFlow(false)
    override fun requestOpenAssist() {
        openAssistRequested.value = true
    }
    override fun consumeOpenAssistRequest() {
        openAssistRequested.value = false
    }

    override val pendingShareText: MutableStateFlow<String?> = MutableStateFlow(null)
    override fun requestOpenShare(text: String) {
        pendingShareText.value = text
    }
    override fun consumeOpenShareRequest() {
        pendingShareText.value = null
    }

    var restoreCurrentConversationCalls = 0

    // Email management
    private var emailEnabled = true
    private val emailAccounts = mutableListOf<EmailAccount>()
    private var emailPollIntervalMinutes = 15

    override fun isEmailEnabled(): Boolean = emailEnabled

    override fun setEmailEnabled(enabled: Boolean) {
        emailEnabled = enabled
    }

    override fun getEmailAccounts(): List<EmailAccount> = emailAccounts.toList()

    override suspend fun removeEmailAccount(id: String) {
        emailAccounts.removeAll { it.id == id }
    }

    override fun getEmailPollIntervalMinutes(): Int = emailPollIntervalMinutes

    override fun setEmailPollIntervalMinutes(minutes: Int) {
        emailPollIntervalMinutes = minutes
    }

    // SMS management
    private var smsEnabled = false
    private var smsPollIntervalMinutes = 15
    private var smsPermissionGranted = false
    private var smsSyncState = SmsSyncState()

    override fun isSmsEnabled(): Boolean = smsEnabled

    override fun setSmsEnabled(enabled: Boolean) {
        smsEnabled = enabled
    }

    override fun getSmsPollIntervalMinutes(): Int = smsPollIntervalMinutes

    override fun setSmsPollIntervalMinutes(minutes: Int) {
        smsPollIntervalMinutes = minutes
    }

    override fun getPendingSmsCount(): Int = 0

    override fun getSmsSyncState(): SmsSyncState = smsSyncState

    override fun hasSmsPermission(): Boolean = smsPermissionGranted

    override suspend fun requestSmsPermission(): Boolean {
        smsPermissionGranted = true
        return true
    }

    override suspend fun pollSms() {}

    private var smsSendEnabled = false
    private var smsSendPermissionGranted = false
    private val _smsDrafts = kotlinx.coroutines.flow.MutableStateFlow(emptyList<SmsDraft>())

    override fun isSmsSendEnabled(): Boolean = smsSendEnabled
    override fun setSmsSendEnabled(enabled: Boolean) {
        smsSendEnabled = enabled
    }
    override fun hasSmsSendPermission(): Boolean = smsSendPermissionGranted
    override suspend fun requestSmsSendPermission(): Boolean {
        smsSendPermissionGranted = true
        return true
    }
    override val smsDrafts: kotlinx.coroutines.flow.StateFlow<List<SmsDraft>> = _smsDrafts
    override suspend fun sendSmsDraft(draftId: String): Boolean = true
    override suspend fun discardSmsDraft(draftId: String) {
        _smsDrafts.value = _smsDrafts.value.filterNot { it.id == draftId }
    }

    private var notificationsEnabled = false
    private var notificationListenerAccessGranted = false

    override fun isNotificationsEnabled(): Boolean = notificationsEnabled
    override fun setNotificationsEnabled(enabled: Boolean) {
        notificationsEnabled = enabled
    }
    override fun isNotificationListenerAccessGranted(): Boolean = notificationListenerAccessGranted
    override fun openNotificationListenerSettings() {}
    override fun getPendingNotificationCount(): Int = 0
    override fun getNotificationSyncState(): com.pusios.pots.data.NotificationSyncState = com.pusios.pots.data.NotificationSyncState()
    override suspend fun clearPendingNotifications() {}

    private var uiScale: Float = 1.0f

    override fun getUiScale(): Float = uiScale

    override fun setUiScale(scale: Float) {
        uiScale = scale
    }

    override fun exportSettingsToJson(sections: Set<ImportSection>): String = "{}"

    override fun getExportPreview(): Map<ImportSection, String?> = emptyMap()

    override fun importSettingsFromJson(json: String, sections: Set<ImportSection>, replace: Boolean): Int = 0

    // On-device inference (LiteRT)
    var localInferenceAvailable = false
    var fakeLocalDownloadedModels: List<DownloadedModel> = emptyList()
    override fun isLocalInferenceAvailable(): Boolean = localInferenceAvailable
    override fun getLocalInferenceEngine(): com.pusios.pots.inference.LocalInferenceEngine? = null
    override fun getLocalEngineState(): StateFlow<EngineState>? = null
    override fun getLocalDownloadedModels(): List<DownloadedModel> = fakeLocalDownloadedModels
    override fun getLocalAvailableModels(): List<LocalModel> = emptyList()
    override fun getLocalImportedModels(): List<LocalModel> = emptyList()
    override fun getLocalFreeSpaceBytes(): Long = 0L
    override fun getTotalDeviceMemoryBytes(): Long = Long.MAX_VALUE
    override fun getModelContextTokens(modelId: String): Int = 0
    override fun setModelContextTokens(modelId: String, contextTokens: Int) {}
    override suspend fun releaseLocalEngine() {}
    override fun getLocalDownloadingModelId(): StateFlow<String?>? = null
    override fun getLocalDownloadProgress(): StateFlow<Float?>? = null
    override fun getLocalDownloadError(): StateFlow<DownloadError?>? = null
    override fun getLocalImportingFileName(): StateFlow<String?>? = null
    override fun getLocalImportProgress(): StateFlow<Float?>? = null
    override fun getLocalImportError(): StateFlow<ModelImportError?>? = null
    override fun startLocalModelDownload(model: LocalModel) {}
    override fun cancelLocalModelDownload() {}
    override suspend fun importLocalModel(source: PlatformFile): ModelImportResult = ModelImportResult.Failure(ModelImportError.COPY_FAILED)
    override fun cancelLocalModelImport() {}
    override suspend fun deleteLocalModel(modelId: String) {}

    // «Толпа» — inert defaults; UI tests that need the queue use a real dispatcher fake.
    private var crowdSettings = CrowdSettings()
    private val _crowdTasks = MutableStateFlow<List<CrowdTask>>(emptyList())
    override val crowdTasks: StateFlow<List<CrowdTask>> = _crowdTasks
    private val _crowdEnabled = MutableStateFlow(false)
    override val crowdEnabled: StateFlow<Boolean> = _crowdEnabled
    private val _crowdEvents = MutableSharedFlow<CrowdEvent>(extraBufferCapacity = 16)
    override val crowdEvents: kotlinx.coroutines.flow.SharedFlow<CrowdEvent> = _crowdEvents

    /** Test hook: publish the queue as the dispatcher would. */
    fun setCrowdTasks(tasks: List<CrowdTask>) {
        _crowdTasks.value = tasks
    }

    /** Task ids whose result was written into [chatHistory] as a SUBAGENT_RESULT row. */
    val appendedCrowdResults = mutableListOf<String>()

    /** Task ids [cancelCrowdTask] was asked to cancel, in order. */
    val cancelledCrowdTasks = mutableListOf<String>()

    private val crowdResultCards = mutableMapOf<String, CrowdResultCard>()

    /** Test hook: a finished task whose result card is waiting for its one delivery. */
    fun enqueueCrowdResult(card: CrowdResultCard) {
        crowdResultCards[card.taskId] = card
        _crowdTasks.value = _crowdTasks.value.map {
            if (it.id == card.taskId) it.copy(status = card.status, resultDelivered = false) else it
        }
    }

    override fun getCrowdSettings(): CrowdSettings = crowdSettings

    override fun setCrowdSettings(settings: CrowdSettings) {
        crowdSettings = settings
        // Mirrors the dispatcher: the mode switch is published as its own fact.
        _crowdEnabled.value = settings.enabled
    }

    override fun resetCrowdSubPrompt() {
        crowdSettings = crowdSettings.copy(subPrompt = CrowdSettings.DEFAULT_SUB_PROMPT)
    }

    override suspend fun spawnCrowdTask(request: CrowdSpawnRequest): CrowdSpawnResult = CrowdSpawnResult.failure("crowd_disabled")

    override fun listCrowdTasks(includeFinished: Boolean): List<CrowdTask> = _crowdTasks.value.filter { includeFinished || !it.isFinished }

    override suspend fun cancelCrowdTask(taskId: String): Boolean {
        val task = _crowdTasks.value.firstOrNull { it.id == taskId } ?: return false
        if (task.isFinished) return false
        cancelledCrowdTasks += taskId
        _crowdTasks.value = _crowdTasks.value.map {
            if (it.id == taskId) it.copy(status = com.pusios.pots.crowd.CrowdTaskStatus.CANCELLED, cancelRequested = true) else it
        }
        return true
    }

    override suspend fun setCrowdTaskPriority(taskId: String, priority: CrowdPriority): Boolean = false

    override suspend fun pendingCrowdResults(): List<CrowdResultCard> = _crowdTasks.value
        .filter { it.isFinished && !it.resultDelivered }
        .mapNotNull { crowdResultCards[it.id] }

    override suspend fun consumeCrowdResult(taskId: String): CrowdResultCard? {
        val card = crowdResultCards.remove(taskId) ?: return null
        _crowdTasks.value = _crowdTasks.value.map { if (it.id == taskId) it.copy(resultDelivered = true) else it }
        return card
    }

    /**
     * When non-null, [appendSubagentResult] suspends on this gate. Tests use it to hold a
     * delivery sweep mid-flight and flip the mode switch (or cancel the turn) underneath it.
     */
    var appendCrowdResultGate: CompletableDeferred<Unit>? = null

    override suspend fun appendSubagentResult(card: CrowdResultCard) {
        appendCrowdResultGate?.await()
        appendedCrowdResults += card.taskId
        chatHistory.update { it + History(role = History.Role.SUBAGENT_RESULT, content = card.content) }
    }
}
