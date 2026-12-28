package com.pusios.pots.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pusios.pots.crowd.CrowdTask
import com.pusios.pots.crowd.CrowdTaskStatus
import com.pusios.pots.data.AgentPersonaPresets
import com.pusios.pots.ui.handCursor
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.crowd_details_brief
import pots.composeapp.generated.resources.crowd_details_cancel
import pots.composeapp.generated.resources.crowd_details_cancel_requested
import pots.composeapp.generated.resources.crowd_details_close
import pots.composeapp.generated.resources.crowd_details_error
import pots.composeapp.generated.resources.crowd_details_no_profile
import pots.composeapp.generated.resources.crowd_details_profile
import pots.composeapp.generated.resources.crowd_details_result
import pots.composeapp.generated.resources.crowd_details_status
import pots.composeapp.generated.resources.crowd_details_time
import pots.composeapp.generated.resources.crowd_details_title
import pots.composeapp.generated.resources.crowd_result_card_title
import pots.composeapp.generated.resources.crowd_result_card_untrusted
import pots.composeapp.generated.resources.crowd_status_cancelled
import pots.composeapp.generated.resources.crowd_status_completed
import pots.composeapp.generated.resources.crowd_status_failed
import pots.composeapp.generated.resources.crowd_status_interrupted
import pots.composeapp.generated.resources.crowd_status_queued
import pots.composeapp.generated.resources.crowd_status_running
import pots.composeapp.generated.resources.crowd_status_timed_out
import pots.composeapp.generated.resources.crowd_strip_content_description

/** How long a finished sub-agent's circle stays on screen after its timer stopped. */
internal const val SUBAGENT_CIRCLE_LINGER_MS = 10_000L

/** The last part of the linger during which the circle fades out. */
internal const val SUBAGENT_CIRCLE_FADE_MS = 2_000L

/** One pulse step of a working circle; the timer's ticker follows the same period. */
internal const val SUBAGENT_PULSE_STEP_MS = 500L

/** Timer text of a circle: `мм:сс`, and `чч:мм:сс` once an hour has passed. */
internal fun formatSubagentElapsed(totalSeconds: Long): String {
    val seconds = totalSeconds.coerceAtLeast(0L)
    val hours = seconds / 3600
    val minutes = (seconds % 3600) / 60
    val rest = seconds % 60
    fun two(value: Long): String = value.toString().padStart(2, '0')
    return if (hours > 0) "${two(hours)}:${two(minutes)}:${two(rest)}" else "${two(minutes)}:${two(rest)}"
}

/**
 * The circles the strip shows at [nowMs]: every queued or running task, plus a finished one for
 * [SUBAGENT_CIRCLE_LINGER_MS] after its timer stopped. A finished task older than the linger —
 * including one restored after a restart or a rotation — is hidden instead of flashing back.
 */
internal fun subagentVisibleTasks(tasks: List<CrowdTask>, nowMs: Long): List<CrowdTask> {
    val active = tasks.filterNot { it.status.isTerminal }
        .sortedWith(compareBy({ if (it.status == CrowdTaskStatus.RUNNING) 0 else 1 }, { it.queuedAt }))
    val lingering = tasks.filter { it.status.isTerminal }
        .filter { task -> subagentLingerRemainingMs(task, nowMs) > 0L }
        .sortedByDescending { it.finishedAt ?: it.createdAt }
    return active + lingering
}

/** Milliseconds left of a finished task's linger; 0 when the circle is gone (or still active). */
internal fun subagentLingerRemainingMs(task: CrowdTask, nowMs: Long): Long {
    if (!task.status.isTerminal) return SUBAGENT_CIRCLE_LINGER_MS
    val finishedAt = task.finishedAt ?: return 0L
    return (finishedAt + SUBAGENT_CIRCLE_LINGER_MS - nowMs).coerceAtLeast(0L)
}

/** Fade of a circle: solid until the last [SUBAGENT_CIRCLE_FADE_MS] of the linger, then to zero. */
internal fun subagentCircleAlpha(task: CrowdTask, nowMs: Long): Float {
    if (!task.status.isTerminal) return 1f
    val finishedAt = task.finishedAt ?: return 0f
    val elapsed = nowMs - finishedAt
    if (elapsed <= 0L) return 1f
    if (elapsed >= SUBAGENT_CIRCLE_LINGER_MS) return 0f
    val fadeStart = SUBAGENT_CIRCLE_LINGER_MS - SUBAGENT_CIRCLE_FADE_MS
    if (elapsed <= fadeStart) return 1f
    return 1f - (elapsed - fadeStart).toFloat() / SUBAGENT_CIRCLE_FADE_MS
}

/**
 * Ring strength of a circle: a working task breathes (two steps a second, driven by the timer's
 * tick so nothing repaints the screen on its own), a queued one stays dim, a finished one solid.
 */
