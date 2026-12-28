package com.pusios.pots.data

import com.pusios.pots.build.SandboxHermesApi
import com.pusios.pots.build.WebPanelPreferences
import com.pusios.pots.crowd.CrowdController
import com.pusios.pots.inference.DownloadError
import com.pusios.pots.inference.DownloadedModel
import com.pusios.pots.inference.EngineState
import com.pusios.pots.inference.LocalModel
import com.pusios.pots.inference.ModelImportError
import com.pusios.pots.inference.ModelImportResult
import com.pusios.pots.linux.LinuxDistro
import com.pusios.pots.mcp.McpConfirmRequest
import com.pusios.pots.mcp.McpServerConfig
import com.pusios.pots.mcp.McpServerStatus
import com.pusios.pots.network.tools.ToolInfo
import com.pusios.pots.skills.RegistrySkillEntry
import com.pusios.pots.skills.SkillManifest
import com.pusios.pots.ui.chat.History
import com.pusios.pots.ui.potsik.PotsikLook
import com.pusios.pots.ui.settings.SettingsModel
import io.github.vinceglb.filekit.PlatformFile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Who asked for a turn, which decides who voices its answer.
 *
 * The companion (CoPots) dialogue runs its turn through the same chat as the app,
 * so its reply lands in the phone's history. Marking the origin at submission is
 * what keeps the cube and the phone speaker on separate routes instead of reading
 * the same answer twice.
 */
enum class TurnOrigin {
    /** Asked from the app itself: the phone owns the voice. */
    APP,

    /** Asked by the cube's dialog: the companion owns the voice. */
    COMPANION,
}

interface DataRepository : CrowdController {
    val chatHistory: StateFlow<List<History>>
    val agentProfiles: StateFlow<List<AgentProfile>>
    val activeAgentProfileId: StateFlow<String>

    /** How the animated character (Потсик) looks; changes as soon as the user changes it. */
    val potsikLookFlow: StateFlow<PotsikLook>
    val currentConversationId: StateFlow<String?>
    val fallbackStatus: StateFlow<FallbackStatus?>

    // Configured services management
    fun getConfiguredServiceInstances(): List<ServiceInstance>
    fun addConfiguredService(serviceId: String): ServiceInstance
    fun removeConfiguredService(instanceId: String)
    fun reorderConfiguredServices(orderedInstanceIds: List<String>)
    fun getServiceEntries(): List<ServiceEntry>

    // Onboarding — persisted state of the first-launch setup wizard
    fun isOnboardingDone(): Boolean
    fun setOnboardingDone(done: Boolean)
    fun getOnboardingStep(): Int
    fun setOnboardingStep(step: Int)
    fun isOnboardingFinishedStep(): Boolean
    fun setOnboardingFinishedStep(finished: Boolean)

    // Per-instance settings
    fun getInstanceApiKey(instanceId: String): String
    fun updateInstanceApiKey(instanceId: String, apiKey: String)
    fun getInstanceBaseUrl(instanceId: String, service: Service): String
    fun updateInstanceBaseUrl(instanceId: String, baseUrl: String)
    fun getInstanceModels(instanceId: String, service: Service): StateFlow<List<SettingsModel>>
    fun updateInstanceSelectedModel(instanceId: String, service: Service, modelId: String)
    fun getInstanceUseCustomModel(instanceId: String): Boolean
    fun updateInstanceUseCustomModel(instanceId: String, useCustom: Boolean)
    fun getInstanceCustomModelId(instanceId: String): String
    fun updateInstanceCustomModelId(instanceId: String, modelId: String)
    fun clearInstanceModels(instanceId: String, service: Service)
    suspend fun validateConnection(service: Service, instanceId: String)

