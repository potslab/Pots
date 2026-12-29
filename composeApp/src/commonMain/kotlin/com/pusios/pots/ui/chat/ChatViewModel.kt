package com.pusios.pots.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pusios.pots.adb.AdbGate
import com.pusios.pots.camera.CameraCaptureResult
import com.pusios.pots.camera.CameraDeadline
import com.pusios.pots.camera.CameraFrame
import com.pusios.pots.camera.CameraFramePolicy
import com.pusios.pots.camera.HandsFreeCameraController
import com.pusios.pots.data.AgentBackend
import com.pusios.pots.data.Attachment
import com.pusios.pots.data.Conversation
import com.pusios.pots.data.DataRepository
import com.pusios.pots.data.ScheduledTask
import com.pusios.pots.data.Service
import com.pusios.pots.data.ServiceEntry
import com.pusios.pots.data.TaskScheduler
import com.pusios.pots.data.TaskStore
import com.pusios.pots.data.TaskTrigger
import com.pusios.pots.data.UiSubmission
import com.pusios.pots.data.getAvailableServiceEntries
import com.pusios.pots.data.isSupported
import com.pusios.pots.data.miniAppTaskPrefix
import com.pusios.pots.data.miniapp.MiniAppDraft
import com.pusios.pots.data.miniapp.MiniAppRepository
import com.pusios.pots.data.miniapp.MiniAppScreen
import com.pusios.pots.data.miniapp.MiniAppSummary
import com.pusios.pots.getBackgroundDispatcher
import com.pusios.pots.network.AnthropicInsufficientCreditsException
import com.pusios.pots.network.AnthropicInvalidApiKeyException
import com.pusios.pots.network.GeminiInvalidApiKeyException
import com.pusios.pots.network.OpenAICompatibleInvalidApiKeyException
import com.pusios.pots.network.OpenAICompatibleQuotaExhaustedException
import com.pusios.pots.network.ProviderBalanceClient
import com.pusios.pots.network.UiError
import com.pusios.pots.network.shouldShowFreeProviderSuggestions
import com.pusios.pots.network.toUiError
import com.pusios.pots.tools.AppPermission
import com.pusios.pots.tools.PermissionController
import com.pusios.pots.tools.isLocalNetworkUrl
import com.pusios.pots.ui.markdown.PotsUiBlock
import com.pusios.pots.ui.markdown.PotsUiError
import com.pusios.pots.ui.markdown.parseMarkdown
import com.pusios.pots.ui.potsik.PotsikLook
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.extension
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.jetbrains.compose.resources.getString
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.conversation_untitled
import pots.composeapp.generated.resources.error_local_network_permission
import pots.composeapp.generated.resources.error_unsupported_file_type
import pots.composeapp.generated.resources.hands_free_camera_sent_without_frame
import pots.composeapp.generated.resources.litert_no_model_warning
import pots.composeapp.generated.resources.mini_app_nothing_to_save
import pots.composeapp.generated.resources.mini_app_saved
import pots.composeapp.generated.resources.mini_app_saved_not_verified_offline
import pots.composeapp.generated.resources.onboarding_error_empty_key
import pots.composeapp.generated.resources.onboarding_error_invalid_key
import pots.composeapp.generated.resources.onboarding_error_network
import pots.composeapp.generated.resources.onboarding_error_no_balance
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Every distinct pots-ui screen a chat history produced, in order of first
 * appearance. Shared by the save flow (which persists them) and the save
 * dialog (which previews how many screens the app will keep).
 */
@OptIn(ExperimentalUuidApi::class, kotlin.time.ExperimentalTime::class)
internal fun distinctMiniAppScreens(history: List<History>): List<MiniAppScreen> {
    val result = mutableListOf<MiniAppScreen>()
    val now = Clock.System.now().toEpochMilliseconds()
    for (message in history) {
        if (message.role != History.Role.ASSISTANT || message.isThinking || message.content.isEmpty()) continue
        val blocks = parseMarkdown(message.content).blocks.filterIsInstance<PotsUiBlock>()
        for (block in blocks) {
            if (result.any { it.potsUiJson == block.rawJson }) continue
            result += MiniAppScreen(
                id = Uuid.random().toString(),
                title = "Screen ${result.size + 1}",
                potsUiJson = block.rawJson,
                createdAt = now,
            )
        }
    }
    return result
}

