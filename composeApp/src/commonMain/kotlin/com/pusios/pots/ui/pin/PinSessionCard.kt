// The result card in the chat: what the session produced, and the three things
// the user can do with each item — «Добавить», «Изменить», «Пропустить».
//
// Nothing here creates anything. A tap calls [PinSessionCards], which calls the
// stored action, which is the only path to the calendar, the task list and the
// notes folder. That is why the card can be shown before any decision is taken
// and why the same object the user sees is the object that gets created.

package com.pusios.pots.ui.pin

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.List
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pusios.pots.pinsession.PinEvent
import com.pusios.pots.pinsession.PinItemDecision
import com.pusios.pots.pinsession.PinItemKind
import com.pusios.pots.pinsession.PinItemRef
import com.pusios.pots.pinsession.PinSession
import com.pusios.pots.pinsession.PinSessionCards
import com.pusios.pots.pinsession.PinSessionCardData
import com.pusios.pots.pinsession.PinSessionFormat
import com.pusios.pots.pinsession.PinSessionState
import com.pusios.pots.pinsession.PinTask
import com.pusios.pots.ui.potsAdaptiveCardBorder
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.pin_session_add
import pots.composeapp.generated.resources.pin_session_add_all
import pots.composeapp.generated.resources.pin_session_added
import pots.composeapp.generated.resources.pin_session_added_count
import pots.composeapp.generated.resources.pin_session_analysing
import pots.composeapp.generated.resources.pin_session_cancel
import pots.composeapp.generated.resources.pin_session_delete
import pots.composeapp.generated.resources.pin_session_deleted
import pots.composeapp.generated.resources.pin_session_due
import pots.composeapp.generated.resources.pin_session_edit
import pots.composeapp.generated.resources.pin_session_edit_title
import pots.composeapp.generated.resources.pin_session_edit_when
import pots.composeapp.generated.resources.pin_session_empty
import pots.composeapp.generated.resources.pin_session_events
import pots.composeapp.generated.resources.pin_session_failed
import pots.composeapp.generated.resources.pin_session_finish
import pots.composeapp.generated.resources.pin_session_fragments
import pots.composeapp.generated.resources.pin_session_missing
import pots.composeapp.generated.resources.pin_session_notes
import pots.composeapp.generated.resources.pin_session_partial
import pots.composeapp.generated.resources.pin_session_priority_high
import pots.composeapp.generated.resources.pin_session_priority_low
import pots.composeapp.generated.resources.pin_session_priority_normal
import pots.composeapp.generated.resources.pin_session_save
import pots.composeapp.generated.resources.pin_session_skip
import pots.composeapp.generated.resources.pin_session_skipped
import pots.composeapp.generated.resources.pin_session_sources
import pots.composeapp.generated.resources.pin_session_tasks
import pots.composeapp.generated.resources.pin_session_title
import pots.composeapp.generated.resources.pin_session_transcript
import pots.composeapp.generated.resources.pin_session_transcript_hide
import org.jetbrains.compose.resources.stringResource

/**
 * The card of one session, drawn where its message sits in the chat.
 *
 * The message holds only the id; everything else — the summary, the items, the
 * decisions — is read from the store, so a card restored after a restart shows
 * what the user has already decided and a card whose file is gone says so
 * instead of pretending the session was empty.
 */