    suspend fun ask(
        question: String?,
        files: List<PlatformFile>,
        uiSubmission: UiSubmission? = null,
        activeSkillId: String? = null,
        origin: TurnOrigin = TurnOrigin.APP,
        /**
         * Live-camera frames taken at send time. The repository decides how they reach the
         * model: an attachment on the user row for a vision model, a local vision description
         * or an honest text-only note for a text-only model.
         */
        cameraFrames: List<com.pusios.pots.camera.CameraFrame> = emptyList(),
        /**
         * Shared deadline of the send-time camera prologue (capture + local description),
         * started when the send begins. Null lets the repository bound the description on
         * its own [com.pusios.pots.camera.CameraFramePolicy.SEND_BUDGET_MS].
         */
        cameraDeadline: com.pusios.pots.camera.CameraDeadline? = null,
    )
    fun clearHistory()

    /**
     * Appends a consumed sub-agent result to the visible chat as its own row
     * ([History.Role.SUBAGENT_RESULT]) and persists the conversation.
     */
    suspend fun appendSubagentResult(card: com.pusios.pots.crowd.CrowdResultCard)
    fun currentService(): Service?
    fun supportedFileExtensions(): List<String>

    // Conversation management
    val savedConversations: StateFlow<List<Conversation>>
    fun loadConversations()
    fun loadConversation(id: String)
    suspend fun deleteConversation(id: String)
    fun startNewChat()
    fun regenerate()
    fun popLastExchange()
    fun truncateFrom(messageId: String)
    fun restoreCurrentConversation()

    // Tool management
    fun getToolDefinitions(): List<ToolInfo>
    fun setToolEnabled(toolId: String, enabled: Boolean)

    /** Tools and MCP servers the on-device model may call. */
    fun getLocalToolSelection(): LocalToolSelection
    fun setLocalToolSelection(selection: LocalToolSelection)

    // MCP servers
    fun getMcpServers(): List<McpServerConfig>
    suspend fun addMcpServer(name: String, url: String, headers: Map<String, String>): McpServerConfig
    suspend fun removeMcpServer(serverId: String)
    suspend fun setMcpServerEnabled(serverId: String, enabled: Boolean)
    suspend fun connectMcpServer(serverId: String): Result<List<ToolInfo>>
    fun getMcpToolsForServer(serverId: String): List<ToolInfo>
    fun isMcpServerConnected(serverId: String): Boolean
    suspend fun connectEnabledMcpServers()

    /** Last known state and cached tool count of every server, keyed by server id. */
    fun getMcpServerStatuses(): Map<String, McpServerStatus>

    /** Live statuses, so the settings list updates itself when a sign-in finishes. */
    fun observeMcpStatuses(): Flow<Map<String, McpServerStatus>>

    /** A confirmation the agent asked for through an mcp_* tool, if one is pending. */
    fun observeMcpConfirmation(): Flow<McpConfirmRequest?>

    /** Answers the pending confirmation; a no-op when [requestId] is stale. */
    fun respondMcpConfirmation(requestId: String, allowed: Boolean)

    /** True when an OAuth or pasted token is stored for this server. */
    fun hasMcpToken(serverId: String): Boolean

    /** Starts the browser sign-in flow; returns the authorize URL that is now being awaited. */
    suspend fun authorizeMcpServer(serverId: String): Result<String>

    /** The authorize URL of a flow already waiting for the browser, if any. */
    fun getMcpPendingAuthorizationUrl(serverId: String): String?

    /** Stores a pasted personal access token and reconnects. */
    suspend fun setMcpManualToken(serverId: String, token: String)

    /** Forgets the stored token; the server switches to "needs authorization". */
    suspend fun clearMcpToken(serverId: String)

    // Agent profiles
    fun getAgentProfiles(): List<AgentProfile>
    fun getActiveAgentProfile(): AgentProfile
    fun createAgentProfile(name: String): AgentProfile?
    fun renameAgentProfile(id: String, name: String): Boolean
    fun deleteAgentProfile(id: String): Boolean
    suspend fun activateAgentProfile(id: String): Boolean
    fun setActiveProfileSkillIds(ids: Set<String>)
    fun setAgentProfileSkillIds(id: String, ids: Set<String>)

