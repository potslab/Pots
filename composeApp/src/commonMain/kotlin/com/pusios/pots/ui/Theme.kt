@file:Suppress("DEPRECATION")

package com.pusios.pots.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.ui.tooling.preview.Preview

val darkPurple = Color(0xFF6200EE)
val lightPurple = Color(0xff8063C5)
val gradientBrush = androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(darkPurple, lightPurple))

// Animated border gradient colors
val gradientPurple = Color(0xFF9C27B0)
val gradientViolet = Color(0xFF7C4DFF)
val gradientMagenta = Color(0xFFE040FB)

fun Modifier.handCursor() = pointerHoverIcon(PointerIcon.Hand, overrideDescendants = true)

val DarkColorScheme = darkColorScheme(
    primary = Color(0xFFFFD54A),
    onPrimary = Color(0xFF262006),
    primaryContainer = Color(0xFF544314),
    onPrimaryContainer = Color(0xFFFFE798),
    secondary = Color(0xFF62E7D7),
    onSecondary = Color(0xFF042E2C),
    secondaryContainer = Color(0xFF124942),
    onSecondaryContainer = Color(0xFF98FFF1),
    tertiary = Color(0xFFBCAEFF),
    onTertiary = Color(0xFF271851),
    tertiaryContainer = Color(0xFF40346B),
    onTertiaryContainer = Color(0xFFEAE3FF),
    background = Color(0xFF0C111B),
    surface = Color(0xFF151D2B),
    onSurface = Color(0xFFF1F5FC),
    onBackground = Color(0xFFF1F5FC),
    surfaceVariant = Color(0xFF253245),
    onSurfaceVariant = Color(0xFFC2CCDC),
    surfaceContainerLowest = Color(0xFF090E16),
    surfaceContainerLow = Color(0xFF111925),
    surfaceContainer = Color(0xFF192331),
    surfaceContainerHigh = Color(0xFF202D40),
    surfaceContainerHighest = Color(0xFF28374B),
    outline = Color(0xFF8E9EB4),
    outlineVariant = Color(0xFF36455B),
    error = Color(0xFFFF918B),
)

fun ColorScheme.withBlackBackground(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceContainerLowest = Color.Black,
)

val ColorScheme.isOledFlavor: Boolean get() = background == Color.Black

@Composable
fun potsAdaptiveCardColors(): CardColors = CardDefaults.cardColors(
    containerColor = if (MaterialTheme.colorScheme.isOledFlavor) {
        Color.Transparent
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    },
    // contentColorFor() has no mapping for a translucent or transparent container, so without
    // this the card leaves LocalContentColor unspecified and text without its own colour is
    // painted with the material default (black) in the dark and OLED themes.
    contentColor = MaterialTheme.colorScheme.onSurface,
)

/**
 * Colours of a selectable option card (TTS engine, Piper voice): the selected card is the
 * secondary container, the rest share the translucent card tone. Content colours are spelled
 * out for the same reason as [potsAdaptiveCardColors]. A card that cannot be picked yet (voice
 * not downloaded or still downloading) keeps the unselected tone with dimmed but light text.
 */
@Composable
fun potsOptionCardColors(selected: Boolean): CardColors {
    val scheme = MaterialTheme.colorScheme
    val unselectedContainer = scheme.surfaceVariant.copy(alpha = 0.35f)
    return CardDefaults.cardColors(
        containerColor = if (selected) scheme.secondaryContainer else unselectedContainer,
        contentColor = if (selected) scheme.onSecondaryContainer else scheme.onSurface,
        disabledContainerColor = unselectedContainer,
        // 0.78 rather than the material 0.38: a disabled voice card still has to be read —
        // its name must stay above the status line that sits under it.
        disabledContentColor = scheme.onSurface.copy(alpha = 0.78f),
    )
}

/** The description or install-status line of an option card. */
@Composable
fun potsOptionSecondaryContentColor(selected: Boolean): Color = if (selected) {
    MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
} else {
    MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
fun potsAdaptiveCardBorder(): BorderStroke? = if (MaterialTheme.colorScheme.isOledFlavor) {
    BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
} else {
    null
}

@Composable
fun Modifier.potsAdaptiveCardSurface(shape: Shape = CardDefaults.shape): Modifier = this
    .clip(shape)
    .background(
        if (MaterialTheme.colorScheme.isOledFlavor) {
            Color.Transparent
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        },
    )
    .then(
        if (MaterialTheme.colorScheme.isOledFlavor) {
            Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
        } else {
            Modifier
        },
    )

val LightColorScheme = lightColorScheme(
    primary = darkPurple,
    onPrimary = Color(0xFFFFFFFF),
    surface = Color(0xFFF2F2F2),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF000000),
    onSurface = Color(0xFF000000),
)

@Composable
fun outlineTextFieldColors() = OutlinedTextFieldDefaults.colors()

/**
 * Colours of the recording indicator.
 *
 * They live in the theme, not in the component, because the overlay (3.21.5)
 * draws the same neon on the same dark background and two copies of a hex value
 * drift apart. Contrast against [ColorScheme.surface] is measured in
 * `docs/features/hands-free.md`.
 */
data class PotsRecordingColors(
    /** Bars of the live wave. */
    val wave: Color,
    /** The flat wave of a session that hears nothing yet, and of Finalising. */
    val waveIdle: Color,
    /** The LED timer digits. */
    val led: Color,
    /** Plate fill: glass by fill, border and radius, not by blur. */
    val surface: Color,
    /** Plate border. */
    val border: Color,
)

@Composable
fun potsRecordingColors(): PotsRecordingColors {
    // The scheme is the source of truth for light/dark: the app has a pure black
    // OLED flavour as well as the plain dark one, and both are "dark" here.
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val wave = if (dark) Color(0xFF00FF66) else Color(0xFF00802B)
    return PotsRecordingColors(
        wave = wave,
        waveIdle = wave.copy(alpha = 0.3f),
        led = if (dark) Color(0xFF7CFFB2) else Color(0xFF00663A),
        surface = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (dark) 0.55f else 0.7f),
        border = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
    )
}

@Composable
fun PotsOutlinedTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    singleLine: Boolean = false,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        readOnly = readOnly,
        label = label,
        placeholder = placeholder,
        trailingIcon = trailingIcon,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        shape = RoundedCornerShape(12.dp),
        colors = outlineTextFieldColors(),
    )
}

@Composable
fun PotsClearableTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: @Composable (() -> Unit)? = null,
    singleLine: Boolean = false,
) {
    var focused by remember { mutableStateOf(false) }
    PotsOutlinedTextField(
        modifier = modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
        value = value,
        onValueChange = onValueChange,
        label = label,
        singleLine = singleLine,
        trailingIcon = {
            IconButton(
                onClick = { onValueChange("") },
                modifier = Modifier.handCursor()
                    .alpha(if (focused && value.isNotEmpty()) 1f else 0f),
                enabled = value.isNotEmpty(),
            ) {
                Icon(
                    imageVector = Icons.Default.Clear,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )
}

@Composable
@Preview
fun Theme(
    colorScheme: ColorScheme,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = colorScheme,
    ) {
        content()
    }
}
