@file:OptIn(
    ExperimentalFoundationApi::class,
)

package com.pusios.pots.ui.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Alignment.Companion.BottomCenter
import androidx.compose.ui.Alignment.Companion.CenterEnd
import androidx.compose.ui.Alignment.Companion.CenterHorizontally
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pusios.pots.BackIcon
import com.pusios.pots.Platform
import com.pusios.pots.TerminalLine
import com.pusios.pots.companion.CompanionController
import com.pusios.pots.companion.CompanionStatus
import com.pusios.pots.currentPlatform
import com.pusios.pots.data.AgentProfile
import com.pusios.pots.data.AppSettings
import com.pusios.pots.data.Service
import com.pusios.pots.data.SttEngine
import com.pusios.pots.data.supportsAgenticFlows
import com.pusios.pots.getBackgroundDispatcher
import com.pusios.pots.handsfree.HandsFreeController
import com.pusios.pots.handsfree.HandsFreeStatus
import com.pusios.pots.handsfree.applyDictation
import com.pusios.pots.handsfree.createSessionRoutedSpeechToText
import com.pusios.pots.onDragAndDropEventDropped
import com.pusios.pots.permissionQualifier
import com.pusios.pots.ui.background.screenBackground
import com.pusios.pots.ui.build.PotsBuildScreen
import com.pusios.pots.ui.chat.composables.AdbConfirmDialog
import com.pusios.pots.ui.chat.composables.AgentProfileHandoffOverlay
import com.pusios.pots.ui.chat.composables.AgentProfilesToolbar
import com.pusios.pots.ui.chat.composables.BackendApprovalDialog
import com.pusios.pots.ui.chat.composables.BotMessage
import com.pusios.pots.ui.chat.composables.ChatHistorySheet
import com.pusios.pots.ui.chat.composables.CircleIconButton
import com.pusios.pots.ui.chat.composables.EmptyState
import com.pusios.pots.ui.chat.composables.ErrorMessage
import com.pusios.pots.ui.chat.composables.FreeProviderSuggestionsPanel
import com.pusios.pots.ui.chat.composables.HandsFreeRecordingBar
import com.pusios.pots.ui.chat.composables.HeartbeatBanner
import com.pusios.pots.ui.chat.composables.OnboardingFinalCard
import com.pusios.pots.ui.chat.composables.OnboardingSuccessCard
import com.pusios.pots.ui.chat.composables.OnboardingWizardCard
import com.pusios.pots.ui.chat.composables.PendingSmsBanners
import com.pusios.pots.ui.chat.composables.PotsPlatform
import com.pusios.pots.ui.chat.composables.QuestionInput
import com.pusios.pots.ui.chat.composables.ServiceSelector
import com.pusios.pots.ui.chat.composables.TokenStatsDialog
import com.pusios.pots.ui.chat.composables.TopBar
import com.pusios.pots.ui.chat.composables.TrailingIcon
import com.pusios.pots.ui.chat.composables.UserMessage
import com.pusios.pots.ui.chat.composables.VoiceNoteRecordingBar
import com.pusios.pots.ui.chat.composables.WaitingResponseRow
import com.pusios.pots.ui.chat.composables.uiErrorText
import com.pusios.pots.ui.components.VerticalScrollbarForList
import com.pusios.pots.ui.components.animatedGradientBorder
import com.pusios.pots.ui.dynamicui.FrozenSubmission
import com.pusios.pots.ui.dynamicui.LocalMiniAppRuntime
import com.pusios.pots.ui.dynamicui.PotsUiRenderer
import com.pusios.pots.ui.dynamicui.toSpeakableText
import com.pusios.pots.ui.handCursor
import com.pusios.pots.ui.markdown.PotsUiBlock
import com.pusios.pots.ui.markdown.parseMarkdown
import com.pusios.pots.ui.miniapp.MiniAppRunnerScreen
import com.pusios.pots.ui.miniapp.MiniAppSaveStats
import com.pusios.pots.ui.miniapp.MiniAppSession
import com.pusios.pots.ui.miniapp.MiniAppTopBar
import com.pusios.pots.ui.miniapp.MiniAppsGlassToolbar
import com.pusios.pots.ui.miniapp.MiniAppsSheet
import com.pusios.pots.ui.miniapp.saveStats
import com.pusios.pots.ui.potsik.LocalPotsikStage
import com.pusios.pots.ui.potsik.PotsikAnchor
import com.pusios.pots.ui.potsik.PotsikAnchorKind
import com.pusios.pots.ui.potsik.PotsikOnboardingSlot
import com.pusios.pots.ui.potsik.PotsikOverlay
import com.pusios.pots.ui.potsik.PotsikPhase
import com.pusios.pots.ui.potsik.PotsikStage
import com.pusios.pots.ui.sandbox.SandboxTabsContent
import com.pusios.pots.ui.settings.SandboxUiState
import com.pusios.pots.ui.settings.SandboxViewModel
import com.pusios.pots.ui.tts.PotsTextToSpeech
import com.pusios.pots.ui.tts.sayChunked
import com.pusios.pots.ui.voicenotes.VoiceNoteSheet
import com.pusios.pots.voicenotes.VoiceNoteController
import com.pusios.pots.voicenotes.VoiceNoteNotice
import com.pusios.pots.voicenotes.VoiceNoteRecorder
import com.pusios.pots.voicenotes.VoiceNoteStore
import com.pusios.pots.voicenotes.VoiceNoteUiState
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import nl.marc_apps.tts.errors.TextToSpeechSynthesisInterruptedError
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.fallback_answered_by
import pots.composeapp.generated.resources.fallback_service_failed
import pots.composeapp.generated.resources.fallback_trying_next
import pots.composeapp.generated.resources.hands_free_camera_permission_denied
import pots.composeapp.generated.resources.hands_free_camera_start_failed
import pots.composeapp.generated.resources.hands_free_camera_unavailable
import pots.composeapp.generated.resources.ic_miniapp_library
import pots.composeapp.generated.resources.ic_miniapp_new
import pots.composeapp.generated.resources.ic_miniapp_save
import pots.composeapp.generated.resources.ic_stop
import pots.composeapp.generated.resources.interactive_title
import pots.composeapp.generated.resources.interactive_ui_parsing_failed
import pots.composeapp.generated.resources.interactive_welcome_subtitle
import pots.composeapp.generated.resources.interactive_welcome_title
import pots.composeapp.generated.resources.mini_app_cancel
import pots.composeapp.generated.resources.mini_app_description_label
import pots.composeapp.generated.resources.mini_app_icon_label
import pots.composeapp.generated.resources.mini_app_library_content_description
import pots.composeapp.generated.resources.mini_app_name_label
import pots.composeapp.generated.resources.mini_app_new_content_description
import pots.composeapp.generated.resources.mini_app_save
import pots.composeapp.generated.resources.mini_app_save_backend_collections
import pots.composeapp.generated.resources.mini_app_save_backend_empty
import pots.composeapp.generated.resources.mini_app_save_backend_files
import pots.composeapp.generated.resources.mini_app_save_backend_records
import pots.composeapp.generated.resources.mini_app_save_backend_screens
import pots.composeapp.generated.resources.mini_app_save_backend_title
import pots.composeapp.generated.resources.mini_app_save_content_description
import pots.composeapp.generated.resources.mini_app_save_pin
import pots.composeapp.generated.resources.mini_app_save_title
import pots.composeapp.generated.resources.pots_voice_note_deleted
import pots.composeapp.generated.resources.pots_voice_note_draft_saved
import pots.composeapp.generated.resources.pots_voice_note_failed
import pots.composeapp.generated.resources.pots_voice_note_failed_kept
import pots.composeapp.generated.resources.pots_voice_note_not_supported
import pots.composeapp.generated.resources.pots_voice_note_operation_failed
import pots.composeapp.generated.resources.pots_voice_note_saved
import pots.composeapp.generated.resources.pots_voice_note_synced
import pots.composeapp.generated.resources.pots_voice_note_translate_failed
import pots.composeapp.generated.resources.pots_voice_note_translated_done
import pots.composeapp.generated.resources.pots_voice_note_updated
import pots.composeapp.generated.resources.pots_voice_notes_open
import pots.composeapp.generated.resources.scroll_to_bottom_content_description
import kotlin.math.roundToInt

@Composable
fun ChatScreen(
    viewModel: ChatViewModel = koinViewModel(),
    textToSpeech: PotsTextToSpeech?,
    onNavigateToSettings: () -> Unit,
    isSandboxAvailable: Boolean = false,
    isPotsBuildAvailable: Boolean = false,
    navigationTabBar: (@Composable () -> Unit)? = null,
) {
    val uiState by viewModel.state.collectAsStateWithLifecycle()
    val potsikStage: PotsikStage = koinInject()

    ChatScreenContent(
        uiState = uiState,
        textToSpeech = textToSpeech,
        onNavigateToSettings = onNavigateToSettings,
        isSandboxAvailable = isSandboxAvailable,
        isPotsBuildAvailable = isPotsBuildAvailable,
        navigationTabBar = navigationTabBar,
        potsikStage = potsikStage,
    )
}