    /** Backend choice + connection are profile data; the key never is — see [getAgentBackendSecret]. */
    fun setAgentProfileBackend(id: String, backend: AgentBackend, connection: BackendConnection?): Boolean
    fun getAgentBackendSecret(id: String): String
    fun setAgentBackendSecret(id: String, secret: String)

    /** Persists the Hermes session this profile continues; an id, never a secret. */
    fun setAgentProfileHermesSession(id: String, sessionId: String)

    /** A tool approval a backend is waiting on, if one is pending. */
    fun observeBackendApproval(): Flow<BackendApprovalRequest?>

    /** Answers the pending approval; false when the backend no longer waits for it. */
    suspend fun respondBackendApproval(requestId: String, choice: String): Boolean

    // Skills (stored in the Linux sandbox at ~/skills/<id>/; Android-only)
    fun getInstalledSkills(): List<SkillManifest>
    suspend fun uninstallSkill(id: String)
    suspend fun browseSkillMarketplaces(): Result<List<RegistrySkillEntry>>
    suspend fun installBrowsedSkill(entry: RegistrySkillEntry): Result<SkillManifest>
    suspend fun installGitHubSkill(owner: String, repo: String, ref: String, path: String): Result<SkillManifest>

    // Agent loop tuning
    fun getAgentTuning(): AgentTuning
    fun setAgentTuning(tuning: AgentTuning)

    // Soul (system prompt)
    fun getSoulText(): String
    fun setSoulText(text: String)
    suspend fun getActiveSystemPrompt(variant: SystemPromptVariant = SystemPromptVariant.CHAT_REMOTE): String?

    // Memory management
    fun isMemoryEnabled(): Boolean
    fun setMemoryEnabled(enabled: Boolean)
    fun getMemories(): List<MemoryEntry>
    suspend fun deleteMemory(key: String)
    suspend fun updateMemoryContent(key: String, content: String)

    // Scheduling management
    fun isSchedulingEnabled(): Boolean
    fun setSchedulingEnabled(enabled: Boolean)
    fun getScheduledTasks(): List<ScheduledTask>

    /**
     * Live task list. The settings screen collects it so every task the scheduler sees is
     * shown — including ones the agent created while the app was running — and a deletion
     * disappears the moment it is persisted.
     */
    val scheduledTasksFlow: StateFlow<List<ScheduledTask>>
    suspend fun cancelScheduledTask(id: String)

    /** Puts a pending task on hold without deleting it. Paused tasks are never executed. */
    suspend fun pauseScheduledTask(id: String)

    /** Brings a paused task back into rotation, keeping its schedule. */
    suspend fun resumeScheduledTask(id: String)

    /** Replaces a task in place for the edit action; the caller keeps id/trigger/origin. */
    suspend fun updateScheduledTask(task: ScheduledTask)

    /** Creates a task from the settings UI — the same path the agent's scheduling tool takes. */
    suspend fun createScheduledTask(
        description: String,
        prompt: String,
        scheduledAtEpochMs: Long,
        cron: String?,
        trigger: TaskTrigger,
    ): ScheduledTask

    // Dynamic UI
    fun isDynamicUiEnabled(): Boolean
    fun setDynamicUiEnabled(enabled: Boolean)

    // Live camera of the chat

    /** Whether a text-only cloud chat may describe a frame with the local vision model. */
    fun isCameraLocalAnalysisEnabled(): Boolean
    fun setCameraLocalAnalysisEnabled(enabled: Boolean)

    /**
     * How a frame captured by `camera_capture` right now reaches the active chat model: the
     * real route (image / local description / text only) and whether the observation is
     * visible in the current turn or only in the next one.
     */
    fun cameraDeliveryInfo(): com.pusios.pots.camera.CameraDeliveryInfo

