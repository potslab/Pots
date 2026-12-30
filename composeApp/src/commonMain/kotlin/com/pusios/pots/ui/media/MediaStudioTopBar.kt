package com.pusios.pots.ui.media

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Theaters
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Badge
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.pusios.pots.media.AudioFlow
import com.pusios.pots.ui.handCursor

/** The visual circle of a top-bar button; the hit box around it is [MediaStudioToolbarHitSize]. */
internal val MediaStudioToolbarButtonSize = 36.dp

/** The minimum touch target of every top-bar control (plan §7 inv. 6). */
internal val MediaStudioToolbarHitSize = 44.dp

/**
 * Потсик's size in the studio: twice the visual size of a toolbar button. He
 * stands left of the top toolbar (his anchor is at TopStart, twice a button
 * wide). The capsule is centred in the space to his right.
 */
internal val MediaStudioPotsikSize = MediaStudioToolbarButtonSize * 2

/**
 * The studio's top overlay (plan W4, §6.2): a glass capsule of icon buttons
 * whose visible set follows the width — wide screens keep import, models,
 * projects, journal and the sequence assembler in the capsule, narrower ones
 * move draw/text/sequence/journal into the overflow «…». The second row carries
 * the image/video/audio switch, the current model, the aspect ratio (images)
 * and the generation parameters; every control is at least 44 dp tall.
 *
 * In audio mode a re-tap of the active segment opens the two-flow picker
 * («Озвучить текст» / «Создать музыку», spec §13).
 */
