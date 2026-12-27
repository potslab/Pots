package com.pusios.pots.ui.media

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pusios.pots.handsfree.SpeechToTextError
import com.pusios.pots.ui.handCursor
import org.jetbrains.compose.resources.stringResource
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.media_voice_error_failed
import pots.composeapp.generated.resources.media_voice_error_nomatch
import pots.composeapp.generated.resources.media_voice_error_permission
import pots.composeapp.generated.resources.media_voice_error_service
import pots.composeapp.generated.resources.media_voice_error_timeout
import pots.composeapp.generated.resources.media_voice_error_unavailable
import pots.composeapp.generated.resources.media_voice_input
import pots.composeapp.generated.resources.media_voice_input_cancel
import pots.composeapp.generated.resources.media_voice_input_error
import pots.composeapp.generated.resources.media_voice_input_stop

/**
 * Vector mic button for the media prompt field: idle (mic), listening (stop),
 * error (mic-off). Tap toggles the session; a long press (or the separate
 * cancel chip) aborts and restores the draft.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MediaMicButton(
    state: MediaDictationUiState,
    onClick: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
    iconSize: Dp = 16.dp,
) {
    val listening = state.isListening
    val hasError = state.error != null
    val label = when {
        listening -> stringResource(Res.string.media_voice_input_stop)
        hasError -> stringResource(Res.string.media_voice_input_error)
        else -> stringResource(Res.string.media_voice_input)
    }
    val container = when {
        hasError -> MaterialTheme.colorScheme.errorContainer
        listening -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.secondaryContainer
    }
    val tint = when {
        hasError -> MaterialTheme.colorScheme.onErrorContainer
        listening -> MaterialTheme.colorScheme.onError
        else -> MaterialTheme.colorScheme.onSecondaryContainer
    }
    val icon = when {
        hasError -> Icons.Filled.MicOff
        listening -> Icons.Filled.Stop
        else -> Icons.Filled.Mic
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(container)
            .handCursor()
            .combinedClickable(onClick = onClick, onLongClick = { if (listening) onCancel() })
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(iconSize))
    }
}

/** Separately tappable cancel chip shown while the microphone session is open. */
@Composable
internal fun MediaMicCancelButton(
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
    iconSize: Dp = 16.dp,
) {
    val label = stringResource(Res.string.media_voice_input_cancel)
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onCancel)
            .handCursor()
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Filled.Close,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(iconSize),
        )
    }
}

/** Human sentence for a failed dictation session; shown under the prompt field. */
@Composable
internal fun mediaDictationErrorMessage(error: SpeechToTextError): String = when (error) {
    SpeechToTextError.PermissionDenied -> stringResource(Res.string.media_voice_error_permission)
    SpeechToTextError.Unavailable -> stringResource(Res.string.media_voice_error_unavailable)
    SpeechToTextError.ServiceUnavailable -> stringResource(Res.string.media_voice_error_service)
    SpeechToTextError.NoMatch -> stringResource(Res.string.media_voice_error_nomatch)
    SpeechToTextError.Timeout -> stringResource(Res.string.media_voice_error_timeout)
    SpeechToTextError.Failed -> stringResource(Res.string.media_voice_error_failed)
}