@Composable
fun ChatScreenContent(
    uiState: ChatUiState,
    textToSpeech: PotsTextToSpeech? = null,
    onNavigateToSettings: () -> Unit = {},
    isSandboxAvailable: Boolean = false,
    isPotsBuildAvailable: Boolean = false,
    navigationTabBar: (@Composable () -> Unit)? = null,
    initialSandboxOpen: Boolean = false,
    previewSandboxState: SandboxUiState? = null,
    previewSandboxLines: ImmutableList<TerminalLine> = persistentListOf(),
    potsikStage: PotsikStage? = null,
) {
    // Pots Build is a transient surface, not a conversation — unlike interactive
    // mode it needs no persistence beyond surviving configuration changes.
    var isPotsBuildOpen by rememberSaveable { mutableStateOf(false) }
    // A saved app can run over the chat without becoming a navigation destination.
    var runningMiniAppId by rememberSaveable { mutableStateOf<String?>(null) }
    var profileHandoff by remember { mutableStateOf<Pair<AgentProfile, AgentProfile>?>(null) }
    // Hoisted out of ChatModeScreen so the hands-free loop can write the
    // recognised text into it and clear it once the transcript is submitted.
    var questionInputText by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(""))
    }
    // The character's stage. The app hands in the one the agent's tool writes
    // to; a preview that has no app behind it gets its own.
    val screenKeyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(uiState.isLoading) {
        if (uiState.isLoading) screenKeyboardController?.hide()
    }
    val stage = potsikStage ?: remember { PotsikStage() }

    // Where he was left is the chat's business, so it is written back into
    // the look the settings own — but only when the placement mode says a
    // move is worth keeping.
    val currentLook by rememberUpdatedState(uiState.potsikLook)
    DisposableEffect(stage) {
        stage.onMoved = { x, y ->
            uiState.actions.setPotsikLook(currentLook.copy(pinnedX = x, pinnedY = y))
        }
        onDispose { stage.onMoved = null }
    }

    // The hands-free voice loop. The recognizer is created once per engine
    // selection and released with the screen; it re-decides the engine on every
    // session start, so a model downloaded while the chat is open is used by
    // the next phrase rather than after a restart. The controller owns the
    // listen → speak cycle.
    val isPreview = LocalInspectionMode.current
    val appSettings: com.pusios.pots.data.AppSettings? = if (!isPreview) koinInject() else null
    // Live camera: the DI controller is shared with the send path (ChatViewModel) and the
    // camera_capture tool; the screen binds the platform gateway for its lifetime.
    val cameraController: com.pusios.pots.camera.HandsFreeCameraController? = if (!isPreview) koinInject() else null
    val cameraGateway = com.pusios.pots.camera.rememberCameraGateway()
    DisposableEffect(cameraController, cameraGateway) {
        cameraController?.bindGateway(cameraGateway)
        onDispose { cameraController?.unbindGateway() }
    }
    val sttEngine by (appSettings?.sttEngineFlow ?: remember { MutableStateFlow(SttEngine.System) })
        .collectAsStateWithLifecycle()
    val sttVoskModel by (appSettings?.sttVoskModelFlow ?: remember { MutableStateFlow(AppSettings.DEFAULT_STT_VOSK_MODEL) })
        .collectAsStateWithLifecycle()
    val sttNeuralModel by (appSettings?.sttNeuralModelFlow ?: remember { MutableStateFlow(AppSettings.DEFAULT_STT_NEURAL_MODEL) })
        .collectAsStateWithLifecycle()
    val speechToText = remember(sttEngine, sttVoskModel, sttNeuralModel) {
        createSessionRoutedSpeechToText(sttEngine, sttVoskModel, sttNeuralModel)
    }
    val handsFreeScope = rememberCoroutineScope()
    val handsFree = remember(textToSpeech, speechToText) {
        HandsFreeController(
            scope = handsFreeScope,
            textToSpeech = textToSpeech,
            speechToText = speechToText,
            onSubmit = { question ->
                screenKeyboardController?.hide()
                // The transcript was dictated into the composer; it is gone from
                // the field now that it is a message.
                questionInputText = TextFieldValue("")
                uiState.actions.ask(question)
            },
        )
    }
    DisposableEffect(speechToText) {
        onDispose {
            speechToText?.cancel()
            speechToText?.release()
        }
    }

    // Голосовые заметки: те же STT/микрофон, что у диктовки, но отдельный
    // ручной диктофон с потоковой записью WAV. На платформах без файлового
    // хранилища заметок (iOS/wasm) режим честно недоступен.
    val voiceNotesSupported = !isPreview &&
        currentPlatform !is Platform.Web &&
        currentPlatform !is Platform.Mobile.Ios
    val voiceNoteStore: VoiceNoteStore? = if (voiceNotesSupported) koinInject<VoiceNoteStore>() else null
    val voiceNoteRecorder: VoiceNoteRecorder? = if (voiceNotesSupported) koinInject<VoiceNoteRecorder>() else null
    val voiceNotes = remember(speechToText, voiceNoteStore, voiceNoteRecorder) {
        if (voiceNoteStore != null && voiceNoteRecorder != null) {
            VoiceNoteController(
                scope = handsFreeScope,
                speechToText = speechToText,
                recorder = voiceNoteRecorder,
                store = voiceNoteStore,
            )
        } else {
            null
        }
    }
    val fallbackVoiceNoteState = remember { MutableStateFlow(VoiceNoteUiState()) }
    val voiceNoteState by (voiceNotes?.state ?: fallbackVoiceNoteState).collectAsStateWithLifecycle()
    DisposableEffect(voiceNotes) {
        onDispose { voiceNotes?.cancel() }
    }

    // Shared text opens a new chat; leave Pots Build so the composer is visible.
    LaunchedEffect(uiState.composerPrefill) {
        if (uiState.composerPrefill != null && isPotsBuildOpen) {
            isPotsBuildOpen = false
        }
    }

    // Потсик, one copy, drawn over the whole app: the chat, the mini-app
    // runner, the build screen. The stage holds where he is, so the agent's
    // tool and the user's own dragging both move the same character.
    val potsikPhase = when {
        uiState.isLoading -> PotsikPhase.WORKING
        uiState.isSpeaking -> PotsikPhase.SPEAKING
        uiState.error != null -> PotsikPhase.ERROR
        else -> PotsikPhase.IDLE
    }
    val runningTool = rememberExecutingTools(uiState.history).tools.lastOrNull()?.first

    CompositionLocalProvider(LocalPotsikStage provides stage) {
        Box(Modifier.fillMaxSize()) {
            when {
                runningMiniAppId != null -> MiniAppRunnerScreen(
                    appId = runningMiniAppId!!,
                    onExit = { runningMiniAppId = null },
                    onEdit = { id ->
                        runningMiniAppId = null
                        uiState.actions.editMiniApp(id)
                    },
                    onRunAutomation = { id, automationId ->
                        runningMiniAppId = null
                        uiState.actions.runMiniAppAutomation(id, automationId)
                    },
                    onRunAgent = { id, prompt ->
                        runningMiniAppId = null
                        uiState.actions.runMiniAppPrompt(id, prompt)
                    },
                )

                uiState.isInteractiveMode && !uiState.isRestoring -> InteractiveModeScreen(
                    uiState = uiState,
                    onOpenMiniApp = { runningMiniAppId = it },
                )

                isPotsBuildOpen -> PotsBuildScreen(onExit = { isPotsBuildOpen = false })

                else -> ChatModeScreen(
                    uiState = uiState,
                    textToSpeech = textToSpeech,
                    handsFree = handsFree,
                    cameraController = cameraController,
                    cameraGateway = cameraGateway,
                    questionInputText = questionInputText,
                    onQuestionInputTextChange = { questionInputText = it },
                    onNavigateToSettings = onNavigateToSettings,
                    isSandboxAvailable = isSandboxAvailable,
                    onOpenPotsBuild = { isPotsBuildOpen = true }.takeIf { isPotsBuildAvailable },
                    navigationTabBar = navigationTabBar,
                    initialSandboxOpen = initialSandboxOpen,
                    previewSandboxState = previewSandboxState,
                    previewSandboxLines = previewSandboxLines,
                    onOpenMiniApp = { runningMiniAppId = it },
                    voiceNotes = voiceNotes,
                    voiceNoteState = voiceNoteState,
                    onSelectAgentProfile = { incoming ->
                        if (incoming.id == uiState.activeAgentProfileId || profileHandoff != null) return@ChatModeScreen
                        val outgoing = uiState.agentProfiles.firstOrNull { it.id == uiState.activeAgentProfileId }
                        if (outgoing == null || (!outgoing.potsikLook.isVisible && !incoming.potsikLook.isVisible)) {
                            uiState.actions.activateAgentProfile(incoming.id)
                        } else {
                            profileHandoff = outgoing to incoming
                        }
                    },
                )
            }

            // The character, drawn over everything. The anchors the layout sets
            // say where he belongs; with none of them on screen he stands in
            // the corner, which is what the sections outside the chat want.
            PotsikOverlay(
                stage = stage,
                look = if (profileHandoff == null) uiState.potsikLook else uiState.potsikLook.copy(isVisible = false),
                phase = potsikPhase,
                toolName = runningTool,
                // A pinch is the only size dial there is: it ends on a size,
                // and that size is written into the look so it survives a
                // restart — and sizes the desktop window to match.
                onSizeChanged = { scale ->
                    uiState.actions.setPotsikLook(currentLook.copy(sizeScale = scale))
                },
            )
            profileHandoff?.let { (outgoing, incoming) ->
                AgentProfileHandoffOverlay(
                    stage = stage,
                    outgoing = outgoing,
                    incoming = incoming,
                    onActivateIncoming = {
                        uiState.actions.activateAgentProfile(incoming.id)
                    },
                    onFinished = { profileHandoff = null },
                )
            }
        }
    }
}

// --- Interactive Mode ---

