package com.pusios.pots.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pusios.pots.DaemonController
import com.pusios.pots.NoOpPotsBuildController
import com.pusios.pots.Platform
import com.pusios.pots.PotsBuildController
import com.pusios.pots.Version
import com.pusios.pots.assistant.currentAssistantAvailability
import com.pusios.pots.assistant.openDefaultAppsSettings
import com.pusios.pots.build.BuildAgents
import com.pusios.pots.build.PotsBuildState
import com.pusios.pots.build.SandboxHermesApi
import com.pusios.pots.build.SandboxHermesState
import com.pusios.pots.build.WebPanels
import com.pusios.pots.build.sandboxHermesState
import com.pusios.pots.currentPlatform
import com.pusios.pots.data.AgentBackend
import com.pusios.pots.data.AgentTuning
import com.pusios.pots.data.AppLanguage
import com.pusios.pots.data.BackendProbe
import com.pusios.pots.data.DataRepository
import com.pusios.pots.data.ImportSection
import com.pusios.pots.data.LocalToolSelection
import com.pusios.pots.data.ScheduledTask
import com.pusios.pots.data.Service
import com.pusios.pots.data.TaskScheduler
import com.pusios.pots.data.TaskTrigger
import com.pusios.pots.data.ThemeMode
import com.pusios.pots.data.getAvailableServiceEntries
import com.pusios.pots.data.supportsPulseModel
import com.pusios.pots.getBackgroundDispatcher
import com.pusios.pots.httpClient
import com.pusios.pots.inference.LocalModel
import com.pusios.pots.inference.ModelImportResult
import com.pusios.pots.isEmailSupported
import com.pusios.pots.isNotificationsSupported
import com.pusios.pots.isSmsSupported
import com.pusios.pots.mcp.PopularMcpServer
import com.pusios.pots.media.MediaLog
import com.pusios.pots.media.MediaProvider
import com.pusios.pots.media.MediaServiceChoice
import com.pusios.pots.media.cloudTtsModels
import com.pusios.pots.media.cloudTtsSettings
import com.pusios.pots.media.cloudTtsVoiceOptions
import com.pusios.pots.media.mediaProviderFor
import com.pusios.pots.media.pickTtsService
import com.pusios.pots.media.resolveCloudTtsModel
import com.pusios.pots.media.resolveCloudTtsVoice
import com.pusios.pots.media.ttsServiceChoices
import com.pusios.pots.network.AnthropicInsufficientCreditsException
import com.pusios.pots.network.AnthropicInvalidApiKeyException
import com.pusios.pots.network.AnthropicOverloadedException
import com.pusios.pots.network.AnthropicRateLimitExceededException
import com.pusios.pots.network.GeminiInvalidApiKeyException
import com.pusios.pots.network.GeminiRateLimitExceededException
import com.pusios.pots.network.OpenAICompatibleConnectionException
import com.pusios.pots.network.OpenAICompatibleInvalidApiKeyException
import com.pusios.pots.network.OpenAICompatibleQuotaExhaustedException
import com.pusios.pots.network.OpenAICompatibleRateLimitExceededException
import com.pusios.pots.network.ProviderBalanceClient
import com.pusios.pots.network.dtos.SponsorsResponseDto
import com.pusios.pots.skills.parseGitHubSkillUrl
import com.pusios.pots.tools.AppPermission
import com.pusios.pots.tools.PermissionController
import com.pusios.pots.tools.isLocalNetworkUrl
import com.pusios.pots.ui.media.MediaAudioEngine
import com.pusios.pots.ui.media.createMediaAudioEngine
import com.pusios.pots.ui.potsik.PotsikLook
import com.pusios.pots.ui.potsik.syncDesktopPetService
import com.pusios.pots.ui.tts.CLOUD_TTS_TEST_PHRASE
import com.pusios.pots.ui.tts.CloudTextToSpeech
import com.pusios.pots.ui.tts.DEFAULT_PIPER_VOICE_ID
import com.pusios.pots.ui.tts.PIPER_TEST_PHRASE
import com.pusios.pots.update.AppUpdateManager
import com.pusios.pots.update.UpdateCheck
import com.pusios.pots.update.UpdateDownload
import com.pusios.pots.update.UpdateError
import com.pusios.pots.update.UpdateEvent
import com.pusios.pots.update.UpdateOs
import com.pusios.pots.update.hostArchitecture
import com.pusios.pots.update.hostFormatPreference
import com.pusios.pots.update.openDownloadedUpdate
import io.github.vinceglb.filekit.PlatformFile
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.collections.immutable.toPersistentSet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.jetbrains.compose.resources.getString
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.error_unknown
import pots.composeapp.generated.resources.error_unrecognized_github_repo
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class SettingsViewModel(
    private val dataRepository: DataRepository,
    private val daemonController: DaemonController,
    private val notificationPermissionController: PermissionController,
    private val taskScheduler: TaskScheduler,
    private val backgroundDispatcher: CoroutineContext = getBackgroundDispatcher(),
    private val localNetworkPermissionController: PermissionController = PermissionController(AppPermission.LOCAL_NETWORK),
    private val balanceClient: ProviderBalanceClient = ProviderBalanceClient(),
    /** Seam for the connection check; tests hand in a MockEngine-backed probe. */
    private val backendProbe: BackendProbe = BackendProbe(),
    /**
     * The sandbox's Debian and the agents in it, for the backend sheet's sandbox card. The no-op
     * controller answers "nothing is installed", which is what a desktop or iOS build really has —
     * [SandboxHermesState.Unavailable] is derived from the platform, not from this.
     */
    private val potsBuildController: PotsBuildController = NoOpPotsBuildController(),
    /** Cloud TTS seams: provider lookup and playback are fakes in tests (no network, no sound). */
    private val cloudTtsProviderFor: (Service) -> MediaProvider? = ::mediaProviderFor,
    private val cloudTtsAudioEngineFactory: () -> MediaAudioEngine = ::createMediaAudioEngine,
) : ViewModel() {

    private var connectionCheckJobs: MutableMap<String, Job> = mutableMapOf()
    private var hasCheckedInitialConnection = false
    private var pendingDeleteJob: Job? = null

    private fun buildFullState(): SettingsUiState {
        val heartbeatEntries = dataRepository.getAvailableServiceEntries()
            .filter { supportsPulseModel(it.serviceId, it.modelId) }
        val savedHeartbeatId = dataRepository.getHeartbeatInstanceId()
        val savedHeartbeatFallbackId = dataRepository.getHeartbeatFallbackInstanceId()
        val validHeartbeatId = savedHeartbeatId?.takeIf { id -> heartbeatEntries.any { it.instanceId == id } }
        val validHeartbeatFallbackId = savedHeartbeatFallbackId?.takeIf { id -> heartbeatEntries.any { it.instanceId == id } }
        if (savedHeartbeatId != null && validHeartbeatId == null) dataRepository.setHeartbeatInstanceId(null)
        if (savedHeartbeatFallbackId != null && validHeartbeatFallbackId == null) {
            dataRepository.setHeartbeatFallbackInstanceId(null)
        }
        val (cloudTtsProviders, cloudTtsProviderId) = cloudTtsProviderState()
        return SettingsUiState(
            configuredServices = buildConfiguredServiceEntries().toImmutableList(),
            availableServicesToAdd = computeAvailableServices().toImmutableList(),
            tools = dataRepository.getToolDefinitions().toImmutableList(),
            soulText = dataRepository.getSoulText(),
            agentProfiles = dataRepository.getAgentProfiles().toImmutableList(),
            agentProfilesWithBackendSecret = dataRepository.getAgentProfiles()
                .filter { dataRepository.getAgentBackendSecret(it.id).isNotBlank() }
                .map { it.id }
                .toPersistentSet(),
            sandboxHermes = sandboxHermes(potsBuildController.state.value),
            activeAgentProfileId = dataRepository.getActiveAgentProfile().id,
            activeProfileSkillIds = dataRepository.getActiveAgentProfile().enabledSkillIds.toPersistentSet(),
            activeProfileSkillSelectionConfigured = dataRepository.getActiveAgentProfile().skillSelectionConfigured,
            agentTuning = dataRepository.getAgentTuning(),
            isDynamicUiEnabled = dataRepository.isDynamicUiEnabled(),
            crowdSettings = dataRepository.getCrowdSettings(),
            isCameraLocalAnalysisEnabled = dataRepository.isCameraLocalAnalysisEnabled(),
            themeMode = dataRepository.getThemeMode(),
            appLanguage = dataRepository.getAppLanguage(),
            animatedBackground = dataRepository.getAnimatedBackground(),
            potsikLook = dataRepository.getPotsikLook(),
            isMemoryEnabled = dataRepository.isMemoryEnabled(),
            memories = dataRepository.getMemories().toImmutableList(),
            isSchedulingEnabled = dataRepository.isSchedulingEnabled(),
            scheduledTasks = dataRepository.getScheduledTasks().toImmutableList(),
            isDaemonEnabled = dataRepository.isDaemonEnabled(),
            showDaemonToggle = currentPlatform is Platform.Mobile.Android,
            isHeartbeatEnabled = dataRepository.getHeartbeatConfig().enabled,
            heartbeatIntervalMinutes = dataRepository.getHeartbeatConfig().intervalMinutes,
            heartbeatActiveHoursStart = dataRepository.getHeartbeatConfig().activeHoursStart,
            heartbeatActiveHoursEnd = dataRepository.getHeartbeatConfig().activeHoursEnd,
            heartbeatPrompt = dataRepository.getHeartbeatPrompt(),
            heartbeatLog = dataRepository.getHeartbeatLog().toImmutableList(),
            heartbeatServiceEntries = heartbeatEntries.toImmutableList(),
            heartbeatSelectedInstanceId = validHeartbeatId,
            heartbeatFallbackInstanceId = validHeartbeatFallbackId,
            isEmailEnabled = dataRepository.isEmailEnabled(),
            showEmailToggle = isEmailSupported,
            emailAccounts = dataRepository.getEmailAccounts().toImmutableList(),
            emailPollIntervalMinutes = dataRepository.getEmailPollIntervalMinutes(),
            emailPendingCount = dataRepository.getPendingEmailCount(),
            emailSyncStates = dataRepository.getEmailSyncStates().toImmutableMap(),
            showSmsSection = isSmsSupported,
            isSmsEnabled = dataRepository.isSmsEnabled(),
            smsPermissionGranted = dataRepository.hasSmsPermission(),
            smsPollIntervalMinutes = dataRepository.getSmsPollIntervalMinutes(),
            smsPendingCount = dataRepository.getPendingSmsCount(),
            smsSyncState = dataRepository.getSmsSyncState(),
            isSmsSendEnabled = dataRepository.isSmsSendEnabled(),
            smsSendPermissionGranted = dataRepository.hasSmsSendPermission(),
            showNotificationsSection = isNotificationsSupported,
            isNotificationsEnabled = dataRepository.isNotificationsEnabled(),
            notificationListenerAccessGranted = dataRepository.isNotificationListenerAccessGranted(),
            notificationListenerBound = dataRepository.getNotificationSyncState().listenerBound,
            notificationPendingCount = dataRepository.getPendingNotificationCount(),
            uiScale = dataRepository.getUiScale(),
            showUiScale = currentPlatform is Platform.Desktop,
            ttsEngine = dataRepository.getTtsEngine(),
            ttsSystemVoice = dataRepository.getTtsSystemVoice(),
            ttsPiperVoice = dataRepository.getTtsPiperVoice(),
            ttsRate = dataRepository.getTtsRate(),
            ttsPitch = dataRepository.getTtsPitch(),
            ttsCloudProviders = cloudTtsProviders.toImmutableList(),
            ttsCloudProviderId = cloudTtsProviderId,
            ttsCloudModel = dataRepository.getTtsCloudModel(),
            ttsCloudVoice = dataRepository.getTtsCloudVoice(),
            sttEngine = dataRepository.getSttEngine(),
            sttVoskModel = dataRepository.getSttVoskModel(),
            sttNeuralModel = dataRepository.getSttNeuralModel(),
            mcpServers = buildMcpServerEntries().toImmutableList(),
            localToolSelection = LocalToolSelection.effective(
                selection = dataRepository.getLocalToolSelection(),
            ),
            isLocalToolSelectionConfigured = dataRepository.getLocalToolSelection().configured,
            skills = dataRepository.getInstalledSkills().toImmutableList(),
            localAvailableModels = dataRepository.getLocalAvailableModels().filter { !it.isEmbedding }.toImmutableList(),
            localImportedModels = dataRepository.getLocalImportedModels().toImmutableList(),
            totalDeviceMemoryBytes = dataRepository.getTotalDeviceMemoryBytes(),
            localFreeSpaceBytes = dataRepository.getLocalFreeSpaceBytes(),
            localDownloadingModelId = dataRepository.getLocalDownloadingModelId()?.value,
            localDownloadProgress = dataRepository.getLocalDownloadProgress()?.value,
            localImportingFileName = dataRepository.getLocalImportingFileName()?.value,
            localImportProgress = dataRepository.getLocalImportProgress()?.value,
            modelContextTokens = buildModelContextTokensMap(),
            assistant = currentAssistantAvailability(),
        )
    }

    // Bound once so downstream Compose skipping works — a new SettingsActions
    // instance on every state emission would defeat it.
    val actions: SettingsActions = SettingsActions(
        onSelectTab = ::onSelectTab,
        onAddService = ::onAddService,
        onRemoveService = ::onRemoveService,
        onReorderServices = ::onReorderServices,
        onExpandService = ::onExpandService,
        onChangeApiKey = ::onChangeApiKey,
        onChangeBaseUrl = ::onChangeBaseUrl,
        onSelectModel = ::onSelectModel,
        onToggleUseCustomModel = ::onToggleUseCustomModel,
        onChangeCustomModelId = ::onChangeCustomModelId,
        onToggleTool = ::onToggleTool,
        onToggleLocalTool = ::onToggleLocalTool,
        onToggleLocalMcpServer = ::onToggleLocalMcpServer,
        onResetLocalToolSelection = ::onResetLocalToolSelection,
        onCreateAgentProfile = ::onCreateAgentProfile,
        onRenameAgentProfile = ::onRenameAgentProfile,
        onDeleteAgentProfile = ::onDeleteAgentProfile,
        onActivateAgentProfile = ::onActivateAgentProfile,
        onSetActiveProfileSkills = ::onSetActiveProfileSkills,
        onSetAgentProfileSkills = ::onSetAgentProfileSkills,
        onSaveAgentBackend = ::onSaveAgentBackend,
        onCheckAgentBackend = ::onCheckAgentBackend,
        onInstallSandboxHermes = ::onInstallSandboxHermes,
        onStartSandboxHermes = ::onStartSandboxHermes,
        onSaveSoul = ::onSaveSoul,
        onChangeAgentTuning = ::onChangeAgentTuning,
        onToggleDynamicUi = ::onToggleDynamicUi,
        onChangeCrowdSettings = ::onChangeCrowdSettings,
        onResetCrowdSubPrompt = ::onResetCrowdSubPrompt,
        onToggleCameraLocalAnalysis = ::onToggleCameraLocalAnalysis,
        onChangeThemeMode = ::onChangeThemeMode,
        onChangeAppLanguage = ::onChangeAppLanguage,
        onChangeAnimatedBackground = ::onChangeAnimatedBackground,
        onChangePotsikLook = ::onChangePotsikLook,
        onResetPotsikLook = ::onResetPotsikLook,
        onToggleMemory = ::onToggleMemory,
        onDeleteMemory = ::onDeleteMemory,
        onUpdateMemory = ::onUpdateMemory,
        onToggleScheduling = ::onToggleScheduling,
        onCancelTask = ::onCancelTask,
        onPauseTask = ::onPauseTask,
        onResumeTask = ::onResumeTask,
        onRunTaskNow = ::onRunTaskNow,
        onUpdateTask = ::onUpdateTask,
        onCreateTask = ::onCreateTask,
        onToggleDaemon = ::onToggleDaemon,
        onToggleHeartbeat = ::onToggleHeartbeat,
        onChangeHeartbeatInterval = ::onChangeHeartbeatInterval,
        onChangeHeartbeatActiveHours = ::onChangeHeartbeatActiveHours,
        onSaveHeartbeatPrompt = ::onSaveHeartbeatPrompt,
        onChangeHeartbeatService = ::onChangeHeartbeatService,
        onChangeHeartbeatFallbackService = ::onChangeHeartbeatFallbackService,
        onRefreshHeartbeat = ::onRefreshHeartbeat,
        onToggleEmail = ::onToggleEmail,
        onRemoveEmailAccount = ::onRemoveEmailAccount,
        onChangeEmailPollInterval = ::onChangeEmailPollInterval,
        onRefreshEmailAccount = ::onRefreshEmailAccount,
        onToggleSms = ::onToggleSms,
        onChangeSmsPollInterval = ::onChangeSmsPollInterval,
        onRefreshSms = ::onRefreshSms,
        onToggleSmsSend = ::onToggleSmsSend,
        onToggleNotifications = ::onToggleNotifications,
        onOpenNotificationListenerSettings = ::onOpenNotificationListenerSettings,
        onOpenAppPermissionSettings = ::onOpenAppPermissionSettings,
        onRecheckLocalNetworkPermission = ::onRecheckLocalNetworkPermission,
        onClearPendingNotifications = ::onClearPendingNotifications,
        onChangeUiScale = ::onChangeUiScale,
        onChangeTtsEngine = ::onChangeTtsEngine,
        onChangeTtsSystemVoice = ::onChangeTtsSystemVoice,
        onChangeTtsPiperVoice = ::onChangeTtsPiperVoice,
        onChangeTtsRate = ::onChangeTtsRate,
        onChangeTtsPitch = ::onChangeTtsPitch,
        onTestPiperVoice = ::onTestPiperVoice,
        onChangeTtsCloudProvider = ::onChangeTtsCloudProvider,
        onLoadCloudTtsModels = ::onLoadCloudTtsModels,
        onChangeTtsCloudModel = ::onChangeTtsCloudModel,
        onLoadCloudTtsVoices = ::onLoadCloudTtsVoices,
        onChangeTtsCloudVoice = ::onChangeTtsCloudVoice,
        onTestCloudTtsVoice = ::onTestCloudTtsVoice,
        onChangeSttEngine = ::onChangeSttEngine,
        onChangeSttVoskModel = ::onChangeSttVoskModel,
        onChangeSttNeuralModel = ::onChangeSttNeuralModel,
        onAddMcpServer = ::onAddMcpServer,
        onRemoveMcpServer = ::onRemoveMcpServer,
        onToggleMcpServer = ::onToggleMcpServer,
        onRefreshMcpServer = ::onRefreshMcpServer,
        onAuthorizeMcpServer = ::onAuthorizeMcpServer,
        onSetMcpManualToken = ::onSetMcpManualToken,
        onSignOutMcpServer = ::onSignOutMcpServer,
        onRespondMcpConfirmation = ::onRespondMcpConfirmation,
        onShowAddMcpServerDialog = ::onShowAddMcpServerDialog,
        onAddPopularMcpServer = ::onAddPopularMcpServer,
        onUninstallSkill = ::onUninstallSkill,
        onShowAddSkillDialog = ::onShowAddSkillDialog,
        onInstallGitHubSkill = ::onInstallGitHubSkill,
        onInstallBrowsedSkill = ::onInstallBrowsedSkill,
        onDownloadLocalModel = ::onDownloadLocalModel,
        onCancelLocalModelDownload = ::onCancelLocalModelDownload,
        onImportLocalModel = ::onImportLocalModel,
        onCancelLocalModelImport = ::onCancelLocalModelImport,
        onDeleteLocalModel = ::onDeleteLocalModel,
        onChangeModelContextTokens = ::onChangeModelContextTokens,
        onExportSettings = ::onExportSettings,
        onPrepareExport = ::onPrepareExport,
        onImportSettings = ::onImportSettings,
        onUndoDelete = ::onUndoDelete,
        onUpdateApp = ::onUpdateApp,
        onCancelUpdate = ::onCancelUpdate,
        onOpenDefaultAppsSettings = ::onOpenDefaultAppsSettings,
    )

    private var updateManager: AppUpdateManager? = null
    private var updateJob: Job? = null

    private val _state = MutableStateFlow(
        buildFullState().copy(update = AppUpdateUiState(isSupported = updateOs() != null)),
    )

    val state = _state.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = _state.value,
    )

    init {
        // The sandbox's Hermes changes without this screen doing anything: an install, a panel
        // start, a port that had to move. The card follows the state flow instead of a snapshot,
        // so "not installed" turns into an address on its own.
        viewModelScope.launch {
            potsBuildController.state.collect { build ->
                _state.update { state -> state.copy(sandboxHermes = sandboxHermes(build)) }
            }
        }
        viewModelScope.launch {
            combine(dataRepository.agentProfiles, dataRepository.activeAgentProfileId) { _, _ -> Unit }
                .collect { refreshAgentProfileState() }
        }
        // The scheduler and the agent create and remove tasks in the background, so the
        // list must follow the store instead of freezing at the moment the screen was
        // first built — otherwise a task the agent scheduled later is invisible (and
        // undeletable) until the app restarts.
        viewModelScope.launch {
            dataRepository.scheduledTasksFlow.collect { tasks ->
                _state.update { it.copy(scheduledTasks = tasks.toImmutableList()) }
            }
        }
        // MCP state changes behind the user's back: a background reconnect, a sign-in that
        // finished in the browser, an agent that added a server. Following the status flow is
        // what makes the list self-updating instead of "press Refresh and hope".
        viewModelScope.launch {
            dataRepository.observeMcpStatuses().collect { refreshMcpServers() }
        }
        viewModelScope.launch {
            dataRepository.observeMcpConfirmation().collect { request ->
                _state.update { it.copy(mcpPendingConfirm = request) }
            }
        }
        // Observe download state from the engine singleton (survives activity recreation)
        val downloadingFlow = dataRepository.getLocalDownloadingModelId() ?: flowOf(null)
        val progressFlow = dataRepository.getLocalDownloadProgress() ?: flowOf(null)
        val errorFlow = dataRepository.getLocalDownloadError() ?: flowOf(null)
        viewModelScope.launch {
            combine(downloadingFlow, progressFlow, errorFlow) { modelId, progress, error ->
                Triple(modelId, progress, error)
            }.collect { (modelId, progress, error) ->
                val wasDownloading = _state.value.localDownloadingModelId != null
                _state.update {
                    it.copy(
                        localDownloadingModelId = modelId,
                        localDownloadProgress = progress,
                        localDownloadError = error,
                    )
                }
                if (modelId == null && wasDownloading) {
                    // Download finished or cancelled — refresh
                    refreshLocalModelsAfterChange()
                }
            }
        }

        val importingFlow = dataRepository.getLocalImportingFileName() ?: flowOf(null)
        val importProgressFlow = dataRepository.getLocalImportProgress() ?: flowOf(null)
        val importErrorFlow = dataRepository.getLocalImportError() ?: flowOf(null)
        viewModelScope.launch {
            combine(importingFlow, importProgressFlow, importErrorFlow) { name, progress, error ->
                Triple(name, progress, error)
            }.collect { (name, progress, error) ->
                _state.update {
                    it.copy(
                        localImportingFileName = name,
                        localImportProgress = progress,
                        localImportError = error,
                    )
                }
            }
        }
    }

    private fun refreshLocalModelsAfterChange() {
        _state.update {
            it.copy(
                localFreeSpaceBytes = dataRepository.getLocalFreeSpaceBytes(),
                localImportedModels = dataRepository.getLocalImportedModels().toImmutableList(),
                modelContextTokens = buildModelContextTokensMap(),
            )
        }
        refreshServiceList()
        _state.value.configuredServices
            .filter { it.service.isOnDevice }
            .forEach { checkConnection(it.instanceId, it.service) }
    }

    fun onScreenVisible() {
        if (!hasCheckedInitialConnection) {
            hasCheckedInitialConnection = true
            checkAllConnections()
            connectEnabledMcpServers()
            fetchSponsors()
        }
        // Re-read notification listener state every time the screen becomes visible:
        // the user may have toggled access in system settings while we were backgrounded.
        if (isNotificationsSupported) {
            _state.update {
                it.copy(
                    notificationListenerAccessGranted = dataRepository.isNotificationListenerAccessGranted(),
                    notificationListenerBound = dataRepository.getNotificationSyncState().listenerBound,
                    notificationPendingCount = dataRepository.getPendingNotificationCount(),
                )
            }
        }
        // ROLE_ASSISTANT is assigned only in system settings; re-read after the
        // user comes back from that screen.
        _state.update {
            it.copy(
                assistant = currentAssistantAvailability(),
            )
        }
    }

    // ---- Self-update (Настройки → Сервисы) ----
    //
    // Nothing is fetched until the user presses the button: the release check and the transfer
    // both hang off that one action, so an idle settings screen never touches the network.

    private fun updateOs(): UpdateOs? = when (val platform = currentPlatform) {
        is Platform.Mobile.Android -> UpdateOs.Android
        is Platform.Desktop.Mac -> UpdateOs.MacOS
        is Platform.Desktop.Windows -> UpdateOs.Windows
        is Platform.Desktop.Linux -> UpdateOs.Linux
        else -> null
    }

    fun onUpdateApp() {
        if (_state.value.update.isBusy) return
        val os = updateOs()
        if (os == null) {
            _state.update {
                it.copy(update = it.update.copy(phase = UpdatePhase.Failed, error = UpdateError.UnsupportedPlatform))
            }
            return
        }
        val manager = updateManager ?: AppUpdateManager(
            client = httpClient {
                install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
            },
            currentVersionName = Version.appVersion,
            os = os,
            arch = hostArchitecture,
            formatPreference = hostFormatPreference(os),
        ).also { updateManager = it }

        _state.update {
            it.copy(
                update = it.update.copy(
                    phase = UpdatePhase.Checking,
                    versionName = null,
                    pageUrl = null,
                    progress = null,
                    error = null,
                    fileName = null,
                ),
            )
        }
        updateJob = viewModelScope.launch(backgroundDispatcher) {
            when (val check = manager.check()) {
                is UpdateCheck.UpToDate -> _state.update {
                    it.copy(update = it.update.copy(phase = UpdatePhase.UpToDate, versionName = check.versionName, error = null))
                }

                is UpdateCheck.Failed -> _state.update {
                    it.copy(update = it.update.copy(phase = UpdatePhase.Failed, error = check.error))
                }

                is UpdateCheck.Available -> {
                    _state.update {
                        it.copy(
                            update = it.update.copy(
                                phase = UpdatePhase.Downloading,
                                versionName = check.release.versionName,
                                pageUrl = check.release.pageUrl,
                                error = null,
                            ),
                        )
                    }
                    val download = manager.download(check.asset) { event ->
                        _state.update { state ->
                            state.copy(
                                update = when (event) {
                                    is UpdateEvent.Progress -> state.update.copy(progress = event.progress)
                                    UpdateEvent.Unpacking -> state.update.copy(phase = UpdatePhase.Unpacking)
                                },
                            )
                        }
                    }
                    when (download) {
                        is UpdateDownload.Failed -> _state.update {
                            it.copy(update = it.update.copy(phase = UpdatePhase.Failed, error = download.error, progress = null))
                        }

                        is UpdateDownload.Ready -> {
                            _state.update {
                                it.copy(update = it.update.copy(phase = UpdatePhase.Installing, progress = null))
                            }
                            val installerOpened = openDownloadedUpdate(download.fileName)
                            _state.update {
                                it.copy(
                                    update = it.update.copy(
                                        phase = UpdatePhase.Done,
                                        fileName = download.fileName,
                                        installerOpened = installerOpened,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    fun onCancelUpdate() {
        updateJob?.cancel()
        updateJob = null
        _state.update { it.copy(update = it.update.copy(phase = UpdatePhase.Idle, progress = null, error = null)) }
    }

    private fun onOpenDefaultAppsSettings() {
        openDefaultAppsSettings()
    }

    private fun fetchSponsors() {
        viewModelScope.launch(backgroundDispatcher) {
            try {
                val client = httpClient {
                    install(ContentNegotiation) {
                        json(Json { ignoreUnknownKeys = true })
                    }
                }
                val response = client.get("https://ghs.vercel.app/v3/sponsors/pusi-os")
                if (response.status.isSuccess()) {
                    val dto = response.body<SponsorsResponseDto>()
                    _state.update {
                        it.copy(
                            currentSponsors = dto.sponsors.current.toImmutableList(),
                            pastSponsors = dto.sponsors.past.toImmutableList(),
                        )
                    }
                }
            } catch (_: Exception) {
                // Silently ignore - sponsors are non-critical
            }
        }
    }

    private fun buildConfiguredServiceEntries(): List<ConfiguredServiceEntry> = dataRepository.getConfiguredServiceInstances().mapNotNull { instance ->
        val service = Service.fromId(instance.serviceId) ?: return@mapNotNull null
        val models = dataRepository.getInstanceModels(instance.instanceId, service).value
        ConfiguredServiceEntry(
            instanceId = instance.instanceId,
            service = service,
            apiKey = dataRepository.getInstanceApiKey(instance.instanceId),
            baseUrl = dataRepository.getInstanceBaseUrl(instance.instanceId, service),
            selectedModel = models.firstOrNull { it.isSelected },
            models = models.toImmutableList(),
            useCustomModel = dataRepository.getInstanceUseCustomModel(instance.instanceId),
            customModelId = dataRepository.getInstanceCustomModelId(instance.instanceId),
        )
    }

    private fun computeAvailableServices(): List<Service> {
        // Allow every built-in service (multiple instances of one provider are allowed).
        // Pin the generic OpenAI-compatible adapter and the on-device engine to the top,
        // hide services unsupported on this platform, then sort alphabetically.
        return Service.all
            .sortedWith(
                compareBy<Service> {
                    if (it is Service.OpenAICompatible || it.isOnDevice) 0 else 1
                }.thenBy { it.displayName },
            )
    }

    private fun refreshServiceList() {
        // The Cloud TTS picker is derived from the configured services: recompute
        // both the list and the effective choice so a service added or removed in
        // Настройки → Сервисы reaches the card without an app restart.
        val (providers, effectiveProviderId) = cloudTtsProviderState()
        val providerChanged = _state.value.ttsCloudProviderId != effectiveProviderId
        if (providerChanged) {
            // The saved model/voice belonged to the previous provider; drop them
            // instead of sending them to the fallback instance.
            dataRepository.setTtsCloudModel("")
            dataRepository.setTtsCloudVoice("")
        }
        _state.update { current ->
            val existingStatuses = current.configuredServices.associate { it.instanceId to it.connectionStatus }
            val newEntries = buildConfiguredServiceEntries().map { entry ->
                val preservedStatus = existingStatuses[entry.instanceId]
                if (preservedStatus != null) entry.copy(connectionStatus = preservedStatus) else entry
            }
            val refreshed = current.copy(
                configuredServices = newEntries.toImmutableList(),
                availableServicesToAdd = computeAvailableServices().toImmutableList(),
                ttsCloudProviders = providers.toImmutableList(),
            )
            if (providerChanged) refreshed.withCloudTtsProvider(effectiveProviderId) else refreshed
        }
    }

    private fun onSelectTab(tab: SettingsTab) {
        _state.update { it.copy(currentTab = tab) }
    }

    private fun onAddService(service: Service) {
        val instance = dataRepository.addConfiguredService(service.id)
        refreshServiceList()
        _state.update { it.copy(expandedServiceId = instance.instanceId) }
        checkConnection(instance.instanceId, service)
    }

    private fun onRemoveService(instanceId: String) {
        commitPendingDeletion()
        _state.update {
            it.copy(
                expandedServiceId = if (it.expandedServiceId == instanceId) null else it.expandedServiceId,
                pendingDeletion = PendingDeletion.Service(instanceId),
            )
        }
        pendingDeleteJob = viewModelScope.launch(backgroundDispatcher) {
            delay(4.seconds)
            executeDeletion(PendingDeletion.Service(instanceId))
        }
    }

    private fun onReorderServices(orderedIds: List<String>) {
        dataRepository.reorderConfiguredServices(orderedIds)
        refreshServiceList()
    }

    private fun onExpandService(instanceId: String?) {
        _state.update { it.copy(expandedServiceId = instanceId) }
        if (instanceId != null) {
            refreshInstanceModels(instanceId)
        }
    }

    private suspend fun refreshInstanceBalance(instanceId: String, service: Service) {
        val apiKey = dataRepository.getInstanceApiKey(instanceId)
        val balance = balanceClient.fetch(service, apiKey)
        _state.update { state ->
            state.copy(
                configuredServices = state.configuredServices.map { e ->
                    if (e.instanceId == instanceId) e.copy(balance = balance) else e
                }.toImmutableList(),
            )
        }
    }

    private fun refreshInstanceModels(instanceId: String) {
        val entry = _state.value.configuredServices.find { it.instanceId == instanceId } ?: return
        val models = dataRepository.getInstanceModels(instanceId, entry.service).value
        _state.update { state ->
            state.copy(
                configuredServices = state.configuredServices.map { e ->
                    if (e.instanceId == instanceId) {
                        e.copy(
                            models = models.toImmutableList(),
                            selectedModel = models.firstOrNull { it.isSelected },
                        )
                    } else {
                        e
                    }
                }.toImmutableList(),
            )
        }
    }

    private fun onChangeApiKey(instanceId: String, apiKey: String) {
        val entry = _state.value.configuredServices.find { it.instanceId == instanceId } ?: return
        dataRepository.updateInstanceApiKey(instanceId, apiKey)
        dataRepository.clearInstanceModels(instanceId, entry.service)
        _state.update { state ->
            state.copy(
                configuredServices = state.configuredServices.map { e ->
                    if (e.instanceId == instanceId) {
                        e.copy(apiKey = apiKey, connectionStatus = ConnectionStatus.Unknown)
                    } else {
                        e
                    }
                }.toImmutableList(),
            )
        }
        checkConnectionDebounced(instanceId, entry.service)
    }

    private fun onChangeBaseUrl(instanceId: String, baseUrl: String) {
        val entry = _state.value.configuredServices.find { it.instanceId == instanceId } ?: return
        dataRepository.updateInstanceBaseUrl(instanceId, baseUrl)
        dataRepository.clearInstanceModels(instanceId, entry.service)
        _state.update { state ->
            state.copy(
                configuredServices = state.configuredServices.map { e ->
                    if (e.instanceId == instanceId) {
                        e.copy(baseUrl = baseUrl, connectionStatus = ConnectionStatus.Unknown)
                    } else {
                        e
                    }
                }.toImmutableList(),
            )
        }
        checkConnectionDebounced(instanceId, entry.service)
    }

    private fun onSelectModel(instanceId: String, modelId: String) {
        val entry = _state.value.configuredServices.find { it.instanceId == instanceId } ?: return
        dataRepository.updateInstanceSelectedModel(instanceId, entry.service, modelId)
        refreshInstanceModels(instanceId)
    }

    private fun onToggleUseCustomModel(instanceId: String, useCustom: Boolean) {
        dataRepository.updateInstanceUseCustomModel(instanceId, useCustom)
        _state.update { state ->
            state.copy(
                configuredServices = state.configuredServices.map { e ->
                    if (e.instanceId != instanceId) {
                        e
                    } else {
                        e.copy(
                            useCustomModel = useCustom,
                            customModelId = dataRepository.getInstanceCustomModelId(instanceId),
                        )
                    }
                }.toImmutableList(),
            )
        }
    }

    private fun onChangeCustomModelId(instanceId: String, modelId: String) {
        dataRepository.updateInstanceCustomModelId(instanceId, modelId)
        _state.update { state ->
            state.copy(
                configuredServices = state.configuredServices.map { e ->
                    if (e.instanceId == instanceId) e.copy(customModelId = modelId) else e
                }.toImmutableList(),
            )
        }
    }

    private fun onCreateAgentProfile(name: String) {
        val profile = dataRepository.createAgentProfile(name) ?: return
        viewModelScope.launch(backgroundDispatcher) {
            dataRepository.activateAgentProfile(profile.id)
            refreshAgentProfileState()
        }
    }

    private fun onRenameAgentProfile(id: String, name: String) {
        if (dataRepository.renameAgentProfile(id, name)) refreshAgentProfileState()
    }

    private fun onDeleteAgentProfile(id: String) {
        if (!dataRepository.deleteAgentProfile(id)) return
        viewModelScope.launch(backgroundDispatcher) {
            dataRepository.connectEnabledMcpServers()
            refreshAgentProfileState()
        }
    }

    private fun onActivateAgentProfile(id: String) {
        if (id == dataRepository.getActiveAgentProfile().id) return
        viewModelScope.launch(backgroundDispatcher) {
            dataRepository.activateAgentProfile(id)
            refreshAgentProfileState()
        }
    }

    private fun onSetActiveProfileSkills(ids: Set<String>) {
        dataRepository.setActiveProfileSkillIds(ids)
        refreshAgentProfileState()
    }

    private fun onSetAgentProfileSkills(id: String, ids: Set<String>) {
        dataRepository.setAgentProfileSkillIds(id, ids)
        refreshAgentProfileState()
    }

    private fun onSaveAgentBackend(draft: AgentBackendDraft) {
        if (draft.validationError != null) return
        if (!dataRepository.setAgentProfileBackend(draft.profileId, draft.backend, draft.connection)) return
        // An empty field means "keep the stored key": the screen never reads the secret back, so it
        // has no value to send and must not wipe one.
        if (draft.secret.isNotBlank()) {
            dataRepository.setAgentBackendSecret(draft.profileId, draft.secret)
        } else {
            sandboxSecretFor(draft, sandboxHermes(potsBuildController.state.value), dataRepository.getSandboxHermesApi())
                ?.let { key -> dataRepository.setAgentBackendSecret(draft.profileId, key) }
        }
        refreshAgentProfileState()
    }

    /**
     * The sandbox's Hermes as the sheet shows it. A platform without a sandbox answers
     * [SandboxHermesState.Unavailable] — the card is not rendered there at all — and a Debian
     * without Hermes is "not installed", never a connection failure.
     */
    private fun sandboxHermes(build: PotsBuildState): SandboxHermesState = sandboxHermesState(
        state = build,
        api = dataRepository.getSandboxHermesApi(),
        available = currentPlatform is Platform.Mobile.Android,
    )

    /** The existing agent-install flow, with Hermes as its target. */
    private fun onInstallSandboxHermes() {
        potsBuildController.install(setOf(BuildAgents.HERMES))
    }

    /** Brings the gateway up; the sheet's card turns into an address once it answers. */
    private fun onStartSandboxHermes() {
        potsBuildController.startWebPanel(WebPanels.HERMES)
    }

    /**
     * Checks the backend the profile now stores, not the draft: the sheet saves first. A result is
     * a fact about this session only, and the log keeps the last few attempts so a repeated 401 is
     * visible as a pattern instead of a single unexplained line.
     */
    private fun onCheckAgentBackend(profileId: String) {
        val profile = dataRepository.getAgentProfiles().firstOrNull { it.id == profileId } ?: return
        if (profile.backend == AgentBackend.POTS) return
        val connection = profile.connection ?: return
        if (_state.value.agentBackendProbes[profileId]?.inFlight == true) return
        updateBackendProbe(profileId) { it.copy(inFlight = true) }
        viewModelScope.launch(backgroundDispatcher) {
            val result = backendProbe.probe(connection, dataRepository.getAgentBackendSecret(profileId))
            updateBackendProbe(profileId) { probe ->
                probe.copy(
                    inFlight = false,
                    result = result,
                    attempts = (probe.attempts + result).takeLast(BACKEND_PROBE_LOG_LIMIT).toImmutableList(),
                )
            }
        }
    }

    private fun updateBackendProbe(profileId: String, transform: (AgentBackendProbeUiState) -> AgentBackendProbeUiState) {
        _state.update { state ->
            val current = state.agentBackendProbes[profileId] ?: AgentBackendProbeUiState()
            state.copy(agentBackendProbes = (state.agentBackendProbes + (profileId to transform(current))).toImmutableMap())
        }
    }

    private fun refreshAgentProfileState() {
        val active = dataRepository.getActiveAgentProfile()
        val servers = dataRepository.getMcpServers()
        _state.update {
            it.copy(
                agentProfiles = dataRepository.getAgentProfiles().toImmutableList(),
                agentProfilesWithBackendSecret = dataRepository.getAgentProfiles()
                    .filter { dataRepository.getAgentBackendSecret(it.id).isNotBlank() }
                    .map { it.id }
                    .toPersistentSet(),
                activeAgentProfileId = active.id,
                activeProfileSkillIds = active.enabledSkillIds.toPersistentSet(),
                activeProfileSkillSelectionConfigured = active.skillSelectionConfigured,
                soulText = active.soulText,
                potsikLook = active.potsikLook,
                tools = dataRepository.getToolDefinitions().toImmutableList(),
                mcpServers = buildMcpServerEntries().toImmutableList(),
                localToolSelection = LocalToolSelection.effective(
                    selection = dataRepository.getLocalToolSelection(),
                ),
                isLocalToolSelectionConfigured = dataRepository.getLocalToolSelection().configured,
            )
        }
    }

    private fun onSaveSoul(text: String) {
        dataRepository.setSoulText(text)
        _state.update { it.copy(soulText = text) }
    }

    private fun onChangeAgentTuning(tuning: AgentTuning) {
        dataRepository.setAgentTuning(tuning)
        _state.update { it.copy(agentTuning = dataRepository.getAgentTuning()) }
    }

    private fun onToggleDynamicUi(enabled: Boolean) {
        dataRepository.setDynamicUiEnabled(enabled)
        _state.update { it.copy(isDynamicUiEnabled = enabled) }
    }

    /**
     * Saves the «Толпа» block. Clamped here, before the repository sees it, so the screen shows
     * exactly the values that were stored no matter which repository is behind it.
     */
    private fun onChangeCrowdSettings(settings: com.pusios.pots.crowd.CrowdSettings) {
        val clamped = settings.clamped()
        dataRepository.setCrowdSettings(clamped)
        _state.update { it.copy(crowdSettings = clamped) }
    }

    private fun onResetCrowdSubPrompt() {
        dataRepository.resetCrowdSubPrompt()
        _state.update { it.copy(crowdSettings = dataRepository.getCrowdSettings()) }
    }

    private fun onToggleCameraLocalAnalysis(enabled: Boolean) {
        dataRepository.setCameraLocalAnalysisEnabled(enabled)
        _state.update { it.copy(isCameraLocalAnalysisEnabled = enabled) }
    }

    private fun onChangeAnimatedBackground(kind: com.pusios.pots.ui.background.AnimatedBackground) {
        dataRepository.setAnimatedBackground(kind)
        _state.update { it.copy(animatedBackground = kind) }
    }

    private fun onChangeThemeMode(mode: ThemeMode) {
        dataRepository.setThemeMode(mode)
        _state.update { it.copy(themeMode = mode) }
    }

    private fun onChangeAppLanguage(language: AppLanguage) {
        dataRepository.setAppLanguage(language)
        _state.update { it.copy(appLanguage = language) }
    }

    private fun onChangePotsikLook(look: PotsikLook) {
        dataRepository.setPotsikLook(look)
        _state.update { it.copy(potsikLook = look) }
        // The desktop-pet service follows the flag: started once the write is
        // in (reconcile reads the stored look, not this parameter), stopped
        // the moment the mode goes off. A no-op everywhere but Android.
        syncDesktopPetService()
    }

    private fun onResetPotsikLook() {
        val look = PotsikLook.Default
        dataRepository.setPotsikLook(look)
        _state.update { it.copy(potsikLook = look) }
        // The reset clears the overlay mode too — take the window down with it.
        syncDesktopPetService()
    }

    private fun onToggleMemory(enabled: Boolean) {
        dataRepository.setMemoryEnabled(enabled)
        _state.update { it.copy(isMemoryEnabled = enabled) }
    }

    private fun onDeleteMemory(key: String) {
        commitPendingDeletion()
        _state.update { it.copy(pendingDeletion = PendingDeletion.Memory(key)) }
        pendingDeleteJob = viewModelScope.launch(backgroundDispatcher) {
            delay(4.seconds)
            executeDeletion(PendingDeletion.Memory(key))
        }
    }

    private fun onUpdateMemory(key: String, content: String) {
        viewModelScope.launch(backgroundDispatcher) {
            dataRepository.updateMemoryContent(key, content)
            _state.update { it.copy(memories = dataRepository.getMemories().toImmutableList()) }
        }
    }

    private fun onToggleScheduling(enabled: Boolean) {
        dataRepository.setSchedulingEnabled(enabled)
        _state.update { it.copy(isSchedulingEnabled = enabled) }
    }

    private fun onCancelTask(id: String) {
        commitPendingDeletion()
        _state.update { it.copy(pendingDeletion = PendingDeletion.Task(id)) }
        pendingDeleteJob = viewModelScope.launch(backgroundDispatcher) {
            delay(4.seconds)
            executeDeletion(PendingDeletion.Task(id))
        }
    }

    private fun onPauseTask(id: String) {
        viewModelScope.launch(backgroundDispatcher) {
            dataRepository.pauseScheduledTask(id)
            refreshScheduledTasks()
        }
    }

    private fun onResumeTask(id: String) {
        viewModelScope.launch(backgroundDispatcher) {
            dataRepository.resumeScheduledTask(id)
            refreshScheduledTasks()
        }
    }

    private fun onRunTaskNow(task: ScheduledTask) {
        viewModelScope.launch(backgroundDispatcher) {
            taskScheduler.runTaskNow(task)
            refreshScheduledTasks()
            _state.update { it.copy(heartbeatLog = dataRepository.getHeartbeatLog().toImmutableList()) }
        }
    }

    private fun onUpdateTask(task: ScheduledTask) {
        viewModelScope.launch(backgroundDispatcher) {
            dataRepository.updateScheduledTask(task)
            refreshScheduledTasks()
        }
    }

    private fun onCreateTask(
        description: String,
        prompt: String,
        trigger: TaskTrigger,
        scheduledAtEpochMs: Long,
        cron: String?,
    ) {
        viewModelScope.launch(backgroundDispatcher) {
            dataRepository.createScheduledTask(description, prompt, scheduledAtEpochMs, cron, trigger)
            refreshScheduledTasks()
        }
    }

    private suspend fun refreshScheduledTasks() {
        _state.update { it.copy(scheduledTasks = dataRepository.getScheduledTasks().toImmutableList()) }
    }

    private fun onToggleDaemon(enabled: Boolean) {
        dataRepository.setDaemonEnabled(enabled)
        if (enabled) {
            viewModelScope.launch { notificationPermissionController.requestPermission() }
            daemonController.start()
        } else {
            daemonController.stop()
        }
        _state.update { it.copy(isDaemonEnabled = enabled) }
    }

    private fun onToggleHeartbeat(enabled: Boolean) {
        dataRepository.setHeartbeatEnabled(enabled)
        _state.update { it.copy(isHeartbeatEnabled = enabled) }
    }

    private fun onChangeHeartbeatInterval(minutes: Int) {
        dataRepository.setHeartbeatIntervalMinutes(minutes)
        _state.update { it.copy(heartbeatIntervalMinutes = minutes) }
    }

    private fun onChangeHeartbeatActiveHours(start: Int, end: Int) {
        dataRepository.setHeartbeatActiveHours(start, end)
        _state.update { it.copy(heartbeatActiveHoursStart = start, heartbeatActiveHoursEnd = end) }
    }

    private fun onSaveHeartbeatPrompt(text: String) {
        dataRepository.setHeartbeatPrompt(text)
        _state.update { it.copy(heartbeatPrompt = text) }
    }

    private fun onChangeHeartbeatService(instanceId: String?) {
        dataRepository.setHeartbeatInstanceId(instanceId)
        _state.update { it.copy(heartbeatSelectedInstanceId = instanceId) }
    }

    private fun onChangeHeartbeatFallbackService(instanceId: String?) {
        dataRepository.setHeartbeatFallbackInstanceId(instanceId)
        _state.update { it.copy(heartbeatFallbackInstanceId = instanceId) }
    }

    private fun onRefreshHeartbeat() {
        if (_state.value.isRefreshingHeartbeat) return
        _state.update { it.copy(isRefreshingHeartbeat = true) }
        viewModelScope.launch(backgroundDispatcher) {
            taskScheduler.triggerHeartbeatNow()
            _state.update {
                it.copy(
                    isRefreshingHeartbeat = false,
                    heartbeatLog = dataRepository.getHeartbeatLog().toImmutableList(),
                )
            }
        }
    }

    private fun onToggleEmail(enabled: Boolean) {
        dataRepository.setEmailEnabled(enabled)
        _state.update { it.copy(isEmailEnabled = enabled) }
    }

    private fun onRemoveEmailAccount(id: String) {
        commitPendingDeletion()
        _state.update { it.copy(pendingDeletion = PendingDeletion.EmailAccount(id)) }
        pendingDeleteJob = viewModelScope.launch(backgroundDispatcher) {
            delay(4.seconds)
            executeDeletion(PendingDeletion.EmailAccount(id))
        }
    }

    private fun onChangeEmailPollInterval(minutes: Int) {
        dataRepository.setEmailPollIntervalMinutes(minutes)
        _state.update { it.copy(emailPollIntervalMinutes = minutes) }
    }

    private fun onRefreshEmailAccount(id: String) {
        if (id in _state.value.refreshingEmailAccountIds) return
        _state.update { it.copy(refreshingEmailAccountIds = (it.refreshingEmailAccountIds + id).toPersistentSet()) }
        viewModelScope.launch(backgroundDispatcher) {
            dataRepository.pollEmailAccount(id)
            _state.update {
                it.copy(
                    refreshingEmailAccountIds = (it.refreshingEmailAccountIds - id).toPersistentSet(),
                    emailSyncStates = dataRepository.getEmailSyncStates().toImmutableMap(),
                    emailPendingCount = dataRepository.getPendingEmailCount(),
                )
            }
        }
    }

    private fun onToggleSms(enabled: Boolean) {
        if (enabled && !dataRepository.hasSmsPermission()) {
            // Ask for the OS permission first; only flip the toggle on if it's granted.
            viewModelScope.launch(backgroundDispatcher) {
                val granted = dataRepository.requestSmsPermission()
                _state.update { it.copy(smsPermissionGranted = granted, isSmsEnabled = granted) }
                if (granted) {
                    dataRepository.setSmsEnabled(true)
                    // First poll seeds lastSeenId to the current inbox max, so the AI
                    // isn't drowned in historical messages on opt-in.
                    dataRepository.pollSms()
                    _state.update {
                        it.copy(
                            smsSyncState = dataRepository.getSmsSyncState(),
                            smsPendingCount = dataRepository.getPendingSmsCount(),
                        )
                    }
                }
            }
        } else {
            dataRepository.setSmsEnabled(enabled)
            _state.update { it.copy(isSmsEnabled = enabled) }
        }
    }

    private fun onChangeSmsPollInterval(minutes: Int) {
        dataRepository.setSmsPollIntervalMinutes(minutes)
        _state.update { it.copy(smsPollIntervalMinutes = minutes) }
    }

    private fun onRefreshSms() {
        if (_state.value.isRefreshingSms) return
        _state.update { it.copy(isRefreshingSms = true) }
        viewModelScope.launch(backgroundDispatcher) {
            dataRepository.pollSms()
            _state.update {
                it.copy(
                    isRefreshingSms = false,
                    smsSyncState = dataRepository.getSmsSyncState(),
                    smsPendingCount = dataRepository.getPendingSmsCount(),
                    smsPermissionGranted = dataRepository.hasSmsPermission(),
                )
            }
        }
    }

    private fun onToggleSmsSend(enabled: Boolean) {
        if (enabled && !dataRepository.hasSmsSendPermission()) {
            viewModelScope.launch(backgroundDispatcher) {
                val granted = dataRepository.requestSmsSendPermission()
                _state.update { it.copy(smsSendPermissionGranted = granted, isSmsSendEnabled = granted) }
                if (granted) dataRepository.setSmsSendEnabled(true)
            }
        } else {
            dataRepository.setSmsSendEnabled(enabled)
            _state.update { it.copy(isSmsSendEnabled = enabled) }
        }
    }

    private fun onToggleNotifications(enabled: Boolean) {
        // Listener access is granted via system Settings, not a runtime permission
        // dialog. Set the toggle, then if access is missing, deep-link the user out
        // so they can enable Pots there. The toggle reflects the user's *intent*; the
        // listener still drops everything until access is granted.
        dataRepository.setNotificationsEnabled(enabled)
        _state.update {
            it.copy(
                isNotificationsEnabled = enabled,
                notificationListenerAccessGranted = dataRepository.isNotificationListenerAccessGranted(),
            )
        }
        if (enabled && !dataRepository.isNotificationListenerAccessGranted()) {
            dataRepository.openNotificationListenerSettings()
        }
    }

    private fun onOpenNotificationListenerSettings() {
        dataRepository.openNotificationListenerSettings()
    }

    private fun onOpenAppPermissionSettings() {
        localNetworkPermissionController.openAppSettings()
    }

    /**
     * Called when the app resumes while a connection sits in the local-network-denied state.
     * Re-validates only if the permission is now granted — never re-prompts, so a user who
     * denied and stayed on the screen isn't nagged with another dialog.
     */
    private fun onRecheckLocalNetworkPermission(instanceId: String) {
        if (!localNetworkPermissionController.hasPermission()) return
        val instance = dataRepository.getConfiguredServiceInstances().firstOrNull { it.instanceId == instanceId } ?: return
        validateConnectionWithStatus(instanceId, Service.fromId(instance.serviceId) ?: return)
    }

    private fun onClearPendingNotifications() {
        viewModelScope.launch(backgroundDispatcher) {
            dataRepository.clearPendingNotifications()
            _state.update { it.copy(notificationPendingCount = 0) }
        }
    }

    private fun onDownloadLocalModel(model: LocalModel) {
        if (_state.value.localImportingFileName != null) return
        dataRepository.startLocalModelDownload(model)
    }

    private fun onCancelLocalModelDownload() {
        dataRepository.cancelLocalModelDownload()
    }

    private fun onImportLocalModel(file: PlatformFile) {
        if (_state.value.localDownloadingModelId != null || _state.value.localImportingFileName != null) return
        viewModelScope.launch(backgroundDispatcher) {
            when (val result = dataRepository.importLocalModel(file)) {
                is ModelImportResult.Success -> {
                    // Auto-select the imported model on every LiteRT instance.
                    _state.value.configuredServices
                        .filter { it.service.isOnDevice }
                        .forEach { entry ->
                            dataRepository.updateInstanceSelectedModel(
                                entry.instanceId,
                                entry.service,
                                result.modelId,
                            )
                        }
                    refreshLocalModelsAfterChange()
                }

                is ModelImportResult.Failure -> {
                    // importError flow already updated by the engine
                    _state.update { it.copy(localFreeSpaceBytes = dataRepository.getLocalFreeSpaceBytes()) }
                }
            }
        }
    }

    private fun onCancelLocalModelImport() {
        dataRepository.cancelLocalModelImport()
    }

    private fun onChangeModelContextTokens(modelId: String, contextTokens: Int) {
        if (_state.value.modelContextTokens[modelId] == contextTokens) return
        dataRepository.setModelContextTokens(modelId, contextTokens)
        _state.update {
            it.copy(modelContextTokens = it.modelContextTokens.toMutableMap().apply { put(modelId, contextTokens) }.toImmutableMap())
        }
        // Release engine so the next message re-initializes with the new context size
        viewModelScope.launch(backgroundDispatcher) {
            dataRepository.releaseLocalEngine()
        }
    }

    private fun buildModelContextTokensMap(): ImmutableMap<String, Int> {
        val models = dataRepository.getLocalAvailableModels() + dataRepository.getLocalImportedModels()
        return models.associate { model ->
            val stored = dataRepository.getModelContextTokens(model.id)
            model.id to if (stored > 0) stored else model.defaultContextTokens
        }.toImmutableMap()
    }

    private fun onDeleteLocalModel(modelId: String) {
        viewModelScope.launch(backgroundDispatcher) {
            dataRepository.deleteLocalModel(modelId)
            refreshLocalModelsAfterChange()
        }
    }

    private fun onChangeUiScale(scale: Float) {
        dataRepository.setUiScale(scale)
        _state.update { it.copy(uiScale = scale) }
    }

    private fun onChangeTtsEngine(engine: com.pusios.pots.data.TtsEngine) {
        dataRepository.setTtsEngine(engine)
        _state.update { it.copy(ttsEngine = engine) }
    }

    private fun onChangeTtsSystemVoice(voiceName: String) {
        dataRepository.setTtsSystemVoice(voiceName)
        _state.update { it.copy(ttsSystemVoice = voiceName) }
    }

    private fun onChangeTtsPiperVoice(voiceId: String) {
        dataRepository.setTtsPiperVoice(voiceId)
        _state.update { it.copy(ttsPiperVoice = voiceId) }
    }

    private fun onChangeTtsRate(rate: Float) {
        dataRepository.setTtsRate(rate)
        _state.update { it.copy(ttsRate = dataRepository.getTtsRate()) }
    }

    private fun onChangeTtsPitch(pitch: Float) {
        dataRepository.setTtsPitch(pitch)
        _state.update { it.copy(ttsPitch = dataRepository.getTtsPitch()) }
    }

    private fun onChangeSttEngine(engine: com.pusios.pots.data.SttEngine) {
        dataRepository.setSttEngine(engine)
        _state.update { it.copy(sttEngine = engine) }
    }

    private fun onChangeSttVoskModel(modelId: String) {
        dataRepository.setSttVoskModel(modelId)
        _state.update { it.copy(sttVoskModel = modelId) }
    }

    private fun onChangeSttNeuralModel(modelId: String) {
        dataRepository.setSttNeuralModel(modelId)
        _state.update { it.copy(sttNeuralModel = modelId) }
    }

    private fun onTestPiperVoice() {
        if (_state.value.isTestingPiperVoice) return
        _state.update { it.copy(isTestingPiperVoice = true) }
        viewModelScope.launch(backgroundDispatcher) {
            val voiceId = dataRepository.getTtsPiperVoice().ifEmpty { DEFAULT_PIPER_VOICE_ID }
            testPiperVoice(voiceId, PIPER_TEST_PHRASE)
            _state.update { it.copy(isTestingPiperVoice = false) }
        }
    }

    // ---- Cloud TTS (Озвучивание → Облачный) ----
    //
    // Catalogs are fetched only when the user presses a load button — the
    // settings screen never touches the TTS provider on its own. The chosen
    // model/voice are persisted; the lists are transient.

    private fun cloudTtsChoices(): List<MediaServiceChoice> = ttsServiceChoices(
        instances = dataRepository.getConfiguredServiceInstances(),
        apiKeyFor = { dataRepository.getInstanceApiKey(it) },
    )

    /** The TTS-capable configured instances and the effective provider id (saved while valid, else first). */
    private fun cloudTtsProviderState(): Pair<List<CloudTtsProviderOption>, String> {
        val choices = cloudTtsChoices()
        val providers = choices.map { CloudTtsProviderOption(it.instanceId, it.service.displayName) }
        val effectiveId = pickTtsService(choices, dataRepository.getTtsCloudServiceInstanceId())?.instanceId.orEmpty()
        return providers to effectiveId
    }

    /** Switches the Cloud TTS card to [providerId] and forgets the previous provider's transient catalog. */
    private fun SettingsUiState.withCloudTtsProvider(providerId: String): SettingsUiState = copy(
        ttsCloudProviderId = providerId,
        ttsCloudModels = persistentListOf(),
        ttsCloudModelsLoaded = false,
        ttsCloudModelsError = false,
        ttsCloudModel = "",
        ttsCloudVoices = persistentListOf(),
        ttsCloudVoicesLoaded = false,
        ttsCloudVoicesError = false,
        ttsCloudVoice = "",
        cloudTtsTestError = false,
    )

    private fun onChangeTtsCloudProvider(instanceId: String) {
        dataRepository.setTtsCloudServiceInstanceId(instanceId)
        dataRepository.setTtsCloudModel("")
        dataRepository.setTtsCloudVoice("")
        _state.update { it.withCloudTtsProvider(instanceId) }
    }

    private fun onLoadCloudTtsModels() {
        if (_state.value.isLoadingCloudTtsModels) return
        val choice = pickTtsService(cloudTtsChoices(), _state.value.ttsCloudProviderId) ?: return
        _state.update {
            it.copy(
                isLoadingCloudTtsModels = true,
                ttsCloudModelsError = false,
                ttsCloudModelsLoaded = false,
            )
        }
        viewModelScope.launch(backgroundDispatcher) {
            try {
                val provider = cloudTtsProviderFor(choice.service) ?: error("no media provider for ${choice.service.id}")
                val models = cloudTtsModels(provider.listModels(choice.apiKey))
                val savedModel = dataRepository.getTtsCloudModel()
                val selected = resolveCloudTtsModel(models, savedModel).orEmpty()
                dataRepository.setTtsCloudModel(selected)
                val modelChanged = selected != savedModel
                if (modelChanged) dataRepository.setTtsCloudVoice("")
                _state.update { state ->
                    state.copy(
                        isLoadingCloudTtsModels = false,
                        ttsCloudModelsError = false,
                        ttsCloudModelsLoaded = true,
                        ttsCloudModels = models.map { it.id }.toImmutableList(),
                        ttsCloudModel = selected,
                        ttsCloudVoices = if (modelChanged) persistentListOf() else state.ttsCloudVoices,
                        ttsCloudVoicesLoaded = if (modelChanged) false else state.ttsCloudVoicesLoaded,
                        ttsCloudVoicesError = if (modelChanged) false else state.ttsCloudVoicesError,
                        ttsCloudVoice = if (modelChanged) "" else state.ttsCloudVoice,
                        cloudTtsTestError = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MediaLog.w("Cloud TTS models load failed: ${e.message}")
                _state.update {
                    it.copy(isLoadingCloudTtsModels = false, ttsCloudModelsError = true, ttsCloudModelsLoaded = false)
                }
            }
        }
    }

    private fun onChangeTtsCloudModel(model: String) {
        if (_state.value.ttsCloudModel == model) return
        dataRepository.setTtsCloudModel(model)
        dataRepository.setTtsCloudVoice("")
        _state.update {
            it.copy(
                ttsCloudModel = model,
                ttsCloudVoices = persistentListOf(),
                ttsCloudVoicesLoaded = false,
                ttsCloudVoicesError = false,
                ttsCloudVoice = "",
                cloudTtsTestError = false,
            )
        }
    }

    private fun onLoadCloudTtsVoices() {
        if (_state.value.isLoadingCloudTtsVoices) return
        val choice = pickTtsService(cloudTtsChoices(), _state.value.ttsCloudProviderId) ?: return
        val modelId = _state.value.ttsCloudModel
        if (modelId.isBlank()) return
        _state.update {
            it.copy(
                isLoadingCloudTtsVoices = true,
                ttsCloudVoicesError = false,
                ttsCloudVoicesLoaded = false,
            )
        }
        viewModelScope.launch(backgroundDispatcher) {
            try {
                val provider = cloudTtsProviderFor(choice.service) ?: error("no media provider for ${choice.service.id}")
                // Fresh catalog every time: the provider evolves, and the button is the user's reload.
                val catalog = provider.listModels(choice.apiKey)
                val model = catalog.firstOrNull { it.id == modelId }
                val voices = model?.cloudTtsVoiceOptions().orEmpty()
                val savedVoice = dataRepository.getTtsCloudVoice()
                val selected = model?.let { resolveCloudTtsVoice(it, savedVoice) }.orEmpty()
                dataRepository.setTtsCloudVoice(selected)
                _state.update {
                    it.copy(
                        isLoadingCloudTtsVoices = false,
                        ttsCloudVoicesLoaded = true,
                        ttsCloudVoicesError = false,
                        ttsCloudVoices = voices.toImmutableList(),
                        ttsCloudVoice = selected,
                        cloudTtsTestError = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MediaLog.w("Cloud TTS voices load failed: ${e.message}")
                _state.update {
                    it.copy(isLoadingCloudTtsVoices = false, ttsCloudVoicesError = true, ttsCloudVoicesLoaded = false)
                }
            }
        }
    }

    private fun onChangeTtsCloudVoice(voice: String) {
        dataRepository.setTtsCloudVoice(voice)
        _state.update { it.copy(ttsCloudVoice = voice, cloudTtsTestError = false) }
    }

    /**
     * Speaks the test phrase through the selected cloud model/voice. A paid
     * request, so it runs only on the user's press; the outcome lands in the
     * state as testing/error.
     */
    private fun onTestCloudTtsVoice() {
        if (_state.value.isTestingCloudVoice) return
        if (dataRepository.getTtsCloudModel().isBlank() || dataRepository.getTtsCloudVoice().isBlank()) return
        _state.update { it.copy(isTestingCloudVoice = true, cloudTtsTestError = false) }
        viewModelScope.launch(backgroundDispatcher) {
            val engine = CloudTextToSpeech(
                settingsSnapshot = { dataRepository.cloudTtsSettings() },
                providerFor = cloudTtsProviderFor,
                audioEngineFactory = cloudTtsAudioEngineFactory,
            )
            val ok = try {
                engine.speak(CLOUD_TTS_TEST_PHRASE)
            } catch (e: CancellationException) {
                engine.close()
                throw e
            } catch (e: Exception) {
                MediaLog.w("Cloud TTS test voice failed: ${e.message}")
                false
            }
            engine.close()
            _state.update { it.copy(isTestingCloudVoice = false, cloudTtsTestError = !ok) }
        }
    }

    private fun onExportSettings(sections: Set<ImportSection>): String = dataRepository.exportSettingsToJson(sections)

    private fun onPrepareExport(): Map<ImportSection, String?> = dataRepository.getExportPreview()

    private fun onImportSettings(bytes: ByteArray, sections: Set<ImportSection>, replace: Boolean): ImportResult = try {
        val currentTab = _state.value.currentTab
        val errors = dataRepository.importSettingsFromJson(bytes.decodeToString(), sections, replace)
        // Import writes conversations to settings, but the chat list reads them from
        // ConversationStorage's in-memory flow — refresh it so imported chats appear
        // without an app restart.
        dataRepository.loadConversations()
        _state.value = buildFullState().copy(currentTab = currentTab)
        checkAllConnections()
        connectEnabledMcpServers()
        if (errors == 0) ImportResult.Success else ImportResult.PartialSuccess(errors)
    } catch (_: Exception) {
        ImportResult.Failure
    }

    /**
     * Turns a built-in tool on or off for the on-device model.
     *
     * The first change materialises the effective selection (defaults plus whatever is
     * enabled) into an explicit one, so the user can widen the set beyond the defaults.
     */
    private fun onToggleLocalTool(toolId: String, enabled: Boolean) {
        val current = effectiveLocalToolSelection()
        val toolIds = current.toolIds.toMutableSet()
        if (enabled) toolIds += toolId else toolIds -= toolId
        persistLocalToolSelection(toolIds.toList(), current.mcpServerIds)
    }

    /** Turns an MCP server's tools on or off for the on-device model. */
    private fun onToggleLocalMcpServer(serverId: String, enabled: Boolean) {
        val current = effectiveLocalToolSelection()
        val serverIds = current.mcpServerIds.toMutableSet()
        if (enabled) serverIds += serverId else serverIds -= serverId
        persistLocalToolSelection(current.toolIds, serverIds.toList())
    }

    /** Drops the explicit selection and goes back to the built-in defaults. */
    private fun onResetLocalToolSelection() {
        dataRepository.setLocalToolSelection(LocalToolSelection())
        refreshLocalToolSelectionState()
    }

    /** Re-reads the selection and pushes it into the UI state. */
    private fun refreshLocalToolSelectionState() {
        val stored = dataRepository.getLocalToolSelection()
        val effective = LocalToolSelection.effective(
            selection = stored,
        )
        _state.update { state ->
            state.copy(
                localToolSelection = effective,
                isLocalToolSelectionConfigured = stored.configured,
            )
        }
    }

    /** The selection currently in force, with the defaults already resolved in. */
    private fun effectiveLocalToolSelection(): LocalToolSelection = LocalToolSelection.effective(
        selection = dataRepository.getLocalToolSelection(),
    )

    private fun persistLocalToolSelection(toolIds: List<String>, mcpServerIds: List<String>) {
        dataRepository.setLocalToolSelection(
            LocalToolSelection(
                configured = true,
                toolIds = toolIds,
                mcpServerIds = mcpServerIds,
            ),
        )
        refreshLocalToolSelectionState()
    }

    private fun onToggleTool(toolId: String, enabled: Boolean) {
        dataRepository.setToolEnabled(toolId, enabled)
        _state.update { state ->
            state.copy(
                tools = state.tools.map { tool ->
                    if (tool.id == toolId) tool.copy(isEnabled = enabled) else tool
                }.toImmutableList(),
                mcpServers = state.mcpServers.map { server ->
                    server.copy(
                        tools = server.tools.map { tool ->
                            if (tool.id == toolId) tool.copy(isEnabled = enabled) else tool
                        }.toImmutableList(),
                    )
                }.toImmutableList(),
            )
        }
    }

    // MCP server management
    private fun buildMcpServerEntries(): List<McpServerUiState> {
        val statuses = dataRepository.getMcpServerStatuses()
        return dataRepository.getMcpServers().map { config ->
            mcpServerUiState(
                config = config,
                status = statuses[config.id],
                tools = dataRepository.getMcpToolsForServer(config.id),
                hasStoredToken = dataRepository.hasMcpToken(config.id),
                pendingAuthorizationUrl = dataRepository.getMcpPendingAuthorizationUrl(config.id),
            )
        }
    }

    /**
     * Rebuilds every card from the manager's status. Nothing local is carried over on purpose: a
     * "connecting" flag remembered here outlived the answer that had already arrived and left the
     * card stuck on "connecting" — the sign-in button then never appeared, which is the defect the
     * owner reported. The manager publishes "connecting" itself while it works, so the card still
     * shows it.
     */
    private fun refreshMcpServers() {
        _state.update { current ->
            current.copy(mcpServers = buildMcpServerEntries().toImmutableList())
        }
    }

    private fun onAddMcpServer(name: String, url: String, headers: Map<String, String>) {
        viewModelScope.launch(backgroundDispatcher) {
            val config = dataRepository.addMcpServer(name, url, headers)
            refreshMcpServers()
            connectMcpServerWithStatus(config.id)
        }
        _state.update { it.copy(showAddMcpServerDialog = false) }
    }

    private fun onRemoveMcpServer(serverId: String) {
        commitPendingDeletion()
        _state.update { it.copy(pendingDeletion = PendingDeletion.McpServer(serverId)) }
        pendingDeleteJob = viewModelScope.launch(backgroundDispatcher) {
            delay(4.seconds)
            executeDeletion(PendingDeletion.McpServer(serverId))
        }
    }

    private fun onToggleMcpServer(serverId: String, enabled: Boolean) {
        viewModelScope.launch(backgroundDispatcher) {
            dataRepository.setMcpServerEnabled(serverId, enabled)
            refreshMcpServers()
            if (enabled) connectMcpServerWithStatus(serverId)
        }
    }

    private fun onRefreshMcpServer(serverId: String) {
        viewModelScope.launch(backgroundDispatcher) {
            connectMcpServerWithStatus(serverId)
        }
    }

    private fun onShowAddMcpServerDialog(show: Boolean) {
        _state.update { it.copy(showAddMcpServerDialog = show) }
    }

    private fun onAddPopularMcpServer(server: PopularMcpServer) {
        onAddMcpServer(server.name, server.url, server.headers)
    }

    // Skills ---------------------------------------------------------------

    private fun refreshSkills() {
        _state.update { it.copy(skills = dataRepository.getInstalledSkills().toImmutableList()) }
    }

    private fun onUninstallSkill(id: String) {
        commitPendingDeletion()
        _state.update { it.copy(pendingDeletion = PendingDeletion.Skill(id)) }
        pendingDeleteJob = viewModelScope.launch(backgroundDispatcher) {
            delay(4.seconds)
            executeDeletion(PendingDeletion.Skill(id))
        }
    }

    private fun onShowAddSkillDialog(show: Boolean) {
        _state.update {
            it.copy(
                showAddSkillDialog = show,
                skillInstallError = null,
                // Lazily fetch the marketplaces the first time the dialog opens.
                browseSkillsFailed = if (show) it.browseSkillsFailed else false,
            )
        }
        if (show && _state.value.browsableSkills.isEmpty() && !_state.value.isBrowsingSkills) {
            browseSkillMarketplaces()
        }
    }

    private fun browseSkillMarketplaces() {
        _state.update { it.copy(isBrowsingSkills = true, browseSkillsFailed = false) }
        viewModelScope.launch(backgroundDispatcher) {
            val result = dataRepository.browseSkillMarketplaces()
            _state.update { state ->
                state.copy(
                    isBrowsingSkills = false,
                    browsableSkills = result.getOrNull().orEmpty().toImmutableList(),
                    browseSkillsFailed = result.isFailure,
                )
            }
        }
    }

    private fun onInstallGitHubSkill(input: String) {
        val source = parseGitHubSkillUrl(input)
        if (source == null) {
            viewModelScope.launch(backgroundDispatcher) {
                _state.update { it.copy(skillInstallError = getString(Res.string.error_unrecognized_github_repo)) }
            }
            return
        }
        runSkillInstall { dataRepository.installGitHubSkill(source.owner, source.repo, source.ref, source.path) }
    }

    private fun onInstallBrowsedSkill(entry: com.pusios.pots.skills.RegistrySkillEntry) {
        runSkillInstall { dataRepository.installBrowsedSkill(entry) }
    }

    private inline fun runSkillInstall(crossinline install: suspend () -> Result<com.pusios.pots.skills.SkillManifest>) {
        _state.update { it.copy(isInstallingSkill = true, skillInstallError = null) }
        viewModelScope.launch(backgroundDispatcher) {
            val result = install()
            result.fold(
                onSuccess = {
                    refreshSkills()
                    _state.update { it.copy(isInstallingSkill = false, showAddSkillDialog = false) }
                },
                onFailure = { error ->
                    val message = error.message ?: getString(Res.string.error_unknown)
                    _state.update {
                        it.copy(
                            isInstallingSkill = false,
                            skillInstallError = message,
                        )
                    }
                },
            )
        }
    }

    private suspend fun connectMcpServerWithStatus(serverId: String) {
        updateMcpConnectionStatus(serverId, McpConnectionStatus.Connecting)
        dataRepository.connectMcpServer(serverId)
        // Whatever the outcome, the manager has already written the real state (Connected,
        // NeedsAuth, Failed) — read it back instead of guessing from a boolean.
        refreshMcpServers()
    }

    private fun updateMcpConnectionStatus(serverId: String, status: McpConnectionStatus) {
        _state.update { state ->
            state.copy(
                mcpServers = state.mcpServers.map { entry ->
                    if (entry.id == serverId) entry.copy(connectionStatus = status) else entry
                }.toImmutableList(),
            )
        }
    }

    /**
     * Starts the browser sign-in. The redirect is awaited by the manager, which stores the token
     * and reconnects on its own; the status flow then flips this entry to Connected.
     */
    private fun onAuthorizeMcpServer(serverId: String) {
        viewModelScope.launch(backgroundDispatcher) {
            updateMcpConnectionStatus(serverId, McpConnectionStatus.Connecting)
            dataRepository.authorizeMcpServer(serverId)
            refreshMcpServers()
        }
    }

    private fun onSetMcpManualToken(serverId: String, token: String) {
        if (token.isBlank()) return
        viewModelScope.launch(backgroundDispatcher) {
            updateMcpConnectionStatus(serverId, McpConnectionStatus.Connecting)
            dataRepository.setMcpManualToken(serverId, token.trim())
            refreshMcpServers()
        }
    }

    private fun onSignOutMcpServer(serverId: String) {
        viewModelScope.launch(backgroundDispatcher) {
            dataRepository.clearMcpToken(serverId)
            refreshMcpServers()
        }
    }

    private fun onRespondMcpConfirmation(allowed: Boolean) {
        val request = _state.value.mcpPendingConfirm ?: return
        _state.update { it.copy(mcpPendingConfirm = null) }
        dataRepository.respondMcpConfirmation(request.id, allowed)
    }

    private fun connectEnabledMcpServers() {
        val enabledServers = _state.value.mcpServers.filter { it.isEnabled && it.connectionStatus != McpConnectionStatus.Connected }
        for (server in enabledServers) {
            viewModelScope.launch(backgroundDispatcher) {
                connectMcpServerWithStatus(server.id)
            }
        }
    }

    private fun commitPendingDeletion() {
        pendingDeleteJob?.cancel()
        pendingDeleteJob = null
        val deletion = _state.value.pendingDeletion ?: return
        _state.update { it.copy(pendingDeletion = null) }
        viewModelScope.launch(backgroundDispatcher) {
            executeDeletion(deletion)
        }
    }

    private suspend fun executeDeletion(deletion: PendingDeletion) {
        when (deletion) {
            is PendingDeletion.Memory -> {
                dataRepository.deleteMemory(deletion.key)
                _state.update { it.copy(memories = dataRepository.getMemories().toImmutableList()) }
            }

            is PendingDeletion.Task -> {
                dataRepository.cancelScheduledTask(deletion.id)
                _state.update { it.copy(scheduledTasks = dataRepository.getScheduledTasks().toImmutableList()) }
            }

            is PendingDeletion.EmailAccount -> {
                dataRepository.removeEmailAccount(deletion.id)
                _state.update {
                    it.copy(
                        emailAccounts = dataRepository.getEmailAccounts().toImmutableList(),
                        emailSyncStates = dataRepository.getEmailSyncStates().toImmutableMap(),
                        emailPendingCount = dataRepository.getPendingEmailCount(),
                    )
                }
            }

            is PendingDeletion.Service -> {
                val service = _state.value.configuredServices.find { it.instanceId == deletion.instanceId }?.service
                dataRepository.removeConfiguredService(deletion.instanceId)
                // If removing the last on-device service, delete all downloaded models
                if (service?.isOnDevice == true) {
                    val hasOtherOnDevice = dataRepository.getConfiguredServiceInstances().any {
                        Service.fromId(it.serviceId)?.isOnDevice == true
                    }
                    if (!hasOtherOnDevice) {
                        dataRepository.getLocalDownloadedModels().forEach {
                            dataRepository.deleteLocalModel(it.id)
                        }
                        _state.update { it.copy(localFreeSpaceBytes = dataRepository.getLocalFreeSpaceBytes()) }
                    }
                }
                refreshServiceList()
            }

            is PendingDeletion.McpServer -> {
                dataRepository.removeMcpServer(deletion.serverId)
                refreshMcpServers()
            }

            is PendingDeletion.Skill -> {
                dataRepository.uninstallSkill(deletion.id)
                refreshSkills()
            }
        }
        // Guard against a stale async deletion clobbering a newer pending one from a rapid second Remove click.
        _state.update { state ->
            if (state.pendingDeletion == deletion) state.copy(pendingDeletion = null) else state
        }
    }

    private fun onUndoDelete() {
        pendingDeleteJob?.cancel()
        pendingDeleteJob = null
        _state.update { it.copy(pendingDeletion = null) }
    }

    override fun onCleared() {
        pendingDeleteJob?.cancel()
        pendingDeleteJob = null
        val deletion = _state.value.pendingDeletion ?: run {
            super.onCleared()
            return
        }
        _state.update { it.copy(pendingDeletion = null) }
        CoroutineScope(backgroundDispatcher).launch {
            executeDeletion(deletion)
        }
        super.onCleared()
    }

    private fun checkAllConnections() {
        for (entry in _state.value.configuredServices) {
            checkConnection(entry.instanceId, entry.service)
        }
    }

    private fun checkConnectionDebounced(instanceId: String, service: Service) {
        connectionCheckJobs[instanceId]?.cancel()
        connectionCheckJobs[instanceId] = viewModelScope.launch {
            delay(800.milliseconds)
            checkConnection(instanceId, service)
        }
    }

    private fun checkConnection(instanceId: String, service: Service) {
        if (service.isOnDevice) {
            validateConnectionWithStatus(instanceId, service)
            return
        }
        if (service.requiresApiKey && dataRepository.getInstanceApiKey(instanceId).isBlank()) {
            updateConnectionStatus(instanceId, ConnectionStatus.Unknown)
            return
        }
        validateConnectionWithStatus(instanceId, service)
    }

    private fun updateConnectionStatus(instanceId: String, status: ConnectionStatus) {
        _state.update { state ->
            state.copy(
                configuredServices = state.configuredServices.map { entry ->
                    if (entry.instanceId == instanceId) {
                        entry.copy(connectionStatus = status)
                    } else {
                        entry
                    }
                }.toImmutableList(),
            )
        }
    }

    private fun validateConnectionWithStatus(instanceId: String, service: Service) {
        updateConnectionStatus(instanceId, ConnectionStatus.Checking)
        viewModelScope.launch(backgroundDispatcher) {
            // Android 17+ blocks LAN traffic without the local network permission, so ask
            // before probing — otherwise the check fails with a misleading connection error.
            val baseUrl = dataRepository.getInstanceBaseUrl(instanceId, service)
            if (isLocalNetworkUrl(baseUrl) && !localNetworkPermissionController.requestPermission()) {
                updateConnectionStatus(instanceId, ConnectionStatus.ErrorLocalNetworkDenied)
                return@launch
            }
            try {
                dataRepository.validateConnection(service, instanceId)
                if (service.isOnDevice && dataRepository.getLocalDownloadedModels().isEmpty()) {
                    updateConnectionStatus(instanceId, ConnectionStatus.Unknown)
                } else {
                    updateConnectionStatus(instanceId, ConnectionStatus.Connected)
                }
                refreshInstanceModels(instanceId)
                refreshInstanceBalance(instanceId, service)
            } catch (e: Exception) {
                val status = when (e) {
                    is OpenAICompatibleInvalidApiKeyException, is GeminiInvalidApiKeyException, is AnthropicInvalidApiKeyException ->
                        ConnectionStatus.ErrorInvalidKey

                    is OpenAICompatibleQuotaExhaustedException, is AnthropicInsufficientCreditsException ->
                        ConnectionStatus.ErrorQuotaExhausted

                    is OpenAICompatibleRateLimitExceededException, is GeminiRateLimitExceededException, is AnthropicRateLimitExceededException ->
                        ConnectionStatus.ErrorRateLimited

                    is AnthropicOverloadedException ->
                        ConnectionStatus.Error

                    is OpenAICompatibleConnectionException ->
                        ConnectionStatus.ErrorConnectionFailed

                    else -> ConnectionStatus.Error
                }
                updateConnectionStatus(instanceId, status)
            }
        }
    }

    private companion object {
        /** The diagnostics block shows the last few attempts, not an unbounded log. */
        const val BACKEND_PROBE_LOG_LIMIT = 5
    }
}
