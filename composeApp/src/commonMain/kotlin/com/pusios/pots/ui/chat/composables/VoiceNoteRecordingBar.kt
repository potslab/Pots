package com.pusios.pots.ui.chat.composables

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pusios.pots.handsfree.HandsFreeRecording
import com.pusios.pots.handsfree.ManualPhase
import com.pusios.pots.handsfree.RecordingPhase
import com.pusios.pots.ui.recording.RecordingAction
import com.pusios.pots.ui.recording.RecordingPlate
import com.pusios.pots.voicenotes.VoiceNoteUiState
import org.jetbrains.compose.resources.stringResource
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.ic_restart_dictation
import pots.composeapp.generated.resources.ic_stop
import pots.composeapp.generated.resources.pots_voice_note_cancel_recording
import pots.composeapp.generated.resources.pots_voice_note_hint
import pots.composeapp.generated.resources.pots_voice_note_stop
import kotlin.time.TimeSource

/**
 * Панель диктофона голосовой заметки: та же волна, часы и фаза движка,
 * что у HandsFree (`RecordingPlate` — один источник правды по микрофону), плюс
 * полный текст распознанного черновика под плашкой и две кнопки: сохранить
 * заметку (stop) и выбросить запись (cancel).
 *
 * Автостоп по голосовой команде «стоп запись» приходит из контроллера, поэтому
 * кнопка stop — не единственный способ закончить.
 */
@Composable
internal fun VoiceNoteRecordingBar(
    state: VoiceNoteUiState,
    onStop: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val fallbackStart = remember { TimeSource.Monotonic.markNow() }
    val phase = when {
        state.finishing -> RecordingPhase.Finalising
        state.phase == ManualPhase.Error || state.speechError != null -> RecordingPhase.Error
        state.phase == ManualPhase.Calibrating -> RecordingPhase.Calibrating
        state.phase == ManualPhase.SpeechDetected -> RecordingPhase.SpeechDetected
        else -> RecordingPhase.Listening
    }
    val recording = HandsFreeRecording(
        phase = phase,
        level = state.level,
        startedAt = state.startedAt ?: fallbackStart,
        error = state.speechError,
    )
    val hint = stringResource(Res.string.pots_voice_note_hint)
    Column(modifier = modifier.fillMaxWidth()) {
        RecordingPlate(
            recording = recording,
            transcript = state.transcript.ifEmpty { hint },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
            RecordingAction(
                icon = Res.drawable.ic_stop,
                description = stringResource(Res.string.pots_voice_note_stop),
                tint = MaterialTheme.colorScheme.primary,
                enabled = !state.finishing,
                onClick = onStop,
            )
            RecordingAction(
                icon = Res.drawable.ic_restart_dictation,
                description = stringResource(Res.string.pots_voice_note_cancel_recording),
                tint = MaterialTheme.colorScheme.error,
                enabled = !state.finishing,
                onClick = onCancel,
            )
        }
        if (state.transcript.isNotEmpty()) {
            Text(
                text = state.transcript,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 6,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
        }
    }
}