@Composable
private fun InteractiveModeScreen(
    uiState: ChatUiState,
    onOpenMiniApp: (String) -> Unit = {},
) {
    val maxInputTokens = remember(uiState.history) {
        uiState.history.asReversed().firstNotNullOfOrNull { it.turnMetrics?.contextWindowTokens } ?: 0
    }
    val potsikStage = LocalPotsikStage.current
    val snackbarHostState = remember { SnackbarHostState() }

    // Intercept system back to exit interactive mode instead of closing the app
    com.pusios.pots.PlatformBackHandler(enabled = true) {
        uiState.actions.exitInteractiveMode()
    }

    val hasAssistantResponse = remember(uiState.history) {
        uiState.history.any { it.role == History.Role.ASSISTANT }
    }
    // Interactive mode drives a tool-calling loop and emits pots-ui JSON, so the
    // switcher only lists services/models capable of agentic flows.
    val interactiveServices = remember(uiState.availableServices) {
        uiState.availableServices
            .filter { supportsAgenticFlows(it.serviceId, it.modelId) }
            .toImmutableList()
    }
    var inputExpanded by remember { mutableStateOf(true) }
    val isPreview = LocalInspectionMode.current
    val miniAppRepository: com.pusios.pots.data.miniapp.MiniAppRepository? = if (!isPreview) koinInject() else null
    val draftId = uiState.miniAppDraftId ?: uiState.currentConversationId
    val draftSession = remember(draftId, miniAppRepository) {
        draftId?.let { id -> miniAppRepository?.let { MiniAppSession(id, it) } }
    }
    var showSaveDialog by remember { mutableStateOf(false) }
    var showLibrary by remember { mutableStateOf(false) }
    LaunchedEffect(hasAssistantResponse, uiState.history.size) {
        if (hasAssistantResponse) inputExpanded = false
    }
    val showFullInput = inputExpanded && !uiState.isLoading
    var questionInputText by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(""))
    }

    Box(
        Modifier
            .fillMaxSize()
            .screenBackground()
            .navigationBarsPadding()
            .statusBarsPadding()
            .imePadding(),
    ) {
        Column(Modifier.fillMaxSize()) {
            // Top bar with back and close
            Box(
                Modifier.onGloballyPositioned { coords ->
                    runCatching { potsikStage.setTopInset(coords.boundsInWindow().bottom - potsikStage.areaOrigin.value.y) }
                },
            ) {
                InteractiveModeTopBar(
                    title = uiState.editingMiniAppName ?: stringResource(Res.string.interactive_title),
                    icon = uiState.editingMiniAppIcon ?: "🧩",
                    onBack = uiState.actions.goBackInteractiveMode,
                    onExit = uiState.actions.exitInteractiveMode,
                    onNew = uiState.actions.newMiniAppSession,
                    onSave = { showSaveDialog = true },
                    onOpenLibrary = { showLibrary = true },
                    isLoading = uiState.isLoading,
                    showBack = hasAssistantResponse,
                )
            }

            Box(
                modifier = Modifier.fillMaxSize(),
            ) {
                // Content area fills remaining space
                if (!hasAssistantResponse && !uiState.isLoading) {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        // The character is drawn once, over the whole chat,
                        // so this is only the place he belongs — the overlay
                        // reads the anchor and puts him there.
                        PotsikAnchor(
                            kind = PotsikAnchorKind.EMPTY,
                            size = 132.dp,
                        )
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = stringResource(Res.string.interactive_welcome_title),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            text = stringResource(Res.string.interactive_welcome_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                } else {
                    CompositionLocalProvider(LocalMiniAppRuntime provides draftSession) {
                        SelectionContainer {
                            InteractiveModeContent(
                                uiState = uiState,
                                modifier = Modifier.fillMaxSize(),
                                bottomPadding = 88.dp,
                            )
                        }
                    }
                }

                // Full QuestionInput stays in the column flow
                if (showFullInput) {
                    QuestionInput(
                        modifier = Modifier.align(Alignment.BottomEnd),
                        files = uiState.files,
                        addFile = uiState.actions.addFile,
                        removeFile = uiState.actions.removeFile,
                        ask = {
                            inputExpanded = false
                            uiState.actions.ask(it)
                        },
                        supportedFileExtensions = uiState.supportedFileExtensions,
                        textState = questionInputText,
                        onTextStateChange = { questionInputText = it },
                        isLoading = uiState.isLoading,
                        cancel = uiState.actions.cancel,
                        availableServices = interactiveServices,
                        onSelectService = uiState.actions.selectService,
                        installedSkills = uiState.installedSkills,
                        maxInputTokens = maxInputTokens,
                    )
                }
            }
        }

        // Animated gradient frame signals the AI is working, mirroring the
        // "Start Interactive UI" button's border on the empty state.
        if (uiState.isLoading) {
            Box(
                Modifier
                    .matchParentSize()
                    .animatedGradientBorder(cornerRadius = 28.dp),
            )
        }

        // Collapsed pill floats over content at the bottom-end
        if (!showFullInput) {
            val gradientBrush = com.pusios.pots.ui.gradientBrush
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
                    .height(56.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(28.dp))
                    .border(
                        BorderStroke(2.dp, gradientBrush),
                        RoundedCornerShape(28.dp),
                    )
                    .handCursor()
                    .padding(horizontal = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (uiState.isLoading) {
                    TrailingIcon(
                        icon = Res.drawable.ic_stop,
                        onClick = { uiState.actions.cancel() },
                        isPulsing = true,
                    )
                } else {
                    CircleIconButton(
                        icon = Icons.Default.Edit,
                        onClick = { inputExpanded = true },
                    )
                }
                if (interactiveServices.size > 1) {
                    ServiceSelector(
                        services = interactiveServices,
                        onSelectService = uiState.actions.selectService,
                    )
                }
            }
        }

        // The working tile, exactly as the chat shows it: the character
        // stands in it while the request runs, and the engine plays its
        // random working playlist.
        if (uiState.isLoading) {
            Box(
                modifier = Modifier
                    .align(BottomCenter)
                    .padding(bottom = 88.dp),
            ) {
                WaitingResponseRow(
                    executingTools = remember { kotlinx.collections.immutable.persistentListOf() },
                )
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(BottomCenter).padding(bottom = 80.dp),
        ) { data ->
            Snackbar(snackbarData = data)
        }
    }

    if (showSaveDialog) {
        // Preview what the save will persist: screens plus the backend linked
        // to the draft (declared collections, staged records, files).
        val stats = remember(draftId, uiState.history, miniAppRepository) {
            val repository = miniAppRepository
            val id = uiState.editingMiniAppId ?: draftId
            if (repository == null || id == null) {
                null
            } else {
                repository.saveStats(id, uiState.currentConversationId, distinctMiniAppScreens(uiState.history).size)
            }
        }
        val isNewApp = uiState.editingMiniAppId == null
        MiniAppSaveDialog(
            initialName = uiState.editingMiniAppName ?: "",
            initialDescription = uiState.editingMiniAppDescription ?: "",
            initialIcon = uiState.editingMiniAppIcon ?: "🧩",
            stats = stats,
            showPin = isNewApp,
            onDismiss = { showSaveDialog = false },
            onSave = { name, description, icon, pinToToolbar ->
                showSaveDialog = false
                uiState.actions.saveMiniApp(name, description, icon, pinToToolbar)
            },
        )
    }

    if (showLibrary) {
        MiniAppsSheet(
            onDismiss = { showLibrary = false },
            onOpen = { id ->
                showLibrary = false
                onOpenMiniApp(id)
            },
            onEdit = { id ->
                showLibrary = false
                uiState.actions.editMiniApp(id)
            },
        )
    }
}

@Composable
private fun MiniAppSaveDialog(
    initialName: String,
    initialDescription: String,
    initialIcon: String,
    stats: MiniAppSaveStats?,
    showPin: Boolean,
    onDismiss: () -> Unit,
    onSave: (name: String, description: String, icon: String, pinToToolbar: Boolean) -> Unit,
) {
    var name by remember(initialName) { mutableStateOf(initialName.ifBlank { "My mini-app" }) }
    var description by remember(initialDescription) { mutableStateOf(initialDescription) }
    var icon by remember(initialIcon) { mutableStateOf(initialIcon) }
    var pin by remember(showPin) { mutableStateOf(showPin) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.mini_app_save_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(Res.string.mini_app_name_label)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text(stringResource(Res.string.mini_app_description_label)) },
                    minLines = 2,
                )
                OutlinedTextField(
                    value = icon,
                    onValueChange = { icon = it.take(4) },
                    label = { Text(stringResource(Res.string.mini_app_icon_label)) },
                    singleLine = true,
                )
                if (stats != null) {
                    SaveBackendPreview(stats)
                }
                if (showPin) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { pin = !pin }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = pin, onCheckedChange = { pin = it })
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(Res.string.mini_app_save_pin),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(name, description, icon, pin) }) {
                Text(stringResource(Res.string.mini_app_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.mini_app_cancel)) }
        },
    )
}

/**
 * The "what will be saved" block: screens plus the backend (declared
 * collections, staged records, files) the app is linked to.
 */
