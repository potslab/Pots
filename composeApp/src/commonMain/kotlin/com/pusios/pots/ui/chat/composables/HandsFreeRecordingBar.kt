package com.pusios.pots.ui.chat.composables

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pusios.pots.handsfree.HandsFreeRecording
import com.pusios.pots.handsfree.RecordingPhase
import com.pusios.pots.ui.recording.RecordingAction
import com.pusios.pots.ui.recording.RecordingPlate
import org.jetbrains.compose.resources.stringResource
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.handsfree_action_keep_text
import pots.composeapp.generated.resources.handsfree_action_restart
import pots.composeapp.generated.resources.handsfree_action_retry
import pots.composeapp.generated.resources.handsfree_action_send_now
import pots.composeapp.generated.resources.ic_mic_done
import pots.composeapp.generated.resources.ic_refresh
import pots.composeapp.generated.resources.ic_restart_dictation
import pots.composeapp.generated.resources.ic_send

/**
 * The recording indicator above the composer.
 *
 * The picture — wave, LED clock, live transcript — is [RecordingPlate], shared
 * with the «облачко» in the overlay: the same session must look the same
 * wherever it is shown, and a second copy of the wave is how two surfaces start
 * disagreeing about what the microphone is doing. This wrapper adds the chat's
 * own three actions; the bubble has four.
 *
 * Actions are icon-only with a `contentDescription`, 48 dp targets, vector
 * icons. In [RecordingPhase.Finalising] they are disabled — the engine is
 * already producing the result and a second command would race it. In
 * [RecordingPhase.Sending] there are none at all: the phrase is already decided
 * and every action is dead, while three 48 dp targets next to the caption cut it
 * to «Сейчас отправлю — тап по» on a 360 dp phone. The «облачко» hides them in
 * the same phase for the same reason.
 */
@Composable
internal fun HandsFreeRecordingBar(
    recording: HandsFreeRecording,
    transcript: String,
    // Whether the composer holds anything to send — the send action's own gate.
    canSend: Boolean,
    onRestart: () -> Unit,
    onKeepText: () -> Unit,
    onSendNow: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val phase = recording.phase
    val live = phase == RecordingPhase.Calibrating ||
        phase == RecordingPhase.Listening ||
        phase == RecordingPhase.SpeechDetected
    RecordingPlate(
        recording = recording,
        transcript = transcript,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        if (phase == RecordingPhase.Sending) return@RecordingPlate
        if (phase == RecordingPhase.Error) {
            RecordingAction(
                icon = Res.drawable.ic_refresh,
                description = stringResource(Res.string.handsfree_action_retry),
                tint = MaterialTheme.colorScheme.primary,
                onClick = onRetry,
            )
        }
        RecordingAction(
            // Undo arrow, not the retry's circular one: the two neighbours do
            // opposite things (throw the phrase away vs keep it and try again),
            // so they must not differ by tint alone.
            icon = Res.drawable.ic_restart_dictation,
            description = stringResource(Res.string.handsfree_action_restart),
            tint = MaterialTheme.colorScheme.error,
            // Restart also works after a failure: dropping the phrase and
            // opening a fresh session is exactly what a user wants when the
            // engine gave up on the current one.
            enabled = live || phase == RecordingPhase.Error,
            onClick = onRestart,
        )
        RecordingAction(
            icon = Res.drawable.ic_mic_done,
            description = stringResource(Res.string.handsfree_action_keep_text),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            enabled = live || phase == RecordingPhase.Error,
            onClick = onKeepText,
        )
        if (phase != RecordingPhase.Error) {
            RecordingAction(
                icon = Res.drawable.ic_send,
                description = stringResource(Res.string.handsfree_action_send_now),
                tint = MaterialTheme.colorScheme.primary,
                enabled = live && canSend,
                onClick = onSendNow,
            )
        }
    }
}
