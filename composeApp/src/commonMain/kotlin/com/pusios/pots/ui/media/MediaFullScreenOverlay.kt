package com.pusios.pots.ui.media

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.pusios.pots.PlatformBackHandler

/**
 * The modal host of the studio's full-screen surfaces (editors, sequence,
 * audio clip, lightbox): a scrim, the full-size surface on top of it, and a
 * Back handler that consumes the system Back on Android so the root handler
 * does not close a second frame (plan §6.1, §7 inv. 2).
 *
 * [dismissOnTap] is on for the lightbox only (a tap on the scrim closes it);
 * editors close by their button or Back.
 */
@Composable
internal fun MediaFullScreenOverlay(
    onDismiss: () -> Unit,
    dismissOnTap: Boolean = false,
    scrimAlpha: Float = 0.55f,
    content: @Composable () -> Unit,
) {
    PlatformBackHandler(enabled = true) { onDismiss() }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = scrimAlpha))
            .then(
                if (dismissOnTap) {
                    val source = remember { MutableInteractionSource() }
                    Modifier.clickable(
                        interactionSource = source,
                        indication = null,
                        onClick = onDismiss,
                    )
                } else {
                    Modifier
                },
            ),
    ) {
        Surface(modifier = Modifier.fillMaxSize()) {
            content()
        }
    }
}
