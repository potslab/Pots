package com.pusios.pots.ui.media

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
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

@Composable
fun MediaStudioScreenFull(
    viewModel: MediaStudioViewModel,
    modifier: Modifier = Modifier,
    onOpenSettings: () -> Unit = {},
    onSpeak: (String) -> Unit = {},
    speechEnabled: Boolean = false,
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

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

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
    // Text editing. The panel lives in the bottom bar — part of the layout — so
    // it cannot cover the text being typed; the snapshot is what «×» puts back.
    var editingTextId by remember { mutableStateOf<String?>(null) }
    var editingTextSnapshot by remember { mutableStateOf<TextLayer?>(null) }
    var canvasViewport by remember { mutableStateOf(IntSize.Zero) }
    // Bottom edge of the studio's top capsule, px: the floating layer toolbar
    // keeps below it, so a cloud clamped to the top is not covered by it.
    var topOverlayBottomPx by remember { mutableStateOf(0) }
    val canvasFonts = rememberCanvasFonts()
    val textMeasurer = rememberTextMeasurer()
    val densityScope = LocalDensity.current
    val canvasDensity = densityScope.density
    val editingText = elements.firstOrNull { it.id == editingTextId } as? TextLayer
    val editingTextBox = editingText?.let { canvasLayerBox(it, null, textMeasurer, canvasFonts) }

    // Opening the editor: select the layer and remember what «×» must restore.
    val openTextEditor: (TextLayer) -> Unit = { layer ->
        viewModel.select(layer.id)
        editingTextSnapshot = layer
        editingTextId = layer.id
    }

    // Closing it. «✓» keeps the text; an empty one is dropped, because an
    // invisible layer on the canvas is junk nobody can find again. «×» puts the
    // snapshot back — and drops a layer that was created empty in this session.
    val closeTextEditor: (Boolean) -> Unit = { keep ->
        val layer = editingText
        val snapshot = editingTextSnapshot
        if (layer != null) {
            val restore = !keep && snapshot != null && snapshot.text.isNotEmpty()
            when {
                keep && layer.text.isEmpty() -> viewModel.applyAction(layer.id, CanvasAction.Delete)

                restore && snapshot != null -> viewModel.editText(layer.id) {
                    it.copy(
                        text = snapshot.text,
                        fontId = snapshot.fontId,
                        fontSizePx = snapshot.fontSizePx,
                        colorArgb = snapshot.colorArgb,
                        align = snapshot.align,
                        widthPx = snapshot.widthPx,
                    )
                }

                !keep -> viewModel.applyAction(layer.id, CanvasAction.Delete)
            }
        }
        editingTextId = null
        editingTextSnapshot = null
    }

    // The mockup's rule for the raised keyboard: the active text ends at least
    // 40 dp above the panel. The panel is in the layout already, so this is
    // comfort, not correctness — the text can never end up under it.
    LaunchedEffect(editingTextId, editingTextBox, canvasViewport.height) {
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
    var showModelSheet by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var showAspectRatio by remember { mutableStateOf(false) }
    var showExpandedPrompt by remember { mutableStateOf(false) }
    var openParam by remember { mutableStateOf<String?>(null) }
    var showVoiceCloneSheet by remember { mutableStateOf(false) }
    var lightboxUrl by remember { mutableStateOf<String?>(null) }
    var lightboxIsVideo by remember { mutableStateOf(false) }
    var lightboxIsAudio by remember { mutableStateOf(false) }
    var editAudioElement by remember { mutableStateOf<AudioLayer?>(null) }
    // Draw mode: the canvas itself is the surface — no dialog, the pictures stay
    // visible and the strokes land on top of them as layers.
    var drawMode by remember { mutableStateOf(false) }
    var drawTool by remember { mutableStateOf(DrawTool.Brush) }
    var drawColorArgb by remember { mutableIntStateOf(DRAW_COLORS.first()) }
    var drawWidthPx by remember { mutableFloatStateOf(DRAW_DEFAULT_WIDTH_PX) }
    // Canvas export: the dialog, the frame the user dragged (screen px) and the
    // tool that arms the gesture. One value, so the three cannot disagree —
    // the flow's transitions live in [ExportUiState]. The frame is UI only: the
    // export renders the layers, so it cannot land in the file.
    var exportUi by remember { mutableStateOf(ExportUiState()) }
    // «Спросить модель по канвасу»: its own screen, on the same frame and layers.
    var canvasPromptOpen by remember { mutableStateOf(false) }
    val drawSession by viewModel.drawSession.collectAsState()
    var editImageElement by remember { mutableStateOf<ImageLayer?>(null) }
    var editVideoElement by remember { mutableStateOf<VideoLayer?>(null) }
    var sequenceOpen by remember { mutableStateOf(false) }
    var showProjects by remember { mutableStateOf(false) }
    val projects by viewModel.projects.collectAsState()
    // The «Сохранено» mark (spec §12): appears after any save and fades away
    // on its own — no user action required.
    val projectSaved by viewModel.projectSaved.collectAsState()
    LaunchedEffect(projectSaved) {
        if (!projectSaved) return@LaunchedEffect
        delay(2500)
        viewModel.acknowledgeProjectSaved()
    }
    var clipTrackElement by remember { mutableStateOf<AudioLayer?>(null) }
    val sequenceState by viewModel.sequence.collectAsState()

    val pending = jobs.values.filter { !it.isTerminal }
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
        currentModel != null -> currentModel.id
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
    // sending but never truncates the text (spec §17). The catalog documents a
    // limit for image/video models too, not just TTS.
    val promptLimit = currentModel?.promptLimit
    val overLimit = promptLimit != null && prompt.length > promptLimit

    // Model switched under a too-long text: warn, trim only on explicit action.
    LaunchedEffect(mode, audioFlow, currentModel?.id) {
        val limit = currentModel?.promptLimit ?: return@LaunchedEffect
        if (prompt.length <= limit) return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = "Текст длиннее лимита выбранной модели",
            actionLabel = "Обрезать до лимита",
        )
        if (result == SnackbarResult.ActionPerformed) {
            viewModel.setDraft(mode, audioFlow, prompt.take(limit))
        }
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

    Scaffold(
        modifier = modifier,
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
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp).imePadding(),
                )
            } else {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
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
                                text = "Модель ${currentModel.id} не переключается в режим референса — запрос уйдёт без него",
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
                        onExport = { exportUi = exportUi.openDialog() },
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                    MediaDock(
                        prompt = prompt,
                        onPromptChange = { viewModel.setDraft(mode, audioFlow, it) },
                        placeholder = dockPlaceholder,
                        isBusy = isStarting || isLocalBusy || pending.isNotEmpty(),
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
                        onExpand = { showExpandedPrompt = true },
                        createEnabled = !overLimit,
                        overLimitNote = if (overLimit) "Лимит модели: $promptLimit символов" else null,
                        micState = micState,
                        onMicClick = onMicClick,
                        onMicCancel = { dictation.cancel() },
                    )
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
                    viewModel.select(null)
                    // A tap on the empty canvas is also «I am done typing».
                    editingTextId = null
                    editingTextSnapshot = null
                },
                onRecenter = {
                    canvasScale = 1f
                    canvasOffset = Offset.Zero
                    exportUi = exportUi.dropRegion()
                },
                onSelect = { id ->
                    viewModel.select(id)
                    // Selecting anything else closes the editor.
                    if (editingTextId != id) {
                        editingTextId = null
                        editingTextSnapshot = null
                    }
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
                onExportToGallery = viewModel::exportToGallery,
                onOpenLightbox = { element ->
                    lightboxIsVideo = element is VideoLayer
                    lightboxIsAudio = element is AudioLayer
                    // Local copy first: it carries the real extension (the
                    // signed URL has none and expires).
                    lightboxUrl = element.localPath ?: element.url
                },
                onEditAudio = { element -> editAudioElement = element },
                onMakeClip = { element -> clipTrackElement = element },
                onEditImage = { element -> editImageElement = element },
                onEditVideo = { element -> editVideoElement = element },
                // The visible canvas size: the text tool centres a new layer in
                // it, and the editor pans the active text above the panel.
                modifier = Modifier.fillMaxSize().onSizeChanged { canvasViewport = it },
                draw = if (drawMode) {
                    DrawSurface(
                        tool = drawTool,
                        colorArgb = drawColorArgb,
                        widthPx = drawWidthPx,
                        onStroke = viewModel::addStroke,
                        onErase = viewModel::eraseStrokesAt,
                    )
                } else {
                    null
                },
                regionTool = exportUi.regionTool,
                // The frame is shown while the tool is armed or the dialog is
                // open; afterwards the canvas goes back to being a canvas.
                region = if (exportUi.regionTool || exportUi.dialogOpen) exportUi.region else null,
                onRegion = { frame -> exportUi = exportUi.takeRegion(frame) },
                // «Отмена» on the armed tool: the mode is off and the dialog is
                // back, so a user who armed it by mistake is not left in a
                // canvas that reads every drag as a selection.
                onCancelRegion = { exportUi = exportUi.cancelRegion() },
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
                onOpenModels = { showModelSheet = true },
                onOpenHistory = { showHistory = true },
                onOpenProjects = { showProjects = true },
                showSequence = videoEditingPlatformSupported(),
                onOpenSequence = { sequenceOpen = true },
                historyBadge = historyEntries.count { it.isActive },
                mode = mode,
                onSelectMode = viewModel::selectMode,
                projectSaved = projectSaved,
                currentModelLabel = modelChipLabel,
                aspectRatioLabel = if (mode == MediaMode.Image) aspectRatioDef?.let { def -> params[def.key] ?: def.defaultValue } else null,
                onOpenAspectRatio = { showAspectRatio = true },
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
                onOpenParam = { key -> openParam = key },
                audioFlow = audioFlow,
                onSelectAudioFlow = { flow ->
                    viewModel.selectAudioFlow(flow)
                    viewModel.resetParams()
                },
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

    if (exportUi.dialogOpen) {
        MediaExportDialog(
            layers = elements,
            region = exportUi.region,
            loadImageBytes = viewModel::imageLayerBytes,
            onSave = { bitmap ->
                viewModel.exportCanvasToGallery(bitmap)
                exportUi = exportUi.dismissDialog()
            },
            onAskModel = {
                exportUi = exportUi.handOverToModel()
                canvasPromptOpen = true
            },
            // «Выделить на канвасе»: the dialog steps aside, the canvas takes
            // the drag, and the finished frame reopens the dialog on it.
            onPickRegion = { exportUi = exportUi.armRegion() },
            onDismiss = { exportUi = exportUi.dismissDialog() },
        )
    }

    if (canvasPromptOpen) {
        // The same resolver the send uses, read once per open: the mode switch's
        // model (video/audio) would otherwise name itself here while the request
        // went to the image model.
        val canvasModel = remember { viewModel.canvasPromptModel() }
        val preparing by viewModel.isPreparingCanvasPrompt.collectAsState()
        // The screen stays up while the screenshots are being encoded: the send
        // button reads «Готовим скриншот…» and a second tap cannot land.
        var accepted by remember { mutableStateOf(false) }
        LaunchedEffect(preparing, accepted) {
            if (accepted && !preparing) canvasPromptOpen = false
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
            onDismiss = { canvasPromptOpen = false },
        )
    }

    val openSheetDef = toolbarChips.firstOrNull { it.kind == MediaToolbarChip.Kind.Sheet && it.def.key == openParam }?.def
    val openCloneAxis = openSheetDef?.takeIf { it.key == currentModel?.cloneVoiceAxis()?.key }
    if (openCloneAxis != null) {
        // «Мой голос»: built-in voices + cloned voices + the creation entry
        // (spec §15–16). The list refreshes on every open.
        LaunchedEffect(openCloneAxis.key) { viewModel.loadMyVoices() }
        MediaVoiceSheet(
            title = openCloneAxis.label,
            builtInOptions = openCloneAxis.options,
            selected = params[openCloneAxis.key].orEmpty(),
            myVoices = myVoices,
            onSelect = { viewModel.setParam(openCloneAxis.key, it) },
            onOpenCreate = {
                openParam = null
                showVoiceCloneSheet = true
            },
            onDeleteVoice = { voice -> viewModel.deleteMyVoice(voice.id) },
            onDismiss = { openParam = null },
        )
    } else if (openSheetDef != null) {
        MediaParamSheet(
            title = openSheetDef.label,
            options = openSheetDef.options,
            selected = params[openSheetDef.key] ?: openSheetDef.defaultValue.orEmpty(),
            onSelect = { viewModel.setParam(openSheetDef.key, it) },
            onDismiss = { openParam = null },
        )
    }

    if (showVoiceCloneSheet) {
        MediaVoiceCloneSheet(
            isCreating = isCreatingVoice,
            onCreate = { name, level, samplePath, consent ->
                viewModel.createMyVoice(name, level, samplePath, consent) { ok ->
                    if (ok) {
                        showVoiceCloneSheet = false
                        viewModel.loadMyVoices()
                    }
                }
            },
            onDismiss = { showVoiceCloneSheet = false },
        )
    }

    if (showAspectRatio && aspectRatioDef != null) {
        MediaAspectRatioSheet(
            options = aspectRatioDef.options,
            selected = params[aspectRatioDef.key] ?: aspectRatioDef.defaultValue.orEmpty(),
            onSelect = { viewModel.setParam(aspectRatioDef.key, it) },
            onDismiss = { showAspectRatio = false },
        )
    }

    if (showModelSheet) {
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
            onSelectImage = {
                viewModel.selectImageModel(it)
                viewModel.resetParams()
            },
            onSelectVideo = {
                viewModel.selectVideoModel(it)
                viewModel.resetParams()
            },
            onSelectAudio = {
                viewModel.selectAudioModel(it, audioFlow)
                viewModel.resetParams()
            },
            onDismiss = { showModelSheet = false },
        )
    }

    if (showExpandedPrompt) {
        MediaPromptSheet(
            prompt = prompt,
            onPromptChange = { viewModel.setDraft(mode, audioFlow, it) },
            placeholder = dockPlaceholder,
            promptLimit = promptLimit,
            isBusy = isStarting || isLocalBusy || pending.isNotEmpty(),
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
                    showExpandedPrompt = false
                }
            },
            onEnhancePrompt = {
                viewModel.enhancePrompt(prompt)
            },
            onDismiss = { showExpandedPrompt = false },
            micState = micState,
            onMicClick = onMicClick,
            onMicCancel = { dictation.cancel() },
        )
    }

    if (showHistory) {
        MediaHistorySheet(
            entries = historyEntries,
            onDismiss = { showHistory = false },
            onOpen = { entry, trackIndex ->
                val source = entry.trackSource(trackIndex) ?: return@MediaHistorySheet
                lightboxIsVideo = entry.isVideo
                lightboxIsAudio = entry.isAudio
                lightboxUrl = source
            },
            onSave = { localId, trackIndex -> viewModel.saveToGallery(localId, trackIndex) },
            onRepeat = viewModel::repeat,
            onPlaceOnCanvas = { localId, trackIndex -> viewModel.placeOnCanvas(localId, trackIndex) },
            onDelete = viewModel::deleteFromHistory,
            onClearFinished = viewModel::clearFinishedHistory,
        )
    }

    // Projects (spec §12): save/open/export/import `.potsproj`, local only.
    if (showProjects) {
        MediaProjectSheet(
            projects = projects,
            onSaveNow = { viewModel.saveProjectNow() },
            onNewProject = {
                viewModel.newProject()
                showProjects = false
            },
            onImport = { projectPicker.launch() },
            onOpen = { id ->
                viewModel.openProject(id)
                showProjects = false
            },
            onExport = { id ->
                scope.launch {
                    viewModel.exportProject(id)?.let { (name, bytes) ->
                        saveFileToDevice(bytes, name, "potsproj")
                    }
                }
            },
            onDelete = { id -> viewModel.deleteProject(id) },
            onExportCurrent = {
                scope.launch {
                    val (name, bytes) = viewModel.exportActiveProject()
                    saveFileToDevice(bytes, name, "potsproj")
                }
            },
            onDismiss = { showProjects = false },
        )
    }

    lightboxUrl?.let { url ->
        MediaLightbox(
            url = url,
            isVideo = lightboxIsVideo,
            isAudio = lightboxIsAudio,
            onDismiss = { lightboxUrl = null },
            onSave = {
                scope.launch {
                    val bytes = readAppStorageBytes(url)
                        ?: runCatching { com.pusios.pots.media.PlusVibeMediaProvider().downloadResult("", url) }.getOrNull()
                    if (bytes != null) {
                        // Extension from the cached file name (block 4: real
                        // extension, not a guess); signed URLs carry none and
                        // degrade to the type's default.
                        val fromUrl = url.substringAfterLast('.', "").substringBefore('?').takeIf { it.length in 2..4 }
                        val ext = fromUrl
                            ?: when {
                                lightboxIsAudio -> "mp3"
                                lightboxIsVideo -> "mp4"
                                else -> "png"
                            }
                        saveFileToDevice(bytes, "pots-lightbox", ext)
                    }
                }
            },
        )
    }

    editAudioElement?.let { element ->
        MediaAudioEditorSheet(
            element = element,
            audioElements = elements.filterIsInstance<AudioLayer>(),
            onDismiss = { editAudioElement = null },
            onResult = { wavBytes -> viewModel.addEditedAudioElement(wavBytes) },
        )
    }

    editImageElement?.let { element ->
        MediaImageEditorSheet(
            element = element,
            imageElements = elements.filterIsInstance<ImageLayer>().filter { it.id != element.id },
            onDismiss = { editImageElement = null },
            onResult = { pngBytes -> viewModel.addEditedImageElement(pngBytes) },
        )
    }

    editVideoElement?.let { element ->
        MediaVideoEditorSheet(
            element = element,
            audioElements = elements.filterIsInstance<AudioLayer>(),
            onDismiss = { editVideoElement = null },
            onResult = { editedRelPath -> viewModel.addEditedVideoElement(editedRelPath) },
        )
    }

    // Audio-reactive clip (spec §11): one button from a selected audio element.
    clipTrackElement?.let { track ->
        MediaAudioClipSheet(
            trackElement = track,
            canvasElements = elements,
            historyEntries = historyEntries,
            onResult = { relPath, style, trackDurationMs ->
                viewModel.addAudioClipElement(relPath, style, trackDurationMs)
            },
            onFailure = viewModel::recordAudioClipFailure,
            onDismiss = { clipTrackElement = null },
        )
    }

    // Video assembly from a sequence (spec §7): desktop-only like the video editor.
    if (sequenceOpen) {
        MediaSequenceSheet(
            state = sequenceState,
            canvasElements = elements,
            onAddClip = { element, durationMs -> viewModel.addSequenceClip(element, durationMs) },
            onRemoveClip = viewModel::removeSequenceClip,
            onMoveClip = viewModel::moveSequenceClip,
            onClipDuration = viewModel::setSequenceClipDuration,
            onTransition = viewModel::setSequenceTransition,
            onResult = { relPath, clipCount, durationMs, withAudio, withSubtitles ->
                viewModel.addAssembledVideoElement(relPath, clipCount, durationMs, withAudio, withSubtitles)
            },
            onFailure = { clipCount, reason -> viewModel.recordAssemblyFailure(clipCount, reason) },
            onDismiss = { sequenceOpen = false },
        )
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
