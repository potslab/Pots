package com.pusios.pots.ui.media

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.pusios.pots.PlatformBackHandler
import com.pusios.pots.data.AppSettings
import com.pusios.pots.data.SttEngine
import com.pusios.pots.handsfree.createSessionRoutedSpeechToText
import com.pusios.pots.isImageCompressionSupported
import com.pusios.pots.media.AudioFlow
import com.pusios.pots.media.MediaKind
import com.pusios.pots.media.MediaParamDef
import com.pusios.pots.media.MediaReference
import com.pusios.pots.media.MediaToolbarChip
import com.pusios.pots.media.applyMediaOptDefaults
import com.pusios.pots.media.audioFlowModelsWithLocal
import com.pusios.pots.media.audioToolbarParams
import com.pusios.pots.media.cloneVoiceAxis
import com.pusios.pots.media.formatRub
import com.pusios.pots.media.mediaToolbarParams
import com.pusios.pots.media.modeForReferences
import com.pusios.pots.media.modeHasNoReferenceRoute
import com.pusios.pots.media.modelDisplayName
import com.pusios.pots.media.qualityOptionLabel
import com.pusios.pots.media.qualityPriceInfo
import com.pusios.pots.media.qualitySelectorAxis
import com.pusios.pots.media.videoEditingPlatformSupported
import com.pusios.pots.readAppStorageBytes
import com.pusios.pots.saveFileToDevice
import com.pusios.pots.tools.AppPermission
import com.pusios.pots.tools.PermissionController
import com.pusios.pots.ui.handCursor
import com.pusios.pots.ui.potsik.PotsikAnchor
import com.pusios.pots.ui.potsik.PotsikAnchorKind
import com.pusios.pots.ui.rememberPermissionLauncher
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher
import io.github.vinceglb.filekit.name
import io.github.vinceglb.filekit.readBytes
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import kotlin.math.roundToInt