    // Theme mode
    fun getThemeMode(): ThemeMode
    fun setThemeMode(mode: ThemeMode)
    fun getAppLanguage(): com.pusios.pots.data.AppLanguage
    fun setAppLanguage(mode: com.pusios.pots.data.AppLanguage)

    // Speech (TTS)
    fun getTtsEngine(): com.pusios.pots.data.TtsEngine
    fun setTtsEngine(engine: com.pusios.pots.data.TtsEngine)
    fun getTtsSystemVoice(): String
    fun setTtsSystemVoice(voiceName: String)
    fun getTtsPiperVoice(): String
    fun setTtsPiperVoice(voiceId: String)
    fun getTtsRate(): Float
    fun setTtsRate(rate: Float)
    fun getTtsPitch(): Float
    fun setTtsPitch(pitch: Float)
    fun getTtsCloudServiceInstanceId(): String
    fun setTtsCloudServiceInstanceId(instanceId: String)
    fun getTtsCloudModel(): String
    fun setTtsCloudModel(model: String)
    fun getTtsCloudVoice(): String
    fun setTtsCloudVoice(voice: String)

    // Speech recognition (STT)
    fun getSttEngine(): com.pusios.pots.data.SttEngine
    fun setSttEngine(engine: com.pusios.pots.data.SttEngine)
    fun getSttVoskModel(): String
    fun setSttVoskModel(modelId: String)
    fun getSttNeuralModel(): String
    fun setSttNeuralModel(modelId: String)

    fun getAnimatedBackground(): com.pusios.pots.ui.background.AnimatedBackground
    fun setAnimatedBackground(kind: com.pusios.pots.ui.background.AnimatedBackground)

    // Потсик — the animated character
    fun getPotsikLook(): PotsikLook
    fun setPotsikLook(look: PotsikLook)

    // Interactive mode
    fun setInteractiveMode(enabled: Boolean)
    fun isInteractiveModeActive(): Boolean

    /**
     * Puts a saved mini-app's latest screen into a fresh interactive session so
     * the user can ask the agent to change it. Implemented by the chat repository;
     * a no-op in fakes that do not model history.
     */
    fun seedInteractiveSession(screenJson: String, appName: String) = Unit

    // Daemon mode
    fun isDaemonEnabled(): Boolean
    fun setDaemonEnabled(enabled: Boolean)

    // Linux Sandbox
    fun isSandboxEnabled(): Boolean
    fun setSandboxEnabled(enabled: Boolean)

    /** Distro a fresh sandbox install would use. An existing install keeps its own. */
    fun getSandboxDistro(): LinuxDistro
    fun setSandboxDistro(distro: LinuxDistro)

    // Pots Build

    /** Agent a freshly opened Pots Build project starts with; null is a plain shell. */
    fun getPotsBuildLaunchAgent(): String?
    fun setPotsBuildLaunchAgent(agentId: String?)

    /**
     * Password and autostart of an agent's web panel. The password is generated
     * once, on the panel's first start, and reused after that.
     */
    fun getWebPanelPreferences(panelId: String): WebPanelPreferences
    fun setWebPanelPreferences(panelId: String, prefs: WebPanelPreferences)

    /**
     * The sandbox's own Hermes `api_server`: its port and the bearer key its `.env` carries.
     *
     * [ensureSandboxHermesApi] generates the key on first need and stores it, so the key exists
     * exactly once per install; the getter is for readers that must not create one.
     */
    fun getSandboxHermesApi(): SandboxHermesApi?
    fun setSandboxHermesApi(api: SandboxHermesApi)
    fun ensureSandboxHermesApi(port: Int? = null): SandboxHermesApi

    // Heartbeat
    fun getHeartbeatConfig(): HeartbeatConfig
    fun setHeartbeatEnabled(enabled: Boolean)
    fun setHeartbeatIntervalMinutes(minutes: Int)
    fun setHeartbeatActiveHours(start: Int, end: Int)
    fun getHeartbeatPrompt(): String
    fun setHeartbeatPrompt(text: String)
    fun getHeartbeatLog(): List<HeartbeatLogEntry>
    fun getHeartbeatInstanceId(): String?
    fun setHeartbeatInstanceId(instanceId: String?)
    fun getHeartbeatFallbackInstanceId(): String?
    fun setHeartbeatFallbackInstanceId(instanceId: String?)

