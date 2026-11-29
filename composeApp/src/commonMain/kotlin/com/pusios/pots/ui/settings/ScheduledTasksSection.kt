@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, kotlin.time.ExperimentalTime::class)

package com.pusios.pots.ui.settings

// The «Запланированные задачи» section of Settings → Agent.
//
// The list used to be hidden whenever scheduling was off (`if (isSchedulingEnabled && …)`), so an
// owner looking at an empty list could not tell "nothing scheduled" from "the section is off" —
// and could not reach the tasks at all. The section is always rendered now; the toggle only says
// whether the scheduler may fire anything.
//
// The editor is a bottom sheet, not an AlertDialog: a dialog caps its body height, so the fields,
// the type selector and the schedule control ended up scrolling inside a box the height of a
// notification. The sheet also rides above the keyboard, which the dialog could not.

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pusios.pots.data.HeartbeatLogEntry
import com.pusios.pots.data.ScheduledTask
import com.pusios.pots.data.TaskStatus
import com.pusios.pots.data.TaskTrigger
import com.pusios.pots.ui.PotsOutlinedTextField
import com.pusios.pots.ui.handCursor
import com.pusios.pots.ui.potsAdaptiveCardSurface
import kotlinx.collections.immutable.ImmutableList
import org.jetbrains.compose.resources.stringResource
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.execution_log_status_fail
import pots.composeapp.generated.resources.execution_log_status_ok
import pots.composeapp.generated.resources.settings_scheduled_tasks
import pots.composeapp.generated.resources.settings_scheduled_tasks_add
import pots.composeapp.generated.resources.settings_scheduled_tasks_cancel
import pots.composeapp.generated.resources.settings_scheduled_tasks_counts
import pots.composeapp.generated.resources.settings_scheduled_tasks_counts_with_done
import pots.composeapp.generated.resources.settings_scheduled_tasks_description
import pots.composeapp.generated.resources.settings_scheduled_tasks_disabled
import pots.composeapp.generated.resources.settings_scheduled_tasks_empty_body
import pots.composeapp.generated.resources.settings_scheduled_tasks_empty_title
import pots.composeapp.generated.resources.settings_task_action_delete
import pots.composeapp.generated.resources.settings_task_action_edit
import pots.composeapp.generated.resources.settings_task_action_pause
import pots.composeapp.generated.resources.settings_task_action_resume
import pots.composeapp.generated.resources.settings_task_action_run_now
import pots.composeapp.generated.resources.settings_task_action_running
import pots.composeapp.generated.resources.settings_task_cancel_action
import pots.composeapp.generated.resources.settings_task_close
import pots.composeapp.generated.resources.settings_task_create_action
import pots.composeapp.generated.resources.settings_task_create_title
import pots.composeapp.generated.resources.settings_task_cron_daily
import pots.composeapp.generated.resources.settings_task_cron_hourly
import pots.composeapp.generated.resources.settings_task_cron_presets
import pots.composeapp.generated.resources.settings_task_cron_weekdays
import pots.composeapp.generated.resources.settings_task_delete_body
import pots.composeapp.generated.resources.settings_task_delete_confirm
import pots.composeapp.generated.resources.settings_task_delete_title
import pots.composeapp.generated.resources.settings_task_details_created
import pots.composeapp.generated.resources.settings_task_details_history
import pots.composeapp.generated.resources.settings_task_details_last_run
import pots.composeapp.generated.resources.settings_task_details_next_run
import pots.composeapp.generated.resources.settings_task_details_no_heartbeat_runs
import pots.composeapp.generated.resources.settings_task_details_no_runs
import pots.composeapp.generated.resources.settings_task_details_prompt
import pots.composeapp.generated.resources.settings_task_details_runs
import pots.composeapp.generated.resources.settings_task_details_scheduled
import pots.composeapp.generated.resources.settings_task_details_type
import pots.composeapp.generated.resources.settings_task_edit_revive_hint
import pots.composeapp.generated.resources.settings_task_edit_title
import pots.composeapp.generated.resources.settings_task_field_cron
import pots.composeapp.generated.resources.settings_task_field_date
import pots.composeapp.generated.resources.settings_task_field_description
import pots.composeapp.generated.resources.settings_task_field_invalid_cron
import pots.composeapp.generated.resources.settings_task_field_prompt
import pots.composeapp.generated.resources.settings_task_field_time
import pots.composeapp.generated.resources.settings_task_field_type
import pots.composeapp.generated.resources.settings_task_never_ran
import pots.composeapp.generated.resources.settings_task_row_next_run
import pots.composeapp.generated.resources.settings_task_save
import pots.composeapp.generated.resources.settings_task_state_active
import pots.composeapp.generated.resources.settings_task_state_done
import pots.composeapp.generated.resources.settings_task_state_paused
import pots.composeapp.generated.resources.settings_task_type_caption
import pots.composeapp.generated.resources.settings_task_type_heartbeat
import pots.composeapp.generated.resources.settings_task_type_hint_heartbeat
import pots.composeapp.generated.resources.settings_task_type_hint_one_off
import pots.composeapp.generated.resources.settings_task_type_hint_recurring
import pots.composeapp.generated.resources.settings_task_type_one_off
import pots.composeapp.generated.resources.settings_task_type_recurring
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours

