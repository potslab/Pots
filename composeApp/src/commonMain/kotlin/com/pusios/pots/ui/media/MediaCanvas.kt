package com.pusios.pots.ui.media

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.RotateLeft
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FlipToBack
import androidx.compose.material.icons.filled.FlipToFront
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.KeyboardDoubleArrowDown
import androidx.compose.material.icons.filled.KeyboardDoubleArrowUp
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MovieFilter
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil3.compose.rememberAsyncImagePainter
import com.pusios.pots.media.MediaJobState
import com.pusios.pots.media.videoEditingPlatformSupported
import com.pusios.pots.ui.handCursor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The card shape every pass shares: the renderer's rounded fill, the overlay
 * clip of the video player and the selection ring all use the same radius, so
 * they cannot drift apart.
 */
private val CanvasCardShape = RoundedCornerShape(CANVAS_CARD_CORNER_DP.dp)

// Floating toolbar of the selected layer: one fixed dp size for every button,
// independent of the layer's scale and the canvas zoom, so the touch target
// stays the same whatever the layer looks like.
internal val CanvasToolbarButtonSize = 48.dp
internal val CanvasToolbarIconSize = 22.dp
internal val CanvasToolbarSpacing = 4.dp
internal val CanvasToolbarPadding = 6.dp
internal val CanvasToolbarGap = 8.dp
internal val CanvasToolbarMargin = 8.dp

/**
 * The creative surface: a dotted-grid canvas with pan/zoom, draggable rounded
 * layers, a selection ring, a floating action cloud for the selected layer,
 * generation skeletons and an inviting empty state.
 *
 * The layers themselves are drawn by [renderLayers] on one [Canvas] — the same
 * renderer an export will call. The composition keeps what is not content: the
 * grid, the drop shadows, hit targets, gestures, the selection ring and the
 * floating toolbar cloud. Frames are decoded by Coil and handed to the
 * renderer as painters, so the Coil cache stays the only copy of the bitmap (a
 * decoded 2048² ImageBitmap in state would be 16 MB per layer).
 *
 * The video player cannot live in a [DrawScope], so it stays a composable above
 * the canvas, clipped to [CanvasCardShape] to match the card the renderer
 * paints underneath. Its frame is therefore not part of the renderer yet and
 * does not reach an export (a separate card).
 *
 * [draw] turns the canvas into a drawing surface: the layers stay where they
 * are, the strokes land on top of them as layers of their own, and the gestures
 * are split by finger count — one finger inks, two fingers pan and zoom (see
 * [drawPointerInput]). The stroke under the finger is drawn on its own canvas,
 * so a finger move invalidates that draw alone: the layer pass, its decoded
 * frames and its cached stroke paths are left alone until the stroke lands.
 *
 * [layers] arrives in draw order (the list is the z-order); nothing here sorts.
 */