@Composable
internal fun MediaStudioTopBar(
    modifier: Modifier = Modifier,
    onImport: () -> Unit,
    onOpenModels: (FocusRequester) -> Unit,
    onOpenHistory: (FocusRequester) -> Unit,
    onOpenProjects: (FocusRequester) -> Unit,
    onDraw: () -> Unit,
    /** Adds a text layer in the middle of the visible canvas and opens the editor. */
    onAddText: () -> Unit = {},
    historyBadge: Int,
    /** The «Сохранено» mark (spec §12): appears after a save and fades away. */
    projectSaved: Boolean = false,
    aspectRatioLabel: String?,
    onOpenAspectRatio: (FocusRequester) -> Unit,
    paramChips: List<MediaChipUi>,
    onOpenParam: (String, FocusRequester) -> Unit,
    mode: MediaMode,
    onSelectMode: (MediaMode) -> Unit,
    currentModelLabel: String?,
    audioFlow: AudioFlow = AudioFlow.Tts,
    onSelectAudioFlow: (AudioFlow) -> Unit = {},
    showSequence: Boolean = false,
    onOpenSequence: (FocusRequester) -> Unit = {},
    focusRequests: StudioFocusRequests = rememberStudioFocusRequests(),
) {
    BoxWithConstraints(modifier = modifier) {
        val width = maxWidth
        // The matrix of §6.2: the capsule holds fewer actions as it narrows.
        val wide = width >= 600.dp
        val narrow = width < 420.dp
        val historyInCapsule = !narrow
        val sequenceInCapsule = showSequence && wide
        var overflowOpen by remember { mutableStateOf(false) }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                // Потсик stands in the left margin (his anchor is at TopStart,
                // twice a button wide). The capsule is centred in the rest.
                Spacer(Modifier.width(MediaStudioPotsikSize))
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                    tonalElevation = 6.dp,
                    shadowElevation = 4.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 2.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TopBarIconButton(
                            icon = Icons.Filled.AddPhotoAlternate,
                            contentDescription = "Импортировать файл",
                            onClick = onImport,
                            focusRequester = focusRequests.topBarImport,
                        )
                        TopBarIconButton(
                            icon = Icons.Filled.Tune,
                            contentDescription = "Выбрать модель",
                            onClick = { onOpenModels(focusRequests.topBarModels) },
                            focusRequester = focusRequests.topBarModels,
                        )
                        TopBarIconButton(
                            icon = MediaProjectsIcon,
                            contentDescription = "Проекты медиа-студии",
                            onClick = { onOpenProjects(focusRequests.topBarProjects) },
                            focusRequester = focusRequests.topBarProjects,
                        )
                        if (historyInCapsule) {
                            TopBarIconButton(
                                icon = Icons.Filled.History,
                                contentDescription = "Журнал генераций",
                                onClick = { onOpenHistory(focusRequests.topBarHistory) },
                                badge = historyBadge,
                                focusRequester = focusRequests.topBarHistory,
                            )
                        }
                        if (sequenceInCapsule) {
                            TopBarIconButton(
                                icon = Icons.Filled.Theaters,
                                contentDescription = "Собрать видео из последовательности",
                                onClick = { onOpenSequence(focusRequests.topBarSequence) },
                                focusRequester = focusRequests.topBarSequence,
                            )
                        }
                        // Overflow «…»: the rest of the actions live in its menu.
                        Box {
                            TopBarIconButton(
                                icon = Icons.Filled.MoreVert,
                                contentDescription = "Другие действия",
                                onClick = { overflowOpen = true },
                                badge = if (narrow) historyBadge else 0,
                                focusRequester = focusRequests.topBarOverflow,
                            )
                            DropdownMenu(expanded = overflowOpen, onDismissRequest = { overflowOpen = false }) {
                                TopBarMenuItem("Рисовать на канвасе", Icons.Filled.Brush) {
                                    overflowOpen = false
                                    onDraw()
                                }
                                TopBarMenuItem("Добавить текст", Icons.Filled.TextFields) {
                                    overflowOpen = false
                                    onAddText()
                                }
                                if (showSequence && !sequenceInCapsule) {
                                    TopBarMenuItem("Собрать видео из последовательности", Icons.Filled.Theaters) {
                                        overflowOpen = false
                                        onOpenSequence(focusRequests.topBarOverflow)
                                    }
                                }
                                if (!historyInCapsule) {
                                    TopBarMenuItem("Журнал генераций", Icons.Filled.History, badge = historyBadge) {
                                        overflowOpen = false
                                        onOpenHistory(focusRequests.topBarOverflow)
                                    }
                                }
                            }
                        }
                        // The §12 save mark: an unobtrusive note that appears and fades.
                        AnimatedVisibility(
                            visible = projectSaved,
                            enter = fadeIn(tween(150)),
                            exit = fadeOut(tween(600)),
                        ) {
                            Text(
                                "Сохранено",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 4.dp, end = 8.dp),
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.size(6.dp))

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                var showFlowMenu by remember { mutableStateOf(false) }
                Box {
                    ModeSegment(
                        mode = mode,
                        onSelect = onSelectMode,
                        onActiveAudioTap = { showFlowMenu = true },
                    )
                    DropdownMenu(expanded = showFlowMenu, onDismissRequest = { showFlowMenu = false }) {
                        AudioFlow.entries.forEach { flow ->
                            DropdownMenuItem(
                                text = { Text(flow.title) },
                                leadingIcon = {
                                    Icon(
                                        if (flow == AudioFlow.Tts) Icons.Filled.RecordVoiceOver else Icons.Filled.LibraryMusic,
                                        contentDescription = null,
                                    )
                                },
                                trailingIcon = if (flow == audioFlow) {
                                    { Icon(Icons.Filled.Check, contentDescription = "Активный флоу") }
                                } else {
                                    null
                                },
                                onClick = {
                                    showFlowMenu = false
                                    onSelectAudioFlow(flow)
                                },
                                modifier = Modifier.heightIn(min = 48.dp).handCursor(),
                            )
                        }
                    }
                }
                currentModelLabel?.let { label ->
                    Spacer(Modifier.width(8.dp))
                    TopBarChip(
                        text = label,
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        description = "Модель: $label",
                        onClick = { onOpenModels(focusRequests.chipModels) },
                        focusRequester = focusRequests.chipModels,
                    )
                }
                aspectRatioLabel?.let { ratio ->
                    Spacer(Modifier.width(8.dp))
                    TopBarChip(
                        text = ratio,
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        description = "Соотношение сторон: $ratio",
                        onClick = { onOpenAspectRatio(focusRequests.chipAspect) },
                        focusRequester = focusRequests.chipAspect,
                    )
                }
                paramChips.forEach { chip ->
                    Spacer(Modifier.width(8.dp))
                    when (chip) {
                        is MediaChipUi.Sheet -> TopBarChip(
                            text = chip.label,
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                            description = chip.label,
                            onClick = { onOpenParam(chip.key, focusRequests.chipParam) },
                            focusRequester = focusRequests.chipParam,
                        )

                        is MediaChipUi.QualityDropdown -> QualityChip(chip)

                        is MediaChipUi.AudioToggle -> AudioToggleChip(chip)
                    }
                }
            }
        }
    }
}

/** One toolbar chip of the image/video/audio modes (spec §19.3). */
internal sealed class MediaChipUi {
    abstract val key: String