internal fun subagentPulseAlpha(task: CrowdTask, nowMs: Long): Float = when (task.status) {
    CrowdTaskStatus.RUNNING -> if ((nowMs / SUBAGENT_PULSE_STEP_MS) % 2L == 0L) 1f else 0.5f
    CrowdTaskStatus.QUEUED -> 0.35f
    else -> 1f
}

internal fun subagentStatusLabelRes(status: CrowdTaskStatus): StringResource = when (status) {
    CrowdTaskStatus.QUEUED -> Res.string.crowd_status_queued
    CrowdTaskStatus.RUNNING -> Res.string.crowd_status_running
    CrowdTaskStatus.COMPLETED -> Res.string.crowd_status_completed
    CrowdTaskStatus.FAILED -> Res.string.crowd_status_failed
    CrowdTaskStatus.CANCELLED -> Res.string.crowd_status_cancelled
    CrowdTaskStatus.TIMED_OUT -> Res.string.crowd_status_timed_out
    CrowdTaskStatus.INTERRUPTED -> Res.string.crowd_status_interrupted
}

/** Badge of a profile's persona inside the circle; unknown personas get the plain robot. */
internal fun subagentPersonaBadge(personaId: String?): String = when (personaId) {
    AgentPersonaPresets.RESEARCHER -> "🔎"
    AgentPersonaPresets.CREATIVE -> "🎨"
    AgentPersonaPresets.PRODUCTIVITY -> "📋"
    AgentPersonaPresets.CODER -> "🛠️"
    AgentPersonaPresets.SYSADMIN -> "🖥️"
    AgentPersonaPresets.TRADER -> "📈"
    AgentPersonaPresets.PROFESSOR -> "🎓"
    AgentPersonaPresets.LAWYER -> "⚖️"
    AgentPersonaPresets.DESIGNER -> "✏️"
    AgentPersonaPresets.MUSICIAN -> "🎵"
    AgentPersonaPresets.ARTIST -> "🖌️"
    AgentPersonaPresets.COACH -> "🏁"
    AgentPersonaPresets.MENTOR -> "🧭"
    AgentPersonaPresets.PSYCHOLOGIST -> "🧠"
    AgentPersonaPresets.COMPANION -> "💬"
    AgentPersonaPresets.PARTNER -> "🤝"
    AgentPersonaPresets.GURU -> "🧘"
    else -> "🤖"
}

/**
 * The strip of sub-agent circles that sits between the chat history and the top bar. It only
 * draws when the crowd mode is on and there is something to show: the caller passes the full
 * task list and the current wall clock, and every visibility and fade rule lives in the pure
 * functions above so the timing is checked without Compose.
 */
@Composable
internal fun SubagentStrip(
    tasks: List<CrowdTask>,
    nowMs: Long,
    onOpenTask: (CrowdTask) -> Unit,
    modifier: Modifier = Modifier,
) {
    val visible = subagentVisibleTasks(tasks, nowMs)
    if (visible.isEmpty()) return
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        visible.forEach { task ->
            SubagentCircle(task = task, nowMs = nowMs, onClick = { onOpenTask(task) })
        }
    }
}

