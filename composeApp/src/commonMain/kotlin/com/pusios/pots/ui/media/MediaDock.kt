package com.pusios.pots.ui.media

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.pusios.pots.media.MediaReference
import com.pusios.pots.media.modelDisplayName
import com.pusios.pots.ui.handCursor

/**
 * The studio dock: a single prompt field with the enhance and round create
 * buttons on its right. The enhance button shows a progress indicator while the
 * prompt is being rewritten; the create button shows one while a generation runs.
 *
 * Hit targets are at least 44 dp (plan §7 inv. 6): the round controls keep their
 * 32 dp visuals inside a 44 dp touch box; the create button is 52 dp already.
 * Undo/redo of the canvas sit in their own row above the field (plan §6.3, W2).
 */
@Composable
internal fun MediaDock(
    prompt: String,
    onPromptChange: (String) -> Unit,
    placeholder: String,
    isBusy: Boolean,
    isEnhancing: Boolean,
    onCreate: () -> Unit,
    onEnhancePrompt: () -> Unit,
    modifier: Modifier = Modifier,
    onExpand: (() -> Unit)? = null,
    createEnabled: Boolean = true,
    overLimitNote: String? = null,
    /** Voice input state; null hides the mic button (platform without a recognizer). */
    micState: MediaDictationUiState? = null,
    onMicClick: () -> Unit = {},
    onMicCancel: () -> Unit = {},
    /** The generation running now: names the disabled reason of «Создать» (W4). */
    activeGeneration: ActiveGeneration? = null,
    canUndo: Boolean = false,
    canRedo: Boolean = false,
    onUndo: () -> Unit = {},
    onRedo: () -> Unit = {},
    onTextFieldFocusChanged: (Boolean) -> Unit = {},
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        tonalElevation = 8.dp,
        shadowElevation = 6.dp,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            // Undo/redo row: right-aligned above the prompt field (W2).
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                DockHitButton(
                    onClick = onUndo,
                    description = "Отменить действие",
                    enabled = canUndo,
                    visual = 32.dp,
                    container = MaterialTheme.colorScheme.surfaceVariant,
                    icon = MediaUndoIcon,
                    iconTint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(8.dp))
                DockHitButton(
                    onClick = onRedo,
                    description = "Повторить действие",
                    enabled = canRedo,
                    visual = 32.dp,
                    container = MaterialTheme.colorScheme.surfaceVariant,
                    icon = MediaRedoIcon,
                    iconTint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = prompt,
                    onValueChange = onPromptChange,
                    modifier = Modifier
                        .weight(1f)
                        .onFocusChanged { onTextFieldFocusChanged(it.isFocused) }
                        .semantics { contentDescription = "Промпт генерации" },
                    placeholder = { Text(placeholder) },
                    singleLine = false,
                    minLines = 1,
                    maxLines = 3,
                    shape = RoundedCornerShape(16.dp),
                    isError = overLimitNote != null,
                    supportingText = overLimitNote?.let { note -> { Text(note) } },
                )
                Spacer(Modifier.width(6.dp))
                if (onExpand != null) {
                    DockHitButton(
                        onClick = onExpand,
                        description = "Развернуть промпт",
                        visual = 32.dp,
                        container = MaterialTheme.colorScheme.surfaceVariant,
                        icon = Icons.Filled.OpenInFull,
                        iconTint = MaterialTheme.colorScheme.onSurfaceVariant,
                        iconSize = 14.dp,
                    )
                    Spacer(Modifier.width(2.dp))
                }
                if (micState != null) {
                    MediaMicButton(state = micState, onClick = onMicClick, onCancel = onMicCancel)
                    Spacer(Modifier.width(2.dp))
                    if (micState.isListening) {
                        MediaMicCancelButton(onCancel = onMicCancel)
                        Spacer(Modifier.width(2.dp))
                    }
                }
                DockHitButton(
                    onClick = onEnhancePrompt,
                    description = "Улучшить промпт",
                    enabled = !isEnhancing,
                    visual = 32.dp,
                    container = MaterialTheme.colorScheme.secondaryContainer,
                    icon = Icons.Filled.AutoFixHigh,
                    iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                    iconSize = 16.dp,
                    loading = isEnhancing,
                    loadingColor = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Spacer(Modifier.width(6.dp))
                val createState = activeGeneration?.let { "Идёт генерация: ${modelDisplayName(it.modelId)}" }
                Surface(
                    onClick = onCreate,
                    enabled = !isBusy && createEnabled,
                    modifier = Modifier
                        .size(52.dp)
                        .handCursor()
                        .semantics {
                            contentDescription = "Создать"
                            role = Role.Button
                            if (createState != null) stateDescription = createState
                        },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (isBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(
                                Icons.Filled.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                }
            }
            micState?.error?.let { error ->
                Text(
                    text = mediaDictationErrorMessage(error),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(start = 4.dp, top = 6.dp),
                )
            }
        }
    }
}