    /** Existing behaviour: the chip opens `MediaParamSheet`. */
    data class Sheet(override val key: String, val label: String) : MediaChipUi()

    /** The quality dropdown with prices (§19.1): one control for generation and editing. */
    data class QualityDropdown(
        override val key: String,
        val label: String,
        val options: List<QualityOptionUi>,
        val footerNote: String?,
        val onSelect: (String) -> Unit,
    ) : MediaChipUi()

    /** The «со звуком / без звука» toggle (§19.2). */
    data class AudioToggle(override val key: String, val withSound: Boolean, val onToggle: () -> Unit) : MediaChipUi()
}

/** One line of the quality dropdown: Russian label plus the exact price when known. */
internal data class QualityOptionUi(
    val value: String,
    val label: String,
    val priceLabel: String?,
    val selected: Boolean,
)

@Composable
private fun TopBarChip(
    text: String,
    containerColor: Color,
    contentColor: Color,
    description: String,
    onClick: () -> Unit,
    focusRequester: FocusRequester? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Surface(
        onClick = onClick,
        modifier = Modifier
            .heightIn(min = 44.dp)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .handCursor()
            .semantics {
                contentDescription = description
                role = Role.Button
            },
        shape = RoundedCornerShape(12.dp),
        color = if (hovered) containerColor.copy(alpha = 0.8f) else containerColor,
        interactionSource = interaction,
    ) {
        Box(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
            Text(
                text,
                style = MaterialTheme.typography.labelMedium,
                color = contentColor,
                maxLines = 1,
            )
        }
    }
}

/** The quality selector chip: current level indicator, tap opens the dropdown (spec §19.1). */
@Composable
private fun QualityChip(chip: MediaChipUi.QualityDropdown) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TopBarChip(
            text = chip.label,
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            description = "Качество: ${chip.label}",
            onClick = { expanded = true },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            chip.options.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Text(
                            buildString {
                                append(option.label)
                                option.priceLabel?.let {
                                    append(" — ")
                                    append(it)
                                }
                            },
                        )
                    },
                    leadingIcon = if (option.selected) {
                        { Icon(Icons.Filled.Check, contentDescription = "Выбрано") }
                    } else {
                        null
                    },
                    onClick = {
                        expanded = false
                        chip.onSelect(option.value)
                    },
                    modifier = Modifier.heightIn(min = 48.dp).handCursor(),
                )
            }
            chip.footerNote?.let { note ->
                Text(
                    note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }
}

/** The «со звуком / без звука» toggle chip (spec §19.2). */
@Composable
private fun AudioToggleChip(chip: MediaChipUi.AudioToggle) {
    Surface(
        onClick = chip.onToggle,
        modifier = Modifier
            .heightIn(min = 44.dp)
            .handCursor()
            .semantics {
                contentDescription = if (chip.withSound) "Звук: со звуком" else "Звук: без звука"
                role = Role.Button
            },
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if (chip.withSound) Icons.Filled.VolumeUp else Icons.Filled.VolumeOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                if (chip.withSound) "Со звуком" else "Без звука",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                maxLines = 1,
            )
        }
    }
}

/** One overflow entry of the capsule: 48 dp tall, icon plus label. */
@Composable
private fun TopBarMenuItem(
    label: String,
    icon: ImageVector,
    badge: Int = 0,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(label) },
        leadingIcon = { Icon(icon, contentDescription = null) },
        trailingIcon = if (badge > 0) {
            { Badge { Text(if (badge > 9) "9+" else badge.toString()) } }
        } else {
            null
        },
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp).handCursor(),
    )
}

/**
 * A top-bar icon button: 44 dp hit box around a 36 dp visual circle with a
 * 20 dp icon (plan §6.2, §7 inv. 6); a hover tint is the desktop affordance.
 */
@Composable
private fun TopBarIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    badge: Int = 0,
    focusRequester: FocusRequester? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(modifier = Modifier.size(MediaStudioToolbarHitSize), contentAlignment = Alignment.Center) {
        Surface(
            onClick = onClick,
            modifier = Modifier
                .size(MediaStudioToolbarHitSize)
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .handCursor()
                .semantics {
                    this.contentDescription = contentDescription
                    role = Role.Button
                },
            shape = CircleShape,
            color = if (hovered) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f) else Color.Transparent,
            interactionSource = interaction,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .size(MediaStudioToolbarButtonSize)
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.01f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
        if (badge > 0) {
            Badge(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 2.dp),
            ) {
                Text(if (badge > 9) "9+" else badge.toString())
            }
        }
    }
}