@Composable
internal fun MediaCanvas(
    layers: List<CanvasLayer>,
    selectedId: String?,
    pendingJobs: List<MediaJobState>,
    canvasScale: Float,
    canvasOffset: Offset,
    onTransform: (zoomChange: Float, panChange: Offset) -> Unit,
    onTapBackground: () -> Unit,
    /** Double-tap/double-click on the empty canvas recenters the view (moved off the toolbar). */
    onRecenter: () -> Unit,
    onSelect: (String) -> Unit,
    onMove: (String, Float, Float) -> Unit,
    onRotate: (String, Float) -> Unit,
    onScale: (String, Float) -> Unit,
    onAction: (String, CanvasAction) -> Unit,
    onExportToGallery: (String) -> Unit,
    onOpenLightbox: (MediaLayer) -> Unit,
    onEditAudio: (AudioLayer) -> Unit,
    onMakeClip: (AudioLayer) -> Unit,
    onEditImage: (ImageLayer) -> Unit,
    onEditVideo: (VideoLayer) -> Unit,
    /** A tap on a text layer selects it; a second tap (or a double tap) opens the editor. */
    onEditText: (TextLayer) -> Unit = {},
    /** Width factor of a text layer's box, from the «уже»/«шире» chips. */
    onTextWidth: (String, Float) -> Unit = { _, _ -> },
    /** The layer whose text editor is open: a second tap on it re-opens the editor. */
    editingTextId: String? = null,
    /** Gesture transaction of a layer drag (plan W2): one undo record per gesture. */
    onTransformStart: (String) -> Unit = {},
    onTransformEnd: () -> Unit = {},
    /** The mode decides the empty-state text (plan W11). */
    mode: MediaMode = MediaMode.Image,
    /** The failed generation of this session: the §8 card on the canvas (plan W12). */
    generationError: MediaGenerationErrorUi? = null,
    onRetryGeneration: (String) -> Unit = {},
    onDismissGenerationError: (String) -> Unit = {},
    onAnotherModel: () -> Unit = {},
    onOpenHistory: () -> Unit = {},
    /** Non-null while the draw mode is on: the active tool and where its strokes go. */
    draw: DrawSurface? = null,
    /**
     * The region tool: one finger drags the export frame instead of panning.
     * The frame is UI only — the export renders from [layers], so it can never
     * end up in the file.
     */
    regionTool: Boolean = false,
    /** The frame to keep showing after the gesture, screen px. */
    region: ExportScope.Region? = null,
    /** A finished drag, screen px, with the pan and zoom it was drawn at. */
    onRegion: (ExportScope.Region) -> Unit = {},
    /** «Отмена» while the frame tool is armed: the screen disarms it and reopens the export dialog. */
    onCancelRegion: () -> Unit = {},
    /**
     * Top edge the floating toolbar must stay under, in dp from the canvas top:
     * the studio's top capsule lives above the canvas and would cover a cloud
     * clamped to the very top.
     */
    toolbarTopInset: Dp = CanvasToolbarMargin,
    modifier: Modifier = Modifier,
) {
    val densityScope = LocalDensity.current
    val density = densityScope.density
    // The visible canvas in px: the toolbar is placed inside it, in screen
    // coordinates, so it can never end up under the chrome or off the screen.
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    // Font() is @Composable, so families are resolved here and handed to the
    // renderer; it cannot load one itself.
    val fonts = rememberCanvasFonts()
    val measurer = rememberTextMeasurer()
    val frames = remember { mutableStateMapOf<String, Painter>() }
    val cardColor = MaterialTheme.colorScheme.surfaceVariant
    LayerFrames(layers, frames)
    // One filtered list for every pass (shadows, renderer, overlay): a hidden
    // layer is not composed, so it can neither draw nor take a tap.
    val visibleLayers = layers.visibleLayers()
    // Stable display names («Картинка 1», «Текст: …»): the same ones the layers
    // panel shows, so a screen reader names a layer the user can find there.
    val layerTitles = remember(layers) { layers.layerTitles() }

    // A finished stroke never changes, so its Path is built once per layer list
    // change and reused by every frame; the draw pass does not rebuild 20 paths
    // on each finger move.
    val strokePaths = remember(layers) {
        layers.filterIsInstance<StrokeLayer>().associate { it.id to strokePath(it.points) }
    }
    // Pixels per canvas unit on screen: density times the canvas zoom. The ink
    // is stored in canvas units, so this one number converts both ways — a
    // point under the finger and a stroke on the layer pass agree at any zoom.
    val pxPerUnit = density * canvasScale
    // The stroke under the finger. Read only inside a draw block, so a new point
    // invalidates that draw and nothing else; equal points are dropped by the
    // snapshot policy and cause no invalidation at all.
    var currentStroke by remember { mutableStateOf<CurrentStroke?>(null) }
    val drawNow = rememberUpdatedState(draw)
    val offsetNow = rememberUpdatedState(canvasOffset)
    val unitNow = rememberUpdatedState(pxPerUnit)
    val zoomNow = rememberUpdatedState(canvasScale)
    val transformNow = rememberUpdatedState(onTransform)
    val onRegionNow = rememberUpdatedState(onRegion)
    // The frame being dragged, in screen px. UI only: it is drawn above the
    // canvas and never reaches a layer, so the export cannot contain it.
    var rubber by remember { mutableStateOf<Rect?>(null) }
    // An armed tool with nothing dragged yet shows the hint; a stale rubber
    // band from the previous run must not linger when the tool is closed.
    LaunchedEffect(regionTool) { if (!regionTool) rubber = null }

    Box(
        modifier
            .fillMaxSize()
            .onSizeChanged { viewport = it }
            .background(MaterialTheme.colorScheme.surface)
            .semantics { contentDescription = "Медиа-канвас" }
            .then(
                when (canvasGesture(draw != null, regionTool)) {
                    CanvasGesture.Draw -> Modifier.pointerInput(Unit) {
                        drawPointerInput(
                            draw = drawNow,
                            pan = offsetNow,
                            pxPerUnit = unitNow,
                            onTransform = { zoom, panChange -> transformNow.value(zoom, panChange) },
                            currentStroke = { currentStroke },
                            onCurrentStroke = { currentStroke = it },
                        )
                    }

                    // The region tool owns the gesture: one finger draws the
                    // export frame. Panning and zooming are off while it is
                    // armed — a drag would otherwise do both. A tap is a no-op
                    // here (a drag shorter than MIN_EXPORT_REGION is dropped),
                    // not an «отмена»: the finger is aiming, and the way out of
                    // the mode is the «Отмена» on the hint band.
                    CanvasGesture.RegionFrame -> Modifier.pointerInput(Unit) {
                        regionPointerInput(
                            pan = offsetNow,
                            zoom = zoomNow,
                            onRubber = { rubber = it },
                            onRegion = { onRegionNow.value(it) },
                        )
                    }

                    CanvasGesture.MoveAndZoom ->
                        Modifier
                            .transformable(
                                state = rememberTransformableState { zoomChange, panChange, _ ->
                                    onTransform(zoomChange, panChange)
                                },
                            )
                            .pointerInput(Unit) {
                                detectTapGestures(
                                    onDoubleTap = { onRecenter() },
                                    onTap = { onTapBackground() },
                                )
                            }
                },
            ),
    ) {
        CanvasDotGrid(canvasOffset)

        // Drop shadows sit under the frames: DrawScope has no shadow API in
        // common, so the silhouette stays a composable. A shadow of a higher
        // layer does not darken a lower layer's frame — the shadow-only delta
        // of this split, no content moves. Hidden layers are not composed at
        // all: no shadow, no frame, no hit target.
        LayerCardShadows(visibleLayers, canvasScale, canvasOffset, frames, measurer, fonts)

        Canvas(Modifier.fillMaxSize()) {
            withTransform({ translate(canvasOffset.x, canvasOffset.y) }) {
                renderLayers(
                    layers = visibleLayers,
                    scale = density,
                    fonts = fonts,
                    measurer = measurer,
                    frames = frames,
                    strokePaths = strokePaths,
                    cardBackground = cardColor,
                    zoom = canvasScale,
                )
            }
        }

        if (draw != null) {
            // The stroke under the finger, on top of the finished ones. Its own
            // Canvas: only this draw invalidates while the finger moves. Same
            // transform stack as the layer pass, so nothing jumps on commit.
            Canvas(Modifier.fillMaxSize()) {
                val ink = currentStroke ?: return@Canvas
                val path = strokePath(ink.points)
                withTransform({
                    translate(canvasOffset.x, canvasOffset.y)
                    scale(pxPerUnit, pxPerUnit, Offset.Zero)
                }) {
                    drawStrokeInk(
                        points = ink.points,
                        path = path,
                        colorArgb = ink.colorArgb,
                        widthPx = ink.widthPx,
                        alpha = 1f,
                        scale = 1f,
                    )
                }
            }
        }

        // Hidden layers are neither drawn nor hit-tested: they are not in the
        // composition at all, so no pointer can land on one.
        visibleLayers.forEach { layer ->
            CanvasLayerOverlay(
                layer = layer,
                box = canvasLayerBox(layer, frames[layer.id], measurer, fonts),
                title = layerTitles[layer.id].orEmpty(),
                // Draw mode and the region tool show no selection: the finger
                // inks or frames, and a border left over from before would read
                // as a target to hit.
                selected = draw == null && !regionTool && layer.id == selectedId,
                canvasScale = canvasScale,
                canvasOffset = canvasOffset,
                interactive = draw == null && !regionTool,
                onSelect = { onSelect(layer.id) },
                onEditText = onEditText,
                onMove = onMove,
                onRotate = onRotate,
                onScale = onScale,
                onTransformStart = onTransformStart,
                onTransformEnd = onTransformEnd,
            )
        }

        if (pendingJobs.isNotEmpty()) {
            Row(Modifier.align(Alignment.Center)) {
                pendingJobs.forEach { job ->
                    GenerationSkeleton(job, onOpenHistory = onOpenHistory, modifier = Modifier.padding(8.dp))
                }
            }
        }

        // The §8 error card takes the placeholder's place (plan W12): what
        // failed, which prompt, and the three ways out.
        val errorCard = generationError?.takeIf { layers.isEmpty() && pendingJobs.isEmpty() }
        if (errorCard != null) {
            Box(Modifier.align(Alignment.Center).padding(24.dp), contentAlignment = Alignment.Center) {
                MediaCanvasErrorCard(
                    error = errorCard,
                    onRetry = { onRetryGeneration(errorCard.jobId) },
                    onAnotherModel = onAnotherModel,
                    onDismiss = { onDismissGenerationError(errorCard.jobId) },
                )
            }
        } else if (layers.isEmpty() && pendingJobs.isEmpty()) {
            val emptyText = when (mode) {
                MediaMode.Image -> "Опиши картинку и нажми «Создать»"
                MediaMode.Video -> "Опиши ролик и нажми «Создать»"
                MediaMode.Audio -> "Опиши звук или озвучь текст"
            }
            Box(Modifier.align(Alignment.Center), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
                    Icon(
                        imageVector = Icons.Filled.PhotoLibrary,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                        modifier = Modifier.size(48.dp),
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        emptyText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.testTag("studioEmptyState"),
                    )
                }
            }
        }

        // Recenter (plan W4, §6.2): only while the view is moved or zoomed.
        val moved = canvasScale != 1f || canvasOffset != Offset.Zero
        if (moved) {
            val percent = (canvasScale * 100).roundToInt()
            Surface(
                onClick = onRecenter,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
                    .size(44.dp)
                    .handCursor()
                    .semantics {
                        contentDescription = "Сбросить масштаб и положение, $percent%"
                        role = Role.Button
                    },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 4.dp,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(MediaRecenterIcon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp))
                    Text(
                        "$percent%",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(2.dp),
                    )
                }
            }
        }

        // The export frame goes over every layer: it dims what will be cut and
        // must not be dimmed itself. It is UI only — the export renders from
        // the layers, so it cannot reach the file.
        if (regionTool || region != null) {
            ExportRegionOverlay(region = region, rubber = rubber)
        }

        if (regionTool && rubber == null) {
            Surface(
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 4.dp,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Протяни пальцем рамку для экспорта",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(start = 14.dp, top = 10.dp, bottom = 10.dp),
                    )
                    // The armed tool must be escapable: without this the only way
                    // out was to drag a frame nobody wanted. The screen disarms
                    // the tool and brings the export dialog back with no frame.
                    TextButton(onClick = onCancelRegion, modifier = Modifier.handCursor()) {
                        Text("Отмена", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        // The selected layer's cloud. It is composed here, at the root, outside
        // the layer's graphicsLayer: its buttons keep their fixed dp size at any
        // layer scale, rotation or canvas zoom, and the cloud is placed from the
        // layer's screen AABB inside the safe canvas area, so it never leaves
        // the visible canvas and is never clipped by the layer's own bounds.
        val selectedLayer = if (draw == null && !regionTool) visibleLayers.firstOrNull { it.id == selectedId } else null
        if (selectedLayer != null && viewport.width > 0 && viewport.height > 0) {
            val box = canvasLayerBox(selectedLayer, frames[selectedLayer.id], measurer, fonts)
            val actions = layerToolbarActions(
                layer = selectedLayer,
                onAction = onAction,
                onEditText = onEditText,
                onTextWidth = onTextWidth,
                onRotate = onRotate,
                onScale = onScale,
                onExportToGallery = onExportToGallery,
                onOpenLightbox = onOpenLightbox,
                onEditAudio = onEditAudio,
                onMakeClip = onMakeClip,
                onEditImage = onEditImage,
                onEditVideo = onEditVideo,
            )
            val metrics = with(densityScope) {
                LayerToolbarMetrics(
                    buttonPx = CanvasToolbarButtonSize.toPx(),
                    spacingPx = CanvasToolbarSpacing.toPx(),
                    paddingPx = CanvasToolbarPadding.toPx(),
                    gapPx = CanvasToolbarGap.toPx(),
                )
            }
            val marginPx = with(densityScope) { CanvasToolbarMargin.toPx() }
            val topPx = with(densityScope) { toolbarTopInset.toPx() }.coerceAtLeast(marginPx)
            val safeArea = Rect(
                left = marginPx,
                top = topPx,
                right = (viewport.width - marginPx).coerceAtLeast(marginPx),
                bottom = (viewport.height - marginPx).coerceAtLeast(topPx),
            )
            val plan = planLayerToolbar(actions.size, safeArea.width, metrics)
            val aabb = layerScreenAabb(
                transform = selectedLayer.transform,
                box = box,
                density = density,
                canvasScale = canvasScale,
                canvasOffset = canvasOffset,
                stroke = selectedLayer is StrokeLayer,
            )
            val placement = placeLayerToolbar(
                layerAabb = aabb,
                toolbarSize = Size(plan.widthPx, plan.heightPx),
                safeArea = safeArea,
                gapPx = metrics.gapPx,
            )
            LayerToolbarCloud(
                actions = actions,
                layout = plan,
                // «Наверх»/«Вниз» live in the overflow only (plan W5): the row
                // actions and the geometry plan of t_869c0cf9 stay unchanged.
                extras = listOf(
                    LayerToolbarAction(Icons.Filled.KeyboardDoubleArrowUp, "Наверх", MaterialTheme.colorScheme.onSurface) {
                        onAction(selectedLayer.id, CanvasAction.ToTop)
                    },
                    LayerToolbarAction(Icons.Filled.KeyboardDoubleArrowDown, "Вниз", MaterialTheme.colorScheme.onSurface) {
                        onAction(selectedLayer.id, CanvasAction.ToBottom)
                    },
                ),
                modifier = Modifier.offset { IntOffset(placement.x.roundToInt(), placement.y.roundToInt()) },
            )
        }
    }
}

/** The stroke under the finger: canvas units, the ink it started with. */
private data class CurrentStroke(
    val points: List<Offset>,
    val colorArgb: Int,
    val widthPx: Float,
)

/**
 * Draw-mode gestures: one finger inks, two fingers pan and zoom.
 *
 * The split is by pointer count inside one handler rather than by two competing
 * detectors, because both alternatives fight: `transformable` pans with a
 * single finger (so a stroke would drag the canvas), and a drawing detector that
 * consumes moves cancels `transformable`'s gesture for the rest of the touch.
 * So:
 * - every move of a single pointer is consumed here — nothing pans under the pen;
 * - a second pointer that lands abandons the unfinished stroke (nothing half-drawn
 *   is committed) and the rest of the gesture is a pinch;
 * - a pinch that starts with two fingers never inks: the first event already
 *   carries two pointers.
 *
 * Positions arrive in screen px and are converted to canvas units here — the
 * canvas is panned by [pan] and one unit is [pxPerUnit] px on screen (density
 * times zoom), and the ink is stored in the units the layers are measured in.
 */
private suspend fun PointerInputScope.drawPointerInput(
    draw: State<DrawSurface?>,
    pan: State<Offset>,
    pxPerUnit: State<Float>,
    onTransform: (zoom: Float, panChange: Offset) -> Unit,
    currentStroke: () -> CurrentStroke?,
    onCurrentStroke: (CurrentStroke?) -> Unit,
) {
    awaitEachGesture {
        val surface = draw.value ?: return@awaitEachGesture
        val down = awaitFirstDown(requireUnconsumed = false)
        fun toCanvas(position: Offset): Offset = (position - pan.value) / pxPerUnit.value

        var inking = surface.tool == DrawTool.Brush
        var erasing = !inking
        if (inking) {
            onCurrentStroke(CurrentStroke(listOf(toCanvas(down.position)), surface.colorArgb, surface.widthPx))
        } else {
            surface.onEraseStart()
            surface.onErase(toCanvas(down.position))
        }
        down.consume()

        var pinching = false
        try {
            while (true) {
                val event = awaitPointerEvent()
                if (event.changes.count { it.pressed } >= 2) {
                    if (inking) {
                        // Second finger: this is a pinch, not a stroke. The half-drawn
                        // line is dropped rather than committed with a straight jump.
                        onCurrentStroke(null)
                        inking = false
                    }
                    if (erasing) {
                        // The eraser gesture is over: the erase record is closed and
                        // the rest of the pinch pans and zooms.
                        erasing = false
                        surface.onEraseEnd()
                    }
                    pinching = true
                    val zoom = event.calculateZoom()
                    val panChange = event.calculatePan()
                    if (zoom != 1f || panChange != Offset.Zero) onTransform(zoom, panChange)
                    event.changes.forEach { if (it.pressed) it.consume() }
                    continue
                }
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                change.consume()
                if (pinching) continue
                val point = toCanvas(change.position)
                if (inking) {
                    val stroke = currentStroke() ?: continue
                    onCurrentStroke(stroke.copy(points = stroke.points.withThinnedPoint(point)))
                } else {
                    surface.onErase(point)
                }
            }
        } finally {
            if (erasing) surface.onEraseEnd()
        }

        val finished = currentStroke()
        onCurrentStroke(null)
        if (inking && finished != null && finished.points.isNotEmpty()) {
            surface.onStroke(finished.points, finished.colorArgb, finished.widthPx)
        }
    }
}

/**
 * Region-tool gestures: one finger drags the export frame.
 *
 * The drag is reported live in screen px ([onRubber]) so the frame follows the
 * finger, and once, still in screen px, on release ([onRegion]). The export
 * renders in the screen's own space — pan and zoom included — so the frame is
 * handed over as the rectangle it is, without converting anything: whatever the
 * finger framed is exactly what the file will contain. A drag shorter than
 * [MIN_EXPORT_REGION] px is a tap and changes nothing, so a stray touch does
 * not replace a good frame.
 */
private suspend fun PointerInputScope.regionPointerInput(
    pan: State<Offset>,
    zoom: State<Float>,
    onRubber: (Rect?) -> Unit,
    onRegion: (ExportScope.Region) -> Unit,
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val start = down.position
        down.consume()
        var end = start
        onRubber(Rect(start, start))
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            end = change.position
            change.consume()
            onRubber(Rect(start, end))
            if (!change.pressed) break
        }
        onRubber(null)
        val left = min(start.x, end.x)
        val top = min(start.y, end.y)
        val right = max(start.x, end.x)
        val bottom = max(start.y, end.y)
        if (right - left < MIN_EXPORT_REGION || bottom - top < MIN_EXPORT_REGION) return@awaitEachGesture
        onRegion(
            ExportScope.Region(
                left = left,
                top = top,
                right = right,
                bottom = bottom,
                panX = pan.value.x,
                panY = pan.value.y,
                zoom = zoom.value,
            ),
        )
    }
}