/** Wide screens (>= 840 dp) keep the panels of a comfortable width (plan W9). */
private val WIDE_LAYOUT_MIN_WIDTH = 840.dp
private val BOTTOM_PANEL_MAX_WIDTH = 560.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaStudioScreenFull(
    viewModel: MediaStudioViewModel,
    modifier: Modifier = Modifier,
    onOpenSettings: () -> Unit = {},
    onSpeak: (String) -> Unit = {},
    speechEnabled: Boolean = false,
    onExitStudio: () -> Unit = {},
) {
    val elements by viewModel.elements.collectAsState()
    val selectedId by viewModel.selectedId.collectAsState()
    val layersPanelOpen by viewModel.layersPanelOpen.collectAsState()
    val models by viewModel.models.collectAsState()
    val jobs by viewModel.jobs.collectAsState()
    val references by viewModel.references.collectAsState()
    val error by viewModel.error.collectAsState()
    val isStarting by viewModel.isStarting.collectAsState()
    val isLocalBusy by viewModel.isLocalSynthesizing.collectAsState()
    val isEnhancing by viewModel.isEnhancing.collectAsState()
    val justFinished by viewModel.justFinished.collectAsState()
    val myVoices by viewModel.myVoices.collectAsState()
    val isCreatingVoice by viewModel.isCreatingVoice.collectAsState()
    val selectedImageModelId by viewModel.selectedImageModelId.collectAsState()
    val selectedVideoModelId by viewModel.selectedVideoModelId.collectAsState()
    val selectedTtsModelId by viewModel.selectedTtsModelId.collectAsState()
    val selectedMusicModelId by viewModel.selectedMusicModelId.collectAsState()
    val audioFlow by viewModel.audioFlow.collectAsState()
    val drafts by viewModel.drafts.collectAsState()
    val historyEntries by viewModel.historyEntries.collectAsState()
    val priceTables by viewModel.priceTables.collectAsState()
    val canUndo by viewModel.canUndo.collectAsState()
    val canRedo by viewModel.canRedo.collectAsState()
    val lastDeleted by viewModel.lastDeleted.collectAsState()
    val activeGeneration by viewModel.currentActiveGeneration.collectAsState()
    val generationError by viewModel.lastGenerationError.collectAsState()
    val fileOpRunning by viewModel.isFileOpRunning.collectAsState()
    val fileOpError by viewModel.fileOpError.collectAsState()
    val fileOpDone by viewModel.fileOpDone.collectAsState()
    val projects by viewModel.projects.collectAsState()
    val activeProjectId by viewModel.activeProjectId.collectAsState()
    val projectCovers by viewModel.projectCovers.collectAsState()
    val projectSaved by viewModel.projectSaved.collectAsState()

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val focus = rememberStudioFocusRequests()

    // The one modal stack of the studio (plan §6.1, §7 inv. 1): sheets,
    // dialogs, full-screen editors and the lightbox are frames of it.
    var stack by rememberSaveable(stateSaver = MediaOverlayStackSaver) { mutableStateOf(MediaOverlayStack()) }
    var returnFocus by remember { mutableStateOf<FocusRequester?>(null) }
    var isTextFieldFocused by remember { mutableStateOf(false) }
    // Canvas export: the frame the user dragged (screen px) and the tool that
    // arms the gesture. The dialog's openness is the stack's. One value, so the
    // three cannot disagree — the flow's transitions live in [ExportUiState].
    var exportUi by remember { mutableStateOf(ExportUiState()) }

    val closeOverlay: (MediaOverlay) -> Unit = { expected -> stack = stack.pop(expected) }

    val closeTop: () -> Unit = closeTop@{
        val frame = stack.top
        if (frame == null) {
            onExitStudio()
            return@closeTop
        }
        when (frame.overlay) {
            // Back/Escape/фон в текстовом редакторе — коммит (plan §6.3).
            MediaOverlay.TextEditor -> {
                viewModel.finishTextEdit(true)
                stack = stack.pop(MediaOverlay.TextEditor)
            }

            // The frame was dragged in the view it is shown in: closing the
            // dialog voids it, otherwise the next open crops the old view.
            MediaOverlay.Export -> {
                exportUi = exportUi.dropRegion()
                stack = stack.pop(MediaOverlay.Export)
            }

            else -> stack = stack.pop(frame.overlay)
        }
    }

    // Return focus to the control that opened the overlay (plan §6.8, W10).
    LaunchedEffect(stack.frames) {
        if (stack.frames.isEmpty()) {
            val target = returnFocus
            returnFocus = null
            if (target != null) runCatching { target.requestFocus() }
        }
    }

    LaunchedEffect(justFinished) {
        val done = justFinished ?: return@LaunchedEffect
        if (speechEnabled) onSpeak("Генерация готова")
        viewModel.consumeFinished()
    }

    // Errors surface as snackbars; a key problem offers a shortcut to settings.
    // The error is cleared only after the snackbar is dismissed, so showing it does not cancel it.
    LaunchedEffect(error) {
        val studioError = error ?: return@LaunchedEffect
        val compressIndex = studioError.oversizedReferenceIndex?.takeIf { isImageCompressionSupported }
        val result = snackbarHostState.showSnackbar(
            message = studioError.message,
            actionLabel = when {
                compressIndex != null -> "Сжать"
                studioError.isKeyProblem -> "Настройки"
                else -> null
            },
        )
        viewModel.dismissError()
        if (result != SnackbarResult.ActionPerformed) return@LaunchedEffect
        if (compressIndex != null) {
            viewModel.compressReference(compressIndex)
        } else if (studioError.isKeyProblem) {
            onOpenSettings()
        }
    }

    // A deleted layer leaves a 5 s snackbar with «Отменить»; the token keeps it
    // from undoing a delete the user has already moved past (plan §6.3).
    LaunchedEffect(lastDeleted) {
        val deleted = lastDeleted ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = "Элемент удалён",
            actionLabel = "Отменить",
            duration = SnackbarDuration.Long,
        )
        if (result == SnackbarResult.ActionPerformed) viewModel.undoLastDeletion(deleted.token)
    }

    // File operations: the success counter bumps once per finished write.
    LaunchedEffect(fileOpDone) {
        if (fileOpDone == 0) return@LaunchedEffect
        snackbarHostState.showSnackbar("Файл сохранён")
    }

    LaunchedEffect(fileOpError) {
        val opError = fileOpError ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(
            message = listOf(opError.title, opError.detail).filter { it.isNotBlank() }.joinToString(". "),
            actionLabel = "Закрыть",
        )
        viewModel.clearFileOpError()
    }

    // Drafts live in the view model (MediaSettings), keyed per mode and audio
    // flow: switching modes/flows or an error never erases them (spec §13, §17).
    // Mode and parameter chips live in the view model too (spec §12): the
    // project snapshot writes the actually selected values, and opening or
    // importing a project switches them right here in the UI.
    val mode by viewModel.mode.collectAsState()
    val promptKey = mediaDraftKey(mode, audioFlow)
    val prompt = drafts[promptKey].orEmpty()

    // Voice input into the prompt field (3.25): the active STT engine/model from
    // settings, a manual dictation session with no auto-send. Recognised text is
    // appended to the draft of the current mode (plain string drafts keep no
    // cursor offset across the dock and the sheet). The recognizer is created
    // per engine selection and released with the screen.
    val isPreview = LocalInspectionMode.current
    val appSettings: AppSettings? = if (!isPreview) koinInject() else null
    val sttEngine by (appSettings?.sttEngineFlow ?: remember { MutableStateFlow(SttEngine.System) }).collectAsState()
    val sttVoskModel by (appSettings?.sttVoskModelFlow ?: remember { MutableStateFlow(AppSettings.DEFAULT_STT_VOSK_MODEL) }).collectAsState()
    val sttNeuralModel by (appSettings?.sttNeuralModelFlow ?: remember { MutableStateFlow(AppSettings.DEFAULT_STT_NEURAL_MODEL) }).collectAsState()
    val speechToText = remember(sttEngine, sttVoskModel, sttNeuralModel, isPreview) {
        if (isPreview) null else createSessionRoutedSpeechToText(sttEngine, sttVoskModel, sttNeuralModel)
    }
    val dictation = remember(speechToText, scope) { MediaDictationController(scope, speechToText) }
    val dictationState by dictation.state.collectAsState()
    DisposableEffect(speechToText) {
        val controller = dictation
        onDispose {
            controller.cancel()
            speechToText?.cancel()
            speechToText?.release()
        }
    }
    // Switching mode/flow closes the session and restores the draft of the old one.
    LaunchedEffect(mode, audioFlow) { dictation.cancel() }
    val startDictation = {
        dictation.start(prompt, onDraft = { viewModel.setDraft(mode, audioFlow, it) })
    }
    val requestMicPermission = rememberPermissionLauncher { granted ->
        if (granted) startDictation() else dictation.onPermissionDenied()
    }
    val onMicClick: () -> Unit = {
        when {
            dictationState.isListening -> dictation.stop()
            PermissionController(AppPermission.RECORD_AUDIO).hasPermission() -> startDictation()
            else -> requestMicPermission("android.permission.RECORD_AUDIO")
        }
    }
    val micState = if (dictation.isSupported) dictationState else null
    var canvasScale by remember { mutableFloatStateOf(1f) }
    var canvasOffset by remember { mutableStateOf(Offset.Zero) }
    var canvasViewport by remember { mutableStateOf(IntSize.Zero) }
    // Bottom edge of the studio's top capsule, px: the floating layer toolbar
    // keeps below it, so a cloud clamped to the top is not covered by it.
    var topOverlayBottomPx by remember { mutableStateOf(0) }
    val canvasFonts = rememberCanvasFonts()
    val textMeasurer = rememberTextMeasurer()
    val densityScope = LocalDensity.current
    val canvasDensity = densityScope.density

    val textEditorId = stack.top?.takeIf { it.overlay == MediaOverlay.TextEditor }?.arg
    val editingText = elements.firstOrNull { it.id == textEditorId } as? TextLayer
    val editingTextBox = editingText?.let { canvasLayerBox(it, null, textMeasurer, canvasFonts) }

    // The layer the editor was opened on can disappear (undo/redo, project
    // switch): the frame closes instead of showing an editor with no layer.
    LaunchedEffect(textEditorId, editingText) {
        if (textEditorId != null && editingText == null) {
            viewModel.finishTextEdit(true)
            stack = stack.pop(MediaOverlay.TextEditor)
        }
    }

    // Opening the editor: select the layer and open the transaction whose
    // snapshot «×» restores (the view model keeps the snapshot, W2).
    val openTextEditor: (TextLayer) -> Unit = { layer ->
        viewModel.select(layer.id)
        viewModel.beginTextEdit(layer.id)
        stack = stack.push(MediaOverlay.TextEditor, layer.id)
    }

    val closeTextEditor: (Boolean) -> Unit = { keep ->
        viewModel.finishTextEdit(keep)
        stack = stack.pop(MediaOverlay.TextEditor)
    }

    // The mockup's rule for the raised keyboard: the active text ends at least
    // 40 dp above the panel. The panel is in the layout already, so this is
    // comfort, not correctness — the text can never end up under it.
    LaunchedEffect(textEditorId, editingTextBox, canvasViewport.height) {
        val layer = editingText ?: return@LaunchedEffect
        val box = editingTextBox ?: return@LaunchedEffect
        if (canvasViewport.height <= 0) return@LaunchedEffect
        val heightPx = box.height * canvasDensity
        val centreY = layer.transform.y + canvasOffset.y + heightPx / 2f
        val bottom = centreY + heightPx * layer.transform.scale * canvasScale / 2f
        val limit = canvasViewport.height - 40.dp.value * canvasDensity
        if (bottom > limit) canvasOffset = canvasOffset.copy(y = canvasOffset.y - (bottom - limit))
    }
    val params by viewModel.params.collectAsState()
    // Draw mode: the canvas itself is the surface — no dialog, the pictures stay
    // visible and the strokes land on top of them as layers.
    var drawMode by remember { mutableStateOf(false) }
    var drawTool by remember { mutableStateOf(DrawTool.Brush) }
    var drawColorArgb by remember { mutableIntStateOf(DRAW_COLORS.first()) }
    var drawWidthPx by remember { mutableFloatStateOf(DRAW_DEFAULT_WIDTH_PX) }
    val drawSession by viewModel.drawSession.collectAsState()
    // W6: the text-over-limit dialog shows once per model change and never
    // truncates the text on its own. The project dialog is the sheet's own
    // confirmation (not a modal stack frame, plan §7 inv. 1).
    var limitDialogModelId by remember { mutableStateOf<String?>(null) }
    var limitDialogSeenPrompt by remember { mutableStateOf<String?>(null) }
    // W7: the project dialog is the sheet's own confirmation (not a modal stack frame).
    var projectDialog by remember { mutableStateOf<ProjectDialog?>(null) }

    // The «Сохранено» mark (spec §12): appears after any save and fades away
    // on its own — no user action required.
    LaunchedEffect(projectSaved) {
        if (!projectSaved) return@LaunchedEffect
        delay(2500)
        viewModel.acknowledgeProjectSaved()
    }

    val pending = jobs.values.filter { !it.isTerminal }
    val isBusy = isStarting || isLocalBusy || pending.isNotEmpty() || activeGeneration != null
    val imageModels = models.filter { it.kind == MediaKind.Image }
    val videoModels = models.filter { it.kind == MediaKind.Video }
    val hasSunoHistory = historyEntries.any { it.model == "suno" }
    // Local engines ride the TTS flow on platforms that can synthesize to a
    // file (Android only — spec §14); elsewhere the list is untouched.
    val audioModels = audioFlowModelsWithLocal(models, audioFlow, hasSunoHistory)
    val currentModels = when (mode) {
        MediaMode.Image -> imageModels
        MediaMode.Video -> videoModels
        MediaMode.Audio -> audioModels
    }
    val currentModelId = when (mode) {
        MediaMode.Image -> selectedImageModelId
        MediaMode.Video -> selectedVideoModelId
        MediaMode.Audio -> if (audioFlow == AudioFlow.Tts) selectedTtsModelId else selectedMusicModelId
    }
    val currentModel = currentModels.firstOrNull { it.id == currentModelId } ?: currentModels.firstOrNull()
    // The generalized «axis → chip» mechanism (spec §19.3): resolution, quality
    // dropdown, duration and the sound toggle — all decided by the model's axes.
    val toolbarChips: List<MediaToolbarChip> = when (mode) {
        MediaMode.Audio -> audioToolbarParams(currentModel).map { MediaToolbarChip(MediaToolbarChip.Kind.Sheet, it) }
        else -> mediaToolbarParams(currentModel)
    }
    // Chip labels and submit share one view: explicit defaults applied
    // (quality default Low, catalog audio default), saved quality wins (spec §19.1).
    val savedQuality = currentModel?.let { viewModel.savedQuality(it.id) }
    val effectiveParams = applyMediaOptDefaults(params, currentModel, savedQuality)
    val qualityAxis = if (mode != MediaMode.Audio) currentModel?.qualitySelectorAxis() else null
    // The price row is looked up under the mode the request will carry: the
    // model's own reference route, or its default when it has none.
    val referenceMode = if (references.isEmpty()) null else currentModel?.modeForReferences()
    val priceMode = if (currentModel?.kind == MediaKind.Image) referenceMode ?: "text-to-image" else null
    val priceInfo = qualityAxis?.let { axis ->
        qualityPriceInfo(
            priceTables[currentModel?.id],
            axis,
            effectiveParams,
            mode = priceMode,
        )
    }
    // The dropdown's price table is fetched once per model; failures degrade
    // to the note mode (spec §19.4).
    LaunchedEffect(currentModel?.id, mode) {
        if (qualityAxis != null) viewModel.loadPriceTable(currentModel?.id.orEmpty())
    }
    // A model/mode switch drops selections the new model does not accept
    // (stale choice silently rolls back, spec §19.4).
    LaunchedEffect(currentModel?.id, mode) {
        val model = currentModel ?: return@LaunchedEffect
        viewModel.pruneParams(model.params.map { it.key }.toSet())
    }
    val aspectRatioDef: MediaParamDef? = if (mode == MediaMode.Image) {
        currentModel
            ?.params
            ?.firstOrNull { it.key == "aspect_ratio" && it.options.isNotEmpty() }
    } else {
        null
    }
    val modelChipLabel = when {
        currentModel != null -> modelDisplayName(currentModel.id)
        models.isEmpty() -> "Каталог пуст"
        else -> "Выбрать модель"
    }
    val dockPlaceholder = when {
        mode == MediaMode.Audio && audioFlow == AudioFlow.Music -> "Опиши трек: жанр, настроение…"
        mode == MediaMode.Audio -> "Введите текст для озвучки…"
        mode == MediaMode.Video -> "Опиши видео…"
        else -> "Опиши изображение…"
    }
    // The model's documented text limit drives the counter; overflow blocks
    // sending but never truncates the text on its own (spec §17).
    val promptLimit = currentModel?.promptLimit
    val overLimit = promptLimit != null && prompt.length > promptLimit

    // Model switched under a too-long text: one dialog per model change, with
    // two explicit actions (plan §6.7, W6).
    LaunchedEffect(mode, audioFlow, currentModel?.id, promptLimit, prompt) {
        val limit = promptLimit ?: return@LaunchedEffect
        if (prompt.length <= limit) return@LaunchedEffect
        val modelId = currentModel?.id ?: return@LaunchedEffect
        if (limitDialogModelId == modelId) return@LaunchedEffect
        if (limitDialogSeenPrompt == prompt) return@LaunchedEffect
        limitDialogModelId = modelId
    }

    // Canvas import: dropped on the board as an element.
    val importPicker = rememberFilePickerLauncher(
        type = FileKitType.File(extensions = listOf("png", "jpg", "jpeg", "webp", "mp4", "mov", "mp3", "wav", "m4a", "ogg")),
    ) { file: PlatformFile? ->
        file ?: return@rememberFilePickerLauncher
        scope.launch {
            val bytes = runCatching { file.readBytes() }.getOrNull() ?: return@launch
            val lower = file.name.lowercase()
            val isVideo = lower.endsWith(".mp4") || lower.endsWith(".mov")
            val isAudio = lower.endsWith(".mp3") || lower.endsWith(".wav") || lower.endsWith(".m4a") || lower.endsWith(".ogg")
            val ext = when {
                isVideo -> "mp4"
                isAudio -> lower.substringAfterLast('.', "mp3")
                else -> "png"
            }
            val path = "media/imports/${kotlin.time.Clock.System.now().toEpochMilliseconds()}.$ext"
            viewModel.importFromGallery(path, isVideo, bytes, isAudio = isAudio)
        }
    }

    // Reference import: attached to the next generation, not the board.
    val referencePicker = rememberFilePickerLauncher(type = FileKitType.File(extensions = listOf("png", "jpg", "jpeg", "webp", "mp4", "mov"))) { file: PlatformFile? ->
        file ?: return@rememberFilePickerLauncher
        scope.launch {
            val bytes = runCatching { file.readBytes() }.getOrNull() ?: return@launch
            val isVideo = file.name.endsWith(".mp4", ignoreCase = true) || file.name.endsWith(".mov", ignoreCase = true)
            val ext = com.pusios.pots.media.referenceFileExtension(file.name, isVideo)
            val path = "media/refs/${kotlin.time.Clock.System.now().toEpochMilliseconds()}.$ext"
            if (com.pusios.pots.writeAppStorageBytes(path, bytes)) {
                viewModel.addReference(MediaReference(localPath = path, isVideo = isVideo))
            }
        }
    }

    // Project import (spec §12): a `.potsproj` opens as a new project.
    val projectPicker = rememberFilePickerLauncher(type = FileKitType.File(extensions = listOf("potsproj"))) { file: PlatformFile? ->
        file ?: return@rememberFilePickerLauncher
        scope.launch {
            val bytes = runCatching { file.readBytes() }.getOrNull()
            if (bytes == null) viewModel.reportProjectFileUnreadable() else viewModel.importProject(bytes)
        }
    }

    // Root Back/Escape: closes only the top overlay; on an empty stack it is
    // the way out of the studio (plan §6.1, inv. 2).
    PlatformBackHandler(enabled = true) { closeTop() }
    val rootKeys = Modifier.onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        val undoModifier = event.isCtrlPressed || event.isMetaPressed
        when {
            event.key == Key.Escape -> {
                closeTop()
                true
            }

            // While a text field has focus, its own undo owns Ctrl+Z/Y.
            undoModifier && !isTextFieldFocused && (event.key == Key.Y || (event.key == Key.Z && event.isShiftPressed)) -> {
                viewModel.redo()
                true
            }

            undoModifier && !isTextFieldFocused && event.key == Key.Z -> {
                viewModel.undo()
                true
            }

            else -> false
        }
    }

    // The model selector closes onto this callback: a model change resets
    // parameters, and a non-empty reset is worth a snackbar (plan W6).
    val afterModelSelect: (String) -> Unit = { message -> scope.launch { snackbarHostState.showSnackbar(message) } }

    BoxWithConstraints(modifier = modifier.fillMaxSize().then(rootKeys)) {
        val wide = maxWidth >= WIDE_LAYOUT_MIN_WIDTH
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.surface,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (editingText != null) {
                    // The formatting panel is part of the layout, not an overlay, and
                    // it rides above the IME (`imePadding`): with the keyboard up the
                    // canvas keeps the rest of the screen and the text being typed
                    // cannot end up under the toolbar.
                    MediaTextPanel(
                        layer = editingText,
                        onTextChange = { value -> viewModel.editText(editingText.id) { it.copy(text = value) } },
                        onFont = { fontId -> viewModel.editText(editingText.id) { it.copy(fontId = fontId) } },
                        onSize = { size -> viewModel.editText(editingText.id) { it.copy(fontSizePx = size) } },
                        onColor = { argb -> viewModel.editText(editingText.id) { it.copy(colorArgb = argb) } },
                        onAlign = { align -> viewModel.editText(editingText.id) { it.copy(align = align) } },
                        onDone = { closeTextEditor(true) },
                        onCancel = { closeTextEditor(false) },
                        onTextFieldFocusChanged = { isTextFieldFocused = it },
                        modifier = Modifier
                            .then(if (wide) Modifier.widthIn(max = BOTTOM_PANEL_MAX_WIDTH) else Modifier)
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                            .imePadding(),
                    )
                } else {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                        Column(Modifier.then(if (wide) Modifier.widthIn(max = BOTTOM_PANEL_MAX_WIDTH) else Modifier).fillMaxWidth()) {
                            if (references.isNotEmpty()) {
                                ReferenceStrip(
                                    references = references,
                                    onRemoveReference = viewModel::removeReference,
                                    onAddReference = { referencePicker.launch() },
                                    modifier = Modifier.padding(bottom = 8.dp),
                                )
                                // Honest reference support for image/3d: the model declares `mode`
                                // but no route of its own family, so the request carries no mode
                                // and the provider default applies (see MediaModeOptions.kt).
                                // Video models pick a route from the catalog operations instead
                                // (VideoReferences.kt), so the old warning is false for them.
                                if (currentModel != null && currentModel.kind != MediaKind.Video && currentModel.modeHasNoReferenceRoute()) {
                                    Text(
                                        text = "Модель ${modelDisplayName(currentModel.id)} не переключается в режим референса — запрос уйдёт без него",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
                                    )
                                }
                            }
                            // Layers live under the canvas: collapsed it is a 58 dp strip,
                            // open it lists the stack and the canvas keeps the rest.
                            MediaLayersPanel(
                                layers = elements,
                                selectedId = selectedId,
                                expanded = layersPanelOpen,
                                onToggleExpanded = { viewModel.setLayersPanelOpen(!layersPanelOpen) },
                                onSelect = { id -> viewModel.select(id) },
                                onReorder = viewModel::reorderLayer,
                                onVisibility = viewModel::setLayerVisible,
                                onOpacity = viewModel::setLayerOpacity,
                                onExport = { stack = stack.push(MediaOverlay.Export) },
                                modifier = Modifier.padding(bottom = 8.dp),
                            )
                            // The generation status row sits above the dock (plan W4/W13):
                            // it exists only while a generation of this session runs.
                            activeGeneration?.let { generation ->
                                var nowMs by remember(generation.jobId) { mutableLongStateOf(viewModel.studioNowMs()) }
                                LaunchedEffect(generation.jobId) {
                                    while (true) {
                                        nowMs = viewModel.studioNowMs()
                                        delay(1000)
                                    }
                                }
                                MediaGenerationStatusRow(
                                    generation = generation,
                                    elapsedLabel = generationElapsedLabel(nowMs - generation.startedAtMs),
                                    onOpenHistory = {
                                        returnFocus = focus.statusHistory
                                        stack = stack.push(MediaOverlay.History)
                                    },
                                    modifier = Modifier.padding(bottom = 8.dp),
                                    focusRequester = focus.statusHistory,
                                )
                            }
                            MediaDock(
                                prompt = prompt,
                                onPromptChange = { viewModel.setDraft(mode, audioFlow, it) },
                                placeholder = dockPlaceholder,
                                isBusy = isBusy,
                                isEnhancing = isEnhancing,
                                onCreate = {
                                    if (prompt.isBlank()) {
                                        scope.launch { snackbarHostState.showSnackbar("Опиши, что нужно сгенерировать") }
                                    } else {
                                        when (mode) {
                                            MediaMode.Image -> viewModel.generateImage(prompt, params)
                                            MediaMode.Video -> viewModel.generateVideo(prompt, params)
                                            MediaMode.Audio -> viewModel.generateAudio(prompt, params)
                                        }
                                    }
                                },
                                onEnhancePrompt = {
                                    viewModel.enhancePrompt(prompt)
                                },
                                onExpand = {
                                    returnFocus = null
                                    stack = stack.push(MediaOverlay.Prompt)
                                },
                                createEnabled = !overLimit,
                                overLimitNote = if (overLimit) "Лимит модели: $promptLimit символов" else null,
                                micState = micState,
                                onMicClick = onMicClick,
                                onMicCancel = { dictation.cancel() },
                                activeGeneration = activeGeneration,
                                canUndo = canUndo,
                                canRedo = canRedo,
                                onUndo = { viewModel.undo() },
                                onRedo = { viewModel.redo() },
                                onTextFieldFocusChanged = { isTextFieldFocused = it },
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Box(Modifier.fillMaxSize().padding(innerPadding)) {
                MediaCanvas(
                    layers = elements,
                    selectedId = selectedId,
                    pendingJobs = pending,
                    canvasScale = canvasScale,
                    canvasOffset = canvasOffset,
                    onTransform = { zoomChange, panChange ->
                        canvasScale = (canvasScale * zoomChange).coerceIn(0.5f, 3f)
                        canvasOffset += panChange
                        // The frame is stored in screen px of the view it was
                        // dragged in: after a pan it would hang over other content,
                        // and the export would crop the old view. Drop it and ask
                        // for a new one.
                        exportUi = exportUi.dropRegion()
                    },
                    onTapBackground = {
                        // A tap on the empty canvas is also «I am done typing».
                        if (textEditorId != null) closeTextEditor(true) else viewModel.select(null)
                        // Clearing the selection also closes a text click-away.
                    },
                    onRecenter = {
                        canvasScale = 1f
                        canvasOffset = Offset.Zero
                        exportUi = exportUi.dropRegion()
                    },
                    onSelect = { id ->
                        // W3: another layer or the background commits the text —
                        // the editor applies changes live, so there is nothing to save.
                        if (textEditorId != null && textEditorId != id) closeTextEditor(true)
                        viewModel.select(id)
                    },
                    onEditText = openTextEditor,
                    onTextWidth = { id, factor ->
                        viewModel.editText(id) {
                            it.copy(widthPx = (it.widthPx * factor).coerceIn(MIN_TEXT_WIDTH, MAX_TEXT_WIDTH))
                        }
                    },
                    onMove = viewModel::move,
                    onRotate = viewModel::rotate,
                    onScale = viewModel::scale,
                    onAction = viewModel::applyAction,
                    onTransformStart = { id -> viewModel.beginTransform(id) },
                    onTransformEnd = { viewModel.endTransform() },
                    editingTextId = textEditorId,
                    onExportToGallery = viewModel::exportToGallery,
                    onOpenLightbox = { element -> stack = stack.push(MediaOverlay.Lightbox, element.id) },
                    onEditAudio = { element -> stack = stack.push(MediaOverlay.AudioEditor, element.id) },
                    onMakeClip = { element -> stack = stack.push(MediaOverlay.AudioClip, element.id) },
                    onEditImage = { element -> stack = stack.push(MediaOverlay.ImageEditor, element.id) },
                    onEditVideo = { element -> stack = stack.push(MediaOverlay.VideoEditor, element.id) },
                    mode = mode,
                    generationError = generationError,
                    onRetryGeneration = { localId -> viewModel.repeat(localId) },
                    onDismissGenerationError = { localId -> viewModel.dismissGenerationError(localId) },
                    onAnotherModel = {
                        returnFocus = focus.errorAnotherModel
                        stack = stack.push(MediaOverlay.Models)
                    },
                    onOpenHistory = {
                        returnFocus = focus.statusHistory
                        stack = stack.push(MediaOverlay.History)
                    },
                    // The visible canvas size: the text tool centres a new layer in
                    // it, the editor pans the active text above the panel, and the
                    // view model places new layers in it (W11).
                    modifier = Modifier.fillMaxSize().onSizeChanged {
                        canvasViewport = it
                        viewModel.setCanvasViewport(it, canvasOffset)
                    },
                    draw = if (drawMode) {
                        DrawSurface(
                            tool = drawTool,
                            colorArgb = drawColorArgb,
                            widthPx = drawWidthPx,
                            onStroke = viewModel::addStroke,
                            onErase = viewModel::eraseStrokesAt,
                            onEraseStart = { viewModel.beginErase() },
                            onEraseEnd = { viewModel.endErase() },
                        )
                    } else {
                        null
                    },
                    regionTool = exportUi.regionTool,
                    // The frame is shown while the tool is armed or the export
                    // dialog is open; afterwards the canvas goes back to a canvas.
                    region = if (exportUi.regionTool || stack.contains(MediaOverlay.Export)) exportUi.region else null,
                    onRegion = { frame ->
                        exportUi = exportUi.takeRegion(frame)
                        stack = stack.push(MediaOverlay.Export)
                    },
                    // «Отмена» on the armed tool: the mode is off and the dialog is
                    // back, so a user who armed it by mistake is not left in a
                    // canvas that reads every drag as a selection.
                    onCancelRegion = {
                        exportUi = exportUi.cancelRegion()
                        stack = stack.push(MediaOverlay.Export)
                    },
                    toolbarTopInset = with(densityScope) { topOverlayBottomPx.toDp() } + CanvasToolbarMargin,
                )

                // Потсик's place in the studio: left of the top toolbar, twice a
                // toolbar button tall, out of the canvas's way. The anchor only
                // reports the spot — the one overlay in the chat draws him.
                PotsikAnchor(
                    kind = PotsikAnchorKind.STUDIO,
                    modifier = Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = 10.dp),
                    size = MediaStudioPotsikSize,
                )

                MediaStudioTopBar(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 10.dp)
                        .onGloballyPositioned { topOverlayBottomPx = it.boundsInParent().bottom.roundToInt() },
                    onImport = { importPicker.launch() },
                    onDraw = {
                        // Draw mode, not a dialog: the same canvas, the ink on top.
                        viewModel.beginDrawSession()
                        drawMode = true
                    },
                    onAddText = {
                        // The new layer's box lands in the middle of the visible
                        // canvas: positions are canvas px, sizes canvas units.
                        val probe = newTextLayer("probe", 0f, 0f)
                        val box = canvasLayerBox(probe, null, textMeasurer, canvasFonts)
                        val x = canvasViewport.width / 2f - canvasOffset.x - box.width * canvasDensity / 2f
                        val y = canvasViewport.height / 2f - canvasOffset.y - box.height * canvasDensity / 2f
                        openTextEditor(viewModel.addTextLayer(x, y))
                    },
                    onOpenModels = { trigger ->
                        returnFocus = trigger
                        stack = stack.push(MediaOverlay.Models)
                    },
                    onOpenHistory = { trigger ->
                        returnFocus = trigger
                        stack = stack.push(MediaOverlay.History)
                    },
                    onOpenProjects = { trigger ->
                        returnFocus = trigger
                        stack = stack.push(MediaOverlay.Projects)
                    },
                    showSequence = videoEditingPlatformSupported(),
                    onOpenSequence = { trigger ->
                        returnFocus = trigger
                        stack = stack.push(MediaOverlay.Sequence)
                    },
                    historyBadge = historyEntries.count { it.isActive },
                    mode = mode,
                    onSelectMode = viewModel::selectMode,
                    projectSaved = projectSaved,
                    currentModelLabel = modelChipLabel,
                    aspectRatioLabel = if (mode == MediaMode.Image) aspectRatioDef?.let { def -> params[def.key] ?: def.defaultValue } else null,
                    onOpenAspectRatio = { trigger ->
                        returnFocus = trigger
                        stack = stack.push(MediaOverlay.Aspect)
                    },
                    paramChips = toolbarChips.map { chip ->
                        when (chip.kind) {
                            MediaToolbarChip.Kind.Sheet -> {
                                val value = effectiveParams[chip.def.key] ?: chip.def.defaultValue.orEmpty()
                                // The clone-voice axis carries a voice id, not a catalog option:
                                // show the cloned voice's name (or «Мой голос» while unset).
                                val cloneLabel = if (chip.def.key == currentModel?.cloneVoiceAxis()?.key) {
                                    myVoices?.firstOrNull { it.id == value }?.name ?: "Мой голос"
                                } else {
                                    null
                                }
                                MediaChipUi.Sheet(chip.def.key, cloneLabel ?: chip.def.options.firstOrNull { it.value == value }?.label ?: value)
                            }

                            MediaToolbarChip.Kind.QualityDropdown -> {
                                val current = effectiveParams[chip.def.key].orEmpty()
                                MediaChipUi.QualityDropdown(
                                    key = chip.def.key,
                                    label = chip.def.options.firstOrNull { it.value == current }?.let(::qualityOptionLabel) ?: "Качество",
                                    options = chip.def.options.map { option ->
                                        QualityOptionUi(
                                            value = option.value,
                                            label = qualityOptionLabel(option),
                                            priceLabel = priceInfo?.optionPrices?.get(option.value)?.let { formatRub(it) + " ₽" },
                                            selected = option.value == current,
                                        )
                                    },
                                    footerNote = priceInfo?.footerNote,
                                    onSelect = { value ->
                                        viewModel.setParam(chip.def.key, value)
                                        currentModel?.let { viewModel.selectQuality(it.id, value) }
                                    },
                                )
                            }

                            MediaToolbarChip.Kind.AudioToggle -> {
                                val withSound = (effectiveParams[chip.def.key] ?: chip.def.defaultValue) == "true"
                                MediaChipUi.AudioToggle(chip.def.key, withSound = withSound) {
                                    viewModel.setParam(chip.def.key, if (withSound) "false" else "true")
                                }
                            }
                        }
                    },
                    onOpenParam = { key, trigger ->
                        val def = toolbarChips.firstOrNull { it.kind == MediaToolbarChip.Kind.Sheet && it.def.key == key }?.def
                        val overlay = if (def != null && def.key == currentModel?.cloneVoiceAxis()?.key) MediaOverlay.Voice else MediaOverlay.Param
                        returnFocus = trigger
                        stack = stack.push(overlay, key)
                    },
                    audioFlow = audioFlow,
                    onSelectAudioFlow = { flow ->
                        viewModel.selectAudioFlow(flow)
                        viewModel.resetParams()
                    },
                    focusRequests = focus,
                )

                // The draw dock floats over the canvas: the ink, the eraser, undo,
                // the thickness presets, the session counter and «Готово».
                if (drawMode) {
                    MediaDrawDock(
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
                        tool = drawTool,
                        colorArgb = drawColorArgb,
                        widthPx = drawWidthPx,
                        strokeCount = drawSession.strokeCount,
                        onTool = { drawTool = it },
                        onColor = { drawColorArgb = it },
                        onWidth = { drawWidthPx = it },
                        onUndo = viewModel::undoLastStroke,
                        onDone = {
                            drawMode = false
                            viewModel.endDrawSession()
                        },
                    )
                }
            }
        }

        // ---- Modal surfaces. Each branch is one frame of the stack ------------

        if (limitDialogModelId != null && promptLimit != null) {
            val limit = promptLimit
            AlertDialog(
                onDismissRequest = {
                    limitDialogSeenPrompt = prompt
                    limitDialogModelId = null
                },
                icon = { Icon(MediaWarningIcon, contentDescription = null) },
                title = { Text("Текст длиннее лимита выбранной модели") },
                text = {
                    Text("Модель $modelChipLabel принимает до $limit символов, в тексте ${prompt.length}. Обрезать текст или оставить как есть?")
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            viewModel.setDraft(mode, audioFlow, prompt.take(limit))
                            limitDialogSeenPrompt = prompt
                            limitDialogModelId = null
                        },
                        modifier = Modifier.handCursor(),
                    ) { Text("Обрезать до лимита") }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            limitDialogSeenPrompt = prompt
                            limitDialogModelId = null
                        },
                        modifier = Modifier.handCursor(),
                    ) { Text("Оставить текст") }
                },
            )
        }

        when (val frame = stack.top) {
            null -> Unit

            else -> when (frame.overlay) {
                MediaOverlay.Export -> {
                    MediaExportDialog(
                        layers = elements,
                        region = exportUi.region,
                        loadImageBytes = viewModel::imageLayerBytes,
                        onSave = { bitmap ->
                            viewModel.exportCanvasToGallery(bitmap)
                            exportUi = exportUi.dropRegion()
                            stack = stack.pop(MediaOverlay.Export)
                        },
                        onAskModel = {
                            stack = stack.push(MediaOverlay.CanvasPrompt)
                        },
                        // «Выделить на канвасе»: the dialog steps aside, the canvas takes
                        // the drag, and the finished frame reopens the dialog on it.
                        onPickRegion = {
                            exportUi = exportUi.armRegion()
                            stack = stack.pop(MediaOverlay.Export)
                        },
                        onDismiss = { closeTop() },
                    )
                }

                MediaOverlay.CanvasPrompt -> {
                    // The same resolver the send uses, read once per open: the mode switch's
                    // model (video/audio) would otherwise name itself here while the request
                    // went to the image model.
                    val canvasModel = remember { viewModel.canvasPromptModel() }
                    val preparing by viewModel.isPreparingCanvasPrompt.collectAsState()
                    // The screen stays up while the screenshots are being encoded: the send
                    // button reads «Готовим скриншот…» and a second tap cannot land.
                    var accepted by remember { mutableStateOf(false) }
                    LaunchedEffect(preparing, accepted) {
                        if (accepted && !preparing) {
                            accepted = false
                            stack = stack.pop(MediaOverlay.CanvasPrompt)
                        }
                    }
                    MediaCanvasPromptDialog(
                        layers = elements,
                        region = exportUi.region,
                        model = canvasModel,
                        preparing = preparing,
                        loadImageBytes = viewModel::imageLayerBytes,
                        onSend = { request ->
                            // Kept open when the view model refuses (busy, no model), so the
                            // typed instruction is not lost.
                            accepted = viewModel.askModelAboutCanvas(request)
                        },
                        onDismiss = { closeOverlay(MediaOverlay.CanvasPrompt) },
                    )
                }

                MediaOverlay.Models -> {
                    MediaModelSheet(
                        models = models,
                        kind = when (mode) {
                            MediaMode.Image -> MediaKind.Image
                            MediaMode.Video -> MediaKind.Video
                            MediaMode.Audio -> MediaKind.Audio
                        },
                        audioFlow = audioFlow,
                        hasSunoHistory = hasSunoHistory,
                        selectedAudioOpts = params,
                        selectedImageModelId = selectedImageModelId,
                        selectedVideoModelId = selectedVideoModelId,
                        selectedTtsModelId = selectedTtsModelId,
                        selectedMusicModelId = selectedMusicModelId,
                        onSelectImage = { id ->
                            val hadParams = params.isNotEmpty()
                            viewModel.selectImageModel(id)
                            viewModel.resetParams()
                            if (hadParams && viewModel.params.value.isEmpty()) afterModelSelect("Параметры сброшены под модель")
                            closeOverlay(MediaOverlay.Models)
                        },
                        onSelectVideo = { id ->
                            val hadParams = params.isNotEmpty()
                            viewModel.selectVideoModel(id)
                            viewModel.resetParams()
                            if (hadParams && viewModel.params.value.isEmpty()) afterModelSelect("Параметры сброшены под модель")
                            closeOverlay(MediaOverlay.Models)
                        },
                        onSelectAudio = { id ->
                            val hadParams = params.isNotEmpty()
                            viewModel.selectAudioModel(id, audioFlow)
                            viewModel.resetParams()
                            if (hadParams && viewModel.params.value.isEmpty()) afterModelSelect("Параметры сброшены под модель")
                            closeOverlay(MediaOverlay.Models)
                        },
                        onDismiss = { closeOverlay(MediaOverlay.Models) },
                        onTextFieldFocusChanged = { isTextFieldFocused = it },
                    )
                }

                MediaOverlay.Prompt -> {
                    MediaPromptSheet(
                        prompt = prompt,
                        onPromptChange = { viewModel.setDraft(mode, audioFlow, it) },
                        placeholder = dockPlaceholder,
                        promptLimit = promptLimit,
                        isBusy = isBusy,
                        isEnhancing = isEnhancing,
                        createEnabled = !overLimit,
                        onCreate = {
                            if (prompt.isBlank()) {
                                scope.launch { snackbarHostState.showSnackbar("Опиши, что нужно сгенерировать") }
                            } else {
                                when (mode) {
                                    MediaMode.Image -> viewModel.generateImage(prompt, params)
                                    MediaMode.Video -> viewModel.generateVideo(prompt, params)
                                    MediaMode.Audio -> viewModel.generateAudio(prompt, params)
                                }
                                closeOverlay(MediaOverlay.Prompt)
                            }
                        },
                        onEnhancePrompt = {
                            viewModel.enhancePrompt(prompt)
                        },
                        onDismiss = { closeOverlay(MediaOverlay.Prompt) },
                        micState = micState,
                        onMicClick = onMicClick,
                        onMicCancel = { dictation.cancel() },
                        onTextFieldFocusChanged = { isTextFieldFocused = it },
                    )
                }

                MediaOverlay.History -> {
                    MediaHistorySheet(
                        entries = historyEntries,
                        onDismiss = { closeOverlay(MediaOverlay.History) },
                        onOpen = { entry, trackIndex ->
                            stack = stack.push(MediaOverlay.Lightbox, historyLightboxArg(entry.localId, trackIndex))
                        },
                        onSave = { localId, trackIndex -> viewModel.saveToGallery(localId, trackIndex) },
                        onRepeat = viewModel::repeat,
                        onPlaceOnCanvas = { localId, trackIndex -> viewModel.placeOnCanvas(localId, trackIndex) },
                        onDelete = viewModel::deleteFromHistory,
                        onClearFinished = viewModel::clearFinishedHistory,
                    )
                }

                MediaOverlay.Projects -> {
                    // A dialog belongs to the sheet: closing the sheet dismisses it.
                    LaunchedEffect(Unit) { projectDialog = null }
                    MediaProjectSheet(
                        projects = projects,
                        activeProjectId = activeProjectId,
                        projectCovers = projectCovers,
                        onSaveCopy = { viewModel.saveProjectNow() },
                        onNewProject = {
                            // «+» при непустом канвасе спрашивает подтверждение (W7).
                            if (elements.isNotEmpty() || viewModel.sequence.value.clips.isNotEmpty()) {
                                projectDialog = ProjectDialog.ConfirmNew
                            } else {
                                viewModel.newProject()
                                closeOverlay(MediaOverlay.Projects)
                            }
                        },
                        onImport = { projectPicker.launch() },
                        onOpen = { id ->
                            projectDialog = null
                            viewModel.openProject(id)
                            closeOverlay(MediaOverlay.Projects)
                        },
                        onExport = { id -> viewModel.exportProjectToDevice(id) },
                        onExportCurrent = { viewModel.exportActiveProjectToDevice() },
                        onDuplicate = { id -> viewModel.duplicateProject(id) },
                        onRename = { meta -> projectDialog = ProjectDialog.Rename(meta.id, meta.name) },
                        onDelete = { meta -> projectDialog = ProjectDialog.Delete(meta.id, meta.name) },
                        onDismiss = { closeOverlay(MediaOverlay.Projects) },
                        isFileOpRunning = fileOpRunning,
                        onTextFieldFocusChanged = { isTextFieldFocused = it },
                    )
                }

                MediaOverlay.Aspect -> {
                    val def = aspectRatioDef
                    if (def != null) {
                        MediaAspectRatioSheet(
                            options = def.options,
                            selected = params[def.key] ?: def.defaultValue.orEmpty(),
                            onSelect = { viewModel.setParam(def.key, it) },
                            onDismiss = { closeOverlay(MediaOverlay.Aspect) },
                        )
                    } else {
                        LaunchedEffect(Unit) { closeOverlay(MediaOverlay.Aspect) }
                    }
                }

                MediaOverlay.Voice -> {
                    val key = frame.arg
                    val def = toolbarChips.firstOrNull { it.kind == MediaToolbarChip.Kind.Sheet && it.def.key == key }?.def
                    if (def != null) {
                        // «Мой голос»: built-in voices + cloned voices + the creation entry
                        // (spec §15–16). The list refreshes on every open.
                        LaunchedEffect(def.key) { viewModel.loadMyVoices() }
                        MediaVoiceSheet(
                            title = def.label,
                            builtInOptions = def.options,
                            selected = params[def.key].orEmpty(),
                            myVoices = myVoices,
                            onSelect = { viewModel.setParam(def.key, it) },
                            onOpenCreate = {
                                stack = stack.push(MediaOverlay.VoiceClone, def.key)
                            },
                            onDeleteVoice = { voice -> viewModel.deleteMyVoice(voice.id) },
                            onDismiss = { closeOverlay(MediaOverlay.Voice) },
                        )
                    } else {
                        LaunchedEffect(Unit) { closeOverlay(MediaOverlay.Voice) }
                    }
                }

                MediaOverlay.VoiceClone -> {
                    MediaVoiceCloneSheet(
                        isCreating = isCreatingVoice,
                        onCreate = { name, level, samplePath, consent ->
                            viewModel.createMyVoice(name, level, samplePath, consent) { ok ->
                                if (ok) {
                                    stack = stack.pop(MediaOverlay.VoiceClone)
                                    viewModel.loadMyVoices()
                                }
                            }
                        },
                        onDismiss = { closeOverlay(MediaOverlay.VoiceClone) },
                        onTextFieldFocusChanged = { isTextFieldFocused = it },
                    )
                }

                MediaOverlay.Param -> {
                    val key = frame.arg
                    val def = toolbarChips.firstOrNull { it.kind == MediaToolbarChip.Kind.Sheet && it.def.key == key }?.def
                    if (def != null) {
                        MediaParamSheet(
                            title = def.label,
                            options = def.options,
                            selected = params[def.key] ?: def.defaultValue.orEmpty(),
                            onSelect = { viewModel.setParam(def.key, it) },
                            onDismiss = { closeOverlay(MediaOverlay.Param) },
                        )
                    } else {
                        LaunchedEffect(Unit) { closeOverlay(MediaOverlay.Param) }
                    }
                }

                MediaOverlay.Lightbox -> {
                    val target = lightboxTarget(frame.arg, elements, historyEntries)
                    if (target != null) {
                        MediaFullScreenOverlay(onDismiss = { closeOverlay(MediaOverlay.Lightbox) }, dismissOnTap = true) {
                            Box(Modifier.fillMaxSize()) {
                                MediaLightbox(
                                    url = target.url,
                                    isVideo = target.isVideo,
                                    isAudio = target.isAudio,
                                    onDismiss = { closeOverlay(MediaOverlay.Lightbox) },
                                    onSave = {
                                        scope.launch {
                                            val bytes = readAppStorageBytes(target.url)
                                                ?: runCatching { com.pusios.pots.media.PlusVibeMediaProvider().downloadResult("", target.url) }.getOrNull()
                                            if (bytes != null) {
                                                // Extension from the cached file name (block 4: real
                                                // extension, not a guess); signed URLs carry none and
                                                // degrade to the type's default.
                                                val fromUrl = target.url.substringAfterLast('.', "").substringBefore('?').takeIf { it.length in 2..4 }
                                                val ext = fromUrl
                                                    ?: when {
                                                        target.isAudio -> "mp3"
                                                        target.isVideo -> "mp4"
                                                        else -> "png"
                                                    }
                                                saveFileToDevice(bytes, "pots-lightbox", ext)
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    } else {
                        LaunchedEffect(Unit) { closeOverlay(MediaOverlay.Lightbox) }
                    }
                }

                MediaOverlay.AudioEditor -> {
                    val element = elements.firstOrNull { it.id == frame.arg } as? AudioLayer
                    if (element != null) {
                        MediaFullScreenOverlay(onDismiss = { closeOverlay(MediaOverlay.AudioEditor) }) {
                            MediaAudioEditorSheet(
                                element = element,
                                audioElements = elements.filterIsInstance<AudioLayer>(),
                                onDismiss = { closeOverlay(MediaOverlay.AudioEditor) },
                                onResult = { wavBytes ->
                                    viewModel.addEditedAudioElement(wavBytes)
                                    true
                                },
                            )
                        }
                    } else {
                        LaunchedEffect(Unit) { closeOverlay(MediaOverlay.AudioEditor) }
                    }
                }

                MediaOverlay.ImageEditor -> {
                    val element = elements.firstOrNull { it.id == frame.arg } as? ImageLayer
                    if (element != null) {
                        MediaFullScreenOverlay(onDismiss = { closeOverlay(MediaOverlay.ImageEditor) }) {
                            MediaImageEditorSheet(
                                element = element,
                                imageElements = elements.filterIsInstance<ImageLayer>().filter { it.id != element.id },
                                onDismiss = { closeOverlay(MediaOverlay.ImageEditor) },
                                onResult = { pngBytes ->
                                    viewModel.addEditedImageElement(pngBytes)
                                    true
                                },
                            )
                        }
                    } else {
                        LaunchedEffect(Unit) { closeOverlay(MediaOverlay.ImageEditor) }
                    }
                }

                MediaOverlay.VideoEditor -> {
                    val element = elements.firstOrNull { it.id == frame.arg } as? VideoLayer
                    if (element != null) {
                        MediaFullScreenOverlay(onDismiss = { closeOverlay(MediaOverlay.VideoEditor) }) {
                            MediaVideoEditorSheet(
                                element = element,
                                audioElements = elements.filterIsInstance<AudioLayer>(),
                                onDismiss = { closeOverlay(MediaOverlay.VideoEditor) },
                                onResult = { editedRelPath ->
                                    viewModel.addEditedVideoElement(editedRelPath)
                                    true
                                },
                            )
                        }
                    } else {
                        LaunchedEffect(Unit) { closeOverlay(MediaOverlay.VideoEditor) }
                    }
                }

                MediaOverlay.AudioClip -> {
                    val track = elements.firstOrNull { it.id == frame.arg } as? AudioLayer
                    if (track != null) {
                        MediaFullScreenOverlay(onDismiss = { closeOverlay(MediaOverlay.AudioClip) }) {
                            MediaAudioClipSheet(
                                trackElement = track,
                                canvasElements = elements,
                                historyEntries = historyEntries,
                                onResult = { relPath, style, trackDurationMs ->
                                    viewModel.addAudioClipElement(relPath, style, trackDurationMs)
                                    true
                                },
                                onFailure = viewModel::recordAudioClipFailure,
                                onDismiss = { closeOverlay(MediaOverlay.AudioClip) },
                            )
                        }
                    } else {
                        LaunchedEffect(Unit) { closeOverlay(MediaOverlay.AudioClip) }
                    }
                }

                MediaOverlay.Sequence -> {
                    // Video assembly from a sequence (spec §7): desktop-only like the video editor.
                    MediaFullScreenOverlay(onDismiss = { closeOverlay(MediaOverlay.Sequence) }) {
                        MediaSequenceSheet(
                            state = viewModel.sequence.collectAsState().value,
                            canvasElements = elements,
                            onAddClip = { element, durationMs -> viewModel.addSequenceClip(element, durationMs) },
                            onRemoveClip = viewModel::removeSequenceClip,
                            onMoveClip = viewModel::moveSequenceClip,
                            onClipDuration = viewModel::setSequenceClipDuration,
                            onTransition = viewModel::setSequenceTransition,
                            onResult = { relPath, clipCount, durationMs, withAudio, withSubtitles ->
                                viewModel.addAssembledVideoElement(relPath, clipCount, durationMs, withAudio, withSubtitles)
                                true
                            },
                            onFailure = { clipCount, reason -> viewModel.recordAssemblyFailure(clipCount, reason) },
                            onDismiss = { closeOverlay(MediaOverlay.Sequence) },
                        )
                    }
                }

                // TextEditor lives in the bottom bar, never as a modal frame.
                MediaOverlay.TextEditor -> Unit
            }
        }

        // Project confirmations (plan W7): short-lived dialogs owned here, not
        // overlay-stack frames (§7 inv. 1).
        projectDialog?.let { dialog ->
            when (dialog) {
                is ProjectDialog.Delete -> AlertDialog(
                    onDismissRequest = { projectDialog = null },
                    title = { Text("Удалить проект «${dialog.name}»?") },
                    text = { Text("Проект будет удалён с устройства.") },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                projectDialog = null
                                viewModel.deleteProject(dialog.id)
                            },
                            modifier = Modifier.handCursor(),
                        ) { Text("Удалить") }
                    },
                    dismissButton = {
                        TextButton(onClick = { projectDialog = null }, modifier = Modifier.handCursor()) { Text("Отмена") }
                    },
                )

                ProjectDialog.ConfirmNew -> AlertDialog(
                    onDismissRequest = { projectDialog = null },
                    title = { Text("Создать новый проект?") },
                    text = { Text("Текущий проект будет сохранён перед очисткой канваса.") },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                projectDialog = null
                                viewModel.newProject()
                                closeOverlay(MediaOverlay.Projects)
                            },
                            modifier = Modifier.handCursor(),
                        ) { Text("Создать") }
                    },
                    dismissButton = {
                        TextButton(onClick = { projectDialog = null }, modifier = Modifier.handCursor()) { Text("Отмена") }
                    },
                )

                is ProjectDialog.Rename -> {
                    var name by remember(dialog.id) { mutableStateOf(dialog.currentName) }
                    val trimmed = name.trim()
                    val tooLong = trimmed.length > MAX_PROJECT_NAME_LENGTH
                    AlertDialog(
                        onDismissRequest = { projectDialog = null },
                        title = { Text("Переименовать проект") },
                        text = {
                            OutlinedTextField(
                                value = name,
                                onValueChange = { name = it },
                                singleLine = true,
                                label = { Text("Название") },
                                isError = tooLong,
                                supportingText = if (tooLong) {
                                    { Text("Не длиннее $MAX_PROJECT_NAME_LENGTH символов") }
                                } else {
                                    null
                                },
                                modifier = Modifier
                                    .onFocusChanged { isTextFieldFocused = it.isFocused }
                                    .semantics { contentDescription = "Название проекта" },
                            )
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    if (viewModel.renameProject(dialog.id, name)) projectDialog = null
                                },
                                enabled = trimmed.isNotEmpty() && !tooLong,
                                modifier = Modifier.handCursor(),
                            ) { Text("Сохранить") }
                        },
                        dismissButton = {
                            TextButton(onClick = { projectDialog = null }, modifier = Modifier.handCursor()) { Text("Отмена") }
                        },
                    )
                }
            }
        }
    }
}