@Composable
private fun SaveBackendPreview(stats: MiniAppSaveStats) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            stringResource(Res.string.mini_app_save_backend_title),
            style = MaterialTheme.typography.labelLarge,
        )
        Text(
            stringResource(Res.string.mini_app_save_backend_screens, stats.screens),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (stats.hasBackend) {
            Text(
                stringResource(Res.string.mini_app_save_backend_collections, stats.collections),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                stringResource(Res.string.mini_app_save_backend_records, stats.records),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                stringResource(Res.string.mini_app_save_backend_files, stats.files),
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            Text(
                stringResource(Res.string.mini_app_save_backend_empty),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun InteractiveModeTopBar(
    title: String,
    icon: String,
    onBack: () -> Unit,
    onExit: () -> Unit,
    onNew: () -> Unit,
    onSave: () -> Unit,
    onOpenLibrary: () -> Unit,
    isLoading: Boolean,
    showBack: Boolean,
) {
    val iconColor = MaterialTheme.colorScheme.onSurface

    // The editor and the runner share one toolbar: back walks the session
    // history and pauses mid-request, exit closes the editor and never pauses —
    // on desktop there is no system back gesture to fall back on.
    MiniAppTopBar(
        title = title,
        icon = icon,
        canGoBack = showBack,
        onBack = onBack,
        backEnabled = !isLoading,
        onExit = onExit,
        trailing = {
            IconButton(
                onClick = onNew,
                enabled = !isLoading,
                modifier = Modifier.size(48.dp).handCursor(),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_miniapp_new),
                    contentDescription = stringResource(Res.string.mini_app_new_content_description),
                    tint = iconColor,
                )
            }
            IconButton(onClick = onSave, modifier = Modifier.size(48.dp).handCursor()) {
                Icon(
                    painter = painterResource(Res.drawable.ic_miniapp_save),
                    contentDescription = stringResource(Res.string.mini_app_save_content_description),
                    tint = iconColor,
                )
            }
            IconButton(onClick = onOpenLibrary, modifier = Modifier.size(48.dp).handCursor()) {
                Icon(
                    painter = painterResource(Res.drawable.ic_miniapp_library),
                    contentDescription = stringResource(Res.string.mini_app_library_content_description),
                    tint = iconColor,
                )
            }
        },
    )
}

@Composable
private fun InteractiveModeContent(
    uiState: ChatUiState,
    modifier: Modifier = Modifier,
    bottomPadding: androidx.compose.ui.unit.Dp = 0.dp,
) {
    val lastAssistant = remember(uiState.history) { uiState.history.lastRenderedAssistant() }

    Box(modifier.fillMaxWidth()) {
        if (uiState.isLoading && lastAssistant == null) {
            // First load — show centered loading
            Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                WaitingResponseRow(
                    executingTools = remember { kotlinx.collections.immutable.persistentListOf() },
                )
            }
        } else if (lastAssistant != null) {
            val contentId = lastAssistant.id
            AnimatedContent(
                targetState = contentId,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                modifier = Modifier.fillMaxSize(),
            ) { _ ->
                val blocks = remember(lastAssistant.content) { parseMarkdown(lastAssistant.content).blocks }
                val uiBlocks = blocks.filterIsInstance<PotsUiBlock>()

                if (uiBlocks.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 8.dp + bottomPadding),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (block in uiBlocks) {
                            PotsUiRenderer(
                                node = block.node,
                                isInteractive = !uiState.isLoading,
                                onCallback = { event, data ->
                                    uiState.actions.submitUiCallback(event, data)
                                },
                                wrapInCard = false,
                            )
                        }
                    }
                } else if (uiState.error == null) {
                    // AI responded with no valid pots-ui AND there's no API error underneath —
                    // this is a genuine parse failure (retries exhausted). When an API error is
                    // set, the ErrorMessage overlay below takes over with the correct message.
                    Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                        Column(horizontalAlignment = CenterHorizontally) {
                            Text(
                                text = stringResource(Res.string.interactive_ui_parsing_failed),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        // Error state
        uiState.error?.let { error ->
            Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                if (uiState.showFreeProviderSuggestions) {
                    FreeProviderSuggestionsPanel(
                        error = error,
                        retry = uiState.actions.retry,
                    )
                } else {
                    ErrorMessage(error = error, retry = uiState.actions.retry)
                }
            }
        }
    }
}

// --- Regular Chat Mode ---

@Composable
private fun ChatModeScreen(
    uiState: ChatUiState,
    textToSpeech: PotsTextToSpeech?,
    handsFree: HandsFreeController,
    cameraController: com.pusios.pots.camera.HandsFreeCameraController? = null,
    cameraGateway: com.pusios.pots.camera.CameraGateway? = null,
    questionInputText: TextFieldValue,
    onQuestionInputTextChange: (TextFieldValue) -> Unit,
    onNavigateToSettings: () -> Unit,
    isSandboxAvailable: Boolean,
    onOpenPotsBuild: (() -> Unit)?,
    navigationTabBar: (@Composable () -> Unit)?,
    initialSandboxOpen: Boolean = false,
    previewSandboxState: SandboxUiState? = null,
    previewSandboxLines: ImmutableList<TerminalLine> = persistentListOf(),
    onOpenMiniApp: (String) -> Unit = {},
    onSelectAgentProfile: (AgentProfile) -> Unit = {},
    voiceNotes: VoiceNoteController? = null,
    voiceNoteState: VoiceNoteUiState = VoiceNoteUiState(),
) {
    val maxInputTokens = remember(uiState.history) {
        uiState.history.asReversed().firstNotNullOfOrNull { it.turnMetrics?.contextWindowTokens } ?: 0
    }
    val potsikStage = LocalPotsikStage.current
    var showHistorySheet by remember { mutableStateOf(false) }
    var showVoiceNotes by remember { mutableStateOf(false) }
    var showAgentProfilesToolbar by remember { mutableStateOf(false) }
    var showMiniAppsToolbar by rememberSaveable { mutableStateOf(false) }
    var showMiniAppsSheet by remember { mutableStateOf(false) }
    var showTokenStats by remember { mutableStateOf(false) }
    var crowdDetailsTaskId by remember { mutableStateOf<String?>(null) }
    var isSandboxOpen by rememberSaveable { mutableStateOf(initialSandboxOpen) }
    var isMediaOpen by rememberSaveable { mutableStateOf(false) }
    var voiceState by remember { mutableStateOf(PotsVoiceState()) }
    val platformScope = rememberCoroutineScope()
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val snackbarHostState = remember { SnackbarHostState() }

    // Speak every new assistant reply while the hands-free loop is running. The effect is
    // keyed on the message id, so a reply is spoken exactly once.
    val handsFreeStatus by handsFree.status.collectAsStateWithLifecycle()
    val handsFreeRecording by handsFree.recording.collectAsStateWithLifecycle()
    val handsFreeTranscript by handsFree.transcript.collectAsStateWithLifecycle()
    val fallbackCameraState = remember { MutableStateFlow(com.pusios.pots.camera.HandsFreeCameraState()) }
    val cameraState by (cameraController?.state ?: fallbackCameraState).collectAsStateWithLifecycle()

    // Микрофон и озвучка взаимоисключающи: любое намерение говорить (ручной
    // play ответа, полноэкранный раздел с его озвучкой) сначала отпускает
    // микрофон тем же путём, что и смена чипа: петля стоп, заметка
    // сохраняется штатно, подсветка площадки гаснет.
    val releaseVoiceForSpeech: () -> Unit = {
        if (handsFree.isActive) handsFree.stop()
        if (voiceNoteState.active) voiceNotes?.stop()
        if (voiceState.mode != PotsVoiceMode.Off) {
            voiceState = potsVoiceSelect(voiceState, PotsVoiceMode.Off, noteAvailable = voiceNotes != null).state
        }
    }

    // The live camera belongs to this screen, not to a voice mode: it stays available in the
    // plain chat while the screen is alive and is switched off and released as soon as we
    // leave it (interactive mode, Pots Build, mini-app, another route). Toggling Hands-Free
    // neither turns it on nor off, and re-entering never turns it on — only a tap does.
    DisposableEffect(cameraController) {
        cameraController?.setChatActive(true)
        onDispose { cameraController?.setChatActive(false) }
    }
    LaunchedEffect(cameraState.error, cameraController) {
        val error = cameraState.error ?: return@LaunchedEffect
        val message = when (error) {
            com.pusios.pots.camera.CameraError.PermissionDenied -> Res.string.hands_free_camera_permission_denied
            com.pusios.pots.camera.CameraError.NoCamera -> Res.string.hands_free_camera_unavailable
            com.pusios.pots.camera.CameraError.StartFailed -> Res.string.hands_free_camera_start_failed
            else -> null
        }
        if (message != null) snackbarHostState.showSnackbar(getString(message))
        cameraController?.clearError()
    }

    // The loop belongs to this screen: leaving it for the interactive mode, Pots
    // Build or a mini-app ends the session, so neither a phrase waiting in the
    // two-second window nor the microphone itself outlives the screen. Cancelling
    // only the window is not enough — that path reopens a session, and the
    // microphone then listens to a screen that is gone.
    DisposableEffect(handsFree) {
        onDispose {
            handsFree.stop()
        }
    }

    // Полноэкранный раздел (песочница, медиастудия) прячет площадку и полосу
    // записи: микрофон не может остаться открытым там, где его не видно и
    // нечем закрыть.
    LaunchedEffect(isSandboxOpen, isMediaOpen) {
        if (!isSandboxOpen && !isMediaOpen) return@LaunchedEffect
        releaseVoiceForSpeech()
    }

    // The part of the composer that the running dictation wrote. The next
    // partial replaces exactly it, so text typed meanwhile is not eaten.
    var dictationTail by remember { mutableStateOf("") }

    // The composer is the source of truth for dictation: the text that was in the
    // field when a session started is remembered as the draft, and the running
    // transcript is appended to it. Text typed by hand is never replaced by what
    // was said, and what was said is never lost when the session ends.
    LaunchedEffect(handsFreeRecording?.startedAt) {
        if (handsFreeRecording != null) {
            handsFree.dictationDraft = questionInputText.text
            dictationTail = ""
        }
    }
    LaunchedEffect(handsFreeTranscript) {
        // The transcript can also gain its final tail after finishListening()
        // (async engine stop) when the plate is already gone: the field must
        // still receive it. Empty transcripts are the session reset and are
        // skipped.
        if (handsFreeTranscript.isEmpty()) return@LaunchedEffect
        val current = questionInputText
        val update = applyDictation(current.text, dictationTail, handsFreeTranscript)
        dictationTail = update.tail
        // The controller composes the message from this same draft, so what is
        // sent is exactly what the field shows.
        handsFree.dictationDraft = update.draft
        val wasAtEnd = current.selection.collapsed && current.selection.start == current.text.length
        onQuestionInputTextChange(
            TextFieldValue(
                text = update.text,
                // The cursor follows the dictation only when it was at the end;
                // a cursor the user placed elsewhere stays where it was.
                selection = if (wasAtEnd) TextRange(update.text.length) else current.selection,
            ),
        )
    }
    // Speak only the answer a hands-free turn ends with. An intermediate step —
    // a reasoning-only entry, a tool-call request, a TOOL row — is never read
    // out, and a reply that lands while the agent is still working is spoken
    // once when the turn finishes, because the turn's own end is part of the
    // selection. The effect speaks again only when the final reply changes.
    val finalReply = uiState.history.finalSpokenReply(turnFinished = !uiState.isLoading)
    LaunchedEffect(finalReply?.id) {
        val assistant = finalReply ?: return@LaunchedEffect
        if (handsFree.isActive) {
            val lastUser = uiState.history.lastOrNull { it.role == History.Role.USER }?.content?.lowercase().orEmpty()
            val goodbye = listOf(
                "bye", "goodbye", "disconnect", "hang up", "hangup", "stop",
                "пока", "отключ", "заверш", "стоп", "до свидания",
            )
            if (goodbye.any { lastUser.contains(it) }) {
                handsFree.requestStopAfterCurrentReply()
            }
        }
        handsFree.onAssistantReply(assistant.id, assistant.content)
    }

    // Hands-free always starts with speech on, and the loop follows the toggle
    // afterwards — including turning it off in the middle of a sentence.
    // Dictation never touches the setting: it only writes text (see
    // [potsVoiceShouldEnableSpeechOutput]).
    LaunchedEffect(handsFreeStatus) {
        if (potsVoiceShouldEnableSpeechOutput(voiceState.mode, handsFreeStatus, uiState.isSpeechOutputEnabled)) {
            uiState.actions.setSpeechOutputEnabled(true)
        }
        // When the loop stops on its own (goodbye, error) the platform must not
        // keep a mode highlighted while the microphone is closed.
        voiceState = potsVoiceReconcile(voiceState, handsFreeStatus)
    }
    LaunchedEffect(uiState.isSpeechOutputEnabled) {
        handsFree.setSpeechOutputEnabled(uiState.isSpeechOutputEnabled)
    }

    // Живой текст диктофонной заметки держит платформу и черновик в одном
    // состоянии (`potsVoiceNoteUpdated`), пока идёт запись.
    LaunchedEffect(voiceNoteState.active, voiceNoteState.transcript) {
        if (voiceNoteState.active) {
            voiceState = potsVoiceNoteUpdated(voiceState, voiceNoteState.transcript).state
        }
    }

    // Итог сессии заметки или CRUD-операции: snackbar, платформа и черновик.
    LaunchedEffect(voiceNoteState.notice) {
        val notice = voiceNoteState.notice ?: return@LaunchedEffect
        when (notice) {
            is VoiceNoteNotice.Saved -> {
                // Если пользователь уже переключил режим (например, Note →
                // Dictation), поздний итог заметки не должен гасить новый чип.
                if (voiceState.mode == PotsVoiceMode.Note) {
                    voiceState = potsVoiceNoteSaved(voiceState, voiceNoteState.transcript).state
                }
                val message = getString(
                    if (notice.isDraft) Res.string.pots_voice_note_draft_saved else Res.string.pots_voice_note_saved,
                )
                val result = snackbarHostState.showSnackbar(
                    message = message,
                    actionLabel = getString(Res.string.pots_voice_notes_open),
                    duration = SnackbarDuration.Short,
                )
                if (result == SnackbarResult.ActionPerformed) showVoiceNotes = true
            }

            is VoiceNoteNotice.Failed -> {
                if (voiceState.mode == PotsVoiceMode.Note) {
                    voiceState = potsVoiceNoteFailed(voiceState, notice.reason).state
                }
                val message = getString(
                    if (notice.draftKept) Res.string.pots_voice_note_failed_kept else Res.string.pots_voice_note_failed,
                )
                snackbarHostState.showSnackbar(message = message, duration = SnackbarDuration.Long)
            }

            is VoiceNoteNotice.Updated -> snackbarHostState.showSnackbar(
                message = getString(Res.string.pots_voice_note_updated),
                duration = SnackbarDuration.Short,
            )

            is VoiceNoteNotice.Deleted -> snackbarHostState.showSnackbar(
                message = getString(Res.string.pots_voice_note_deleted),
                duration = SnackbarDuration.Short,
            )

            is VoiceNoteNotice.Translated -> snackbarHostState.showSnackbar(
                message = getString(
                    if (notice.translated) Res.string.pots_voice_note_translated_done else Res.string.pots_voice_note_translate_failed,
                ),
                duration = SnackbarDuration.Short,
            )

            is VoiceNoteNotice.Synced -> snackbarHostState.showSnackbar(
                message = getString(Res.string.pots_voice_note_synced),
                duration = SnackbarDuration.Short,
            )

            is VoiceNoteNotice.OperationFailed -> snackbarHostState.showSnackbar(
                message = getString(Res.string.pots_voice_note_operation_failed),
                duration = SnackbarDuration.Short,
            )
        }
        voiceNotes?.clearNotice()
    }

    LaunchedEffect(uiState.composerPrefill) {
        val prefill = uiState.composerPrefill ?: return@LaunchedEffect
        onQuestionInputTextChange(
            TextFieldValue(
                text = prefill,
                selection = TextRange(prefill.length),
            ),
        )
        if (isSandboxOpen) isSandboxOpen = false
        uiState.actions.consumeComposerPrefill()
    }

    // Assist gesture / QS tile: a fresh chat with the microphone already open.
    LaunchedEffect(uiState.startHandsFreeRequested) {
        if (!uiState.startHandsFreeRequested) return@LaunchedEffect
        if (handsFree.isSupported && !handsFree.isActive) {
            // Жест/плитка поднимают петлю без чипа: если микрофон уже держит
            // заметка, её сессия закрывается до петли — один владелец.
            closePotsVoiceMicrophone(
                opening = true,
                handsFree = handsFree,
                noteRecording = voiceNoteState.active || voiceNoteState.finishing,
                stopNote = { voiceNotes?.stop() },
            )
            textToSpeech?.stop()
            uiState.actions.setIsSpeaking(false, "")
            handsFree.start()
        }
        uiState.actions.consumeStartHandsFree()
    }

    // When the active conversation changes (e.g. user starts a new chat from the
    // top bar or taps the heartbeat banner), collapse the sandbox view so the
    // user lands on the chat they just opened. Tracking the previous id avoids
    // firing on the initial composition — important when returning from Settings,
    // where rememberSaveable has just restored isSandboxOpen.
    var lastConversationId by remember { mutableStateOf(uiState.currentConversationId) }
    LaunchedEffect(uiState.currentConversationId) {
        if (lastConversationId != uiState.currentConversationId) {
            if (isSandboxOpen) isSandboxOpen = false
            lastConversationId = uiState.currentConversationId
        }
    }

    LaunchedEffect(uiState.snackbarMessage) {
        val resource = uiState.snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(getString(resource))
        uiState.actions.clearSnackbar()
    }

    val filteredConversations = remember(uiState.savedConversations, uiState.pendingConversationDeletion) {
        val pendingId = uiState.pendingConversationDeletion
        if (pendingId != null) uiState.savedConversations.filter { it.id != pendingId }.toImmutableList() else uiState.savedConversations
    }

    val historyState = rememberUpdatedState(uiState.history)
    val isShellExecuting by remember {
        derivedStateOf {
            historyState.value.any { it.role == History.Role.TOOL_EXECUTING && it.content == "execute_shell_command" }
        }
    }

    // Потсик: one copy, drawn over the chat. The stage holds where he is, so
    // the agent's tool and the user's own dragging both move the same
    // character.
    val executingTools = rememberExecutingTools(uiState.history)
    var thinkingExpanded by remember { mutableStateOf(false) }
    LaunchedEffect(uiState.isLoading) {
        if (!uiState.isLoading) thinkingExpanded = false
    }
    val fallbackStatusText = uiState.fallbackStatus?.let { status ->
        val failed = stringResource(Res.string.fallback_service_failed, status.serviceName, uiErrorText(status.errorReason))
        val next = status.nextServiceName?.let { stringResource(Res.string.fallback_trying_next, it) }
        if (next != null) "$failed\n$next" else failed
    }
    val companionController = if (LocalInspectionMode.current) {
        remember { com.pusios.pots.companion.NoOpCompanionController() }
    } else {
        koinInject<CompanionController>()
    }
    val companionStatus by companionController.status.collectAsStateWithLifecycle()
    val companionEnabled by companionController.enabled.collectAsStateWithLifecycle()
    val density = LocalDensity.current
    val imeVisible = WindowInsets.ime.getBottom(density) > 0
    BoxWithConstraints(
        Modifier.fillMaxSize().screenBackground().navigationBarsPadding().statusBarsPadding().imePadding(),
    ) {
        val layoutPolicy = potsLayoutPolicy(maxWidth.value.roundToInt(), density.fontScale, imeVisible)
        Column(Modifier.fillMaxSize()) {
            Box(
                Modifier.onGloballyPositioned { coords ->
                    runCatching { potsikStage.setTopInset(coords.boundsInWindow().bottom - potsikStage.areaOrigin.value.y) }
                },
            ) {
                TopBar(
                    textToSpeech = textToSpeech,
                    isSpeechOutputEnabled = uiState.isSpeechOutputEnabled,
                    isSpeaking = uiState.isSpeaking,
                    actions = uiState.actions,
                    isChatHistoryEmpty = uiState.history.isEmpty(),
                    hasSavedConversations = filteredConversations.any { it.id != uiState.currentConversationId },
                    onNavigateToSettings = onNavigateToSettings,
                    isSandboxAvailable = isSandboxAvailable,
                    isSandboxOpen = isSandboxOpen,
                    isShellExecuting = isShellExecuting,
                    onToggleSandbox = { isSandboxOpen = !isSandboxOpen },
                    onShowHistory = {
                        keyboardController?.hide()
                        showHistorySheet = true
                    },
                    navigationTabBar = navigationTabBar,
                    handsFreeStatus = handsFreeStatus.takeIf { handsFree.isSupported },
                    cameraState = cameraState,
                    onToggleCamera = { cameraController?.toggle() },
                    onSelectCameraLens = { lens -> cameraController?.selectLens(lens) },
                    cameraPreview = if (cameraGateway != null) {
                        { modifier -> cameraGateway.CameraPreview(modifier) }
                    } else {
                        null
                    },
                    onToggleHandsFree = {
                        when (handsFreeStatus) {
                            // While the agent talks, the button interrupts it instead of stopping
                            // the mode — that is the barge-in.
                            HandsFreeStatus.Speaking -> handsFree.interrupt()

                            HandsFreeStatus.Error -> handsFree.resume()

                            // A missed phrase: the loop reopens the microphone by itself in
                            // a moment, and a tap skips that wait instead of stopping the mode.
                            HandsFreeStatus.NoMatch -> handsFree.resume()

                            else -> {
                                // The loop owns the voice while it runs: silence any
                                // regular reply already being read out before the
                                // microphone opens.
                                val wasActive = handsFreeStatus != HandsFreeStatus.Idle
                                // Микрофон один: если его сейчас держит заметка или
                                // ручная диктовка, штатно закрываем её до открытия
                                // петли. Ручная диктовка живёт на том же
                                // контроллере, поэтому определяется по его
                                // isManualMode, а не по статусу: stop() снимает
                                // сессию (текст остаётся, отложенный ответ
                                // сбрасывается), и toggle() ниже один раз
                                // открывает петлю — одно нажатие, один владелец.
                                val topBarAction = potsVoiceTopBarAction(
                                    mode = voiceState.mode,
                                    manualDictation = handsFree.isManualMode,
                                )
                                when (topBarAction) {
                                    PotsVoiceTopBarAction.StopNote -> voiceNotes?.stop()
                                    PotsVoiceTopBarAction.SwitchDictationToHandsFree -> handsFree.stop()
                                    PotsVoiceTopBarAction.None -> Unit
                                }
                                textToSpeech?.stop()
                                uiState.actions.setIsSpeaking(false, "")
                                handsFree.toggle()
                                // Keep the platform's active-mode highlight in step
                                // with the top bar button.
                                voiceState = voiceState.copy(
                                    mode = if (topBarAction == PotsVoiceTopBarAction.SwitchDictationToHandsFree || !wasActive) {
                                        PotsVoiceMode.HandsFree
                                    } else {
                                        PotsVoiceMode.Off
                                    },
                                )
                            }
                        }
                    },
                    companionStatus = companionStatus.takeIf { companionEnabled },
                    miniAppsOpen = showMiniAppsToolbar,
                    onToggleMiniApps = {
                        showAgentProfilesToolbar = false
                        showMiniAppsToolbar = !showMiniAppsToolbar
                    },
                    profilesOpen = showAgentProfilesToolbar,
                    onToggleProfiles = {
                        showMiniAppsToolbar = false
                        showAgentProfilesToolbar = !showAgentProfilesToolbar
                    },
                    mediaOpen = isMediaOpen,
                    onToggleMedia = {
                        showMiniAppsToolbar = false
                        showAgentProfilesToolbar = false
                        isMediaOpen = !isMediaOpen
                    },
                    onOpenVoiceNotes = if (voiceNotes != null) {
                        {
                            keyboardController?.hide()
                            showVoiceNotes = true
                        }
                    } else {
                        null
                    },
                )
            }

            AgentProfilesToolbar(
                visible = showAgentProfilesToolbar,
                profiles = uiState.agentProfiles,
                activeProfileId = uiState.activeAgentProfileId,
                onSelectProfile = { profile ->
                    showAgentProfilesToolbar = false
                    onSelectAgentProfile(profile)
                },
            )

            MiniAppsGlassToolbar(
                visible = showMiniAppsToolbar,
                apps = uiState.miniApps,
                pinned = uiState.pinnedMiniApps,
                onOpenApp = { id ->
                    showMiniAppsToolbar = false
                    onOpenMiniApp(id)
                },
                onOpenLibrary = {
                    showMiniAppsToolbar = false
                    showMiniAppsSheet = true
                },
                onNewApp = {
                    showMiniAppsToolbar = false
                    uiState.actions.newMiniAppSession()
                },
            )

            HeartbeatBanner(
                visible = uiState.hasUnreadHeartbeat,
                onTap = {
                    uiState.heartbeatConversationId?.let { uiState.actions.loadConversation(it) }
                    uiState.actions.clearUnreadHeartbeat()
                    isSandboxOpen = false
                },
                onDismiss = {
                    uiState.actions.clearUnreadHeartbeat()
                },
            )

            PendingSmsBanners(
                drafts = uiState.smsDrafts,
                onSend = uiState.actions.sendSmsDraft,
                onDiscard = uiState.actions.discardSmsDraft,
            )

            uiState.warning?.let { warning ->
                Text(
                    text = stringResource(warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            // Кружки суб-агентов: полоса между историей чата и верхним тулбаром (не внутри
            // TopBar). Видна только при включённой «Толпе» и наличии задач — при выключенном
            // режиме разметка не отличается от прежней.
            if (uiState.crowdEnabled && uiState.crowdTasks.isNotEmpty()) {
                SubagentStrip(
                    tasks = uiState.crowdTasks,
                    nowMs = uiState.crowdNowMs,
                    onOpenTask = { task -> crowdDetailsTaskId = task.id },
                )
            }

            if (isMediaOpen) {
                val isPreview = LocalInspectionMode.current
                val mediaViewModel = if (!isPreview) koinViewModel<com.pusios.pots.ui.media.MediaStudioViewModel>() else null
                if (mediaViewModel != null) {
                    val scope = rememberCoroutineScope()
                    com.pusios.pots.ui.media.MediaStudioScreenFull(
                        viewModel = mediaViewModel,
                        modifier = Modifier.weight(1f),
                        onOpenSettings = onNavigateToSettings,
                        onSpeak = { phrase ->
                            scope.launch {
                                try {
                                    textToSpeech?.sayChunked(phrase)
                                } catch (_: Exception) {}
                            }
                        },
                        speechEnabled = uiState.isSpeechOutputEnabled,
                    )
                }
            } else if (isSandboxOpen) {
                val isPreview = LocalInspectionMode.current
                val sandboxViewModel = if (!isPreview) koinViewModel<SandboxViewModel>() else null
                val liveState = sandboxViewModel?.state?.collectAsStateWithLifecycle()?.value
                val sandboxState = liveState ?: previewSandboxState ?: SandboxUiState()
                SandboxTabsContent(
                    sandboxState = sandboxState,
                    onSetupSandbox = sandboxViewModel?.let { { it.onSetupSandbox() } } ?: {},
                    onCancelSandbox = sandboxViewModel?.let { { it.onCancelSandbox() } } ?: {},
                    previewLines = previewSandboxLines,
                    onOpenPotsBuild = onOpenPotsBuild,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                )
            } else {
                Box(Modifier.weight(1f)) {
                    var isDropping by remember {
                        mutableStateOf(false)
                    }
                    val addFile by rememberUpdatedState(uiState.actions.addFile)
                    val canAcceptDrop by rememberUpdatedState(uiState.supportedFileExtensions.isNotEmpty())
                    val shouldStartDragAndDrop = remember { { _: DragAndDropEvent -> canAcceptDrop } }
                    val dropTarget = remember {
                        object : DragAndDropTarget {
                            override fun onEntered(event: DragAndDropEvent) {
                                super.onEntered(event)
                                isDropping = true
                            }
                            override fun onExited(event: DragAndDropEvent) {
                                super.onExited(event)
                                isDropping = false
                            }
                            override fun onDrop(event: DragAndDropEvent): Boolean {
                                val file = onDragAndDropEventDropped(event)
                                if (file != null) addFile(file)
                                isDropping = false
                                return file != null
                            }
                        }
                    }
                    Column(
                        Modifier
                            .fillMaxSize()
                            .blur(radius = if (isDropping) 4.dp else 0.dp)
                            .dragAndDropTarget(
                                shouldStartDragAndDrop = shouldStartDragAndDrop,
                                target = dropTarget,
                            ),
                    ) {
                        if (uiState.history.isEmpty()) {
                            // First-launch surface: the onboarding wizard (or its final cards)
                            // takes the slot while nothing can answer; a configured service always
                            // wins and leaves the plain EmptyState, so a skipped wizard whose
                            // provider was added by hand does not keep claiming the model is off.
                            val onboarding = uiState.onboarding
                            when (emptyChatSlot(onboarding.phase, uiState.availableServices.isNotEmpty())) {
                                EmptyChatSlot.Wizard -> {
                                    // Потсик needs a place of his own here: the card
                                    // is the only thing on this screen and its rows
                                    // reach the composer at 320 dp and font 1.5. On a
                                    // phone the card leaves him the strip above the
                                    // composer; on a wide window he stands beside it.
                                    BoxWithConstraints(
                                        modifier = Modifier.fillMaxWidth().weight(1f),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        val besideTheCard = maxWidth >= PotsikOnboardingSlot.besideCardWidth
                                        OnboardingWizardCard(
                                            state = onboarding,
                                            actions = uiState.actions,
                                            onLocalConfirmed = onNavigateToSettings,
                                            modifier = if (besideTheCard) {
                                                Modifier
                                            } else {
                                                Modifier.padding(bottom = PotsikOnboardingSlot.height)
                                            },
                                        )
                                        PotsikAnchor(
                                            kind = PotsikAnchorKind.ONBOARDING,
                                            size = if (besideTheCard) {
                                                PotsikOnboardingSlot.wideCharacterSize
                                            } else {
                                                PotsikOnboardingSlot.characterSize
                                            },
                                            modifier = Modifier
                                                .align(Alignment.BottomEnd)
                                                .padding(end = if (besideTheCard) PotsikOnboardingSlot.wideEndPadding else 0.dp),
                                        )
                                    }
                                }

                                EmptyChatSlot.FarewellCard -> Box(
                                    modifier = Modifier.fillMaxWidth().weight(1f),
                                    contentAlignment = Alignment.TopCenter,
                                ) {
                                    OnboardingFinalCard(
                                        phase = onboarding.phase,
                                        actions = uiState.actions,
                                        modifier = Modifier.padding(top = 24.dp),
                                    )
                                }

                                EmptyChatSlot.SuccessCard -> Box(
                                    modifier = Modifier.fillMaxWidth().weight(1f),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    OnboardingSuccessCard()
                                }

                                EmptyChatSlot.StartSurface -> EmptyState(
                                    modifier = Modifier.fillMaxWidth().weight(1f),
                                    onStartHandsFree = {
                                        textToSpeech?.stop()
                                        uiState.actions.setIsSpeaking(false, "")
                                        handsFree.toggle()
                                    }.takeIf { handsFree.isSupported && handsFreeStatus == HandsFreeStatus.Idle },
                                    onOpenMedia = { isMediaOpen = true },
                                )
                            }
                        } else {
                            val listState = rememberLazyListState()
                            val componentScope = rememberCoroutineScope()

                            LaunchedEffect(uiState.history.size) {
                                if (uiState.history.isNotEmpty()) {
                                    listState.requestScrollToItem(uiState.history.lastIndex)
                                }
                            }

                            // Read the answer aloud once the turn has settled. Keyed on the reply
                            // itself, not on the row count: a streaming engine creates the
                            // assistant row empty and grows it frame by frame, so a size-keyed
                            // effect spoke the first fragment (or nothing) and never came back.
                            // A reply the companion dialogue produced is voiced by the cube, so
                            // the phone stays silent for it — same seam, separate route.
                            val spokenReply = uiState.history.localSpeechReply(turnFinished = !uiState.isLoading)
                            LocalSpeechEffect(
                                reply = spokenReply,
                                chatId = uiState.currentConversationId,
                                enabled = uiState.isSpeechOutputEnabled,
                                handsFreeActive = handsFreeStatus != HandsFreeStatus.Idle,
                                voiceNoteRecording = voiceNoteState.active || voiceNoteState.finishing,
                                onSpeak = { message ->
                                    componentScope.launch(getBackgroundDispatcher()) {
                                        textToSpeech?.stop()
                                        uiState.actions.setIsSpeaking(true, message.id)
                                        try {
                                            textToSpeech?.sayChunked(message.content.toSpeakableText())
                                        } catch (_: TextToSpeechSynthesisInterruptedError) {
                                            // Speech was interrupted by user
                                        } catch (_: Exception) {
                                            // Handle TTS errors gracefully (service failure, audio issues, etc.)
                                        } finally {
                                            uiState.actions.setIsSpeaking(false, message.id)
                                        }
                                    }
                                },
                            )

                            val lastAssistantId = remember(uiState.history) { uiState.history.lastRenderedAssistant()?.id }
                            val lastUserId = remember(uiState.history) {
                                uiState.history.lastOrNull { it.role == History.Role.USER && it.uiSubmission == null }?.id
                            }
                            val waitingStartedAtMs = uiState.turnStartedAtMs?.takeIf {
                                uiState.isLoading && uiState.turnFirstAnswerAtMs == null
                            }
                            val frozenWaitMs = uiState.turnStartedAtMs?.let { start ->
                                uiState.turnFirstAnswerAtMs?.minus(start)?.coerceAtLeast(0)
                            }
                            // Pair every user submission with its originating assistant so the pots-ui
                            // renders once (on the assistant side) with a frozen snapshot — never as a
                            // separate user-side card. pressedEvent + values persist across the loading
                            // transition; isPending is only set for the latest in-flight submission.
                            val pairings = remember(uiState.history, uiState.isLoading) {
                                val history = uiState.history
                                val lastUserIdx = history.indexOfLast { it.role == History.Role.USER }
                                val frozen = mutableMapOf<String, FrozenSubmission>()
                                val userIdByAssistant = mutableMapOf<String, String>()
                                for ((i, h) in history.withIndex()) {
                                    if (h.role != History.Role.USER) continue
                                    val sub = h.uiSubmission ?: continue
                                    val originId = (i - 1 downTo 0).firstNotNullOfOrNull { j ->
                                        history[j].takeIf {
                                            it.role == History.Role.ASSISTANT &&
                                                it.content.isNotEmpty() && !it.isThinking &&
                                                it.content == sub.sourceContent
                                        }?.id
                                    } ?: (i - 1 downTo 0).firstNotNullOfOrNull { j ->
                                        history[j].takeIf {
                                            it.role == History.Role.ASSISTANT &&
                                                it.content.isNotEmpty() && !it.isThinking
                                        }?.id
                                    } ?: continue
                                    frozen[originId] = FrozenSubmission(
                                        values = sub.values,
                                        pressedEvent = sub.pressedEvent,
                                        isPending = uiState.isLoading && i == lastUserIdx,
                                    )
                                    userIdByAssistant[originId] = h.id
                                }
                                frozen.toMap() to userIdByAssistant.toMap()
                            }
                            val frozenByAssistantId = pairings.first
                            val userIdByAssistantId = pairings.second
                            val executingToolsState = executingTools

                            // Group every reasoning segment in a response (intermediate tool-call /
                            // thinking-only turns plus the final answer's own reasoning) under the
                            // answer-bearing assistant message, so each response shows a single
                            // collapsible "Thinking" section instead of N standalone ones.
                            val (reasoningSegmentsByAssistantId, suppressedThinkingIds) = remember(uiState.history) {
                                val byAnswerId = mutableMapOf<String, ImmutableList<String>>()
                                val suppressed = mutableSetOf<String>()
                                val pending = mutableListOf<String>()
                                val pendingThinkingIds = mutableListOf<String>()
                                for (entry in uiState.history) {
                                    when {
                                        entry.role == History.Role.USER -> {
                                            pending.clear()
                                            pendingThinkingIds.clear()
                                        }

                                        entry.role == History.Role.ASSISTANT &&
                                            entry.isThinking &&
                                            entry.content.isNotEmpty() -> {
                                            pending.add(entry.content)
                                            pendingThinkingIds.add(entry.id)
                                        }

                                        entry.role == History.Role.ASSISTANT &&
                                            !entry.isThinking &&
                                            entry.content.isNotEmpty() -> {
                                            val combined = buildList {
                                                addAll(pending)
                                                entry.reasoningContent?.takeIf { it.isNotBlank() }?.let { add(it) }
                                            }
                                            if (combined.isNotEmpty()) byAnswerId[entry.id] = combined.toImmutableList()
                                            suppressed.addAll(pendingThinkingIds)
                                            pending.clear()
                                            pendingThinkingIds.clear()
                                        }

                                        entry.role == History.Role.ASSISTANT &&
                                            entry.toolCalls != null -> {
                                            // Assistant turn with tool calls but no answer text yet —
                                            // capture its reasoning, attach to the eventual answer.
                                            entry.reasoningContent
                                                ?.takeIf { it.isNotBlank() }
                                                ?.let { pending.add(it) }
                                        }
                                    }
                                }
                                // In-flight: the user is still waiting for the answer but earlier
                                // thinking turns are already in history. Collapse them into the most
                                // recent thinking entry so the user sees ONE growing Thinking section
                                // instead of a separate bubble per tool-loop iteration.
                                if (pendingThinkingIds.isNotEmpty()) {
                                    val lastId = pendingThinkingIds.last()
                                    byAnswerId[lastId] = pending.toImmutableList()
                                    for (i in 0 until pendingThinkingIds.size - 1) {
                                        suppressed.add(pendingThinkingIds[i])
                                    }
                                }
                                byAnswerId to suppressed
                            }

                            val showScrollToBottom by remember {
                                derivedStateOf {
                                    val lastVisibleItem = listState.layoutInfo.visibleItemsInfo.lastOrNull()
                                    lastVisibleItem != null && lastVisibleItem.index < listState.layoutInfo.totalItemsCount - 1
                                }
                            }

                            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    state = listState,
                                    horizontalAlignment = CenterHorizontally,
                                ) {
                                    items(uiState.history, key = { it.id }, contentType = { it.role }) { history ->
                                        when (history.role) {
                                            History.Role.USER -> {
                                                // Submissions are shown by the paired assistant's frozen pots-ui card
                                                // above; the "Responded with: …" text bubble would be redundant.
                                                if (history.uiSubmission == null) {
                                                    UserMessage(
                                                        message = history.content,
                                                        attachments = history.attachments,
                                                        waitingStartedAtMs = waitingStartedAtMs.takeIf { history.id == lastUserId },
                                                    )
                                                }
                                            }

                                            History.Role.ASSISTANT -> {
                                                if (history.content.isNotEmpty() && !history.isThinking) {
                                                    val isLastAssistant = history.id == lastAssistantId
                                                    val frozen = frozenByAssistantId[history.id]
                                                    val pairedUserId = userIdByAssistantId[history.id]
                                                    BotMessage(
                                                        message = history.content,
                                                        textToSpeech = textToSpeech,
                                                        isSpeaking = uiState.isSpeaking && uiState.isSpeakingContentId == history.id,
                                                        setIsSpeaking = { speaking ->
                                                            // Ручной play запускает речь сразу после
                                                            // колбэка: микрофон закрывается до
                                                            // первого сэмпла, иначе он услышит
                                                            // ассистента и отправит его в запрос.
                                                            if (speaking) releaseVoiceForSpeech()
                                                            uiState.actions.setIsSpeaking(speaking, history.id)
                                                        },
                                                        onRegenerate = if (isLastAssistant) uiState.actions.regenerate else null,
                                                        isInteractive = isLastAssistant && !uiState.isLoading && frozen == null,
                                                        onUiCallback = { event, data ->
                                                            uiState.actions.submitUiCallback(event, data)
                                                        },
                                                        frozen = frozen,
                                                        onResubmit = if (pairedUserId != null && !uiState.isLoading) {
                                                            { event, data -> uiState.actions.resubmit(pairedUserId, event, data) }
                                                        } else {
                                                            null
                                                        },
                                                        reasoningSegments = reasoningSegmentsByAssistantId[history.id] ?: persistentListOf(),
                                                        thinkingExpanded = thinkingExpanded,
                                                        onThinkingExpandedChange = { thinkingExpanded = it },
                                                        turnMetrics = history.turnMetrics,
                                                        onTokenCounterClick = { showTokenStats = true },
                                                        waitingDurationMs = if (isLastAssistant) frozenWaitMs else null,
                                                        showLocalSpeech = history.hasLocalSpeechControl(),
                                                    )
                                                    if (history.fallbackServiceName != null) {
                                                        androidx.compose.material3.Text(
                                                            text = stringResource(Res.string.fallback_answered_by, history.fallbackServiceName),
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            modifier = Modifier.padding(start = 16.dp, bottom = 8.dp),
                                                        )
                                                    }
                                                    // A dropped-tools retry is invisible otherwise: the
                                                    // answer looks complete while the model quietly lost
                                                    // every capability the user just enabled.
                                                    if (history.localFallbackNote != null) {
                                                        androidx.compose.material3.Text(
                                                            text = history.localFallbackNote,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.tertiary,
                                                            modifier = Modifier.padding(start = 16.dp, bottom = 8.dp),
                                                        )
                                                    }
                                                } else if (history.isThinking &&
                                                    history.content.isNotEmpty() &&
                                                    history.id !in suppressedThinkingIds
                                                ) {
                                                    // Thinking-only turn still in flight — render as a standalone
                                                    // reasoning bubble. The precomputation above has already gathered
                                                    // every earlier thinking segment in this cycle under this id.
                                                    BotMessage(
                                                        message = "",
                                                        textToSpeech = null,
                                                        isSpeaking = false,
                                                        setIsSpeaking = {},
                                                        reasoningSegments = reasoningSegmentsByAssistantId[history.id]
                                                            ?: persistentListOf(history.content),
                                                        thinkingExpanded = thinkingExpanded,
                                                        onThinkingExpandedChange = { thinkingExpanded = it },
                                                    )
                                                }
                                            }

                                            History.Role.TOOL_EXECUTING -> {
                                                // Rendered in WaitingResponseRow below
                                            }

                                            History.Role.TOOL -> {
                                                // Don't show completed tool results in UI
                                            }

                                            History.Role.SUBAGENT_RESULT -> {
                                                // A finished sub-agent's result is its own card, never
                                                // a user bubble and never assistant words.
                                                SubagentResultCard(content = history.content)
                                            }
                                        }
                                    }
                                    // The working widget is not an item of the list: it is a fixed
                                    // band at the bottom of the chat (see WorkingArea below), so
                                    // that the character in it is never scrolled away.
                                    uiState.error?.let { error ->
                                        item(key = "error") {
                                            if (uiState.showFreeProviderSuggestions) {
                                                FreeProviderSuggestionsPanel(
                                                    error = error,
                                                    retry = uiState.actions.retry,
                                                )
                                            } else {
                                                ErrorMessage(error = error, retry = uiState.actions.retry)
                                            }
                                        }
                                    }
                                }

                                VerticalScrollbarForList(
                                    listState = listState,
                                    modifier = Modifier.align(CenterEnd).fillMaxHeight(),
                                )

                                androidx.compose.animation.AnimatedVisibility(
                                    visible = showScrollToBottom,
                                    modifier = Modifier.align(BottomCenter).padding(bottom = 8.dp),
                                    enter = fadeIn() + scaleIn(),
                                    exit = fadeOut() + scaleOut(),
                                ) {
                                    SmallFloatingActionButton(
                                        modifier = Modifier
                                            .handCursor(),
                                        onClick = {
                                            componentScope.launch {
                                                val totalItems = listState.layoutInfo.totalItemsCount
                                                if (totalItems > 0) {
                                                    listState.animateScrollToItem(totalItems - 1)
                                                }
                                            }
                                        },
                                    ) {
                                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = stringResource(Res.string.scroll_to_bottom_content_description))
                                    }
                                }
                            }
                        }

                        // The working band: a transparent strip under the
                        // messages with the character in it and the state
                        // under him. It does not scroll with the messages, so
                        // the character is always in it — on the first request
                        // and on the tenth.
                        if (uiState.isLoading) {
                            WaitingResponseRow(
                                executingTools = executingTools.tools,
                                isStatusOnly = executingTools.isStatusOnly,
                                statusText = fallbackStatusText,
                            )
                        }
                    }
                }
            }

            // The media studio has its own single prompt field; the chat input stays hidden.
            if (!isSandboxOpen && !isMediaOpen) {
                val selectVoiceMode: (PotsVoiceMode) -> Unit = { target ->
                    keyboardController?.hide()
                    val previous = voiceState
                    // potsVoiceSelect toggles the active mode off; passing the
                    // tapped target keeps one convention for every chip. Петля,
                    // запущенная в обход площадки (assist-жест/QS-плитка), тоже
                    // владелец микрофона: она живёт при mode == Off.
                    val transition = potsVoiceSelect(
                        previous,
                        target,
                        noteAvailable = voiceNotes != null,
                        loopActive = handsFree.isActive,
                    )
                    if (PotsVoiceEffect.UnavailableNoteRecorder in transition.effects) {
                        platformScope.launch {
                            snackbarHostState.showSnackbar(getString(Res.string.pots_voice_note_not_supported))
                        }
                    } else {
                        voiceState = transition.state
                        val opening = PotsVoiceEffect.OpenMicrophone in transition.effects
                        if (PotsVoiceEffect.CloseMicrophone in transition.effects) {
                            // Закрытие заметки сохраняет запись и пару файлов;
                            // переход в другой микрофон гасит ручную диктовку
                            // без отложенной речи — иначе она зазвучит поверх
                            // нового владельца (см. closePotsVoiceMicrophone).
                            closePotsVoiceMicrophone(
                                opening = opening,
                                handsFree = handsFree,
                                noteRecording = voiceNoteState.active || voiceNoteState.finishing,
                                stopNote = { voiceNotes?.stop() },
                            )
                        }
                        if (opening) {
                            textToSpeech?.stop()
                            uiState.actions.setIsSpeaking(false, "")
                            // Each mode opens its own session: the note recorder
                            // streams PCM to WAV + STT, dictation writes text and
                            // never sends, hands-free runs the dialogue loop.
                            when (transition.state.mode) {
                                PotsVoiceMode.Note -> voiceNotes?.start()
                                PotsVoiceMode.Dictation -> handsFree.startManual()
                                else -> handsFree.start()
                            }
                        }
                    }
                }
                // Leaving the composer behind (a full-screen section or another
                // screen) drops the band, so the character is free again.
                DisposableEffect(potsikStage) {
                    onDispose { potsikStage.clearBottomLimit() }
                }
                // The composer band — the platform chips, the recording bars and
                // the field — is what the user taps. Reporting its top edge keeps
                // the character above it, whatever the width, font scale or IME.
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onGloballyPositioned { coordinates ->
                            runCatching { potsikStage.setBottomLimit(coordinates.boundsInWindow().top) }
                        },
                ) {
                    // «при открытой клавиатуре площадка сворачивается»
                    if (!layoutPolicy.platformCollapsed) {
                        PotsPlatform(
                            look = uiState.potsikLook,
                            activeMode = voiceState.mode,
                            minTouchTargetDp = layoutPolicy.minTouchTargetDp,
                            onTogglePots = {
                                uiState.actions.setPotsikLook(uiState.potsikLook.copy(isVisible = !uiState.potsikLook.isVisible))
                            },
                            onSelectDictation = { selectVoiceMode(PotsVoiceMode.Dictation) },
                            onSelectHandsFree = { selectVoiceMode(PotsVoiceMode.HandsFree) },
                            onSelectNote = { selectVoiceMode(PotsVoiceMode.Note) },
                        )
                    }
                    val recording = handsFreeRecording
                    if (voiceNoteState.active || voiceNoteState.finishing) {
                        VoiceNoteRecordingBar(
                            state = voiceNoteState,
                            onStop = { voiceNotes?.stop() },
                            onCancel = {
                                voiceNotes?.cancel()
                                // Микрофон закрыт вместе с записью: подсветка чипа уходит.
                                voiceState = potsVoiceSelect(
                                    voiceState,
                                    PotsVoiceMode.Off,
                                    noteAvailable = voiceNotes != null,
                                ).state
                            },
                        )
                    }
                    if (recording != null) {
                        HandsFreeRecordingBar(
                            recording = recording,
                            transcript = handsFreeTranscript,
                            canSend = questionInputText.text.isNotBlank(),
                            onRestart = {
                                // «Отменить и начать заново»: only this session's
                                // dictation is dropped, the draft typed by hand stays.
                                onQuestionInputTextChange(TextFieldValue(handsFree.dictationDraft))
                                handsFree.restartListening()
                            },
                            onKeepText = {
                                handsFree.finishListening()
                                // The microphone is closed: the chip goes with it at once.
                                voiceState = potsVoiceReconcile(voiceState, HandsFreeStatus.Idle)
                            },
                            onTogglePause = {
                                // Pause closes the microphone and keeps the plate; the
                                // same button resumes into the same dictation.
                                if (handsFreeStatus == HandsFreeStatus.Paused) {
                                    handsFree.resumeListening()
                                } else {
                                    handsFree.pauseListening()
                                }
                            },
                            onSendNow = {
                                val text = questionInputText.text
                                if (text.isNotBlank()) {
                                    onQuestionInputTextChange(TextFieldValue(""))
                                    handsFree.sendNow(text)
                                }
                            },
                            onRetry = { handsFree.resume() },
                        )
                    }
                    QuestionInput(
                        files = uiState.files,
                        addFile = uiState.actions.addFile,
                        removeFile = uiState.actions.removeFile,
                        ask = { text ->
                            keyboardController?.hide()
                            focusManager.clearFocus(force = true)
                            // One send path. A direct `ask` left the recognition
                            // session open, and its final result sent the same
                            // phrase a second time a few seconds later; while the
                            // loop runs the controller sends the field text and
                            // closes the session itself.
                            handsFree.sendComposerText(text, uiState.actions.ask)
                        },
                        supportedFileExtensions = uiState.supportedFileExtensions,
                        textState = questionInputText,
                        onTextStateChange = onQuestionInputTextChange,
                        isLoading = uiState.isLoading,
                        cancel = uiState.actions.cancel,
                        availableServices = uiState.availableServices,
                        onSelectService = uiState.actions.selectService,
                        installedSkills = uiState.installedSkills,
                        maxInputTokens = maxInputTokens,
                    )
                }
            }
        }
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(BottomCenter).padding(bottom = 80.dp),
        ) { data ->
            Snackbar(snackbarData = data)
        }
    }

    if (showMiniAppsSheet) {
        MiniAppsSheet(
            onDismiss = { showMiniAppsSheet = false },
            onOpen = { id ->
                showMiniAppsSheet = false
                onOpenMiniApp(id)
            },
            onEdit = { id ->
                showMiniAppsSheet = false
                uiState.actions.editMiniApp(id)
            },
        )
    }

    if (showHistorySheet) {
        ChatHistorySheet(
            conversations = filteredConversations,
            currentConversationId = uiState.currentConversationId,
            pendingConversationDeletion = uiState.pendingConversationDeletion,
            actions = uiState.actions,
            onDismiss = { showHistorySheet = false },
            onConversationSelected = { isSandboxOpen = false },
        )
    }

    if (showVoiceNotes && voiceNotes != null) {
        VoiceNoteSheet(
            state = voiceNoteState,
            services = uiState.availableServices,
            onDismiss = { showVoiceNotes = false },
            onEditText = { id, text -> voiceNotes.saveTextEdit(id, text) },
            onDelete = { id -> voiceNotes.deleteNote(id) },
            onTranslate = { id, language, instanceId, modelId ->
                voiceNotes.translate(id, language, instanceId, modelId)
            },
            onSync = { id -> voiceNotes.syncNote(id) },
            onPlay = { id -> voiceNotes.playbackBytes(id) },
        )
    }

    if (showTokenStats) {
        val sessionMetrics = remember(uiState.history) {
            uiState.history.mapNotNull { it.turnMetrics }
        }
        val contextWindow = sessionMetrics.lastOrNull()?.contextWindowTokens ?: 0
        TokenStatsDialog(
            turnMetrics = sessionMetrics,
            contextWindowTokens = contextWindow,
            onDismiss = { showTokenStats = false },
        )
    }

    // Детали задачи суб-агента по тапу на её кружок: статус, время, задание, результат и отмена
    // активной задачи. Выбор хранится по id, поэтому обновления состояния диалог не закрывают.
    uiState.crowdTasks.firstOrNull { it.id == crowdDetailsTaskId }?.let { task ->
        SubagentDetailsDialog(
            task = task,
            nowMs = uiState.crowdNowMs,
            onCancel = { uiState.actions.cancelCrowdTask(task.id) },
            onDismiss = { crowdDetailsTaskId = null },
        )
    }

    // A backend waiting for the owner's word on a tool. The native engine never sets this, so the
    // screen is unchanged for Pots.
    uiState.pendingBackendApproval?.let { request ->
        BackendApprovalDialog(
            request = request,
            onRespond = uiState.actions.respondBackendApproval,
        )
    }

    // An ADB action waiting for the owner. The gate is registered on Android only, so the state
    // stays null on desktop and in previews and this block draws nothing there.
    uiState.pendingAdbConfirm?.let { request ->
        AdbConfirmDialog(
            request = request,
            onRespond = uiState.actions.respondAdbConfirm,
        )
    }
}

private data class ExecutingToolsState(
    val tools: ImmutableList<Pair<String, String>>,
    val isStatusOnly: Boolean,
)

@Composable
private fun rememberExecutingTools(history: ImmutableList<History>): ExecutingToolsState {
    // Wrap the history parameter in State so derivedStateOf can observe it, then
    // only recompute (and only emit) when the executing-tools subset actually changes.
    // Streaming tokens mutate `history` on every frame but rarely change this derived slice.
    val historyState = rememberUpdatedState(history)
    val state by remember {
        derivedStateOf {
            val executing = historyState.value.filter { it.role == History.Role.TOOL_EXECUTING }
            ExecutingToolsState(
                tools = executing.map { it.id to (it.toolName ?: "tool") }.toImmutableList(),
                isStatusOnly = executing.any { it.isStatusMessage },
            )
        }
    }
    return state
}
