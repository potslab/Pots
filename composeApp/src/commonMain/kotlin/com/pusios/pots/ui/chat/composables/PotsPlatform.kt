package com.pusios.pots.ui.chat.composables

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pusios.pots.ui.chat.PotsVoiceMode
import com.pusios.pots.ui.handCursor
import com.pusios.pots.ui.potsik.PotsikLook
import org.jetbrains.compose.resources.stringResource
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.pots_platform_dictation
import pots.composeapp.generated.resources.pots_platform_handsfree
import pots.composeapp.generated.resources.pots_platform_note
import pots.composeapp.generated.resources.pots_platform_pots

/**
 * «Нижняя площадка Потса»: the icon strip above the composer.
 *
 * Every mode is a glyph, not a pill with a caption: the row keeps four equal
 * slots that are sized from the available width, so at 320 dp with a large font
 * scale all four are still wholly on screen. The caption survives only as the
 * accessibility label — the neon ring and the live dot say which mode owns the
 * microphone at a glance.
 */
@Composable
fun PotsPlatform(
    look: PotsikLook,
    activeMode: PotsVoiceMode,
    onTogglePots: () -> Unit,
    onSelectDictation: () -> Unit,
    onSelectHandsFree: () -> Unit,
    onSelectNote: () -> Unit,
    modifier: Modifier = Modifier,
    minTouchTargetDp: Int = 48,
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val gap = 8.dp
        val edge = 12.dp
        // Four slots plus their gaps and edges must fit even in the narrowest
        // window we support. The cap keeps the cluster quiet on desktop.
        val slot = ((maxWidth - edge * 2 - gap * 3) / 4).coerceIn(44.dp, 64.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = edge, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlatformIconButton(
                label = stringResource(Res.string.pots_platform_pots),
                icon = Icons.Default.Face,
                active = look.isVisible,
                accent = MaterialTheme.colorScheme.primary,
                onClick = onTogglePots,
                slot = slot,
                minTouchTargetDp = minTouchTargetDp,
            )
            PlatformIconButton(
                label = stringResource(Res.string.pots_platform_dictation),
                icon = Icons.Default.Mic,
                active = activeMode == PotsVoiceMode.Dictation,
                accent = MaterialTheme.colorScheme.secondary,
                onClick = onSelectDictation,
                slot = slot,
                minTouchTargetDp = minTouchTargetDp,
            )
            PlatformIconButton(
                label = stringResource(Res.string.pots_platform_handsfree),
                icon = Icons.Default.RecordVoiceOver,
                active = activeMode == PotsVoiceMode.HandsFree,
                accent = MaterialTheme.colorScheme.secondary,
                onClick = onSelectHandsFree,
                slot = slot,
                minTouchTargetDp = minTouchTargetDp,
            )
            PlatformIconButton(
                label = stringResource(Res.string.pots_platform_note),
                icon = Icons.Default.EditNote,
                active = activeMode == PotsVoiceMode.Note,
                accent = MaterialTheme.colorScheme.secondary,
                onClick = onSelectNote,
                slot = slot,
                minTouchTargetDp = minTouchTargetDp,
            )
        }
    }
}

@Composable
private fun PlatformIconButton(
    label: String,
    icon: ImageVector,
    active: Boolean,
    accent: Color,
    onClick: () -> Unit,
    slot: Dp,
    minTouchTargetDp: Int = 48,
) {
    val shape = RoundedCornerShape(16.dp)
    val height = maxOf(48, minTouchTargetDp).dp
    val container = if (active) {
        accent.copy(alpha = 0.14f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.62f)
    }
    val content = if (active) accent else MaterialTheme.colorScheme.onSurfaceVariant
    val border = if (active) {
        BorderStroke(1.4.dp, accent.copy(alpha = 0.9f))
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    }
    Surface(
        onClick = onClick,
        shape = shape,
        color = container,
        contentColor = content,
        border = border,
        modifier = Modifier
            .width(slot)
            .height(height)
            .handCursor(),
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            // The neon halo is a glyph-sized radial wash, not a card shadow: it
            // reads on the OLED flavour as well as on the plain dark one.
            if (active) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .background(
                            brush = Brush.radialGradient(
                                colors = listOf(accent.copy(alpha = 0.34f), Color.Transparent),
                            ),
                            shape = CircleShape,
                        ),
                )
            }
            Icon(
                imageVector = icon,
                contentDescription = label,
                modifier = Modifier.size(22.dp),
                tint = content,
            )
            if (active) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 7.dp, end = 7.dp)
                        .size(5.dp)
                        .background(accent, CircleShape),
                )
            }
        }
    }
}
