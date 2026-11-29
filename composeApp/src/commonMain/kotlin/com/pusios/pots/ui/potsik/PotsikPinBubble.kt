// The bubble of a continuous session: the timer, the fragment count, the last
// thing that got through the gate, and two actions — pause and finish.
//
// It is not the voice bubble with a different caption. The voice loop is one
// question and one answer with four ways out; a session is long, has no answer
// to send, and its only exits are «pause» (the microphone closes, the session
// stays) and «finish» (the transcript goes to the analysis). So it gets its own
// plate, and shares only the wave and the action button with the voice one.

package com.pusios.pots.ui.potsik

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pusios.pots.pinsession.PinSessionFormat
import com.pusios.pots.ui.potsRecordingColors
import com.pusios.pots.ui.recording.RecordingAction
import com.pusios.pots.ui.recording.RecordingWave
import org.jetbrains.compose.resources.stringResource
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.ic_pause
import pots.composeapp.generated.resources.ic_play
import pots.composeapp.generated.resources.ic_stop
import pots.composeapp.generated.resources.pin_session_finish
import pots.composeapp.generated.resources.pin_session_fragments
import pots.composeapp.generated.resources.pin_session_listening
import pots.composeapp.generated.resources.pin_session_pause
import pots.composeapp.generated.resources.pin_session_paused
import pots.composeapp.generated.resources.pin_session_resume

/** What the two actions of a running session can ask for. */
enum class PotsikPinAction { Pause, Resume, Finish }

/**
 * The state the session bubble draws.
 *
 * A plain snapshot rather than the recorder itself: the capsule is drawn in the
 * overlay window, and a state class here keeps the overlay's composables free of
 * the recorder's coroutines — the overlay collects, this holds.
 */
@Immutable
data class PotsikPinUi(
    val elapsedMs: Long,
    val segments: Int,
    val lastText: String,
    val level: Float,
    val speaking: Boolean,
    val paused: Boolean,
)

/**
 * The plate of a running session.
 *
 * The clock counts session time, not recording time: a pause stops the
 * microphone but not the transcript, so the number stays the one the card will
 * show and a resumed session does not jump back to zero.
 */
@Composable
internal fun PotsikPinBubble(
    elapsedMs: Long,
    segmentCount: Int,
    lastText: String,
    level: Float,
    speaking: Boolean,
    paused: Boolean,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onFinish: () -> Unit,
) {
    val colors = potsRecordingColors()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 8.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RecordingWave(
                level = level,
                active = speaking && !paused,
                color = colors.wave,
                idleColor = colors.waveIdle,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = PinSessionFormat.clock(elapsedMs),
                style = MaterialTheme.typography.titleMedium.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 20.sp,
                ),
                color = colors.led,
            )
        }
        Spacer(Modifier.height(4.dp))
        // Two lines of the live tail: enough to see that words are landing, and
        // never the whole sentence — the transcript is in the card, not here.
        Text(
            text = when {
                paused -> stringResource(Res.string.pin_session_paused)
                lastText.isNotBlank() -> lastText
                else -> stringResource(Res.string.pin_session_listening)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.weight(1f))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(Res.string.pin_session_fragments, segmentCount),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (paused) {
                    RecordingAction(
                        icon = Res.drawable.ic_play,
                        description = stringResource(Res.string.pin_session_resume),
                        tint = MaterialTheme.colorScheme.primary,
                        onClick = onResume,
                    )
                } else {
                    RecordingAction(
                        icon = Res.drawable.ic_pause,
                        description = stringResource(Res.string.pin_session_pause),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        onClick = onPause,
                    )
                }
                RecordingAction(
                    icon = Res.drawable.ic_stop,
                    description = stringResource(Res.string.pin_session_finish),
                    tint = MaterialTheme.colorScheme.error,
                    onClick = onFinish,
                )
            }
        }
    }
}