/**
 * The frame the export will take, drawn above the canvas: everything outside is
 * dimmed, the frame itself is dashed. It is not a layer and is not in the
 * renderer, which is exactly why it cannot leak into the file.
 */
@Composable
private fun ExportRegionOverlay(
    region: ExportScope.Region?,
    rubber: Rect?,
) {
    val accent = MaterialTheme.colorScheme.primary
    val scrim = Color.Black.copy(alpha = 0.66f)
    Canvas(Modifier.fillMaxSize()) {
        // Both are screen px already: the rubber band comes from the finger,
        // the kept frame was stored the same way.
        val frame = when {
            rubber != null -> rubber
            region != null -> Rect(region.left, region.top, region.right, region.bottom)
            else -> return@Canvas
        }
        if (frame.width <= 0f || frame.height <= 0f) return@Canvas
        drawRect(scrim, topLeft = Offset.Zero, size = Size(size.width, frame.top.coerceAtLeast(0f)))
        drawRect(scrim, topLeft = Offset(0f, frame.bottom), size = Size(size.width, (size.height - frame.bottom).coerceAtLeast(0f)))
        drawRect(scrim, topLeft = Offset(0f, frame.top), size = Size(frame.left.coerceAtLeast(0f), frame.height))
        drawRect(scrim, topLeft = Offset(frame.right, frame.top), size = Size((size.width - frame.right).coerceAtLeast(0f), frame.height))
        drawRect(
            color = accent,
            topLeft = frame.topLeft,
            size = frame.size,
            style = Stroke(
                width = 2.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
            ),
        )
    }
}