/**
 * A dock control: 44 dp touch box around a smaller visual circle (plan §7
 * inv. 6).
 */
@Composable
private fun DockHitButton(
    onClick: () -> Unit,
    description: String,
    enabled: Boolean = true,
    visual: Dp = 32.dp,
    container: Color,
    icon: ImageVector,
    iconTint: Color,
    iconSize: Dp = 16.dp,
    loading: Boolean = false,
    loadingColor: Color = Color.Unspecified,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .size(44.dp)
            .handCursor()
            .semantics {
                contentDescription = description
                role = Role.Button
            },
        shape = CircleShape,
        color = Color.Transparent,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier.size(visual).clip(CircleShape).background(if (enabled) container else container.copy(alpha = 0.4f)),
                contentAlignment = Alignment.Center,
            ) {
                if (loading) {
                    CircularProgressIndicator(modifier = Modifier.size(iconSize), color = loadingColor, strokeWidth = 2.dp)
                } else {
                    Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(iconSize))
                }
            }
        }
    }
}

/**
 * The running-generation row above the dock (plan W4/W13): model, elapsed time
 * and a «Журнал» button. Visible only while a generation of this session runs.
 */
@Composable
internal fun MediaGenerationStatusRow(
    generation: ActiveGeneration,
    elapsedLabel: String,
    onOpenHistory: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
) {
    val label = "Идёт генерация: ${modelDisplayName(generation.modelId)}"
    Surface(
        modifier = modifier.fillMaxWidth().semantics { stateDescription = "$label, $elapsedLabel" },
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelLarge)
                Text(elapsedLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(
                onClick = onOpenHistory,
                modifier = Modifier
                    .heightIn(min = 44.dp)
                    .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                    .handCursor()
                    .semantics { role = Role.Button },
            ) { Text("Журнал") }
        }
    }
}

/** Elapsed time of a running generation, `m:ss` (plan W13). */
internal fun generationElapsedLabel(elapsedMs: Long): String {
    val seconds = elapsedMs.coerceAtLeast(0L) / 1000L
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

/** Reference thumbnails with a remove badge; "+" opens the file picker. */
@Composable
internal fun ReferenceStrip(
    references: List<MediaReference>,
    onRemoveReference: (Int) -> Unit,
    onAddReference: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        references.forEachIndexed { index, reference ->
            Box(Modifier.size(44.dp)) {
                AsyncImage(
                    model = rememberImageModel(reference.url ?: reference.localPath ?: reference.base64DataUri),
                    contentDescription = "Референс ${index + 1}",
                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                    contentScale = ContentScale.Crop,
                )
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surface)
                        .semantics { contentDescription = "Убрать референс" },
                ) {
                    IconButton(onClick = { onRemoveReference(index) }, modifier = Modifier.size(16.dp).align(Alignment.Center)) {
                        Icon(Icons.Filled.Close, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(12.dp))
                    }
                }
            }
        }
        Surface(
            onClick = onAddReference,
            modifier = Modifier.size(44.dp).handCursor().semantics { contentDescription = "Добавить референс" },
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Add, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            }
        }
    }
}

/**
 * Image/video/audio switch; shared by the studio top bar. Tapping the active
 * audio segment calls [onActiveAudioTap] (the flow picker, spec §13); other
 * segments keep the plain select behavior. Segments are 44 dp and carry the
 * Tab role with their selected state (plan §6.8, W8).
 */
@Composable
internal fun ModeSegment(
    mode: MediaMode,
    onSelect: (MediaMode) -> Unit,
    onActiveAudioTap: () -> Unit = {},
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
    ) {
        Row(Modifier.padding(2.dp), verticalAlignment = Alignment.CenterVertically) {
            ModeSegmentButton(Icons.Filled.Image, "Режим изображений", active = mode == MediaMode.Image, onClick = { onSelect(MediaMode.Image) })
            ModeSegmentButton(Icons.Filled.Movie, "Режим видео", active = mode == MediaMode.Video, onClick = { onSelect(MediaMode.Video) })
            ModeSegmentButton(
                Icons.Filled.MusicNote,
                "Режим аудио",
                active = mode == MediaMode.Audio,
                onClick = { if (mode == MediaMode.Audio) onActiveAudioTap() else onSelect(MediaMode.Audio) },
            )
        }
    }
}

@Composable
private fun ModeSegmentButton(icon: ImageVector, contentDescription: String, active: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable(interactionSource = interaction, indication = null, role = Role.Tab, onClick = onClick)
            .handCursor()
            .semantics {
                this.contentDescription = contentDescription
                role = Role.Tab
                stateDescription = if (active) "выбрано" else "не выбрано"
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}