@Composable
private fun SubagentCircle(
    task: CrowdTask,
    nowMs: Long,
    onClick: () -> Unit,
) {
    val timer = formatSubagentElapsed(task.elapsedSeconds(nowMs))
    val statusLabel = stringResource(subagentStatusLabelRes(task.status))
    val description = stringResource(Res.string.crowd_strip_content_description, task.title, statusLabel, timer)
    val colors = MaterialTheme.colorScheme
    val ring = subagentRingColor(task.status)
    val container = when (task.status) {
        CrowdTaskStatus.RUNNING -> colors.primaryContainer
        CrowdTaskStatus.QUEUED -> colors.surfaceVariant
        CrowdTaskStatus.COMPLETED -> colors.tertiaryContainer
        CrowdTaskStatus.FAILED, CrowdTaskStatus.TIMED_OUT -> colors.errorContainer
        CrowdTaskStatus.CANCELLED, CrowdTaskStatus.INTERRUPTED -> colors.surfaceVariant
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(66.dp)
            .alpha(subagentCircleAlpha(task, nowMs))
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .handCursor()
            .semantics(mergeDescendants = true) { contentDescription = description }
            .padding(vertical = 4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(container)
                .border(2.dp, ring.copy(alpha = subagentPulseAlpha(task, nowMs)), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = subagentPersonaBadge(task.profileSnapshot?.personaId),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = timer,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

/**
 * The task details behind a circle: what was asked, who runs it, how long it has been going and
 * what came back. Shown in a dialog; the content is a plain composable so the sheet can be
 * exercised headless while the dialog wrapper itself needs a window.
 */
@Composable
internal fun SubagentDetailsContent(
    task: CrowdTask,
    nowMs: Long,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
) {
    val statusLabel = stringResource(subagentStatusLabelRes(task.status))
    val profileName = task.profileSnapshot?.name ?: stringResource(Res.string.crowd_details_no_profile)
    Column(modifier = Modifier.fillMaxWidth().widthIn(max = 560.dp)) {
        Text(
            text = task.title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(8.dp))
        DetailRow(label = stringResource(Res.string.crowd_details_profile), value = profileName)
        DetailRow(label = stringResource(Res.string.crowd_details_status), value = statusLabel)
        DetailRow(
            label = stringResource(Res.string.crowd_details_time),
            value = formatSubagentElapsed(task.elapsedSeconds(nowMs)),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(Res.string.crowd_details_brief),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = task.brief,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(top = 2.dp),
        )
        val result = task.resultFull?.takeIf { it.isNotBlank() } ?: task.resultSummary?.takeIf { it.isNotBlank() }
        if (result != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(Res.string.crowd_details_result),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = result,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        val error = task.error?.takeIf { it.isNotBlank() }
        if (error != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(Res.string.crowd_details_error),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.error,
            )
            Text(
                text = error,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (!task.status.isTerminal) {
                if (task.cancelRequested) {
                    // The cancel was accepted and the dispatcher is stopping the task: a second
                    // press would change nothing, so the row reports the state instead.
                    TextButton(onClick = {}, enabled = false) {
                        Text(stringResource(Res.string.crowd_details_cancel_requested))
                    }
                } else {
                    TextButton(onClick = onCancel, modifier = Modifier.handCursor()) {
                        Text(stringResource(Res.string.crowd_details_cancel))
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onDismiss, modifier = Modifier.handCursor()) {
                Text(stringResource(Res.string.crowd_details_close))
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(96.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
internal fun SubagentDetailsDialog(
    task: CrowdTask,
    nowMs: Long,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.crowd_details_title)) },
        text = { SubagentDetailsContent(task = task, nowMs = nowMs, onCancel = onCancel, onDismiss = onDismiss) },
        // The content row already ends with its own close button: the dialog must not add a
        // second one with the same label.
        confirmButton = {},
    )
}

/** The parts of a `subagent_result` row the chat card reads back; everything else is the body. */
internal data class SubagentResultHeader(
    val taskId: String = "",
    val title: String = "",
    val status: String = "",
    val error: String? = null,
    val body: String = "",
)

/**
 * Reads the header [com.pusios.pots.crowd.CrowdResultCard.content] writes (`subagent_result`,
 * `task_id:`, `title:`, `status:`, optional `error:`, then `---` and the excerpt). The same text
 * travels to the model and to the persisted conversation, so the card derives its labels from
 * it instead of keeping a second copy of the fields.
 */
internal fun parseSubagentResult(content: String): SubagentResultHeader {
    var taskId = ""
    var title = ""
    var status = ""
    var error: String? = null
    val lines = content.lines()
    var bodyStart = lines.size
    for ((index, line) in lines.withIndex()) {
        if (line == "---") {
            bodyStart = index + 1
            break
        }
        when {
            line.startsWith("task_id: ") -> taskId = line.removePrefix("task_id: ").trim()
            line.startsWith("title: ") -> title = line.removePrefix("title: ").trim()
            line.startsWith("status: ") -> status = line.removePrefix("status: ").trim()
            line.startsWith("error: ") -> error = line.removePrefix("error: ").trim()
        }
    }
    return SubagentResultHeader(
        taskId = taskId,
        title = title,
        status = status,
        error = error,
        body = lines.drop(bodyStart).joinToString("\n").trim(),
    )
}

/**
 * A finished sub-agent's result as its own card in the chat: never a user bubble, labelled as
 * untrusted data, with the task's title and status on top and its excerpt below.
 */
@Composable
internal fun SubagentResultCard(content: String, modifier: Modifier = Modifier) {
    val header = parseSubagentResult(content)
    Card(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = "🤖", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(Res.string.crowd_result_card_title, header.title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (header.status.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.25f),
                    ) {
                        Text(
                            text = header.status,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            Text(
                text = stringResource(Res.string.crowd_result_card_untrusted),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
            if (header.body.isNotEmpty()) {
                Text(
                    text = header.body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 14,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            if (header.error != null) {
                Text(
                    text = header.error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

/** Ring colour a status asks for: working is accent, done is tertiary, a failure is error. */
@Composable
internal fun subagentRingColor(status: CrowdTaskStatus): Color = when (status) {
    CrowdTaskStatus.RUNNING -> MaterialTheme.colorScheme.primary
    CrowdTaskStatus.QUEUED -> MaterialTheme.colorScheme.outline
    CrowdTaskStatus.COMPLETED -> MaterialTheme.colorScheme.tertiary
    CrowdTaskStatus.FAILED, CrowdTaskStatus.TIMED_OUT -> MaterialTheme.colorScheme.error
    CrowdTaskStatus.CANCELLED, CrowdTaskStatus.INTERRUPTED -> MaterialTheme.colorScheme.outlineVariant
}