@Composable
internal fun ScheduledTaskList(
    tasks: ImmutableList<ScheduledTask>,
    heartbeatLog: ImmutableList<HeartbeatLogEntry>,
    isSchedulingEnabled: Boolean,
    onToggleScheduling: (Boolean) -> Unit,
    onCancelTask: (String) -> Unit,
    onPauseTask: (String) -> Unit,
    onResumeTask: (String) -> Unit,
    onRunTaskNow: (ScheduledTask) -> Unit,
    onUpdateTask: (ScheduledTask) -> Unit,
    onCreateTask: (String, String, TaskTrigger, Long, String?) -> Unit,
) {
    var selectedTaskId by remember { mutableStateOf<String?>(null) }
    var editingTaskId by remember { mutableStateOf<String?>(null) }
    var taskToDelete by remember { mutableStateOf<ScheduledTask?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxWidth()) {
        ToggleableHeadline(
            title = stringResource(Res.string.settings_scheduled_tasks),
            description = stringResource(Res.string.settings_scheduled_tasks_description),
            checked = isSchedulingEnabled,
            onCheckedChange = onToggleScheduling,
            actions = {
                IconButton(
                    onClick = { showCreateDialog = true },
                    modifier = Modifier.handCursor(),
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = stringResource(Res.string.settings_scheduled_tasks_add),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
        )
        Spacer(Modifier.height(12.dp))

        // The list stays readable with the schedule off; without this line an owner would
        // wait for a run that the scheduler is not allowed to make. Shown for the empty list
        // too — that is the case where "nothing is scheduled" and "nothing will run" differ.
        if (!isSchedulingEnabled) {
            Text(
                text = stringResource(Res.string.settings_scheduled_tasks_disabled),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            Spacer(Modifier.height(8.dp))
        }

        if (tasks.isEmpty()) {
            Text(
                text = stringResource(Res.string.settings_scheduled_tasks_empty_title),
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(Res.string.settings_scheduled_tasks_empty_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick = { showCreateDialog = true },
                modifier = Modifier.handCursor(),
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(Res.string.settings_scheduled_tasks_add))
            }
        } else {
            val counts = scheduledTaskCounts(tasks)
            Text(
                text = if (counts.done > 0) {
                    stringResource(
                        Res.string.settings_scheduled_tasks_counts_with_done,
                        counts.active,
                        counts.paused,
                        counts.done,
                    )
                } else {
                    stringResource(Res.string.settings_scheduled_tasks_counts, counts.active, counts.paused)
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            tasks.forEach { task ->
                ScheduledTaskRowItem(
                    task = task,
                    onClick = { selectedTaskId = task.id },
                    onDelete = { taskToDelete = task },
                )
                Spacer(Modifier.height(8.dp))
            }
        }
    }

    val selectedTask = selectedTaskId?.let { id -> tasks.firstOrNull { it.id == id } }
    if (selectedTask != null) {
        TaskDetailsSheet(
            task = selectedTask,
            heartbeatLog = heartbeatLog,
            onDismiss = { selectedTaskId = null },
            onPause = { onPauseTask(selectedTask.id) },
            onResume = { onResumeTask(selectedTask.id) },
            onRunNow = { onRunTaskNow(selectedTask) },
            onEdit = {
                editingTaskId = selectedTask.id
                selectedTaskId = null
            },
            onDelete = {
                selectedTaskId = null
                taskToDelete = selectedTask
            },
        )
    }

    val editingTask = editingTaskId?.let { id -> tasks.firstOrNull { it.id == id } }
    if (editingTask != null) {
        TaskEditorSheet(
            existing = editingTask,
            onDismiss = { editingTaskId = null },
            onSave = { description, prompt, _, scheduledAtEpochMs, cron ->
                onUpdateTask(
                    applyTaskEdit(
                        existing = editingTask,
                        description = description,
                        prompt = prompt,
                        scheduledAtEpochMs = scheduledAtEpochMs,
                        cron = cron,
                        nowEpochMs = Clock.System.now().toEpochMilliseconds(),
                    ),
                )
                editingTaskId = null
            },
        )
    }

    if (showCreateDialog) {
        TaskEditorSheet(
            existing = null,
            onDismiss = { showCreateDialog = false },
            onSave = { description, prompt, trigger, scheduledAtEpochMs, cron ->
                onCreateTask(description, prompt, trigger, scheduledAtEpochMs, cron)
                showCreateDialog = false
            },
        )
    }

    taskToDelete?.let { task ->
        AlertDialog(
            onDismissRequest = { taskToDelete = null },
            title = { Text(stringResource(Res.string.settings_task_delete_title)) },
            text = { Text(stringResource(Res.string.settings_task_delete_body, task.description)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onCancelTask(task.id)
                        taskToDelete = null
                    },
                    modifier = Modifier.handCursor(),
                ) {
                    Text(
                        text = stringResource(Res.string.settings_task_delete_confirm),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { taskToDelete = null },
                    modifier = Modifier.handCursor(),
                ) {
                    Text(stringResource(Res.string.settings_task_cancel_action))
                }
            },
        )
    }
}

/** One row: description, type + schedule line, and a status pill the eye catches first. */
@Composable
private fun ScheduledTaskRowItem(
    task: ScheduledTask,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    val row = scheduledTaskRow(task)
    val typeLabel = row.type.label()
    val scheduleText = when {
        row.nextRunEpochMs != null ->
            stringResource(Res.string.settings_task_row_next_run, formatTaskTimestamp(row.nextRunEpochMs))

        row.state == ScheduledTaskState.PAUSED -> stringResource(Res.string.settings_task_state_paused)

        row.state == ScheduledTaskState.DONE -> stringResource(Res.string.settings_task_state_done)

        else -> typeLabel
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .potsAdaptiveCardSurface(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .handCursor()
            .heightIn(min = 56.dp)
            .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = task.description,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "$typeLabel · $scheduleText",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        TaskStatePill(state = row.state)
        IconButton(
            onClick = onDelete,
            modifier = Modifier.size(48.dp).handCursor(),
        ) {
            Icon(
                imageVector = Icons.Default.Delete,
                contentDescription = stringResource(Res.string.settings_scheduled_tasks_cancel),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun TaskStatePill(state: ScheduledTaskState) {
    val (label, color) = when (state) {
        ScheduledTaskState.ACTIVE ->
            stringResource(Res.string.settings_task_state_active) to MaterialTheme.colorScheme.primary

        ScheduledTaskState.PAUSED ->
            stringResource(Res.string.settings_task_state_paused) to MaterialTheme.colorScheme.tertiary

        ScheduledTaskState.DONE ->
            stringResource(Res.string.settings_task_state_done) to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        color = color.copy(alpha = 0.16f),
        shape = RoundedCornerShape(8.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun TaskDetailsSheet(
    task: ScheduledTask,
    heartbeatLog: ImmutableList<HeartbeatLogEntry>,
    onDismiss: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRunNow: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val row = scheduledTaskRow(task)
    var historyExpanded by remember { mutableStateOf(false) }
    var promptExpanded by remember { mutableStateOf(false) }
    // A manual run is a full agent turn and can take a while; the run updates the task when it
    // finishes, so a changed run count is the signal that the button can be pressed again.
    var runningNow by remember(task.id) { mutableStateOf(false) }
    LaunchedEffect(task.runCount) { runningNow = false }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            // The state used to be visible only in the list, so opening a task hid the one fact
            // that decides whether anything will fire. It belongs next to the title.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = task.description,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                TaskStatePill(state = row.state)
                IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp).handCursor()) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(Res.string.settings_task_close),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TaskActionButton(
                    icon = if (row.state == ScheduledTaskState.PAUSED) Icons.Default.PlayArrow else Icons.Default.Pause,
                    label = if (row.state == ScheduledTaskState.PAUSED) {
                        stringResource(Res.string.settings_task_action_resume)
                    } else {
                        stringResource(Res.string.settings_task_action_pause)
                    },
                    onClick = if (row.state == ScheduledTaskState.PAUSED) onResume else onPause,
                    // A finished one-off has nothing to pause or resume.
                    enabled = row.state != ScheduledTaskState.DONE,
                )
                // A bolt, not a second PlayArrow: "run now" and "resume" sat next to each other
                // with the same icon and the owner could not tell which one fired the task.
                TaskActionButton(
                    icon = Icons.Default.Bolt,
                    label = if (runningNow) {
                        stringResource(Res.string.settings_task_action_running)
                    } else {
                        stringResource(Res.string.settings_task_action_run_now)
                    },
                    onClick = {
                        runningNow = true
                        onRunNow()
                    },
                    enabled = !runningNow,
                )
                TaskActionButton(
                    icon = Icons.Default.Edit,
                    label = stringResource(Res.string.settings_task_action_edit),
                    onClick = onEdit,
                )
                TaskActionButton(
                    icon = Icons.Default.Delete,
                    label = stringResource(Res.string.settings_task_action_delete),
                    onClick = onDelete,
                    destructive = true,
                )
            }

            Spacer(Modifier.height(12.dp))
            TaskDetailRow(
                label = stringResource(Res.string.settings_task_details_type),
                value = row.type.label(),
            )
            if (task.cron != null) {
                TaskDetailRow(
                    label = stringResource(Res.string.settings_task_field_cron),
                    value = task.cron,
                )
            }
            // A finished one-off has no "next run", but the time it was set for is still the
            // reason it exists — without this row the details of a completed reminder were
            // blank where the schedule should be.
            if (row.nextRunEpochMs != null) {
                TaskDetailRow(
                    label = stringResource(Res.string.settings_task_details_next_run),
                    value = formatTaskTimestamp(row.nextRunEpochMs),
                )
            } else if (task.trigger != TaskTrigger.HEARTBEAT && task.scheduledAtEpochMs > 0L) {
                TaskDetailRow(
                    label = stringResource(Res.string.settings_task_details_scheduled),
                    value = formatTaskTimestamp(task.scheduledAtEpochMs),
                )
            }
            TaskDetailRow(
                label = stringResource(Res.string.settings_task_details_created),
                value = formatTaskTimestamp(task.createdAtEpochMs),
            )
            TaskDetailRow(
                label = stringResource(Res.string.settings_task_details_last_run),
                value = if (task.runCount > 0) {
                    formatTaskTimestamp(task.lastRunEpochMs)
                } else {
                    stringResource(Res.string.settings_task_never_ran)
                },
            )
            TaskDetailRow(
                label = stringResource(Res.string.settings_task_details_runs),
                value = task.runCount.toString(),
            )

            Spacer(Modifier.height(12.dp))
            CollapsibleBlock(
                title = stringResource(Res.string.settings_task_details_history),
                expanded = historyExpanded,
                onToggle = { historyExpanded = !historyExpanded },
            ) {
                if (task.trigger == TaskTrigger.HEARTBEAT) {
                    // Heartbeat additions have no log of their own — they fire inside every
                    // heartbeat run, so the shared journal is the honest surface.
                    if (heartbeatLog.isEmpty()) {
                        EmptyLogText(stringResource(Res.string.settings_task_details_no_heartbeat_runs))
                    } else {
                        heartbeatLog.forEach { entry ->
                            ExecutionLogRow(
                                success = entry.success,
                                timestampEpochMs = entry.timestampEpochMs,
                                message = entry.error ?: entry.note,
                            )
                        }
                    }
                } else if (task.recentExecutions.isEmpty()) {
                    EmptyLogText(stringResource(Res.string.settings_task_details_no_runs))
                } else {
                    task.recentExecutions.forEach { entry ->
                        ExecutionLogRow(
                            success = entry.success,
                            timestampEpochMs = entry.timestampEpochMs,
                            message = entry.message,
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            CollapsibleBlock(
                title = stringResource(Res.string.settings_task_details_prompt),
                expanded = promptExpanded,
                onToggle = { promptExpanded = !promptExpanded },
            ) {
                Text(
                    text = task.prompt.ifBlank { "—" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun TaskActionButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    destructive: Boolean = false,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.heightIn(min = 48.dp).handCursor(),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/**
 * One sheet for both "create" and "edit": the fields are identical, and a second composable
 * would drift. [existing] null = create (the type selector is live); otherwise the type is fixed
 * because the trigger decides which extra field the scheduler reads.
 */
@Composable
private fun TaskEditorSheet(
    existing: ScheduledTask?,
    onDismiss: () -> Unit,
    onSave: (description: String, prompt: String, trigger: TaskTrigger, scheduledAtEpochMs: Long, cron: String?) -> Unit,
) {
    val isEdit = existing != null
    var description by remember(existing?.id) { mutableStateOf(existing?.description.orEmpty()) }
    var prompt by remember(existing?.id) { mutableStateOf(existing?.prompt.orEmpty()) }
    var trigger by remember(existing?.id) { mutableStateOf(existing?.trigger ?: TaskTrigger.TIME) }
    // The schedule is one value, not a string: the pickers write it and the save reads it, so
    // there is no text to parse and nothing to validate.
    var scheduledAtEpochMs by remember(existing?.id) {
        mutableStateOf(
            existing?.scheduledAtEpochMs?.takeIf { it > 0L }
                ?: (Clock.System.now() + 1.hours).toEpochMilliseconds(),
        )
    }
    var cronText by remember(existing?.id) { mutableStateOf(existing?.cron.orEmpty()) }
    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }

    val cronValid = trigger != TaskTrigger.CRON || isValidCron(cronText)
    val canSave = description.isNotBlank() && cronValid

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(
                        if (isEdit) Res.string.settings_task_edit_title else Res.string.settings_task_create_title,
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp).handCursor()) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(Res.string.settings_task_close),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            PotsOutlinedTextField(
                modifier = Modifier.fillMaxWidth(),
                value = description,
                onValueChange = { description = it },
                maxLines = 2,
                label = { Text(stringResource(Res.string.settings_task_field_description)) },
            )
            PotsOutlinedTextField(
                modifier = Modifier.fillMaxWidth(),
                value = prompt,
                onValueChange = { prompt = it },
                minLines = 3,
                maxLines = 6,
                label = { Text(stringResource(Res.string.settings_task_field_prompt)) },
            )

            Text(
                text = stringResource(Res.string.settings_task_field_type),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            if (isEdit) {
                // The trigger decides which field the scheduler reads, so switching it after
                // creation would leave the other field's value lying. Show it, do not offer it.
                TaskTypeSummary(trigger)
            } else {
                TaskTypeSelector(selected = trigger, onSelect = { trigger = it })
            }

            when (trigger) {
                TaskTrigger.TIME -> {
                    ScheduleCells(
                        scheduledAtEpochMs = scheduledAtEpochMs,
                        onPickDate = { showDatePicker = true },
                        onPickTime = { showTimePicker = true },
                    )
                }

                TaskTrigger.CRON -> {
                    PotsOutlinedTextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = cronText,
                        onValueChange = { cronText = it },
                        label = { Text(stringResource(Res.string.settings_task_field_cron)) },
                    )
                    if (cronText.isNotBlank() && !cronValid) {
                        Text(
                            text = stringResource(Res.string.settings_task_field_invalid_cron),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Text(
                        text = stringResource(Res.string.settings_task_cron_presets),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        CronPreset(stringResource(Res.string.settings_task_cron_daily), "0 9 * * *") { cronText = it }
                        CronPreset(stringResource(Res.string.settings_task_cron_hourly), "0 * * * *") { cronText = it }
                        CronPreset(stringResource(Res.string.settings_task_cron_weekdays), "0 9 * * 1-5") { cronText = it }
                    }
                }

                TaskTrigger.HEARTBEAT -> Unit
            }

            // A finished task is editable, but the save only matters if the new time is in
            // the future — say so instead of letting the owner wonder why nothing fires.
            if (existing?.status == TaskStatus.COMPLETED && trigger != TaskTrigger.HEARTBEAT) {
                Text(
                    text = stringResource(Res.string.settings_task_edit_revive_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).handCursor(),
                ) {
                    Text(stringResource(Res.string.settings_task_cancel_action))
                }
                Button(
                    onClick = {
                        onSave(
                            description.trim(),
                            prompt.trim(),
                            trigger,
                            when (trigger) {
                                TaskTrigger.TIME -> scheduledAtEpochMs

                                // An edited cron must keep a future next run: leaving 0 would
                                // make the scheduler fire it on the next poll.
                                TaskTrigger.CRON -> if (existing != null && existing.cron == cronText.trim()) {
                                    existing.scheduledAtEpochMs
                                } else {
                                    nextCronRunEpochMs(cronText.trim(), Clock.System.now().toEpochMilliseconds())
                                }

                                TaskTrigger.HEARTBEAT -> existing?.scheduledAtEpochMs ?: 0L
                            },
                            if (trigger == TaskTrigger.CRON) cronText.trim() else null,
                        )
                    },
                    enabled = canSave,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).handCursor(),
                ) {
                    Text(
                        stringResource(
                            if (isEdit) Res.string.settings_task_save else Res.string.settings_task_create_action,
                        ),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    if (showDatePicker) {
        TaskDatePickerDialog(
            initialEpochMs = scheduledAtEpochMs,
            hour = taskHourOf(scheduledAtEpochMs),
            minute = taskMinuteOf(scheduledAtEpochMs),
            onDismiss = { showDatePicker = false },
            onConfirm = { picked ->
                scheduledAtEpochMs = picked
                showDatePicker = false
            },
        )
    }
    if (showTimePicker) {
        TaskTimePickerDialog(
            initialHour = taskHourOf(scheduledAtEpochMs),
            initialMinute = taskMinuteOf(scheduledAtEpochMs),
            onDismiss = { showTimePicker = false },
            onConfirm = { hour, minute ->
                // The day stays what it was; only the clock moves.
                scheduledAtEpochMs = combineTaskDateAndTime(taskPickerDateMillis(scheduledAtEpochMs), hour, minute)
                showTimePicker = false
            },
        )
    }
}

/**
 * Three icon cells instead of three text chips. The caption under them names the selected type
 * and says what it does: an icon alone is not a label, and the previous chips spent a whole row
 * on three words that wrapped on a narrow screen.
 */
@Composable
private fun TaskTypeSelector(selected: TaskTrigger, onSelect: (TaskTrigger) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TaskTypeOption(
            selected = selected == TaskTrigger.TIME,
            icon = Icons.Default.Event,
            label = stringResource(Res.string.settings_task_type_one_off),
            onClick = { onSelect(TaskTrigger.TIME) },
            modifier = Modifier.weight(1f),
        )
        TaskTypeOption(
            selected = selected == TaskTrigger.CRON,
            icon = Icons.Default.Repeat,
            label = stringResource(Res.string.settings_task_type_recurring),
            onClick = { onSelect(TaskTrigger.CRON) },
            modifier = Modifier.weight(1f),
        )
        TaskTypeOption(
            selected = selected == TaskTrigger.HEARTBEAT,
            icon = Icons.Default.MonitorHeart,
            label = stringResource(Res.string.settings_task_type_heartbeat),
            onClick = { onSelect(TaskTrigger.HEARTBEAT) },
            modifier = Modifier.weight(1f),
        )
    }
    val selectedLabel = selected.label()
    val selectedHint = selected.hint()
    Text(
        text = stringResource(Res.string.settings_task_type_caption, selectedLabel, selectedHint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun TaskTypeOption(
    selected: Boolean,
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    Surface(
        onClick = onClick,
        modifier = modifier.height(56.dp).handCursor(),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) accent.copy(alpha = 0.14f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f),
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) accent else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
        ),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                // The caption below names the type; the icon still needs a name of its own for
                // a screen reader, which reads the cells one by one.
                contentDescription = label,
                tint = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

/** The fixed type of an existing task: same icon, same caption, not tappable. */
@Composable
private fun TaskTypeSummary(trigger: TaskTrigger) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .potsAdaptiveCardSurface(RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = trigger.icon(),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column {
            Text(
                text = trigger.label(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = trigger.hint(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Date and time as two tappable cells. They look like fields because that is what they replace,
 * but a tap opens a picker — the owner no longer types `2026-11-29 09:00` on a phone keyboard.
 */
@Composable
private fun ScheduleCells(
    scheduledAtEpochMs: Long,
    onPickDate: () -> Unit,
    onPickTime: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ScheduleCell(
            icon = Icons.Default.CalendarMonth,
            label = stringResource(Res.string.settings_task_field_date),
            value = formatTaskDateShort(scheduledAtEpochMs),
            onClick = onPickDate,
            modifier = Modifier.weight(1.4f),
        )
        ScheduleCell(
            icon = Icons.Default.Schedule,
            label = stringResource(Res.string.settings_task_field_time),
            value = formatTaskTimeShort(scheduledAtEpochMs),
            onClick = onPickTime,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ScheduleCell(
    icon: ImageVector,
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 64.dp).handCursor(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            Column {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun CronPreset(label: String, cron: String, onPick: (String) -> Unit) {
    FilterChip(
        selected = false,
        onClick = { onPick(cron) },
        label = { Text(label) },
        modifier = Modifier.handCursor(),
    )
}

@Composable
private fun TaskDetailRow(label: String, value: String) {
    // Weights, not a fixed 140 dp label column: the column has to hold «Следующий запуск» at any
    // font scale, and a dp width sized for one font size clips the label at another.
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.42f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.weight(0.58f),
        )
    }
}

@Composable
private fun ExecutionLogRow(success: Boolean, timestampEpochMs: Long, message: String?) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = if (success) {
                stringResource(Res.string.execution_log_status_ok)
            } else {
                stringResource(Res.string.execution_log_status_fail)
            },
            style = MaterialTheme.typography.labelSmall,
            color = if (success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            modifier = Modifier.widthIn(min = 36.dp),
        )
        Column {
            Text(
                text = formatTaskTimestamp(timestampEpochMs),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!message.isNullOrBlank()) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (success) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun EmptyLogText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun ScheduledTaskType.label(): String = when (this) {
    ScheduledTaskType.ONE_OFF -> stringResource(Res.string.settings_task_type_one_off)
    ScheduledTaskType.RECURRING -> stringResource(Res.string.settings_task_type_recurring)
    ScheduledTaskType.EVERY_HEARTBEAT -> stringResource(Res.string.settings_task_type_heartbeat)
}

@Composable
private fun TaskTrigger.label(): String = when (this) {
    TaskTrigger.TIME -> stringResource(Res.string.settings_task_type_one_off)
    TaskTrigger.CRON -> stringResource(Res.string.settings_task_type_recurring)
    TaskTrigger.HEARTBEAT -> stringResource(Res.string.settings_task_type_heartbeat)
}

@Composable
private fun TaskTrigger.hint(): String = when (this) {
    TaskTrigger.TIME -> stringResource(Res.string.settings_task_type_hint_one_off)
    TaskTrigger.CRON -> stringResource(Res.string.settings_task_type_hint_recurring)
    TaskTrigger.HEARTBEAT -> stringResource(Res.string.settings_task_type_hint_heartbeat)
}

private fun TaskTrigger.icon(): ImageVector = when (this) {
    TaskTrigger.TIME -> Icons.Default.Event
    TaskTrigger.CRON -> Icons.Default.Repeat
    TaskTrigger.HEARTBEAT -> Icons.Default.MonitorHeart
}