/**
 * Decodes each image layer once through Coil and publishes the painter to
 * [frames]; the renderer draws those painters. `AsyncImage` used to draw the
 * frame itself — now it only loads.
 */
@Composable
private fun LayerFrames(layers: List<CanvasLayer>, frames: MutableMap<String, Painter>) {
    layers.forEach { layer ->
        if (layer !is ImageLayer || !layer.transform.visible) return@forEach
        key(layer.id) {
            val painter = rememberAsyncImagePainter(model = rememberImageModel(layer.url ?: layer.localPath))
            DisposableEffect(painter) {
                frames[layer.id] = painter
                onDispose { frames.remove(layer.id) }
            }
        }
    }
}

@Composable
private fun LayerCardShadows(
    layers: List<CanvasLayer>,
    canvasScale: Float,
    canvasOffset: Offset,
    frames: Map<String, Painter>,
    measurer: TextMeasurer,
    fonts: Map<String, FontFamily>,
) {
    layers.forEach { layer ->
        if (!layer.transform.visible) return@forEach
        // Only the kinds that own a card get a shadow: the renderer draws one
        // for image/video, the audio player paints its own. Text, strokes and
        // arrows draw no card here, and a shadow without a card is a grey
        // smudge on the canvas.
        if (layer is TextLayer || layer is StrokeLayer || layer is ArrowLayer) return@forEach
        Box(
            Modifier
                .layerBox(layer, canvasLayerBox(layer, frames[layer.id], measurer, fonts), canvasScale, canvasOffset)
                .shadow(6.dp, CanvasCardShape),
        )
    }
}

