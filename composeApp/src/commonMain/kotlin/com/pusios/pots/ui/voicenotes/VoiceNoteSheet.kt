@file:OptIn(ExperimentalMaterial3Api::class)

package com.pusios.pots.ui.voicenotes

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pusios.pots.data.ServiceEntry
import com.pusios.pots.ui.handCursor
import com.pusios.pots.voicenotes.VoiceNote
import com.pusios.pots.voicenotes.VoiceNotePlayer
import com.pusios.pots.voicenotes.VoiceNoteUiState
import com.pusios.pots.voicenotes.createVoiceNotePlayer
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.vectorResource
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.ic_play
import pots.composeapp.generated.resources.pots_voice_note_cancel
import pots.composeapp.generated.resources.pots_voice_note_delete
import pots.composeapp.generated.resources.pots_voice_note_draft_badge
import pots.composeapp.generated.resources.pots_voice_note_edit
import pots.composeapp.generated.resources.pots_voice_note_play
import pots.composeapp.generated.resources.pots_voice_note_save
import pots.composeapp.generated.resources.pots_voice_note_sync
import pots.composeapp.generated.resources.pots_voice_note_synced_badge
import pots.composeapp.generated.resources.pots_voice_note_translate
import pots.composeapp.generated.resources.pots_voice_note_translate_default_model
import pots.composeapp.generated.resources.pots_voice_note_translate_language
import pots.composeapp.generated.resources.pots_voice_note_translate_model
import pots.composeapp.generated.resources.pots_voice_notes_empty
import pots.composeapp.generated.resources.pots_voice_notes_title

/**
 * Список голосовых заметок: прослушивание пары WAV, правка текста, удаление,
 * ручной повтор синхронизации черновика с Obsidian и явный перевод с выбором
 * языка и модели. Оригинал текста при переводе всегда остаётся в заметке.
 */
@Composable
internal fun VoiceNoteSheet(
    state: VoiceNoteUiState,
    services: List<ServiceEntry>,
    onDismiss: () -> Unit,
    onEditText: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    onTranslate: (id: String, language: String, instanceId: String?, modelId: String?) -> Unit,
    onSync: (String) -> Unit,
    onPlay: (String) -> ByteArray?,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        VoiceNoteListContent(
            state = state,
            services = services,
            onEditText = onEditText,
            onDelete = onDelete,
            onTranslate = onTranslate,
            onSync = onSync,
            onPlay = onPlay,
        )
    }
}

/**
 * Содержимое листа отдельно от [ModalBottomSheet]: на desktop лист — отдельное
 * AWT-окно, поэтому рендер-тесты гоняют контент напрямую.
 */
