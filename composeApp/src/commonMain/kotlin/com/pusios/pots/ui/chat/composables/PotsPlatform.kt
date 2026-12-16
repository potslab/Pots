package com.pusios.pots.ui.chat.composables

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.pusios.pots.ui.chat.PotsVoiceMode
import com.pusios.pots.ui.handCursor
import com.pusios.pots.ui.potsik.PotsikLook
import org.jetbrains.compose.resources.stringResource
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.pots_platform_dictation
import pots.composeapp.generated.resources.pots_platform_games
import pots.composeapp.generated.resources.pots_platform_handsfree
import pots.composeapp.generated.resources.pots_platform_note
import pots.composeapp.generated.resources.pots_platform_pots

/**
 * «Нижняя площадка Потса»: the row of modes above the composer.
 *
 * [Потс] toggles the character, the three voice chips share one microphone, and
 * [Игры] is offered only while both the character and games are switched on
 * (`PotsikLook.showChatGames`). Only the active voice mode is highlighted —
 * both its shape and its text — so a glance at the row says who owns the
 * microphone.
 */
@Composable
fun PotsPlatform(
    look: PotsikLook,
    activeMode: PotsVoiceMode,
    onTogglePots: () -> Unit,
    onSelectDictation: () -> Unit,
    onSelectHandsFree: () -> Unit,
    onSelectNote: () -> Unit,
    onOpenGames: () -> Unit,
    modifier: Modifier = Modifier,
    scrollable: Boolean = true,
    minTouchTargetDp: Int = 48,
) {
    val rowModifier = if (scrollable) {
        Modifier.horizontalScroll(rememberScrollState())
    } else {
        Modifier
    }
    Row(
        modifier = modifier
            .then(rowModifier)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlatformChip(
            label = stringResource(Res.string.pots_platform_pots),
            icon = Icons.Default.Face,
            active = look.isVisible,
            onClick = onTogglePots,
            minTouchTargetDp = minTouchTargetDp,
        )
        PlatformChip(
            label = stringResource(Res.string.pots_platform_dictation),
            icon = Icons.Default.Mic,
            active = activeMode == PotsVoiceMode.Dictation,
            onClick = onSelectDictation,
            minTouchTargetDp = minTouchTargetDp,
        )
        PlatformChip(
            label = stringResource(Res.string.pots_platform_handsfree),
            icon = Icons.Default.RecordVoiceOver,
            active = activeMode == PotsVoiceMode.HandsFree,
            onClick = onSelectHandsFree,
            minTouchTargetDp = minTouchTargetDp,
        )
        PlatformChip(
            label = stringResource(Res.string.pots_platform_note),
            icon = Icons.Default.EditNote,
            active = activeMode == PotsVoiceMode.Note,
            onClick = onSelectNote,
            minTouchTargetDp = minTouchTargetDp,
        )
        PlatformChip(
            label = stringResource(Res.string.pots_platform_games),
            icon = Icons.Default.SportsEsports,
            active = false,
            enabled = look.showChatGames,
            onClick = onOpenGames,
            minTouchTargetDp = minTouchTargetDp,
        )
    }
}

@Composable
private fun PlatformChip(
    label: String,
    icon: ImageVector,
    active: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
    minTouchTargetDp: Int = 48,
) {
    val container = when {
        !enabled -> MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.45f)
        active -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val content = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        active -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(16.dp),
        color = container,
        contentColor = content,
        modifier = Modifier
            .sizeIn(minHeight = minTouchTargetDp.dp, minWidth = minTouchTargetDp.dp)
            .handCursor(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}
