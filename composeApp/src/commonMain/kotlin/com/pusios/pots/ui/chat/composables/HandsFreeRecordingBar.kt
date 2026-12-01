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
import pots.composeapp.generated.resources.handsfree_action_pause
import pots.composeapp.generated.resources.handsfree_action_restart
import pots.composeapp.generated.resources.handsfree_action_resume
import pots.composeapp.generated.resources.handsfree_action_retry
import pots.composeapp.generated.resources.handsfree_action_send_now
import pots.composeapp.generated.resources.ic_pause
import pots.composeapp.generated.resources.ic_play
import pots.composeapp.generated.resources.ic_refresh
import pots.composeapp.generated.resources.ic_restart_dictation
import pots.composeapp.generated.resources.ic_send
import pots.composeapp.generated.resources.ic_stop

/**
 * The recording indicator above the composer.
 *
 * The picture — wave, LED clock, live transcript — is [RecordingPlate], shared
 * with the «облачко» in the overlay: the same session must look the same
 * wherever it is shown, and a second copy of the wave is how two surfaces start
 * disagreeing about what the microphone is doing. This wrapper adds the chat's
 * own actions; the bubble has four of its own.
 *
 * The row reads left to right as «hold the recording, then finish it»:
 *
 *  * **Pause / Resume** — closes the microphone and keeps the plate, then opens
 *    it again into the same dictation. The clock freezes while paused and picks
 *    up where it stopped, so the number never claims a closed microphone was
 *    recording.
 *  * **Restart** — throws this session's dictation away and listens again from
 *    an empty session; tinted as the destructive action it is.
 *  * **Stop** — ends the session and leaves the text in the field for editing:
 *    the plate disappears and the composer keeps every word. That is the whole
 *    difference between stop and send.
 *  * **Send now** — ends the session and sends what the field holds.
 *
 * Actions are icon-only with a `contentDescription`, 48 dp targets, vector
 * icons. In [RecordingPhase.Finalising] they are disabled — the engine is
 * already producing the result and a second command would race it. In
 * [RecordingPhase.Sending] there are none at all: the phrase is already decided
 * and every action is dead, while four 48 dp targets next to the caption cut it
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
    onTogglePause: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val phase = recording.phase
    val live = phase.isLive
    val paused = phase == RecordingPhase.Paused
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
        if (phase != RecordingPhase.Error) {
            // One target, two meanings, and the icon is the state: pause bars
            // while the microphone is open, a play triangle while it is closed.
            RecordingAction(
                icon = if (paused) Res.drawable.ic_play else Res.drawable.ic_pause,
                description = stringResource(
                    if (paused) Res.string.handsfree_action_resume else Res.string.handsfree_action_pause,
                ),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                enabled = live || paused,
                onClick = onTogglePause,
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
            enabled = live || paused || phase == RecordingPhase.Error,
            onClick = onRestart,
        )
        RecordingAction(
            // A stop square, not the microphone-with-check this used to be: the
            // action ends the recording, and a microphone icon read as «the mic
            // is still on, say the rest».
            icon = Res.drawable.ic_stop,
            description = stringResource(Res.string.handsfree_action_keep_text),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            enabled = live || paused || phase == RecordingPhase.Error,
            onClick = onKeepText,
        )
        if (phase != RecordingPhase.Error) {
            RecordingAction(
                icon = Res.drawable.ic_send,
                description = stringResource(Res.string.handsfree_action_send_now),
                tint = MaterialTheme.colorScheme.primary,
                enabled = (live || paused) && canSend,
                onClick = onSendNow,
            )
        }
    }
}