/**
 * The geometry every pass shares with the old composable element: offset by the
 * layer position plus the canvas pan (px), the layer's box (canvas units — a
 * card is 232.dp wide, a text layer is its measured box, a stroke's is its
 * bbox), then scale/rotate/alpha around the layout centre.
 *
 * A stroke's own offset is in canvas units, like its points and its thickness;
 * every other layer's position is in px. [density] is what turns one into the
 * other, so the selection box, the drag and the ink stay on top of each other.
 */
private fun Modifier.layerBox(
    layer: CanvasLayer,
    box: Size,
    canvasScale: Float,
    canvasOffset: Offset,
): Modifier = this
    .offset {
        val unit = if (layer is StrokeLayer) density else 1f
        IntOffset(
            (layer.transform.x * unit + canvasOffset.x).roundToInt(),
            (layer.transform.y * unit + canvasOffset.y).roundToInt(),
        )
    }
    .width(box.width.dp)
    .height(box.height.dp)
    .graphicsLayer(
        scaleX = layer.transform.scale * canvasScale,
        scaleY = layer.transform.scale * canvasScale,
        rotationZ = layer.transform.rotation,
        // Layer-wide alpha: the whole layer composites as one, so strokes
        // inside it never show through each other.
        alpha = layer.transform.opacity,
    )

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CanvasLayerOverlay(
    layer: CanvasLayer,
    box: Size,
    title: String,
    selected: Boolean,
    canvasScale: Float,
    canvasOffset: Offset,
    /** False while the draw mode is on: the finger inks, it does not select or drag. */
    interactive: Boolean,
    onSelect: () -> Unit,
    onEditText: (TextLayer) -> Unit,
    onMove: (String, Float, Float) -> Unit,
    onRotate: (String, Float) -> Unit,
    onScale: (String, Float) -> Unit,
    onTransformStart: (String) -> Unit = {},
    onTransformEnd: () -> Unit = {},
) {
    // A hidden layer keeps its data and its place in the draw order; it just
    // is not composited.
    if (!layer.transform.visible) return
    val density = LocalDensity.current.density
    val media = layer as? MediaLayer
    val url = media?.url
    val local = media?.localPath
    // Audio cards never transform (plan W8, OQ-5): no drag, zoom or rotation —
    // the card's own player buttons take the pointer.
    val transformEnabled = interactive && layer !is AudioLayer
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val kindNoun = when (layer) {
        is AudioLayer -> "Аудио-элемент"
        is VideoLayer -> "Видео-элемент"
        is ImageLayer -> "Изображение"
        is TextLayer -> "Текст"
        is StrokeLayer -> "Штрих"
        is ArrowLayer -> "Стрелка"
    }
    Box(
        Modifier
            .layerBox(layer, box, canvasScale, canvasOffset)
            .then(
                // The renderer paints the card fill and clips the frame to the
                // card, so the composable overlay must not paint outside it.
                // Audio draws its own fill; the video player paints a square
                // surface that would otherwise show its corners over the
                // rounded card. Same radius as the renderer, one constant.
                when (layer) {
                    is AudioLayer -> Modifier.clip(CanvasCardShape).background(MaterialTheme.colorScheme.surfaceVariant)
                    is VideoLayer -> Modifier.clip(CanvasCardShape)
                    else -> Modifier
                },
            )
            .then(
                if (selected) {
                    Modifier.border(2.dp, MaterialTheme.colorScheme.primary, CanvasCardShape)
                } else {
                    Modifier
                },
            )
            .then(
                if (!interactive) {
                    Modifier
                } else {
                    Modifier
                        .hoverable(interaction)
                        .then(
                            if (hovered) Modifier.background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f), CanvasCardShape) else Modifier,
                        )
                        .then(
                            if (transformEnabled) {
                                Modifier.pointerInput(layer.id) {
                                    // One undo record per gesture (plan W2): the view
                                    // model opens it on the first down and closes it
                                    // when the gesture ends or the system cancels it.
                                    awaitEachGesture {
                                        awaitFirstDown(requireUnconsumed = false)
                                        onTransformStart(layer.id)
                                        try {
                                            do {
                                                val event = awaitPointerEvent()
                                                // A stroke's position is in canvas units, every
                                                // other layer's is in px: one px of drag has to
                                                // move a stroke by 1/density units, or it runs
                                                // away from the finger on a dense screen.
                                                val unit = if (layer is StrokeLayer) 1f / density else 1f
                                                val pan = event.calculatePan()
                                                val zoom = event.calculateZoom()
                                                val rotation = event.calculateRotation()
                                                if (pan != Offset.Zero) onMove(layer.id, pan.x * unit, pan.y * unit)
                                                if (zoom != 1f) onScale(layer.id, zoom)
                                                if (rotation != 0f) onRotate(layer.id, rotation)
                                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                                            } while (event.changes.any { it.pressed })
                                        } finally {
                                            onTransformEnd()
                                        }
                                    }
                                }
                            } else {
                                Modifier
                            },
                        )
                        .semantics {
                            contentDescription = "$kindNoun: $title"
                            role = Role.Button
                            this.selected = selected
                            stateDescription = if (layer.transform.visible) "видим" else "скрыт"
                        }
                        .handCursor()
                        // Tap = select. A text layer: a tap on the selected one or a
                        // double tap opens the editor (plan W3).
                        .then(
                            if (layer is TextLayer) {
                                Modifier.combinedClickable(
                                    interactionSource = interaction,
                                    indication = null,
                                    role = Role.Button,
                                    onClick = { if (selected) onEditText(layer) else onSelect() },
                                    onDoubleClick = { onEditText(layer) },
                                )
                            } else {
                                Modifier.clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onSelect)
                            },
                        )
                },
            ),
    ) {
        when (layer) {
            is AudioLayer -> MediaAudioPlayer(
                source = layer.localPath ?: layer.url,
                modifier = Modifier.fillMaxSize().padding(vertical = 24.dp),
            )

            // The player cannot be drawn inside DrawScope, so it stays a
            // composable above the canvas; the card under it is the renderer's.
            // An export feeds the renderer one still frame captured from the
            // file (see MediaExportDialog), so a video is not an empty box there.
            is VideoLayer -> MediaVideoPlayer(
                url = url ?: local ?: "",
                autoplay = false,
                fullControls = true,
                // The surface fills the proportional element box instead of a fixed height.
                surfaceHeight = Dp.Unspecified,
                modifier = Modifier.fillMaxSize(),
            )

            // Frames are painted by the renderer; text and strokes too (text is
            // measured there with the same TextMeasurer this overlay boxes it
            // with). Arrows are the next card. Nothing to compose here — the
            // overlay only carries the box and the ring; the action cloud is
            // composed at the canvas root, outside the layer's transform.
            is ImageLayer, is TextLayer, is StrokeLayer, is ArrowLayer -> Unit
        }
    }
}