@Composable
fun PinSessionCard(sessionId: String, modifier: Modifier = Modifier) {
    val cards by PinSessionCards.cards.collectAsState()
    LaunchedEffect(sessionId) { PinSessionCards.load(sessionId) }
    val data = cards[sessionId]
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .then(potsAdaptiveCardBorder()?.let { Modifier.border(it, shape) } ?: Modifier)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (data == null) {
            Text(
                text = stringResource(Res.string.pin_session_missing),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@Column
        }
        PinCardHeader(data.session)
        data.session.result?.let { result ->
            if (result.summary.isNotBlank()) {
                Text(result.summary, style = MaterialTheme.typography.bodyMedium)
            }
            val decisions = data.session.decisions
            PinSection(
                title = stringResource(Res.string.pin_session_events, result.events.size),
                items = result.events.size,
            ) {
                result.events.forEachIndexed { index, event ->
                    PinItemRow(
                        ref = PinItemRef(PinItemKind.Event, index),
                        icon = Icons.Filled.DateRange,
                        title = event.title,
                        subtitle = eventSubtitle(event),
                        decision = decisions[PinItemRef(PinItemKind.Event, index).id] ?: PinItemDecision.Pending,
                        busy = PinItemRef(PinItemKind.Event, index).id in data.busy,
                        sources = event.sourceSegments.size,
                        sessionId = sessionId,
                    )
                }
            }
            PinSection(
                title = stringResource(Res.string.pin_session_tasks, result.tasks.size),
                items = result.tasks.size,
            ) {
                result.tasks.forEachIndexed { index, task ->
                    PinItemRow(
                        ref = PinItemRef(PinItemKind.Task, index),
                        icon = Icons.Filled.CheckCircle,
                        title = task.title,
                        subtitle = taskSubtitle(task),
                        decision = decisions[PinItemRef(PinItemKind.Task, index).id] ?: PinItemDecision.Pending,
                        busy = PinItemRef(PinItemKind.Task, index).id in data.busy,
                        sources = task.sourceSegments.size,
                        sessionId = sessionId,
                    )
                }
            }
            PinSection(
                title = stringResource(Res.string.pin_session_notes, result.notes.size),
                items = result.notes.size,
            ) {
                result.notes.forEachIndexed { index, note ->
                    PinItemRow(
                        ref = PinItemRef(PinItemKind.Note, index),
                        icon = Icons.Filled.List,
                        title = note.title,
                        subtitle = note.body.take(120),
                        decision = decisions[PinItemRef(PinItemKind.Note, index).id] ?: PinItemDecision.Pending,
                        busy = PinItemRef(PinItemKind.Note, index).id in data.busy,
                        sources = note.sourceSegments.size,
                        sessionId = sessionId,
                    )
                }
            }
            if (result.isEmpty) {
                Text(
                    text = stringResource(Res.string.pin_session_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            PinCardFooter(data)
        }
        if (data.session.result == null) {
            Text(
                text = when (data.session.state) {
                    PinSessionState.Analysing -> stringResource(Res.string.pin_session_analysing)
                    PinSessionState.Failed -> stringResource(Res.string.pin_session_failed)
                    else -> stringResource(Res.string.pin_session_empty)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        data.message?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        PinTranscript(data.session)
        TextButton(onClick = { PinSessionCards.discard(sessionId) }) {
            Text(stringResource(Res.string.pin_session_delete))
        }
    }
}

@Composable
private fun PinCardHeader(session: PinSession) {
    val fragments = stringResource(Res.string.pin_session_fragments, session.segments.size)
    val clock = PinSessionFormat.clock(session.durationMs)
    Text(
        text = "${stringResource(Res.string.pin_session_title)} · $clock · $fragments",
        style = MaterialTheme.typography.titleSmall,
    )
    if (session.windowsTotal > 1 && session.windowsAnalysed < session.windowsTotal) {
        Text(
            text = stringResource(Res.string.pin_session_partial, session.windowsAnalysed, session.windowsTotal),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PinSection(title: String, items: Int, content: @Composable () -> Unit) {
    if (items == 0) return
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 4.dp),
    )
    content()
}

@Composable
private fun PinItemRow(
    ref: PinItemRef,
    icon: ImageVector,
    title: String,
    subtitle: String,
    decision: PinItemDecision,
    busy: Boolean,
    sources: Int,
    sessionId: String,
) {
    var editing by remember(ref.id) { mutableStateOf(false) }
    var draftTitle by remember(ref.id) { mutableStateOf(title) }
    var draftWhen by remember(ref.id) { mutableStateOf("") }
    val dim = decision == PinItemDecision.Skipped
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = if (dim) 0.35f else 0.6f))
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Column(modifier = Modifier.weight(1f).padding(start = 8.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textDecoration = if (dim) TextDecoration.LineThrough else null,
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = stringResource(Res.string.pin_session_sources, sources),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                )
            }
            when (decision) {
                PinItemDecision.Added -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = stringResource(Res.string.pin_session_added),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }

                PinItemDecision.Skipped -> Text(
                    text = stringResource(Res.string.pin_session_skipped),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                PinItemDecision.Pending -> Unit
            }
        }
        if (decision == PinItemDecision.Pending) {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                PinAction(
                    icon = Icons.Filled.Add,
                    label = stringResource(Res.string.pin_session_add),
                    enabled = !busy,
                    onClick = { PinSessionCards.add(sessionId, ref.id) },
                )
                if (ref.kind != PinItemKind.Note) {
                    PinAction(
                        icon = Icons.Filled.Edit,
                        label = stringResource(Res.string.pin_session_edit),
                        enabled = !busy,
                        onClick = {
                            draftTitle = title
                            draftWhen = ""
                            editing = !editing
                        },
                    )
                }
                PinAction(
                    icon = Icons.Filled.Close,
                    label = stringResource(Res.string.pin_session_skip),
                    enabled = !busy,
                    onClick = { PinSessionCards.skip(sessionId, ref.id) },
                )
            }
        }
        if (editing) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(
                    value = draftTitle,
                    onValueChange = { draftTitle = it },
                    label = { Text(stringResource(Res.string.pin_session_edit_title)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (ref.kind != PinItemKind.Note) {
                    OutlinedTextField(
                        value = draftWhen,
                        onValueChange = { draftWhen = it },
                        label = { Text(stringResource(Res.string.pin_session_edit_when)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            PinSessionCards.edit(
                                sessionId = sessionId,
                                itemId = ref.id,
                                title = draftTitle,
                                whenText = if (ref.kind == PinItemKind.Note) null else draftWhen,
                            )
                            editing = false
                        },
                    ) {
                        Text(stringResource(Res.string.pin_session_save))
                    }
                    TextButton(onClick = { editing = false }) {
                        Text(stringResource(Res.string.pin_session_cancel))
                    }
                }
            }
        }
    }
}

@Composable
private fun PinAction(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun PinCardFooter(data: PinSessionCardData) {
    val result = data.session.result ?: return
    val total = result.refs().size
    val added = data.session.decisions.values.count { it == PinItemDecision.Added }
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(
            onClick = { PinSessionCards.addAll(data.session.id) },
            enabled = PinSessionCards.BULK !in data.busy && added < total,
        ) {
            Text(stringResource(Res.string.pin_session_add_all))
        }
        Text(
            text = stringResource(Res.string.pin_session_added_count, added, total),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PinTranscript(session: PinSession) {
    var open by remember(session.id) { mutableStateOf(false) }
    TextButton(onClick = { open = !open }) {
        Text(
            stringResource(
                if (open) Res.string.pin_session_transcript_hide else Res.string.pin_session_transcript,
            ),
        )
    }
    if (open) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            session.segments.forEach { segment ->
                Text(
                    text = "${PinSessionFormat.clock(segment.startMs)}  ${segment.text}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun eventSubtitle(event: PinEvent): String {
    val whenText = PinSessionFormat.dateTime(event.startIso)
    val end = PinSessionFormat.dateTime(event.endIso)
    val place = event.location.orEmpty()
    return listOf(whenText, end.takeIf { it.isNotBlank() }?.let { "— $it" }.orEmpty(), place)
        .filter { it.isNotBlank() }
        .joinToString(" · ")
}

@Composable
private fun taskSubtitle(task: PinTask): String {
    val due = PinSessionFormat.dateTime(task.dueIso)
    val priority = stringResource(
        when (task.priority) {
            "low" -> Res.string.pin_session_priority_low
            "high" -> Res.string.pin_session_priority_high
            else -> Res.string.pin_session_priority_normal
        },
    )
    return if (due.isBlank()) priority else "${stringResource(Res.string.pin_session_due, due)} · $priority"
}