@Composable
internal fun VoiceNoteListContent(
    state: VoiceNoteUiState,
    services: List<ServiceEntry>,
    onEditText: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    onTranslate: (id: String, language: String, instanceId: String?, modelId: String?) -> Unit,
    onSync: (String) -> Unit,
    onPlay: (String) -> ByteArray?,
    modifier: Modifier = Modifier,
) {
    val player = remember { createVoiceNotePlayer() }
    DisposableEffect(player) {
        onDispose { player.release() }
    }
    var playingId by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<VoiceNote?>(null) }
    var translating by remember { mutableStateOf<VoiceNote?>(null) }

    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = stringResource(Res.string.pots_voice_notes_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Spacer(Modifier.height(8.dp))
        if (state.notes.isEmpty()) {
            Text(
                text = stringResource(Res.string.pots_voice_notes_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
            )
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.notes, key = { it.id }) { note ->
                    VoiceNoteRow(
                        note = note,
                        isPlaying = playingId == note.id,
                        player = player,
                        onPlayToggle = {
                            val bytes = onPlay(note.id)
                            if (bytes == null) {
                                playingId = null
                            } else if (playingId == note.id) {
                                runCatching { player.pause() }
                                playingId = null
                            } else {
                                runCatching {
                                    player.load(bytes)
                                    player.play()
                                }
                                playingId = note.id
                            }
                        },
                        onEdit = { editing = note },
                        onDelete = { onDelete(note.id) },
                        onTranslate = { translating = note },
                        onSync = { onSync(note.id) },
                    )
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }

    editing?.let { note ->
        var draft by remember(note.id) { mutableStateOf(note.text) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(stringResource(Res.string.pots_voice_note_edit)) },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = { Text(stringResource(Res.string.pots_voice_note_edit)) },
                    minLines = 3,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    editing = null
                    onEditText(note.id, draft)
                }) {
                    Text(stringResource(Res.string.pots_voice_note_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { editing = null }) {
                    Text(stringResource(Res.string.pots_voice_note_cancel))
                }
            },
        )
    }

    translating?.let { note ->
        var language by remember(note.id) { mutableStateOf("") }
        var selected by remember(note.id) { mutableStateOf<ServiceEntry?>(null) }
        AlertDialog(
            onDismissRequest = { translating = null },
            title = { Text(stringResource(Res.string.pots_voice_note_translate)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = language,
                        onValueChange = { language = it },
                        label = { Text(stringResource(Res.string.pots_voice_note_translate_language)) },
                        singleLine = true,
                    )
                    Text(
                        text = stringResource(Res.string.pots_voice_note_translate_model),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    ModelChoiceRow(
                        label = stringResource(Res.string.pots_voice_note_translate_default_model),
                        selected = selected == null,
                        onSelect = { selected = null },
                    )
                    for (service in services) {
                        ModelChoiceRow(
                            label = "${service.serviceName} · ${service.modelId}",
                            selected = selected?.let { it.instanceId == service.instanceId && it.modelId == service.modelId } == true,
                            onSelect = { selected = service },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = language.isNotBlank(),
                    onClick = {
                        translating = null
                        onTranslate(note.id, language.trim(), selected?.instanceId, selected?.modelId)
                    },
                ) {
                    Text(stringResource(Res.string.pots_voice_note_translate))
                }
            },
            dismissButton = {
                TextButton(onClick = { translating = null }) {
                    Text(stringResource(Res.string.pots_voice_note_cancel))
                }
            },
        )
    }
}

@Composable
private fun ModelChoiceRow(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .handCursor()
            .clickable { onSelect() }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onSelect)
        Spacer(Modifier.width(8.dp))
        Text(text = label, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun VoiceNoteRow(
    note: VoiceNote,
    isPlaying: Boolean,
    player: VoiceNotePlayer,
    onPlayToggle: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onTranslate: () -> Unit,
    onSync: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f), shape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val badge = if (note.isDraft) {
                stringResource(Res.string.pots_voice_note_draft_badge)
            } else {
                stringResource(Res.string.pots_voice_note_synced_badge)
            }
            Text(
                text = badge,
                style = MaterialTheme.typography.labelSmall,
                color = if (note.isDraft) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.weight(1f))
            if (note.audioFileName != null && player.isSupported) {
                IconButton(onClick = onPlayToggle, modifier = Modifier.size(40.dp).handCursor()) {
                    Icon(
                        imageVector = vectorResource(Res.drawable.ic_play),
                        contentDescription = stringResource(Res.string.pots_voice_note_play),
                        tint = if (isPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            IconButton(onClick = onEdit, modifier = Modifier.size(40.dp).handCursor()) {
                Icon(
                    imageVector = Icons.Default.Edit,
                    contentDescription = stringResource(Res.string.pots_voice_note_edit),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(40.dp).handCursor()) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = stringResource(Res.string.pots_voice_note_delete),
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Text(
            text = note.text.ifBlank { "—" },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        note.translatedText?.let { translated ->
            HorizontalDivider(Modifier.padding(vertical = 6.dp))
            Text(
                text = translated,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onTranslate, modifier = Modifier.handCursor()) {
                Text(stringResource(Res.string.pots_voice_note_translate))
            }
            if (note.isDraft) {
                TextButton(onClick = onSync, modifier = Modifier.handCursor()) {
                    Text(stringResource(Res.string.pots_voice_note_sync))
                }
            }
        }
    }
}