@Composable
private fun CanvasDotGrid(canvasOffset: Offset) {
    val dotColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f)
    Canvas(Modifier.fillMaxSize()) {
        val step = 24.dp.toPx()
        val dotRadius = 1.3.dp.toPx()
        val startX = canvasOffset.x % step - step
        val startY = canvasOffset.y % step - step
        var x = startX
        while (x < size.width + step) {
            var y = startY
            while (y < size.height + step) {
                drawCircle(dotColor, radius = dotRadius, center = Offset(x, y))
                y += step
            }
            x += step
        }
    }
}

/** One button of the selected layer's floating toolbar. */
internal data class LayerToolbarAction(
    val icon: ImageVector,
    val label: String,
    val tint: Color,
    val onClick: () -> Unit,
)

/**
 * Actions of the selected layer's toolbar, primary first: the order is the
 * overflow priority — on a narrow screen the tail moves into the «…» menu, so
 * the quick transform and edit actions stay one tap away.
 *
 * The set is the studio's full action set, platform gates included: the audio
 * card keeps layers/duplicate/edit/clip/player/save/delete, a video editor and
 * an audio clip appear only where `videoEditingPlatformSupported()`.
 */
@Composable
internal fun layerToolbarActions(
    layer: CanvasLayer,
    onAction: (String, CanvasAction) -> Unit,
    onEditText: (TextLayer) -> Unit,
    onTextWidth: (String, Float) -> Unit,
    onRotate: (String, Float) -> Unit,
    onScale: (String, Float) -> Unit,
    onExportToGallery: (String) -> Unit,
    onOpenLightbox: (MediaLayer) -> Unit,
    onEditAudio: (AudioLayer) -> Unit,
    onMakeClip: (AudioLayer) -> Unit,
    onEditImage: (ImageLayer) -> Unit,
    onEditVideo: (VideoLayer) -> Unit,
): List<LayerToolbarAction> {
    val media = layer as? MediaLayer
    val normal = MaterialTheme.colorScheme.onSurface
    val error = MaterialTheme.colorScheme.error
    val actions = mutableListOf<LayerToolbarAction>()
    if (layer is AudioLayer) {
        // Audio card: playback lives in the card itself; the cloud keeps
        // layer/save/delete. No reference or transform actions.
        actions += LayerToolbarAction(Icons.Filled.FlipToFront, "Выше по слоям", normal) { onAction(layer.id, CanvasAction.BringForward) }
        actions += LayerToolbarAction(Icons.Filled.FlipToBack, "Ниже по слоям", normal) { onAction(layer.id, CanvasAction.SendBack) }
        actions += LayerToolbarAction(Icons.Filled.ContentCopy, "Дублировать", normal) { onAction(layer.id, CanvasAction.Duplicate) }
        actions += LayerToolbarAction(Icons.Filled.Edit, "Редактировать", normal) { onEditAudio(layer) }
        if (videoEditingPlatformSupported()) {
            // Audio-reactive clip (spec §11): desktop-only like the video
            // editor — the render rides the system ffmpeg.
            actions += LayerToolbarAction(Icons.Filled.MovieFilter, "Сделать клип", normal) { onMakeClip(layer) }
        }
        actions += LayerToolbarAction(Icons.Filled.Fullscreen, "Открыть плеер", normal) { media?.let(onOpenLightbox) }
        actions += LayerToolbarAction(Icons.Filled.SaveAlt, "Сохранить в галерею", normal) { onExportToGallery(layer.id) }
        actions += LayerToolbarAction(Icons.Filled.Delete, "Удалить", error) { onAction(layer.id, CanvasAction.Delete) }
        return actions
    }
    actions += LayerToolbarAction(Icons.AutoMirrored.Filled.RotateLeft, "Повернуть влево", normal) { onRotate(layer.id, -15f) }
    actions += LayerToolbarAction(Icons.AutoMirrored.Filled.RotateRight, "Повернуть вправо", normal) { onRotate(layer.id, 15f) }
    actions += LayerToolbarAction(Icons.Filled.Remove, "Уменьшить", normal) { onScale(layer.id, 0.85f) }
    actions += LayerToolbarAction(Icons.Filled.Add, "Увеличить", normal) { onScale(layer.id, 1.2f) }
    when (layer) {
        is TextLayer -> {
            // The box width is the wrapping width, so it is a control of its
            // own: scale would move the text, narrowing it re-wraps.
            actions += LayerToolbarAction(Icons.Filled.Edit, "Изменить текст", normal) { onEditText(layer) }
            actions += LayerToolbarAction(Icons.Filled.ArrowBack, "Уже", normal) { onTextWidth(layer.id, 0.85f) }
            actions += LayerToolbarAction(Icons.Filled.ArrowForward, "Шире", normal) { onTextWidth(layer.id, 1.2f) }
        }

        is ImageLayer -> {
            // Image-only action: the pixel editor.
            actions += LayerToolbarAction(Icons.Filled.Edit, "Редактировать", normal) { onEditImage(layer) }
        }

        is VideoLayer -> if (videoEditingPlatformSupported()) {
            // Video editor (trim/speed/audio track) runs on the desktop
            // ffmpeg; other targets never show it.
            actions += LayerToolbarAction(Icons.Filled.Edit, "Редактировать", normal) { onEditVideo(layer) }
        }

        is AudioLayer, is StrokeLayer, is ArrowLayer -> Unit
    }
    // A text layer has no frame to open in the lightbox.
    if (media != null) {
        actions += LayerToolbarAction(Icons.Filled.Fullscreen, "Открыть на весь экран", normal) { onOpenLightbox(media) }
    }
    actions += LayerToolbarAction(Icons.Filled.ContentCopy, "Дублировать", normal) { onAction(layer.id, CanvasAction.Duplicate) }
    actions += LayerToolbarAction(Icons.Filled.FlipToFront, "Выше по слоям", normal) { onAction(layer.id, CanvasAction.BringForward) }
    actions += LayerToolbarAction(Icons.Filled.FlipToBack, "Ниже по слоям", normal) { onAction(layer.id, CanvasAction.SendBack) }
    actions += LayerToolbarAction(Icons.Filled.SaveAlt, "Сохранить в галерею", normal) { onExportToGallery(layer.id) }
    actions += LayerToolbarAction(Icons.Filled.Link, "Использовать как референс", normal) { onAction(layer.id, CanvasAction.UseAsReference) }
    actions += LayerToolbarAction(Icons.Filled.Delete, "Удалить", error) { onAction(layer.id, CanvasAction.Delete) }
    return actions
}

