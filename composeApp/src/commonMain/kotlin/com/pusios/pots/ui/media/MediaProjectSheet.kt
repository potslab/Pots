package com.pusios.pots.ui.media

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.pusios.pots.media.MediaProjectMeta
import com.pusios.pots.ui.handCursor
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * The confirmation dialogs the project sheet raises (plan W7, §7 inv. 1): they
 * are short-lived confirmations, not overlay-stack frames. One owner —
 * `MediaStudioScreenFull` holds the state and renders the dialog.
 */
sealed interface ProjectDialog {
    data class Rename(val id: String, val currentName: String) : ProjectDialog
    data class Delete(val id: String, val name: String) : ProjectDialog
    data object ConfirmNew : ProjectDialog
}

/**
 * The project sheet (spec §12): save a copy of the current state, open a named
 * project, duplicate/rename/delete, export/import `.potsproj`. Every stored
 * project is local — no cloud sync in v1.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MediaProjectSheet(
    projects: List<MediaProjectMeta>,
    activeProjectId: String,
    projectCovers: Map<String, String>,
    onSaveCopy: () -> Unit,
    onNewProject: () -> Unit,
    onImport: () -> Unit,
    onOpen: (String) -> Unit,
    onExport: (String) -> Unit,
    onDuplicate: (String) -> Unit,
    onRename: (MediaProjectMeta) -> Unit,
    onDelete: (MediaProjectMeta) -> Unit,
    onExportCurrent: () -> Unit,
    onDismiss: () -> Unit,
    isFileOpRunning: Boolean = false,
    onTextFieldFocusChanged: (Boolean) -> Unit = {},
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = true, shouldDismissOnClickOutside = true),
    ) {
        MediaProjectSheetContent(
            projects = projects,
            activeProjectId = activeProjectId,
            projectCovers = projectCovers,
            onSaveCopy = onSaveCopy,
            onNewProject = onNewProject,
            onImport = onImport,
            onOpen = onOpen,
            onExport = onExport,
            onDuplicate = onDuplicate,
            onRename = onRename,
            onDelete = onDelete,
            onExportCurrent = onExportCurrent,
            onDismiss = onDismiss,
            isFileOpRunning = isFileOpRunning,
            onTextFieldFocusChanged = onTextFieldFocusChanged,
            modifier = Modifier.fillMaxHeight(0.85f).navigationBarsPadding().overlayEscape(onDismiss),
        )
    }
}

/** The sheet's content, separable from the sheet so layout tests can host it in a sized box (W9). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MediaProjectSheetContent(
    projects: List<MediaProjectMeta>,
    activeProjectId: String,
    projectCovers: Map<String, String>,
    onSaveCopy: () -> Unit,
    onNewProject: () -> Unit,
    onImport: () -> Unit,
    onOpen: (String) -> Unit,
    onExport: (String) -> Unit,
    onDuplicate: (String) -> Unit,
    onRename: (MediaProjectMeta) -> Unit,
    onDelete: (MediaProjectMeta) -> Unit,
    onExportCurrent: () -> Unit,
    onDismiss: () -> Unit,
    isFileOpRunning: Boolean = false,
    onTextFieldFocusChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .semantics { paneTitle = "Проекты" },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Проекты",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            // «+» saves the current project and clears the canvas (owner, spec §12).
            IconButton(onClick = onNewProject, modifier = Modifier.size(44.dp).handCursor()) {
                Icon(Icons.Filled.Add, contentDescription = "Новый проект")
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(44.dp).handCursor()) {
                Icon(Icons.Filled.Close, contentDescription = "Закрыть")
            }
        }
        Spacer(Modifier.size(8.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = onSaveCopy,
                enabled = !isFileOpRunning,
                modifier = Modifier.heightIn(min = 44.dp).handCursor(),
            ) { Text("Сохранить копию") }
            OutlinedButton(
                onClick = onExportCurrent,
                enabled = !isFileOpRunning,
                modifier = Modifier.heightIn(min = 44.dp).handCursor(),
            ) { Text("Экспорт .potsproj") }
            OutlinedButton(
                onClick = onImport,
                enabled = !isFileOpRunning,
                modifier = Modifier.heightIn(min = 44.dp).handCursor(),
            ) { Text("Импорт") }
        }
        Spacer(Modifier.size(12.dp))
        if (projects.isEmpty()) {
            Text(
                "Сохранённых проектов пока нет. Изменения на канвасе сохраняются автоматически.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f, fill = false),
            )
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(projects, key = { it.id }) { project ->
                    ProjectRow(
                        project = project,
                        isActive = project.id == activeProjectId,
                        coverPath = projectCovers[project.id],
                        isFileOpRunning = isFileOpRunning,
                        onOpen = { onOpen(project.id) },
                        onExport = { onExport(project.id) },
                        onDuplicate = { onDuplicate(project.id) },
                        onRename = { onRename(project) },
                        onDelete = { onDelete(project) },
                    )
                }
            }
        }
        Spacer(Modifier.size(8.dp))
        Text(
            "Автосохранение включено: канвас, дорожки и параметры пишутся в открытый проект автоматически.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp),
        )
    }
}

@Composable
private fun ProjectRow(
    project: MediaProjectMeta,
    isActive: Boolean,
    coverPath: String?,
    isFileOpRunning: Boolean,
    onOpen: () -> Unit,
    onExport: () -> Unit,
    onDuplicate: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (isActive) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onOpen)
            .handCursor()
            .semantics {
                contentDescription = "Проект ${project.name}" + if (isActive) ", открыт" else ""
                role = Role.Button
            },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 48 dp thumbnail: the first image/video of the project, or a placeholder.
            Box(
                modifier = Modifier.size(48.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (coverPath != null) {
                    AsyncImage(
                        model = rememberImageModel(coverPath),
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Icon(
                        Icons.Filled.Image,
                        contentDescription = "Нет миниатюры",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            Spacer(Modifier.size(8.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        project.name,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (isActive) {
                        Spacer(Modifier.size(6.dp))
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.primary,
                        ) {
                            Text(
                                "Открыт",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                Text(
                    "${project.elementCount} эл. · ${formatProjectDate(project.updatedAtMs)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            Box {
                IconButton(
                    onClick = { menuOpen = true },
                    enabled = !isFileOpRunning,
                    modifier = Modifier.size(44.dp).handCursor(),
                ) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "Действия с проектом")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    ProjectMenuItem("Дублировать") {
                        menuOpen = false
                        onDuplicate()
                    }
                    ProjectMenuItem("Переименовать", Icons.Filled.Edit) {
                        menuOpen = false
                        onRename()
                    }
                    ProjectMenuItem("Экспортировать", MediaProjectSaveIcon) {
                        menuOpen = false
                        onExport()
                    }
                    ProjectMenuItem("Удалить", Icons.Filled.Delete) {
                        menuOpen = false
                        onDelete()
                    }
                }
            }
        }
    }
}

@Composable
private fun ProjectMenuItem(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label) },
        leadingIcon = icon?.let { vector -> { Icon(vector, contentDescription = null) } },
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp).handCursor(),
    )
}

private fun formatProjectDate(epochMs: Long): String {
    val date = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(TimeZone.currentSystemDefault())
    val day = date.dayOfMonth.toString().padStart(2, '0')
    val month = date.monthNumber.toString().padStart(2, '0')
    val hour = date.hour.toString().padStart(2, '0')
    val minute = date.minute.toString().padStart(2, '0')
    return "$day.$month $hour:$minute"
}