    // Email
    fun isEmailEnabled(): Boolean
    fun setEmailEnabled(enabled: Boolean)
    fun getEmailAccounts(): List<EmailAccount>
    suspend fun removeEmailAccount(id: String)
    fun getEmailPollIntervalMinutes(): Int
    fun setEmailPollIntervalMinutes(minutes: Int)
    fun getPendingEmailCount(): Int
    fun getEmailSyncStates(): Map<String, EmailSyncState>
    suspend fun pollEmailAccount(accountId: String)

    // SMS (FOSS-only on Android; other platforms return stub values).
    // Read and send are independent opt-ins with separate runtime permissions.
    fun isSmsEnabled(): Boolean
    fun setSmsEnabled(enabled: Boolean)
    fun getSmsPollIntervalMinutes(): Int
    fun setSmsPollIntervalMinutes(minutes: Int)
    fun getPendingSmsCount(): Int
    fun getSmsSyncState(): SmsSyncState
    fun hasSmsPermission(): Boolean
    suspend fun requestSmsPermission(): Boolean
    suspend fun pollSms()

    fun isSmsSendEnabled(): Boolean
    fun setSmsSendEnabled(enabled: Boolean)
    fun hasSmsSendPermission(): Boolean
    suspend fun requestSmsSendPermission(): Boolean
    val smsDrafts: StateFlow<List<SmsDraft>>
    suspend fun sendSmsDraft(draftId: String): Boolean
    suspend fun discardSmsDraft(draftId: String)

    // Notifications (FOSS-only on Android; other platforms return stub values).
    // Per-app filtering is delegated to the system Notification Access "Apps" picker.
    fun isNotificationsEnabled(): Boolean
    fun setNotificationsEnabled(enabled: Boolean)
    fun isNotificationListenerAccessGranted(): Boolean
    fun openNotificationListenerSettings()
    fun getPendingNotificationCount(): Int
    fun getNotificationSyncState(): NotificationSyncState
    suspend fun clearPendingNotifications()

    // UI Scale
    fun getUiScale(): Float
    fun setUiScale(scale: Float)

    // Export/Import
    fun exportSettingsToJson(sections: Set<ImportSection> = ImportSection.entries.toSet()): String
    fun getExportPreview(): Map<ImportSection, String?>
    fun importSettingsFromJson(json: String, sections: Set<ImportSection>, replace: Boolean): Int

    // Background ask with tools (no chat history update, supports tool-calling loop).
    // When `conversationIdOverride` is set, tool calls during this run route to that
    // conversation's sandbox session instead of inheriting the active chat's id —
    // used by the heartbeat / scheduled tasks so their shell commands don't land
    // in the user's currently-viewed chat shell.
    suspend fun askWithTools(
        prompt: String,
        instanceId: String? = null,
        conversationIdOverride: String? = null,
        modelIdOverride: String? = null,
    ): String

    // Silent ask (no tools, no chat history update)
    suspend fun askSilently(question: String): String
    suspend fun askSilentlyWithInstance(instanceId: String, prompt: String, timeoutMs: Long = 0L): String

    /**
     * One request with a system prompt of the caller's own: no chat history in
     * the request, nothing written into it, and null when the request could not
     * be made at all (no instance configured, no network, a refused key).
     *
     * This is the analysis path of a continuous session («Пин»): the transcript
     * is a document to be structured, not a turn of the dialogue, so it must not
     * appear in the chat the user is having. The same routing as the chat's own
     * send is used — the selected instance, the local engine when it is an
     * on-device one — because «анализ выбранным провайдером» means exactly that.
     *
     * [instanceId]/[modelIdOverride] let the caller pick a concrete
     * provider/model instead of the chat's current selection (voice-note
     * translation). Nulls keep the chat routing above.
     */
    suspend fun askOnce(
        system: String,
        user: String,
        instanceId: String? = null,
        modelIdOverride: String? = null,
    ): String?