/**
 * The floating cloud itself: a rounded tonal capsule with fixed-size buttons,
 * laid out by [LayerToolbarLayout]. It carries no gesture handler of its own,
 * so only the buttons take the pointer — a drag outside them still reaches the
 * canvas. When the actions overflow, the last slot becomes «…» with a menu of
 * the remaining actions (icon + label).
 */
@Composable
internal fun LayerToolbarCloud(
    actions: List<LayerToolbarAction>,
    layout: LayerToolbarLayout,
    modifier: Modifier = Modifier,
    /** Actions that never take a slot in the rows: they are always in the «…» menu. */
    extras: List<LayerToolbarAction> = emptyList(),
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
    ) {
        Column(
            modifier = Modifier.padding(CanvasToolbarPadding),
            verticalArrangement = Arrangement.spacedBy(CanvasToolbarSpacing),
        ) {
            layout.rows.forEachIndexed { rowIndex, row ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(CanvasToolbarSpacing),
                ) {
                    row.forEach { index ->
                        val action = actions[index]
                        ToolbarIconButton(action.icon, action.label, action.tint, action.onClick)
                    }
                    if (rowIndex == layout.rows.lastIndex && (layout.overflow.isNotEmpty() || extras.isNotEmpty())) {
                        ToolbarOverflowButton(actions, layout.overflow, extras)
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolbarOverflowButton(
    actions: List<LayerToolbarAction>,
    overflow: List<Int>,
    extras: List<LayerToolbarAction> = emptyList(),
) {
    var open by remember { mutableStateOf(false) }
    Box {
        ToolbarIconButton(Icons.Filled.MoreHoriz, "Ещё действия", MaterialTheme.colorScheme.onSurface) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            (overflow.map { actions[it] } + extras).forEach { action ->
                DropdownMenuItem(
                    text = { Text(action.label, style = MaterialTheme.typography.bodyMedium) },
                    leadingIcon = { Icon(action.icon, contentDescription = null, tint = action.tint) },
                    onClick = {
                        open = false
                        action.onClick()
                    },
                    modifier = Modifier.heightIn(min = 48.dp).handCursor(),
                )
            }
        }
    }
}

@Composable
private fun ToolbarIconButton(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    onClick: () -> Unit,
) {
    // Fixed 48 dp: below the 44 dp touch-target floor nowhere, and the same
    // size for every action whatever the layer's scale or the canvas zoom.
    IconButton(onClick = onClick, modifier = Modifier.size(CanvasToolbarButtonSize).handCursor()) {
        Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(CanvasToolbarIconSize))
    }
}

/** Skeleton card standing in for a result that is still generating. */
@Composable
private fun GenerationSkeleton(job: MediaJobState, onOpenHistory: () -> Unit = {}, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition()
    val alpha by transition.animateFloat(
        initialValue = 0.45f,
        targetValue = 0.9f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
    )
    val modelLabel = job.model?.takeIf { it.isNotBlank() }?.let { com.pusios.pots.media.modelDisplayName(it) }
    Surface(
        onClick = onOpenHistory,
        modifier = modifier
            .size(width = (CANVAS_ELEMENT_SIZE_DP * 0.8).dp, height = (CANVAS_ELEMENT_SIZE_DP * 0.6).dp)
            .handCursor()
            .semantics { role = Role.Button },
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = alpha),
        tonalElevation = 2.dp,
    ) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Text(
                text = if (modelLabel != null) "Создаю: $modelLabel…" else "Создаю…",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Открыть журнал",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
            )
        }
    }
}