@OptIn(ExperimentalUuidApi::class, kotlin.time.ExperimentalTime::class)
class ChatViewModel(
    private val dataRepository: DataRepository,
    private val taskScheduler: TaskScheduler,
    private val backgroundDispatcher: CoroutineContext = getBackgroundDispatcher(),
    private val localNetworkPermissionController: PermissionController = PermissionController(AppPermission.LOCAL_NETWORK),
    private val miniAppRepository: MiniAppRepository? = null,
    private val taskStore: TaskStore? = null,
    private val balanceClient: ProviderBalanceClient = ProviderBalanceClient(),
    // Live camera of the Hands-Free mode: when the user switched it on, every sent request
    // carries a fresh frame within ~1.2 s; a failure never blocks the send.
    private val cameraController: HandsFreeCameraController? = null,
    // Android-only per-action confirmation gate for the ADB tools; null on desktop and previews,
    // where no ADB dialog is ever shown.
    private val adbGate: AdbGate? = null,
    // Wall clock of the crowd strip's timers and fade; injected so a test drives it by hand.
    private val crowdClock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : ViewModel() {

    private val actions = ChatActions(
        ask = ::ask,
        retry = ::retry,
        toggleSpeechOutput = ::toggleSpeechOutput,
        clearHistory = ::clearHistory,
        setIsSpeaking = ::setIsSpeaking,
        addFile = ::addFile,
        removeFile = ::removeFile,
        startNewChat = { startNewChat() },
        regenerate = ::regenerate,
        cancel = ::cancel,
        cancelCrowdTask = ::cancelCrowdTask,
        respondBackendApproval = ::respondBackendApproval,
        respondAdbConfirm = ::respondAdbConfirm,
        selectService = ::selectService,
        activateAgentProfile = ::activateAgentProfile,
        loadConversation = ::loadConversation,
        deleteConversation = ::deleteConversation,
        clearUnreadHeartbeat = ::clearUnreadHeartbeat,
        clearSnackbar = ::clearSnackbar,
        undoDeleteConversation = ::undoDeleteConversation,
        submitUiCallback = ::submitUiCallback,
        resubmit = ::resubmit,
        enterInteractiveMode = ::enterInteractiveMode,
        exitInteractiveMode = ::exitInteractiveMode,
        goBackInteractiveMode = ::goBackInteractiveMode,
        sendSmsDraft = ::sendSmsDraft,
        discardSmsDraft = ::discardSmsDraft,
        consumeComposerPrefill = ::consumeComposerPrefill,
        consumeStartHandsFree = ::consumeStartHandsFree,
        setPotsikLook = ::setPotsikLook,
        setSpeechOutputEnabled = ::setSpeechOutputEnabled,
        newMiniAppSession = ::newMiniAppSession,
        saveMiniApp = ::saveMiniApp,
        editMiniApp = ::editMiniApp,
        runMiniAppAutomation = ::runMiniAppAutomation,
        runMiniAppPrompt = ::runMiniAppPrompt,
        onboardingAddKey = ::onboardingAddKey,
        onboardingClearKeyState = ::onboardingClearKeyState,
        onboardingConfirmKey = ::onboardingConfirmKey,
        onboardingGoToStep = ::onboardingGoToStep,
        onboardingSelectModel = ::onboardingSelectModel,
        onboardingSkip = ::onboardingSkip,
        onboardingResume = ::onboardingResume,
        onboardingChooseLocal = ::onboardingChooseLocal,
        onboardingDismiss = ::onboardingDismiss,
    )
    private var currentJob: Job? = null

    /**
     * Identifies the main turn that owns [ChatUiState.isLoading]. A stopped turn unwinds asynchronously
     * and may resume after the user already sent the next message, so releasing the busy flag or
     * handing a deferred reaction to [CrowdAutoTurn] is only allowed for the current turn.
     */
    private var turnSeq = 0L
    private var activeTurnId = 0L
    private var pendingConversationDeleteJob: Job? = null
    private val _state = MutableStateFlow(
        ChatUiState(
            actions = actions,
            onboarding = initialOnboardingState(),
            potsikLook = dataRepository.getPotsikLook(),
            agentProfiles = dataRepository.agentProfiles.value.toImmutableList(),
            activeAgentProfileId = dataRepository.activeAgentProfileId.value,
        ),
    )

    private val crowdAutoTurn: CrowdAutoTurn = CrowdAutoTurn(
        scope = viewModelScope,
        isMainBusy = { _state.value.isLoading },
        startMainTurn = ::startCrowdAutoTurn,
        // The kill switch is a hard stop: no reaction is armed or started once the mode is off.
        // Hermes keeps its own session on the server and its turn resends the last user text,
        // so an automatic turn there would duplicate a message instead of reading the result.
        canStartTurn = {
            dataRepository.crowdEnabled.value && dataRepository.getActiveAgentProfile().backend != AgentBackend.HERMES
        },
    )
    private val crowdDeliveryMutex = Mutex()
    private var crowdTickJob: Job? = null

    /**
     * Restores the first-launch wizard from its persisted flags:
     * done+finished → skipped card, finished only → aborted card, nothing configured → active.
     */
    private fun initialOnboardingState(): OnboardingState {
        val step = dataRepository.getOnboardingStep()
        val done = dataRepository.isOnboardingDone()
        val finishedWithoutSuccess = dataRepository.isOnboardingFinishedStep()
        // Steps 2/3 need to know which provider they serve even after a process restart:
        // the last configured onboarding service is the one the wizard added.
        val serviceId = dataRepository.getConfiguredServiceInstances()
            .lastOrNull { instance -> Service.onboardingServices.any { it.id == instance.serviceId } }
            ?.serviceId
        return when {
            done && finishedWithoutSuccess -> OnboardingState(phase = OnboardingPhase.Skipped, step = step, serviceId = serviceId)
            finishedWithoutSuccess -> OnboardingState(phase = OnboardingPhase.Aborted, step = step, serviceId = serviceId)
            done || dataRepository.getConfiguredServiceInstances().isNotEmpty() -> OnboardingState()
            else -> OnboardingState(phase = OnboardingPhase.Active, step = step, serviceId = serviceId)
        }
    }

    init {
        updateAvailableServices()

        // Keep restoreCurrentConversation off the main thread; see issue #197 (large persisted
        // tool outputs caused ANRs when JSON-decoded synchronously during VM construction).
        // ChatScreen gates the interactive-mode branch on !isRestoring to avoid a flash.
        viewModelScope.launch(backgroundDispatcher) {
            dataRepository.loadConversations()
            // Share and assist both want a fresh chat. Skip restore so a slow
            // load cannot clobber startNewChat() when Pots is cold-started from
            // ACTION_SEND or ACTION_ASSIST.
            val skipRestore = dataRepository.pendingShareText.value != null ||
                dataRepository.openAssistRequested.value
            if (!skipRestore) {
                dataRepository.restoreCurrentConversation()
                presetInteractiveModeForCurrentConversation()
            }
            _state.update { it.copy(isRestoring = false) }
        }

        viewModelScope.launch(backgroundDispatcher) {
            dataRepository.connectEnabledMcpServers()
        }
        viewModelScope.launch {
            dataRepository.fallbackStatus.collect { status ->
                _state.update { it.copy(fallbackStatus = status) }
            }
        }
        // A tool approval is a live request, not saved state: follow it so the dialog appears the
        // moment the backend asks and disappears when the turn ends.
        viewModelScope.launch {
            dataRepository.observeBackendApproval().collect { request ->
                _state.update { it.copy(pendingBackendApproval = request) }
            }
        }
        // An ADB action is blocked in AdbGate until the owner answers this request; follow the gate
        // so the dialog appears the moment it asks and closes when it is answered or times out.
        adbGate?.let { gate ->
            viewModelScope.launch {
                gate.pending.collect { request ->
                    _state.update { it.copy(pendingAdbConfirm = request) }
                }
            }
        }
        // The character's look can change from the settings while the chat is
        // open, so it is followed rather than read once.
        viewModelScope.launch {
            dataRepository.potsikLookFlow.collect { look ->
                _state.update { it.copy(potsikLook = look) }
            }
        }
        viewModelScope.launch {
            dataRepository.agentProfiles.collect { profiles ->
                _state.update { it.copy(agentProfiles = profiles.toImmutableList()) }
            }
        }
        viewModelScope.launch {
            dataRepository.activeAgentProfileId.collect { profileId ->
                _state.update { it.copy(activeAgentProfileId = profileId) }
            }
        }
        taskScheduler.isLoadingCheck = { _state.value.isLoading }
        taskScheduler.start()

        // Freeze the waiting timer as soon as the first visible assistant bubble
        // of this turn appears, while tool calls and later chunks continue.
        viewModelScope.launch {
            dataRepository.chatHistory.collect { history ->
                val current = _state.value
                if (!current.isLoading || current.turnFirstAnswerAtMs != null) return@collect
                val firstAnswer = history.drop(current.turnStartHistorySize).firstOrNull { entry ->
                    entry.role == History.Role.ASSISTANT && entry.content.isNotEmpty() && !entry.isThinking
                }
                if (firstAnswer != null) {
                    _state.update {
                        if (it.turnFirstAnswerAtMs == null) {
                            it.copy(turnFirstAnswerAtMs = Clock.System.now().toEpochMilliseconds())
                        } else {
                            it
                        }
                    }
                }
            }
        }

        viewModelScope.launch {
            dataRepository.smsDrafts.collect { drafts ->
                _state.update { it.copy(smsDrafts = drafts.toImmutableList()) }
            }
        }

        viewModelScope.launch {
            dataRepository.openHeartbeatRequested
                .filter { it }
                .collect {
                    val heartbeatId = dataRepository.savedConversations.value
                        .firstOrNull { it.type == Conversation.TYPE_HEARTBEAT }?.id
                    if (heartbeatId != null) {
                        loadConversation(heartbeatId)
                        clearUnreadHeartbeat()
                    }
                    dataRepository.consumeOpenHeartbeatRequest()
                }
        }

        viewModelScope.launch {
            dataRepository.openAssistRequested
                .filter { it }
                .collect {
                    startNewChat()
                    _state.update {
                        it.copy(
                            startHandsFreeRequested = true,
                            isSpeechOutputEnabled = true,
                        )
                    }
                    dataRepository.consumeOpenAssistRequest()
                }
        }

        viewModelScope.launch {
            dataRepository.pendingShareText
                .filterNotNull()
                .collect { text ->
                    startNewChat(composerPrefill = text)
                    dataRepository.consumeOpenShareRequest()
                }
        }

        // «Толпа»: the strip follows the queue, the results land in this chat once, and a short
        // main turn reacts to them when the main agent is free. The mode switch is a fact of its
        // own: the kill switch must reach the chat even when the queue is idle and no task update
        // follows the settings change.
        viewModelScope.launch {
            dataRepository.crowdTasks.collect { onCrowdChanged() }
        }
        viewModelScope.launch {
            dataRepository.crowdEnabled.collect { onCrowdChanged() }
        }
        viewModelScope.launch {
            dataRepository.currentConversationId.collect {
                if (_state.value.crowdEnabled) scheduleCrowdDelivery()
            }
        }
    }

    /**
     * Re-derives the strip from both crowd flows at once: the queue and the mode switch. Called
     * by either collector — a kill switch on an idle queue commits no task, so the mode flow is
     * the only thing that carries it here.
     */
    private fun onCrowdChanged() {
        val enabled = dataRepository.crowdEnabled.value
        val tasks = dataRepository.crowdTasks.value
        val now = crowdClock()
        _state.update {
            it.copy(
                crowdEnabled = enabled,
                // While the mode is off the state stays exactly what it was before «Толпа»
                // existed: no tasks, no clock, no strip.
                crowdTasks = if (enabled) tasks.toImmutableList() else persistentListOf(),
                crowdNowMs = if (enabled) now else it.crowdNowMs,
            )
        }
        syncCrowdTicker()
        if (!enabled) {
            // Off is the kill switch: a main turn that was already waiting on the debounce is
            // cancelled too, or a result delivered a moment before the switch would still wake
            // the main agent (and speak in Hands-Free) with the mode already off.
            crowdAutoTurn.cancel()
            // The cancelled cards of the aborted queue must not pile up and greet the user as
            // fresh results after the mode is switched back on.
            viewModelScope.launch(backgroundDispatcher) {
                crowdDeliveryMutex.withLock { discardCrowdResults() }
            }
        } else {
            scheduleCrowdDelivery()
        }
    }

    /**
     * One delivery sweep at a time: the queue and the mode flow fire independently and a chat
     * switch fires too, so two sweeps could otherwise interleave on the same cards.
     */
    private fun scheduleCrowdDelivery() {
        viewModelScope.launch(backgroundDispatcher) {
            crowdDeliveryMutex.withLock { deliverCrowdResults() }
        }
    }

    /** Keeps the strip's timers and pulse alive only while something is visible. */
    private fun syncCrowdTicker() {
        val current = _state.value
        val visible = current.crowdEnabled &&
            subagentVisibleTasks(current.crowdTasks, current.crowdNowMs).isNotEmpty()
        if (!visible) {
            crowdTickJob?.cancel()
            crowdTickJob = null
            return
        }
        if (crowdTickJob?.isActive == true) return
        crowdTickJob = viewModelScope.launch {
            while (isActive) {
                delay(SUBAGENT_PULSE_STEP_MS)
                val now = crowdClock()
                _state.update { it.copy(crowdNowMs = now) }
                val state = _state.value
                if (!state.crowdEnabled || subagentVisibleTasks(state.crowdTasks, now).isEmpty()) break
            }
        }
    }

    /**
     * Hands finished results to the main context exactly once: [CrowdController.consumeCrowdResult]
     * returns a card only the first time, so a repeated sweep (or a restart) cannot post the same
     * result twice. A task belongs to the chat it was spawned from, so its result never lands in
     * another conversation's history.
     */
    private suspend fun deliverCrowdResults() {
        val conversationId = dataRepository.currentConversationId.value
        for (card in dataRepository.pendingCrowdResults()) {
            // The kill switch can flip between any two suspensions of this sweep (it runs on a
            // background dispatcher while the mode flow is collected on Main): check it before
            // consuming, before the suspending append, and before arming a reaction, or a mode
            // that is already off would still post results and start a main turn.
            if (!dataRepository.crowdEnabled.value) return
            val parent = dataRepository.crowdTasks.value.firstOrNull { it.id == card.taskId }?.parentConversationId
            if (parent != null && parent != conversationId) continue
            val consumed = dataRepository.consumeCrowdResult(card.taskId) ?: continue
            if (!dataRepository.crowdEnabled.value) return
            dataRepository.appendSubagentResult(consumed)
            if (!dataRepository.crowdEnabled.value) return
            crowdAutoTurn.onResultDelivered()
        }
    }

    private suspend fun discardCrowdResults() {
        for (card in dataRepository.pendingCrowdResults()) {
            dataRepository.consumeCrowdResult(card.taskId)
        }
    }

    /**
     * The short main turn that reacts to a finished sub-agent: a turn over the history as it is,
     * with the `subagent_result` row already in it and no synthetic user message.
     */
    private fun startCrowdAutoTurn() {
        askInternal(question = null, uiSubmission = null, autoCrowdTurn = true)
    }

    private fun cancelCrowdTask(taskId: String) {
        viewModelScope.launch(backgroundDispatcher) {
            dataRepository.cancelCrowdTask(taskId)
        }
    }

    private val miniAppsFlow = miniAppRepository?.apps ?: flowOf(emptyList())
    private val miniAppToolbarIdsFlow = miniAppRepository?.toolbarIds ?: flowOf(null)

    val state = combine(
        combine(
            _state,
            dataRepository.chatHistory,
            dataRepository.savedConversations,
            dataRepository.currentConversationId,
            dataRepository.hasUnreadHeartbeat,
        ) { state, history, conversations, conversationId, hasUnreadHeartbeat ->
            val summaries = conversations
                .sortedByDescending { it.updatedAt }
                .map {
                    val isHeartbeat = it.type == Conversation.TYPE_HEARTBEAT
                    val isInteractive = it.type == Conversation.TYPE_INTERACTIVE
                    ConversationSummary(
                        id = it.id,
                        title = if (isHeartbeat) "" else it.title.ifEmpty { getString(Res.string.conversation_untitled) },
                        updatedAt = it.updatedAt,
                        isHeartbeat = isHeartbeat,
                        isInteractive = isInteractive,
                    )
                }
            state.copy(
                history = history.toImmutableList(),
                supportedFileExtensions = dataRepository.supportedFileExtensions().toImmutableList(),
                savedConversations = summaries.toImmutableList(),
                currentConversationId = conversationId,
                hasUnreadHeartbeat = hasUnreadHeartbeat,
                installedSkills = dataRepository.getInstalledSkills().toImmutableList(),
            )
        },
        miniAppsFlow,
        miniAppToolbarIdsFlow,
    ) { state, apps, toolbarIds ->
        val summaries = apps.map { MiniAppSummary.of(it) }.toImmutableList()
        val pinned = if (toolbarIds == null) {
            summaries.filter { it.visible }
        } else {
            val byId = summaries.associateBy { it.id }
            toolbarIds.mapNotNull { byId[it] }
        }
        state.copy(miniApps = summaries, pinnedMiniApps = pinned.toImmutableList())
    }.distinctUntilChanged().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = _state.value,
    )

    private fun submitUiCallback(event: String, data: Map<String, String>) {
        val message = if (data.isNotEmpty()) {
            val formattedData = data.entries.joinToString(", ") { "${it.key}: ${it.value}" }
            "Responded with: $formattedData"
        } else {
            "Pressed: $event"
        }
        val lastAssistant = dataRepository.chatHistory.value.lastRenderedAssistant()
        val submission = lastAssistant?.let {
            UiSubmission(sourceContent = it.content, values = data, pressedEvent = event)
        }
        askInternal(message, submission)
    }

    private fun ask(question: String?) {
        askInternal(question, null)
    }

    private fun askInternal(question: String?, uiSubmission: UiSubmission?, autoCrowdTurn: Boolean = false) {
        // Prevent concurrent requests
        if (_state.value.isLoading) return
        // A real user turn reads whatever sub-agent results are already in the context, so the
        // pending automatic reaction is no longer wanted.
        if (!autoCrowdTurn) crowdAutoTurn.onUserTurnStarted()

        val turnId = ++turnSeq
        activeTurnId = turnId

        // Capture files before launching coroutine to avoid race with files being cleared
        val files = _state.value.files

        val (strippedQuestion, activeSkillId) = parseSkillInvocation(question)

        // Start the clock and flip the composer into its waiting state before
        // launching the turn: the UI must react to the tap, not to the first
        // coroutine hop on the background dispatcher.
        val startedAtMs = Clock.System.now().toEpochMilliseconds()
        val startHistorySize = dataRepository.chatHistory.value.size
        _state.update {
            it.copy(
                isLoading = true,
                error = null,
                showFreeProviderSuggestions = false,
                files = persistentListOf(),
                turnStartedAtMs = startedAtMs,
                turnFirstAnswerAtMs = null,
                turnStartHistorySize = startHistorySize,
            )
        }

        currentJob = viewModelScope.launch(backgroundDispatcher) {
            try {
                // Android 17+ blocks LAN traffic without the local network permission — without
                // asking first, requests to self-hosted servers silently never leave the device.
                if (!ensureLocalNetworkPermission()) {
                    _state.update {
                        it.copy(
                            error = UiError.Resource(Res.string.error_local_network_permission),
                            showFreeProviderSuggestions = false,
                            isLoading = false,
                        )
                    }
                    return@launch
                }
                // Live camera: when it is switched on, a fresh frame goes with the request
                // (button or voice auto-send — both funnel through here). The controller
                // bounds the shutter to the send budget; on failure the text still goes out.
                // Regenerations (no new question) never trigger a new shutter.
                // One shared deadline is started before the shutter: the capture and any local
                // vision description of the frame must both fit in the same ~1.2 s window, so
                // the reply is never delayed by their sum.
                val cameraDeadline = CameraDeadline(CameraFramePolicy.SEND_BUDGET_MS)
                val deadlineTimer = launch { cameraDeadline.arm() }
                val cameraFrames: List<CameraFrame>
                try {
                    cameraFrames = if (!strippedQuestion.isNullOrBlank()) captureRequestCameraFrames() else emptyList()
                    dataRepository.ask(
                        strippedQuestion,
                        files,
                        uiSubmission,
                        activeSkillId,
                        cameraFrames = cameraFrames,
                        cameraDeadline = cameraDeadline.takeIf { cameraFrames.isNotEmpty() },
                    )
                } finally {
                    deadlineTimer.cancel()
                }

                // Auto-retry in interactive mode if the response has no valid pots-ui — but only
                // when the native Pots engine answered. A non-native engine keeps the history on
                // its side, so every retry would post an extra [SYSTEM] turn into that engine's
                // session; no background retry may duplicate a message there.
                val backend = dataRepository.getActiveAgentProfile().backend
                if (_state.value.isInteractiveMode && (backend == AgentBackend.POTS || !backend.isSupported)) {
                    retryIfNoValidPotsUi()
                }

                _state.update {
                    it.copy(isLoading = false)
                }
            } catch (exception: Exception) {
                // CancellationException must be re-thrown to properly propagate coroutine cancellation.
                // The busy flag is not touched here: [finally] releases it for the owning turn only.
                if (exception is CancellationException) {
                    throw exception
                }

                val showUpsell = shouldShowFreeProviderSuggestions(
                    noConfiguredServices = dataRepository.getConfiguredServiceInstances().isEmpty(),
                    exception = exception,
                )
                _state.update {
                    it.copy(
                        error = exception.toUiError(),
                        showFreeProviderSuggestions = showUpsell,
                        isLoading = false,
                    )
                }
            } finally {
                // Only the turn that owns the busy flag releases it: a stopped turn that unwinds
                // after the user already sent the next message must neither clear the new turn's
                // flag nor plan a reaction on top of it.
                if (activeTurnId == turnId) {
                    _state.update { it.copy(isLoading = false) }
                    // Results that arrived while this turn ran now get their own reaction — the
                    // call is idempotent and the debt survives a completed, failed or stopped turn.
                    crowdAutoTurn.onMainTurnFinished()
                }
            }
        }
    }

    /**
     * Takes the live-camera frame for this user request, if the camera is on. Returns an
     * empty list when the camera is off (old behaviour), and shows a soft snackbar when the
     * shutter failed — the request itself is never delayed past the controller's timeout.
     */
    private suspend fun captureRequestCameraFrames(): List<CameraFrame> {
        val controller = cameraController ?: return emptyList()
        if (!controller.state.value.enabled) return emptyList()
        return when (val result = controller.captureForRequest()) {
            is CameraCaptureResult.Attached -> listOf(result.frame)

            is CameraCaptureResult.Failed -> {
                _state.update { it.copy(snackbarMessage = Res.string.hands_free_camera_sent_without_frame) }
                controller.clearError()
                emptyList()
            }

            CameraCaptureResult.CameraOff -> emptyList()
        }
    }

    /**
     * True unless the active service points at a local network host and the user
     * denied the local network permission. Cheap no-op on non-Android platforms.
     */
    private suspend fun ensureLocalNetworkPermission(): Boolean {
        val instance = dataRepository.getConfiguredServiceInstances().firstOrNull() ?: return true
        val service = Service.fromId(instance.serviceId) ?: return true
        val baseUrl = dataRepository.getInstanceBaseUrl(instance.instanceId, service)
        if (!isLocalNetworkUrl(baseUrl)) return true
        return localNetworkPermissionController.requestPermission()
    }

    private suspend fun retryIfNoValidPotsUi(maxRetries: Int = 2) {
        repeat(maxRetries) {
            currentCoroutineContext().ensureActive()
            val lastAssistant = dataRepository.chatHistory.value.lastRenderedAssistant() ?: return

            val blocks = parseMarkdown(lastAssistant.content).blocks
            val hasValidUi = blocks.any { it is PotsUiBlock }
            if (hasValidUi) return

            // Build error feedback for the AI
            val errorBlock = blocks.filterIsInstance<PotsUiError>().firstOrNull()
            val errorDetail = if (errorBlock != null) {
                "JSON parse error in: ${errorBlock.rawJson.take(200)}"
            } else {
                "No pots-ui code fence found in your response."
            }
            val retryMessage = "[SYSTEM] Your previous response failed to render as interactive UI. $errorDetail " +
                "Remember: respond with ONLY a single ```pots-ui code fence containing valid JSON. No text outside the fence."

            dataRepository.ask(retryMessage, emptyList())
        }
    }

    private fun setSpeechOutputEnabled(enabled: Boolean) {
        _state.update { it.copy(isSpeechOutputEnabled = enabled) }
    }

    private fun newMiniAppSession() {
        currentJob?.cancel()
        currentJob = null
        dataRepository.startNewChat()
        dataRepository.setInteractiveMode(true)
        _state.update {
            it.copy(
                isInteractiveMode = true,
                isLoading = false,
                error = null,
                showFreeProviderSuggestions = false,
                miniAppDraftId = Uuid.random().toString(),
                editingMiniAppId = null,
                editingMiniAppName = null,
                editingMiniAppDescription = null,
                editingMiniAppIcon = null,
            )
        }
    }

    private fun saveMiniApp(name: String, description: String, icon: String, pinToToolbar: Boolean) {
        val repository = miniAppRepository ?: return
        val screens = collectScreens()
        val state = _state.value
        val id = state.editingMiniAppId ?: state.miniAppDraftId ?: Uuid.random().toString()
        val existing = repository.get(id)
        val meta = repository.draftMeta(id)
        val conversationMeta = dataRepository.currentConversationId.value?.let(repository::draftMeta)
        val entryPoint = conversationMeta?.entryPoint ?: meta.entryPoint ?: existing?.entryPoint
        if (screens.isEmpty() && entryPoint == null) {
            _state.update { it.copy(snackbarMessage = Res.string.mini_app_nothing_to_save) }
            return
        }
        viewModelScope.launch(backgroundDispatcher) {
            val app = repository.saveDraft(
                MiniAppDraft(
                    id = id,
                    name = name,
                    description = description.ifBlank { existing?.description.orEmpty() },
                    icon = icon.ifBlank { existing?.icon ?: "🧩" },
                    screens = screens,
                    sourceConversationId = dataRepository.currentConversationId.value ?: id,
                    message = if (state.editingMiniAppId == null) "Created" else "Saved from the editor",
                    kind = if (conversationMeta?.entryPoint != null) {
                        conversationMeta.kind
                    } else if (meta.entryPoint != null) {
                        meta.kind
                    } else {
                        existing?.kind ?: com.pusios.pots.data.miniapp.MiniAppKind.NATIVE
                    },
                    entryPoint = entryPoint,
                ),
            )
            syncAutomations(app)
            if (pinToToolbar) {
                repository.pinToToolbar(app.id)
            }
            _state.update {
                it.copy(
                    miniAppDraftId = app.id,
                    editingMiniAppId = app.id,
                    editingMiniAppName = app.name,
                    editingMiniAppDescription = app.description,
                    editingMiniAppIcon = app.icon,
                    snackbarMessage = if (app.standaloneReady) Res.string.mini_app_saved else Res.string.mini_app_saved_not_verified_offline,
                )
            }
        }
    }

    private suspend fun syncAutomations(app: com.pusios.pots.data.miniapp.MiniApp) {
        val store = taskStore ?: return
        if (!dataRepository.isSchedulingEnabled()) return
        val prefix = miniAppTaskPrefix(app.id)
        store.getAllTasks()
            .filter { it.description.startsWith(prefix) }
            .forEach { store.removeTask(it.id) }
        app.automations.forEach { automation ->
            val cron = automation.cron?.takeIf { it.isNotBlank() } ?: return@forEach
            store.addTask(
                description = "$prefix ${automation.title}",
                prompt = automationPrompt(app, automation),
                scheduledAtEpochMs = 0L,
                cron = cron,
                trigger = TaskTrigger.CRON,
            )
        }
    }

    private fun automationPrompt(
        app: com.pusios.pots.data.miniapp.MiniApp,
        automation: com.pusios.pots.data.miniapp.MiniAppAutomation,
    ): String = buildString {
        append("Mini-app automation for \"").append(app.name).append("\" (id: ").append(app.id).append(").\n")
        append("Task: ").append(automation.prompt).append("\n")
        if (app.collections.isNotEmpty()) {
            append("Collections: ").append(app.collections.joinToString { it.name }).append(".\n")
        }
        append("Use mini_app_data with app_id=\"").append(app.id).append("\" to read or write this app's records. ")
        append("Report the outcome briefly; the result is shown in the heartbeat conversation.")
    }

    private fun runMiniAppAutomation(appId: String, automationId: String) {
        val repository = miniAppRepository ?: return
        val app = repository.get(appId) ?: return
        val automation = app.automations.firstOrNull { it.id == automationId } ?: return
        runMiniAppPrompt(appId, "Run the automation \"${automation.title}\": ${automation.prompt}")
    }

    private fun runMiniAppPrompt(appId: String, prompt: String) {
        val repository = miniAppRepository ?: return
        viewModelScope.launch(backgroundDispatcher) {
            val app = repository.get(appId) ?: return@launch
            val screen = app.latestScreen?.potsUiJson.orEmpty()
            val records = repository.allRecords(appId)
                .groupBy { it.collection }
                .entries
                .joinToString("\n") { (collection, rows) ->
                    "$collection: " + rows.take(50).joinToString(", ") { it.value.toString() }
                }
            currentJob?.cancel()
            currentJob = null
            dataRepository.startNewChat()
            dataRepository.setInteractiveMode(true)
            val seeded = buildString {
                append("You are working on the saved mini-app \"").append(app.name).append("\" (id: ").append(app.id).append(").\n")
                if (app.description.isNotBlank()) append("Description: ").append(app.description).append("\n")
                if (app.collections.isNotEmpty()) {
                    append("Data collections: ").append(app.collections.joinToString { it.name }).append("\n")
                }
                if (records.isNotBlank()) {
                    append("Current records (bounded):\n").append(records).append("\n")
                }
                append("Current screen:\n```pots-ui\n").append(screen).append("\n```\n")
                append("Request: ").append(prompt).append("\n")
                append("Respond with a complete updated pots-ui screen.")
            }
            _state.update {
                it.copy(
                    isInteractiveMode = true,
                    isLoading = false,
                    error = null,
                    showFreeProviderSuggestions = false,
                    miniAppDraftId = app.id,
                    editingMiniAppId = app.id,
                    editingMiniAppName = app.name,
                    editingMiniAppDescription = app.description,
                    editingMiniAppIcon = app.icon,
                )
            }
            askInternal(seeded, null)
        }
    }

    /**
     * A web app has no pots-ui screen to seed the editor with; this summary is
     * the handle the agent needs to see which app and files it is working on.
     */
    private fun webSummaryScreen(app: com.pusios.pots.data.miniapp.MiniApp): String = buildJsonObject {
        put("type", "column")
        putJsonArray("children") {
            add(
                buildJsonObject {
                    put("type", "text")
                    put("value", "Web mini-app: ${app.name}")
                    put("style", "headline")
                },
            )
            add(
                buildJsonObject {
                    put("type", "text")
                    put("value", "Entry point: ${app.entryPoint ?: "web/index.html"}")
                    put("style", "caption")
                },
            )
            add(
                buildJsonObject {
                    put("type", "text")
                    put(
                        "value",
                        "App id: ${app.id}. Use mini_app_data with app_id to list/read/write this app's files. Files: " +
                            app.files.joinToString { it.path }.ifBlank { "none yet" },
                    )
                    put("style", "caption")
                },
            )
        }
    }.toString()

    /**
     * Every distinct pots-ui screen the session produced, in order. The last one
     * is the final screen the user sees; earlier ones stay as navigable history.
     */
    private fun collectScreens(): List<MiniAppScreen> = distinctMiniAppScreens(dataRepository.chatHistory.value)

    private fun editMiniApp(id: String) {
        val repository = miniAppRepository ?: return
        currentJob?.cancel()
        currentJob = null
        viewModelScope.launch(backgroundDispatcher) {
            val app = repository.get(id) ?: return@launch
            val draftId = Uuid.random().toString()
            if (!repository.forkToDraft(id, draftId)) return@launch
            val screen = app.latestScreen ?: MiniAppScreen(
                id = "web-summary",
                title = app.name,
                potsUiJson = webSummaryScreen(app),
            )
            dataRepository.startNewChat()
            dataRepository.setInteractiveMode(true)
            dataRepository.seedInteractiveSession(screen.potsUiJson, app.name)
            _state.update {
                it.copy(
                    isInteractiveMode = true,
                    isLoading = false,
                    error = null,
                    showFreeProviderSuggestions = false,
                    miniAppDraftId = draftId,
                    editingMiniAppId = null,
                    editingMiniAppName = app.name,
                    editingMiniAppDescription = app.description,
                    editingMiniAppIcon = app.icon,
                )
            }
        }
    }

    private fun clearHistory() {
        dataRepository.clearHistory()
        _state.update {
            it.copy(error = null, showFreeProviderSuggestions = false)
        }
    }

    /**
     * If [text] begins with `/<skill-id>`, look up the skill among the currently-
     * installed-and-enabled skills and return its id alongside the verbatim user
     * text. The text is sent unchanged so the conversation visibly reflects what
     * the user typed; the skill's instructions in the system prompt tell the model
     * how to parse the args after the slash command. Falls through with null skill
     * id when no match — slash commands are opt-in.
     */
    private fun parseSkillInvocation(text: String?): Pair<String?, String?> {
        if (text == null) return null to null
        val trimmed = text.trimStart()
        if (!trimmed.startsWith('/')) return text to null
        val firstSpace = trimmed.indexOfFirst { it.isWhitespace() }
        val rawId = if (firstSpace < 0) trimmed.substring(1) else trimmed.substring(1, firstSpace)
        if (rawId.isEmpty()) return text to null
        val skill = dataRepository.getInstalledSkills().firstOrNull { it.id.equals(rawId, ignoreCase = true) }
            ?: return text to null
        return text to skill.id
    }

    private fun setIsSpeaking(isSpeaking: Boolean, contentId: String) {
        _state.update {
            it.copy(
                isSpeaking = isSpeaking,
                isSpeakingContentId = if (isSpeaking) {
                    contentId
                } else {
                    it.isSpeakingContentId
                },
            )
        }
    }

    private fun addFile(file: PlatformFile) {
        val ext = file.extension.lowercase()
        val supported = dataRepository.supportedFileExtensions()
        if (ext.isEmpty() || ext !in supported) {
            _state.update {
                it.copy(snackbarMessage = Res.string.error_unsupported_file_type)
            }
            return
        }
        _state.update {
            it.copy(files = (it.files + file).toImmutableList())
        }
    }

    private fun removeFile(file: PlatformFile) {
        _state.update {
            it.copy(files = it.files.filterNot { f -> f == file }.toImmutableList())
        }
    }

    private fun clearSnackbar() {
        _state.update {
            it.copy(snackbarMessage = null)
        }
    }

    private fun retry() {
        ask(null)
    }

    private fun toggleSpeechOutput() {
        _state.update {
            it.copy(
                isSpeechOutputEnabled = !it.isSpeechOutputEnabled,
            )
        }
    }

    private fun cancel() {
        currentJob?.cancel()
        currentJob = null
        _state.update {
            it.copy(isLoading = false)
        }
    }

    /**
     * The owner's answer to a backend approval. The dialog closes immediately (a request that is
     * answered must not linger), and the POST runs on the background dispatcher because the chat's
     * own job is busy collecting the stream.
     */
    private fun respondBackendApproval(requestId: String, choice: String) {
        _state.update { it.copy(pendingBackendApproval = null) }
        viewModelScope.launch(backgroundDispatcher) {
            dataRepository.respondBackendApproval(requestId, choice)
        }
    }

    /**
     * The owner's answer to an ADB confirmation. Closing the dialog is a denial, so this is the
     * only path: the gate's waiting call gets the answer at once (no 120 s wait), and a stale
     * request id is ignored by the gate itself.
     */
    private fun respondAdbConfirm(requestId: String, allowed: Boolean) {
        _state.update { it.copy(pendingAdbConfirm = null) }
        adbGate?.respond(requestId, allowed)
    }

    private fun selectService(instanceId: String) {
        val instances = dataRepository.getConfiguredServiceInstances()
        val currentIds = instances.map { it.instanceId }
        if (instanceId !in currentIds) return
        val reordered = listOf(instanceId) + currentIds.filter { it != instanceId }
        dataRepository.reorderConfiguredServices(reordered)
        updateAvailableServices()
    }

    private fun updateAvailableServices() {
        val entries = dataRepository.getAvailableServiceEntries().toImmutableList()

        val primaryService = entries.firstOrNull()?.let { Service.fromId(it.serviceId) }
        val warning = if (primaryService?.isOnDevice == true && dataRepository.getLocalDownloadedModels().isEmpty()) {
            Res.string.litert_no_model_warning
        } else {
            null
        }
        _state.update { it.copy(availableServices = entries, warning = warning) }
    }

    // ---- First-launch onboarding: provider picker + key guide (docs/design/onboarding) ----
    //
    // Persistence mirrors AppSettings KEY_ONBOARDING_*: DONE (success), STEP ("1".."4"),
    // FINISHED_STEP (skipped or aborted without success). The wizard screen renders the
    // provider list and the guide section; the ViewModel only runs the add-service flow.

    /**
     * Saves the pasted key immediately (the onboarding key card calls this automatically once
     * the draft settles — there is no separate «Проверить и добавить» button anymore), adds the
     * service through the same add+key mechanism as Settings → Services and validates the
     * connection with [DataRepository.validateConnection]. A mapped error lands under the
     * field; success loads the catalog and balance via [loadOnboardingDetails] and keeps the
     * wizard open in the green «Добавлено» state until [onboardingConfirmKey].
     */
    private fun onboardingAddKey(serviceId: String, apiKey: String) {
        val onboarding = _state.value.onboarding
        if (onboarding.phase != OnboardingPhase.Active || onboarding.isChecking) return
        val service = Service.fromId(serviceId) ?: return
        if (apiKey.isBlank()) {
            _state.update { it.copy(onboarding = it.onboarding.copy(error = Res.string.onboarding_error_empty_key)) }
            return
        }
        _state.update { it.copy(onboarding = it.onboarding.copy(isChecking = true, error = null)) }
        viewModelScope.launch(backgroundDispatcher) {
            // Reuse an instance of the same service so a re-run of the wizard never
            // stacks a duplicate. Resolved before the try so the success branch can
            // still load the catalog and balance for this exact instance.
            val instance = dataRepository.getConfiguredServiceInstances().firstOrNull { it.serviceId == service.id }
                ?: dataRepository.addConfiguredService(service.id)
            val errorRes = try {
                dataRepository.updateInstanceApiKey(instance.instanceId, apiKey.trim())
                // Clear the cached models — they belong to the previous key
                // (parity with Settings → Services' onChangeApiKey).
                dataRepository.clearInstanceModels(instance.instanceId, service)
                // The mockup's 12 s ceiling: no eternal spinner, a slow answer is a network error.
                withTimeout(12_000) { dataRepository.validateConnection(service, instance.instanceId) }
                null
            } catch (e: Exception) {
                when (e) {
                    is OpenAICompatibleInvalidApiKeyException, is GeminiInvalidApiKeyException, is AnthropicInvalidApiKeyException ->
                        Res.string.onboarding_error_invalid_key

                    is OpenAICompatibleQuotaExhaustedException, is AnthropicInsufficientCreditsException ->
                        Res.string.onboarding_error_no_balance

                    else -> Res.string.onboarding_error_network
                }
            }
            if (errorRes == null) {
                dataRepository.setOnboardingStep(4)
                _state.update {
                    it.copy(
                        onboarding = it.onboarding.copy(
                            step = 4,
                            isChecking = false,
                            isKeyAdded = true,
                            error = null,
                            serviceId = service.id,
                            isLoadingDetails = true,
                        ),
                    )
                }
                updateAvailableServices()
                loadOnboardingDetails(service, instance.instanceId)
            } else {
                _state.update { it.copy(onboarding = it.onboarding.copy(isChecking = false, error = errorRes)) }
            }
        }
    }

    /**
     * Loads the just-added provider's catalog and balance for the key card. The dropdown's
     * default is the DeepSeek V4.1 Flash snapshot ([OnboardingDefaultModel]); the balance row
     * appears only for providers that expose one — null means no row at all, no dashes.
     */
    private fun loadOnboardingDetails(service: Service, instanceId: String) {
        viewModelScope.launch(backgroundDispatcher) {
            val models = dataRepository.getInstanceModels(instanceId, service).value
            val defaultModelId = OnboardingDefaultModel.pick(models, service)
            if (defaultModelId != null) {
                dataRepository.updateInstanceSelectedModel(instanceId, service, defaultModelId)
            }
            val refreshedModels = dataRepository.getInstanceModels(instanceId, service).value
            val balance = balanceClient.fetch(service, dataRepository.getInstanceApiKey(instanceId))
            _state.update {
                it.copy(
                    onboarding = it.onboarding.copy(
                        modelOptions = refreshedModels.toImmutableList(),
                        selectedModelId = defaultModelId,
                        balance = balance,
                        isLoadingDetails = false,
                    ),
                )
            }
        }
    }

    /** Model picked in the onboarding dropdown: persists it on the just-added instance. */
    private fun onboardingSelectModel(modelId: String) {
        val onboarding = _state.value.onboarding
        if (onboarding.phase != OnboardingPhase.Active || !onboarding.isKeyAdded) return
        val service = Service.fromId(onboarding.serviceId ?: return) ?: return
        val instance = dataRepository.getConfiguredServiceInstances().firstOrNull { it.serviceId == service.id } ?: return
        dataRepository.updateInstanceSelectedModel(instance.instanceId, service, modelId)
        val models = dataRepository.getInstanceModels(instance.instanceId, service).value
        _state.update {
            it.copy(
                onboarding = it.onboarding.copy(
                    modelOptions = models.toImmutableList(),
                    selectedModelId = modelId,
                ),
            )
        }
    }

    /**
     * «Далее» between the wizard steps (1 provider → 2 sign-up → 3 key): persists the step
     * so a resume reopens the wizard here, and remembers which provider the steps 2/3 serve.
     */
    private fun onboardingGoToStep(step: Int, serviceId: String?) {
        val onboarding = _state.value.onboarding
        if (onboarding.phase != OnboardingPhase.Active || onboarding.isChecking) return
        val target = step.coerceIn(1, 4)
        dataRepository.setOnboardingStep(target)
        _state.update {
            it.copy(
                onboarding = it.onboarding.copy(
                    step = target,
                    error = null,
                    serviceId = serviceId ?: it.onboarding.serviceId,
                ),
            )
        }
    }

    /** «Готово» after the green state: finishes onboarding like the old check success did. */
    private fun onboardingConfirmKey() {
        val onboarding = _state.value.onboarding
        if (onboarding.phase != OnboardingPhase.Active || !onboarding.isKeyAdded) return
        dataRepository.setOnboardingDone(true)
        dataRepository.setOnboardingFinishedStep(false)
        _state.update { it.copy(onboarding = it.onboarding.copy(phase = OnboardingPhase.Finished, error = null)) }
    }

    /**
     * A check verdict (error / added) belongs to the provider it was produced for
     * (03-key-states §3: another card → empty state). Called on a provider switch and
     * on a wizard restart, so a stale red/green never shows under an unchecked provider.
     * The catalog, the picked model and the balance belong to the checked provider too.
     */
    private fun onboardingClearKeyState() {
        _state.update {
            it.copy(
                onboarding = it.onboarding.copy(
                    isChecking = false,
                    error = null,
                    isKeyAdded = false,
                    modelOptions = emptyList(),
                    selectedModelId = null,
                    balance = null,
                    isLoadingDetails = false,
                ),
            )
        }
    }

    private fun onboardingSkip() {
        dataRepository.setOnboardingDone(true)
        dataRepository.setOnboardingFinishedStep(true)
        _state.update { it.copy(onboarding = it.onboarding.copy(phase = OnboardingPhase.Skipped, isChecking = false, error = null)) }
    }

    private fun onboardingResume() {
        dataRepository.setOnboardingDone(false)
        dataRepository.setOnboardingFinishedStep(false)
        _state.update { it.copy(onboarding = it.onboarding.copy(phase = OnboardingPhase.Active, error = null)) }
    }

    private fun onboardingChooseLocal() {
        val onboarding = _state.value.onboarding
        if (onboarding.phase != OnboardingPhase.Active) return
        if (!onboarding.showLocalLimits) {
            // First press only reveals the honest limits; the second confirms.
            _state.update { it.copy(onboarding = onboarding.copy(showLocalLimits = true)) }
            return
        }
        if (dataRepository.getConfiguredServiceInstances().none { it.serviceId == Service.LiteRT.id }) {
            dataRepository.addConfiguredService(Service.LiteRT.id)
        }
        dataRepository.setOnboardingDone(true)
        dataRepository.setOnboardingFinishedStep(false)
        _state.update { it.copy(onboarding = it.onboarding.copy(phase = OnboardingPhase.Finished, error = null)) }
        updateAvailableServices()
    }

    private fun onboardingDismiss() {
        _state.update { it.copy(onboarding = it.onboarding.copy(phase = OnboardingPhase.Hidden)) }
    }

    private fun regenerate() {
        dataRepository.regenerate()
        ask(null)
    }

    private fun loadConversation(id: String) {
        currentJob?.cancel()
        currentJob = null
        crowdAutoTurn.cancel()
        val conversation = dataRepository.savedConversations.value.find { it.id == id }
        val isInteractive = conversation?.type == Conversation.TYPE_INTERACTIVE
        dataRepository.setInteractiveMode(isInteractive)
        dataRepository.loadConversation(id)
        _state.update {
            it.copy(
                error = null,
                showFreeProviderSuggestions = false,
                isInteractiveMode = isInteractive,
                isLoading = false,
                composerPrefill = null,
            )
        }
    }

    private fun deleteConversation(id: String) {
        commitPendingConversationDeletion()
        _state.update { it.copy(pendingConversationDeletion = id) }
        pendingConversationDeleteJob = viewModelScope.launch(backgroundDispatcher) {
            delay(4.seconds)
            dataRepository.deleteConversation(id)
            _state.update { it.copy(pendingConversationDeletion = null) }
        }
    }

    private fun undoDeleteConversation() {
        pendingConversationDeleteJob?.cancel()
        pendingConversationDeleteJob = null
        _state.update { it.copy(pendingConversationDeletion = null) }
    }

    private fun commitPendingConversationDeletion() {
        pendingConversationDeleteJob?.cancel()
        pendingConversationDeleteJob = null
        val pendingId = _state.value.pendingConversationDeletion ?: return
        _state.update { it.copy(pendingConversationDeletion = null) }
        viewModelScope.launch(backgroundDispatcher) {
            dataRepository.deleteConversation(pendingId)
        }
    }

    override fun onCleared() {
        commitPendingConversationDeletion()
        // An active wizard the user walked away from counts as interrupted: the next
        // launch shows the final card instead of restarting the whole flow (§5.5).
        if (_state.value.onboarding.phase == OnboardingPhase.Active) {
            dataRepository.setOnboardingFinishedStep(true)
        }
        // The scheduler lives longer than this ViewModel (it's a singleton driving the
        // Android foreground service). Reset the predicate so the daemon path keeps
        // running without a stale reference to a dead state flow. The foreground-visible
        // signal (`appInForeground`) is tracked separately on Android: ActivityLifecycle
        // Callbacks in `PotsApplication` count the app's own started activities, skipping
        // the overlay's transparent helpers (consent frame, text field) — ViewModel
        // lifecycle is too narrow (survives backgrounding).
        taskScheduler.isLoadingCheck = { false }
        super.onCleared()
    }

    private fun clearUnreadHeartbeat() {
        dataRepository.clearUnreadHeartbeat()
    }

    private fun sendSmsDraft(draftId: String) {
        viewModelScope.launch(backgroundDispatcher) {
            dataRepository.sendSmsDraft(draftId)
        }
    }

    private fun discardSmsDraft(draftId: String) {
        viewModelScope.launch(backgroundDispatcher) {
            dataRepository.discardSmsDraft(draftId)
        }
    }

    private fun startNewChat(composerPrefill: String? = null) {
        currentJob?.cancel()
        currentJob = null
        crowdAutoTurn.cancel()
        dataRepository.startNewChat()
        dataRepository.setInteractiveMode(false)
        _state.update {
            it.copy(
                error = null,
                showFreeProviderSuggestions = false,
                isInteractiveMode = false,
                isLoading = false,
                composerPrefill = composerPrefill,
                miniAppDraftId = null,
                editingMiniAppId = null,
                editingMiniAppName = null,
                editingMiniAppDescription = null,
                editingMiniAppIcon = null,
            )
        }
    }

    /**
     * Remembers where the character was put.
     *
     * The settings screen owns his appearance, but where the user dropped
     * him is a chat thing, so it is written through the same store.
     */
    private fun setPotsikLook(look: PotsikLook) {
        dataRepository.setPotsikLook(look)
    }

    private fun activateAgentProfile(profileId: String) {
        if (profileId == dataRepository.getActiveAgentProfile().id) return
        currentJob?.cancel()
        currentJob = null
        _state.update { it.copy(isLoading = false, error = null, showFreeProviderSuggestions = false) }
        viewModelScope.launch(backgroundDispatcher) {
            dataRepository.activateAgentProfile(profileId)
            _state.update { it.copy(isInteractiveMode = false, isLoading = false, error = null) }
        }
    }

    private fun consumeComposerPrefill() {
        _state.update { it.copy(composerPrefill = null) }
    }

    private fun consumeStartHandsFree() {
        _state.update { it.copy(startHandsFreeRequested = false) }
    }

    private fun enterInteractiveMode() {
        dataRepository.startNewChat()
        dataRepository.setInteractiveMode(true)
        _state.update {
            it.copy(
                isInteractiveMode = true,
                error = null,
                showFreeProviderSuggestions = false,
                miniAppDraftId = Uuid.random().toString(),
                editingMiniAppId = null,
                editingMiniAppName = null,
                editingMiniAppDescription = null,
                editingMiniAppIcon = null,
            )
        }
    }

    private fun exitInteractiveMode() {
        currentJob?.cancel()
        currentJob = null
        dataRepository.startNewChat()
        dataRepository.setInteractiveMode(false)
        _state.update {
            it.copy(
                isInteractiveMode = false,
                isLoading = false,
                error = null,
                showFreeProviderSuggestions = false,
                miniAppDraftId = null,
                editingMiniAppId = null,
                editingMiniAppName = null,
                editingMiniAppDescription = null,
                editingMiniAppIcon = null,
            )
        }
    }

    private fun resubmit(messageId: String, event: String, data: Map<String, String>) {
        if (_state.value.isLoading) return
        dataRepository.truncateFrom(messageId)
        submitUiCallback(event, data)
    }

    private fun goBackInteractiveMode() {
        val userCount = dataRepository.chatHistory.value.count { it.role == History.Role.USER }
        if (userCount <= 1) {
            // Go back to initial prompt — clear history but stay in interactive mode
            dataRepository.clearHistory()
        } else {
            dataRepository.popLastExchange()
        }
    }

    /**
     * Settings → «Онбординг»: reopens the first-launch wizard from its first step.
     *
     * The wizard renders in the empty-chat slot, so the chat is reset first; the flags are the
     * same ones the «продолжить» card writes, no new state is involved. The saved step is
     * rewound to 1 — a user who already finished the wizard would otherwise land on step 4.
     */
    fun restartOnboarding() {
        dataRepository.setOnboardingStep(1)
        startNewChat()
        onboardingResume()
        // A finished add must not leak into the reopened wizard: the field would open
        // already-disabled («Добавлено») with no way to add another service.
        _state.update {
            it.copy(onboarding = it.onboarding.copy(step = 1, showLocalLimits = false, isChecking = false, isKeyAdded = false))
        }
    }

    fun refreshSettings() {
        updateAvailableServices()
        viewModelScope.launch(backgroundDispatcher) {
            dataRepository.restoreCurrentConversation()
            presetInteractiveModeForCurrentConversation()
        }
    }

    /**
     * Resolves the interactive mode flag from the currently-loaded conversation, or — when
     * there is no loaded conversation (new empty chat) — falls back to the persisted flag.
     */
    private fun presetInteractiveModeForCurrentConversation() {
        val currentId = dataRepository.currentConversationId.value
        val conversation = dataRepository.savedConversations.value.find { it.id == currentId }
        val isInteractive = if (conversation != null) {
            conversation.type == Conversation.TYPE_INTERACTIVE
        } else {
            dataRepository.isInteractiveModeActive()
        }
        dataRepository.setInteractiveMode(isInteractive)
        _state.update { it.copy(isInteractiveMode = isInteractive) }
    }
}
