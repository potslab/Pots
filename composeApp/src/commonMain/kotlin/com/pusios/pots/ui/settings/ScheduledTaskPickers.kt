@file:OptIn(ExperimentalMaterial3Api::class)

package com.pusios.pots.ui.settings

// Calendar and clock pickers for the task editor.
//
// They are plain dialogs rather than fields with a mask: the owner used to type
// `2026-11-29 09:00` on a phone keyboard, and a single mistyped digit either disabled the save
// button or — worse — moved the reminder to another day. A picker cannot produce an invalid
// date, so the editor no longer needs to validate anything.

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerLayoutType
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.pusios.pots.ui.handCursor
import org.jetbrains.compose.resources.stringResource
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.settings_task_cancel_action
import pots.composeapp.generated.resources.settings_task_pick_date
import pots.composeapp.generated.resources.settings_task_pick_time
import pots.composeapp.generated.resources.settings_task_time_ok

/**
 * Day picker. Confirms a local wall clock: the picked day plus the hour and minute the editor
 * already holds, so picking a date never resets the time the owner set.
 */
@Composable
internal fun TaskDatePickerDialog(
    initialEpochMs: Long,
    hour: Int,
    minute: Int,
    onDismiss: () -> Unit,
    onConfirm: (epochMs: Long) -> Unit,
) {
    val state = rememberDatePickerState(
        initialSelectedDateMillis = taskPickerDateMillis(initialEpochMs),
    )

    PickerDialogShell(onDismissRequest = onDismiss) {
        Text(
            text = stringResource(Res.string.settings_task_pick_date),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp),
        )
        DatePicker(state = state, modifier = Modifier.fillMaxWidth())
        PickerDialogActions(
            onDismiss = onDismiss,
            onConfirm = {
                // The confirm button stays disabled until a day is selected: confirming without
                // one would silently schedule the task at the epoch.
                val picked = state.selectedDateMillis
                if (picked != null) onConfirm(combineTaskDateAndTime(picked, hour, minute))
            },
            confirmEnabled = state.selectedDateMillis != null,
            confirmLabel = stringResource(Res.string.settings_task_time_ok),
        )
    }
}

/** Clock picker, 24-hour: the app shows every other time as `9:05`, not `9:05 AM`. */
@Composable
internal fun TaskTimePickerDialog(
    initialHour: Int,
    initialMinute: Int,
    onDismiss: () -> Unit,
    onConfirm: (hour: Int, minute: Int) -> Unit,
) {
    val state = rememberTimePickerState(
        initialHour = initialHour,
        initialMinute = initialMinute,
        is24Hour = true,
    )

    PickerDialogShell(onDismissRequest = onDismiss) {
        Text(
            text = stringResource(Res.string.settings_task_pick_time),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp),
        )
        TimePicker(state = state, layoutType = TimePickerLayoutType.Vertical)
        PickerDialogActions(
            onDismiss = onDismiss,
            onConfirm = { onConfirm(state.hour, state.minute) },
            confirmLabel = stringResource(Res.string.settings_task_time_ok),
        )
    }
}

/**
 * A dialog wide enough for the M3 pickers. `usePlatformDefaultWidth = false` because the
 * platform default (about 280 dp) is narrower than the date grid, and the picker would clip.
 */
@Composable
private fun PickerDialogShell(
    onDismissRequest: () -> Unit,
    content: @Composable () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .widthIn(max = 400.dp)
                .heightIn(max = 560.dp)
                .padding(vertical = 16.dp),
        ) {
            Column(modifier = Modifier.padding(bottom = 8.dp)) {
                content()
            }
        }
    }
}

@Composable
private fun PickerDialogActions(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    confirmLabel: String,
    confirmEnabled: Boolean = true,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.End,
    ) {
        TextButton(onClick = onDismiss, modifier = Modifier.handCursor()) {
            Text(stringResource(Res.string.settings_task_cancel_action))
        }
        Button(
            onClick = onConfirm,
            enabled = confirmEnabled,
            modifier = Modifier.handCursor(),
        ) {
            Text(confirmLabel)
        }
    }
}