/**
 * The §8 generation error card (plan W12): title, detail, category and the
 * prompt preview — «видно, что именно не удалось» — with three ways out:
 * retry (same idempotency key), another model, hide.
 */
@Composable
internal fun MediaCanvasErrorCard(
    error: MediaGenerationErrorUi,
    onRetry: () -> Unit,
    onAnotherModel: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.widthIn(max = 380.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        tonalElevation = 4.dp,
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(MediaErrorIcon, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    error.info.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.semantics { heading() },
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                error.info.detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            val categoryLabel = mediaErrorCategoryLabel(error.info.category)
            if (categoryLabel.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    categoryLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
            if (error.promptPreview.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Text(
                        error.promptPreview,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.padding(8.dp),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 44.dp).handCursor()) { Text("Повторить") }
                TextButton(onClick = onAnotherModel, modifier = Modifier.heightIn(min = 44.dp).handCursor()) { Text("Другая модель") }
                TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 44.dp).handCursor()) { Text("Скрыть") }
            }
        }
    }
}

/** The Russian label of a §8 error category; an unknown one adds no line. */
internal fun mediaErrorCategoryLabel(category: com.pusios.pots.media.MediaErrorCategory): String = when (category) {
    com.pusios.pots.media.MediaErrorCategory.Network -> "Сеть"
    com.pusios.pots.media.MediaErrorCategory.Provider -> "Сервис"
    com.pusios.pots.media.MediaErrorCategory.Limits -> "Лимиты"
    com.pusios.pots.media.MediaErrorCategory.Key -> "Ключ доступа"
    com.pusios.pots.media.MediaErrorCategory.Parameters -> "Параметры запроса"
    com.pusios.pots.media.MediaErrorCategory.File -> "Файл"
    com.pusios.pots.media.MediaErrorCategory.Tool -> "Инструмент"
    com.pusios.pots.media.MediaErrorCategory.Storage -> "Хранилище"
    com.pusios.pots.media.MediaErrorCategory.Other -> ""
}