/** Full-screen viewer for a finished result, with save and close icon buttons. */
@Composable
fun MediaLightbox(url: String, isVideo: Boolean, onDismiss: () -> Unit, onSave: () -> Unit, isAudio: Boolean = false) {
    var scale by remember { mutableFloatStateOf(1f) }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.92f)).clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        when {
            isAudio -> Surface(
                modifier = Modifier.fillMaxWidth().padding(24.dp),
                shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
            ) {
                MediaAudioPlayer(source = url, fullControls = true, modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp))
            }

            isVideo -> MediaVideoPlayer(url = url, autoplay = true, fullControls = true, modifier = Modifier.fillMaxSize())

            else -> Box(
                Modifier.fillMaxSize().pointerInput(Unit) {
                    detectTransformGestures { _, _, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, 5f)
                    }
                },
            ) {
                AsyncImage(
                    model = rememberImageModel(url),
                    contentDescription = "Изображение (зум)",
                    modifier = Modifier.fillMaxSize().graphicsLayer(scaleX = scale, scaleY = scale),
                    contentScale = ContentScale.Fit,
                )
            }
        }
        Row(Modifier.align(Alignment.TopEnd).padding(12.dp)) {
            IconButton(onClick = onSave, modifier = Modifier.handCursor()) {
                Icon(Icons.Filled.SaveAlt, contentDescription = "Сохранить", tint = Color.White)
            }
            Spacer(Modifier.width(4.dp))
            IconButton(onClick = onDismiss, modifier = Modifier.handCursor()) {
                Icon(Icons.Filled.Close, contentDescription = "Закрыть", tint = Color.White)
            }
        }
    }
}
