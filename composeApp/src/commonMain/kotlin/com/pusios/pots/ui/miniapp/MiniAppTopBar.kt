package com.pusios.pots.ui.miniapp

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pusios.pots.BackIcon
import com.pusios.pots.ui.handCursor
import org.jetbrains.compose.resources.stringResource
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.interactive_back_content_description
import pots.composeapp.generated.resources.mini_app_close
import pots.composeapp.generated.resources.mini_app_delete
import pots.composeapp.generated.resources.mini_app_export
import pots.composeapp.generated.resources.mini_app_more_actions
import pots.composeapp.generated.resources.mini_app_open_editor
import pots.composeapp.generated.resources.mini_app_reload
import pots.composeapp.generated.resources.mini_app_versions

/**
 * One toolbar for every mini-app: running, editing, previewing.
 *
 * Back and exit are two different actions, so they get two slots: [onBack]
 * walks the runner's screen stack and may be disabled while a request is in
 * flight, while [onExit] closes the mini-app and stays available at all times —
 * on desktop there is no system back gesture, so a disabled exit would trap the
 * user inside the editor. At the root of the stack the back button doubles as
 * exit when no separate [onExit] is given.
 *
 * The title block takes the remaining width and truncates, which is what keeps
 * the buttons from colliding on a phone: every action is a 48 dp target and the
 * text gives way.
 */
@Composable
fun MiniAppTopBar(
    title: String,
    icon: String,
    canGoBack: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    backEnabled: Boolean = true,
    onExit: (() -> Unit)? = null,
    subtitle: String? = null,
    onEdit: (() -> Unit)? = null,
    onReload: (() -> Unit)? = null,
    onHistory: (() -> Unit)? = null,
    onExport: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    var menuOpen by remember { mutableStateOf(false) }
    val actionsColor = MaterialTheme.colorScheme.onSurface

    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (canGoBack) {
            IconButton(onClick = onBack, enabled = backEnabled, modifier = Modifier.size(48.dp).handCursor()) {
                Icon(
                    BackIcon,
                    contentDescription = stringResource(Res.string.interactive_back_content_description),
                    tint = actionsColor,
                )
            }
        }
        when {
            onExit != null -> IconButton(onClick = onExit, modifier = Modifier.size(48.dp).handCursor()) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = stringResource(Res.string.mini_app_close),
                    tint = actionsColor,
                )
            }

            // No separate exit: the single leading button goes back, and at the
            // root of the stack that same button closes the app.
            !canGoBack -> IconButton(
                onClick = onBack,
                enabled = backEnabled,
                modifier = Modifier.size(48.dp).handCursor(),
            ) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = stringResource(Res.string.mini_app_close),
                    tint = actionsColor,
                )
            }
        }
        if (icon.isBlank()) {
            Icon(
                Icons.Default.Apps,
                contentDescription = null,
                tint = actionsColor,
                modifier = Modifier.size(24.dp),
            )
        } else {
            Text(text = icon, style = MaterialTheme.typography.titleLarge)
        }
        Spacer(Modifier.size(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            subtitle?.takeIf { it.isNotBlank() }?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailing()
        onEdit?.let { edit ->
            IconButton(onClick = edit, modifier = Modifier.size(48.dp).handCursor()) {
                Icon(
                    Icons.Default.Edit,
                    contentDescription = stringResource(Res.string.mini_app_open_editor),
                    tint = actionsColor,
                )
            }
        }
        onReload?.let { reload ->
            IconButton(onClick = reload, modifier = Modifier.size(48.dp).handCursor()) {
                Icon(
                    Icons.Default.Refresh,
                    contentDescription = stringResource(Res.string.mini_app_reload),
                    tint = actionsColor,
                )
            }
        }
        if (onHistory != null || onExport != null || onDelete != null) {
            Box {
                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(48.dp).handCursor()) {
                    Icon(
                        Icons.Default.MoreVert,
                        contentDescription = stringResource(Res.string.mini_app_more_actions),
                        tint = actionsColor,
                    )
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    onHistory?.let { history ->
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.mini_app_versions)) },
                            leadingIcon = { Icon(Icons.Default.History, contentDescription = null) },
                            onClick = {
                                menuOpen = false
                                history()
                            },
                        )
                    }
                    onExport?.let { export ->
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.mini_app_export)) },
                            leadingIcon = { Icon(Icons.Default.Download, contentDescription = null) },
                            onClick = {
                                menuOpen = false
                                export()
                            },
                        )
                    }
                    onDelete?.let { delete ->
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.mini_app_delete)) },
                            leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null) },
                            onClick = {
                                menuOpen = false
                                delete()
                            },
                        )
                    }
                }
            }
        }
    }
}