    /**
     * Appends a message to the current conversation and saves it, without a
     * model request.
     *
     * The overlay has no chat view model behind it: a finished session has to
     * leave its card in the conversation the user is in, and the card's message
     * is the only thing the analysis writes. Distinct from
     * [addAssistantMessage], which belongs to the heartbeat conversation.
     */
    suspend fun appendAssistantMessage(content: String)

    suspend fun addAssistantMessage(content: String)

    /**
     * Resolve the persistent heartbeat conversation's id, creating an empty
     * [Conversation] with [Conversation.TYPE_HEARTBEAT] if none exists yet.
     * Used by the scheduler to bind the heartbeat / scheduled-task tool calls
     * to a stable sandbox session before the AI starts emitting tool calls.
     */
    suspend fun getOrCreateHeartbeatConversationId(): String

    // Heartbeat notification
    val hasUnreadHeartbeat: StateFlow<Boolean>
    fun clearUnreadHeartbeat()

    /**
     * Pulse that fires when the user taps a heartbeat push notification while the app is
     * not already on the heartbeat conversation. `true` means "load the heartbeat
     * conversation now, then call [consumeOpenHeartbeatRequest]". Collected by
     * `ChatViewModel` in its init block.
     */
    val openHeartbeatRequested: StateFlow<Boolean>
    fun requestOpenHeartbeat()
    fun consumeOpenHeartbeatRequest()

    /**
     * Pulse that fires when the app is launched via the Android assist gesture
     * (long-press home / power button) with `ACTION_ASSIST`. `true` means "start a
     * fresh chat now, then call [consumeOpenAssistRequest]". Collected by
     * `ChatViewModel` in its init block.
     */
    val openAssistRequested: StateFlow<Boolean>
    fun requestOpenAssist()
    fun consumeOpenAssistRequest()

    /**
     * Pulse that fires when another app shares plain text into Pots via Android
     * `ACTION_SEND`. Non-null means "start a fresh chat, put this text in the
     * composer, then call [consumeOpenShareRequest]". Collected by `ChatViewModel`
     * in its init block. The text is not sent until the user taps send.
     */
    val pendingShareText: StateFlow<String?>
    fun requestOpenShare(text: String)
    fun consumeOpenShareRequest()

    // On-device inference (LiteRT)
    fun isLocalInferenceAvailable(): Boolean
    fun getLocalInferenceEngine(): com.pusios.pots.inference.LocalInferenceEngine?
    fun getLocalEngineState(): StateFlow<EngineState>?
    fun getLocalDownloadedModels(): List<DownloadedModel>
    fun getLocalAvailableModels(): List<LocalModel>
    fun getLocalImportedModels(): List<LocalModel>
    fun getLocalFreeSpaceBytes(): Long
    fun getTotalDeviceMemoryBytes(): Long
    fun getModelContextTokens(modelId: String): Int
    fun setModelContextTokens(modelId: String, contextTokens: Int)
    suspend fun releaseLocalEngine()
    fun getLocalDownloadingModelId(): StateFlow<String?>?
    fun getLocalDownloadProgress(): StateFlow<Float?>?
    fun getLocalDownloadError(): StateFlow<DownloadError?>?
    fun getLocalImportingFileName(): StateFlow<String?>?
    fun getLocalImportProgress(): StateFlow<Float?>?
    fun getLocalImportError(): StateFlow<ModelImportError?>?
    fun startLocalModelDownload(model: LocalModel)
    fun cancelLocalModelDownload()
    suspend fun importLocalModel(source: PlatformFile): ModelImportResult
    fun cancelLocalModelImport()
    suspend fun deleteLocalModel(modelId: String)
}
