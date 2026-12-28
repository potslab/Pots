// Settings → «Контроль устройств»: the guide, the OS picker with the LAN download link + QR code,
// and the list of devices this Pots installation controls (search, switch, capabilities, forget).
//
// The section reads and drives DeviceControlBridge; on platforms without a bridge it says so
// honestly instead of offering controls that do nothing. All interaction goes through the bridge,
// so the state itself is the bridge's registry and the local share state.

package com.pusios.pots.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pusios.pots.devicecontrol.DeviceControlBridge
import com.pusios.pots.devicecontrol.DeviceControlDeviceRow
import com.pusios.pots.devicecontrol.DeviceControlDeviceStatus
import com.pusios.pots.devicecontrol.DeviceInstallerShare
import com.pusios.pots.devicecontrol.DeviceInstallerUnavailableException
import com.pusios.pots.devicecontrol.DeviceOs
import com.pusios.pots.devicecontrol.deviceControlDeviceRow
import com.pusios.pots.devicecontrol.filterDeviceControlRows
import com.pusios.pots.ui.components.PotsSearchField
import com.pusios.pots.ui.qr.QrCode
import com.pusios.pots.ui.rememberCopyToClipboard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.device_control_agent_version
import pots.composeapp.generated.resources.device_control_clear_search
import pots.composeapp.generated.resources.device_control_copy_link
import pots.composeapp.generated.resources.device_control_details_hide
import pots.composeapp.generated.resources.device_control_details_show
import pots.composeapp.generated.resources.device_control_devices_title
import pots.composeapp.generated.resources.device_control_discover
import pots.composeapp.generated.resources.device_control_discover_failed
import pots.composeapp.generated.resources.device_control_empty
import pots.composeapp.generated.resources.device_control_fingerprint
import pots.composeapp.generated.resources.device_control_forget
import pots.composeapp.generated.resources.device_control_guide_step_1
import pots.composeapp.generated.resources.device_control_guide_step_2
import pots.composeapp.generated.resources.device_control_guide_step_3
import pots.composeapp.generated.resources.device_control_hide_qr
import pots.composeapp.generated.resources.device_control_installer_title
import pots.composeapp.generated.resources.device_control_intro
import pots.composeapp.generated.resources.device_control_link_label
import pots.composeapp.generated.resources.device_control_master_hint
import pots.composeapp.generated.resources.device_control_no_matches
import pots.composeapp.generated.resources.device_control_os_empty
import pots.composeapp.generated.resources.device_control_os_empty_hint
import pots.composeapp.generated.resources.device_control_os_hint_android
import pots.composeapp.generated.resources.device_control_os_hint_linux
import pots.composeapp.generated.resources.device_control_os_hint_windows
import pots.composeapp.generated.resources.device_control_os_label
import pots.composeapp.generated.resources.device_control_os_search
import pots.composeapp.generated.resources.device_control_os_unsupported
import pots.composeapp.generated.resources.device_control_privilege_admin
import pots.composeapp.generated.resources.device_control_privilege_root
import pots.composeapp.generated.resources.device_control_privilege_unknown
import pots.composeapp.generated.resources.device_control_privilege_user
import pots.composeapp.generated.resources.device_control_qr_description
import pots.composeapp.generated.resources.device_control_qr_unavailable
import pots.composeapp.generated.resources.device_control_search_placeholder
import pots.composeapp.generated.resources.device_control_share_expires
import pots.composeapp.generated.resources.device_control_share_failed
import pots.composeapp.generated.resources.device_control_share_os_unavailable
import pots.composeapp.generated.resources.device_control_share_starting
import pots.composeapp.generated.resources.device_control_show_qr
import pots.composeapp.generated.resources.device_control_status_disabled
import pots.composeapp.generated.resources.device_control_status_enabled
import pots.composeapp.generated.resources.device_control_status_unknown_tools
import pots.composeapp.generated.resources.device_control_title
import pots.composeapp.generated.resources.device_control_tool_count
import pots.composeapp.generated.resources.device_control_tools_none
import pots.composeapp.generated.resources.device_control_tools_title
import pots.composeapp.generated.resources.device_control_unsupported_body
import pots.composeapp.generated.resources.device_control_unsupported_title

@Composable
fun DeviceControlSettingsScreen(
    bridge: DeviceControlBridge = koinInject(),
    modifier: Modifier = Modifier,
) {
    val devices by bridge.devices.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var selectedOs by remember { mutableStateOf(DeviceOs.Windows) }
    var discovering by remember { mutableStateOf(false) }
    var discoverError by remember { mutableStateOf<String?>(null) }
    var sharing by remember { mutableStateOf(false) }
    var share by remember { mutableStateOf<DeviceInstallerShare?>(null) }
    var shareError by remember { mutableStateOf<String?>(null) }
    val unavailableForSelectedOs = stringResource(Res.string.device_control_share_os_unavailable, selectedOs.label)
    val rows = remember(devices) { devices.map { deviceControlDeviceRow(it) } }

    // Leaving the section closes the one-time LAN share, as the sharing session is bound to it.
    DisposableEffect(bridge) {
        onDispose { bridge.stopSharing() }
    }

    DeviceControlSettingsContent(
        available = bridge.available,
        rows = rows,
        query = query,
        selectedOs = selectedOs,
        discovering = discovering,
        discoverError = discoverError,
        sharing = sharing,
        share = share,
        shareError = shareError,
        onQueryChange = { query = it },
        onSelectOs = { os ->
            selectedOs = os
            if (share != null) {
                bridge.stopSharing()
                share = null
            }
            shareError = null
        },
        onDiscover = {
            if (!discovering) {
                scope.launch {
                    discovering = true
                    discoverError = null
                    try {
                        // Discovery touches sockets and may block (mDNS window, host probes): never on
                        // the Main dispatcher that Compose's rememberCoroutineScope() hands us.
                        withContext(Dispatchers.IO) { bridge.discover() }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        discoverError = e.message ?: e::class.simpleName ?: "error"
                    } finally {
                        discovering = false
                    }
                }
            }
        },
        onShare = {
            if (!sharing) {
                scope.launch {
                    sharing = true
                    shareError = null
                    // Preparing a package hashes and wraps tens of megabytes (the APK 260+ MB):
                    // disk and socket work, never on the Main dispatcher.
                    val result = withContext(Dispatchers.IO) { bridge.shareInstaller(selectedOs) }
                    result
                        .onSuccess { created ->
                            share = created
                            shareError = null
                        }.onFailure { failure ->
                            share = null
                            shareError =
                                if (failure is DeviceInstallerUnavailableException) {
                                    unavailableForSelectedOs
                                } else {
                                    failure.message ?: failure::class.simpleName ?: "error"
                                }
                        }
                    sharing = false
                }
            }
        },
        onStopShare = {
            bridge.stopSharing()
            share = null
        },
        onSetEnabled = { deviceId, enabled -> bridge.setEnabled(deviceId, enabled) },
        onForget = { deviceId -> bridge.forget(deviceId) },
        modifier = modifier,
    )
}

@Composable
internal fun DeviceControlSettingsContent(
    available: Boolean,
    rows: List<DeviceControlDeviceRow>,
    query: String,
    selectedOs: DeviceOs,
    discovering: Boolean,
    discoverError: String?,
    sharing: Boolean,
    share: DeviceInstallerShare?,
    shareError: String?,
    onQueryChange: (String) -> Unit,
    onSelectOs: (DeviceOs) -> Unit,
    onDiscover: () -> Unit,
    onShare: () -> Unit,
    onStopShare: () -> Unit,
    onSetEnabled: (String, Boolean) -> Unit,
    onForget: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // A platform without a bridge gets only the honest note: the guide and the master-toggle
        // hint describe desktop-only controls that do not exist there.
        if (!available) {
            SettingsCard {
                Text(
                    text = stringResource(Res.string.device_control_unsupported_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(Res.string.device_control_unsupported_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@Column
        }

        SettingsCard {
            Text(
                text = stringResource(Res.string.device_control_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(Res.string.device_control_intro),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            GuideStep(Res.string.device_control_guide_step_1)
            GuideStep(Res.string.device_control_guide_step_2)
            GuideStep(Res.string.device_control_guide_step_3)
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(Res.string.device_control_master_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        SettingsCard {
            Text(
                text = stringResource(Res.string.device_control_installer_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(Res.string.device_control_os_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            SettingsDropdown(
                placeholder = "",
                selectedLabel = selectedOs.label,
                selectedTrailing = "",
                searchPlaceholder = stringResource(Res.string.device_control_os_search),
                emptyTitle = stringResource(Res.string.device_control_os_empty),
                emptyHint = { stringResource(Res.string.device_control_os_empty_hint) },
                clearSearchLabel = stringResource(Res.string.device_control_clear_search),
                items = DeviceOs.selectable,
                itemKey = { it.wire },
                itemLabel = { it.label },
                selectedKey = selectedOs.wire,
                onSelect = onSelectOs,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = osHint(selectedOs),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            when {
                sharing -> {
                    Text(
                        text = stringResource(Res.string.device_control_share_starting),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                share == null -> {
                    Button(onClick = onShare, modifier = Modifier.testTag("device_control_share_button")) {
                        Text(stringResource(Res.string.device_control_show_qr))
                    }
                }

                else -> ShareCard(share = share, onStopShare = onStopShare)
            }
            if (shareError != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(Res.string.device_control_share_failed, shareError),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        SettingsCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(Res.string.device_control_devices_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = onDiscover,
                    enabled = !discovering,
                    modifier = Modifier.testTag("device_control_discover"),
                ) {
                    Text(stringResource(Res.string.device_control_discover))
                }
            }
            if (discovering) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            if (discoverError != null) {
                Text(
                    text = stringResource(Res.string.device_control_discover_failed, discoverError),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (rows.isEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(Res.string.device_control_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                PotsSearchField(
                    query = query,
                    onQueryChange = onQueryChange,
                    placeholder = stringResource(Res.string.device_control_search_placeholder),
                    clearContentDescription = stringResource(Res.string.device_control_clear_search),
                )
                val visible = filterDeviceControlRows(rows, query)
                if (visible.isEmpty()) {
                    Text(
                        text = stringResource(Res.string.device_control_no_matches),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    visible.forEach { row ->
                        DeviceRow(row = row, onSetEnabled = onSetEnabled, onForget = onForget)
                    }
                }
            }
        }
    }
}

@Composable
private fun GuideStep(resource: org.jetbrains.compose.resources.StringResource) {
    Text(
        text = stringResource(resource),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 2.dp),
    )
}

@Composable
private fun osHint(os: DeviceOs): String = stringResource(
    when (os) {
        DeviceOs.Windows -> Res.string.device_control_os_hint_windows
        DeviceOs.Linux -> Res.string.device_control_os_hint_linux
        DeviceOs.MacOS -> Res.string.device_control_os_unsupported
        DeviceOs.Android -> Res.string.device_control_os_hint_android
    },
)

@Composable
private fun ShareCard(
    share: DeviceInstallerShare,
    onStopShare: () -> Unit,
) {
    val qr = remember(share.artifactUrl) { QrCode.encode(share.artifactUrl) }
    val copy = rememberCopyToClipboard()
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(Res.string.device_control_link_label),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = share.artifactUrl,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(8.dp))
        if (qr != null) {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                QrCodeView(
                    code = qr,
                    description = stringResource(Res.string.device_control_qr_description),
                    modifier = Modifier.size(200.dp),
                )
            }
        } else {
            Text(
                text = stringResource(Res.string.device_control_qr_unavailable),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(Res.string.device_control_share_expires),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { copy(share.artifactUrl) }, modifier = Modifier.testTag("device_control_copy_link")) {
                Text(stringResource(Res.string.device_control_copy_link))
            }
            TextButton(onClick = onStopShare, modifier = Modifier.testTag("device_control_stop_share")) {
                Text(stringResource(Res.string.device_control_hide_qr))
            }
        }
    }
}

@Composable
private fun QrCodeView(
    code: QrCode,
    description: String,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.semantics { contentDescription = description }) {
        val quietZone = 4
        val cells = code.size + quietZone * 2
        val cell = size.minDimension / cells
        drawRect(Color.White, size = size)
        for (y in 0 until code.size) {
            for (x in 0 until code.size) {
                if (!code.isDark(x, y)) continue
                drawRect(
                    color = Color.Black,
                    topLeft = Offset((x + quietZone) * cell, (y + quietZone) * cell),
                    size = Size(cell + 0.5f, cell + 0.5f),
                )
            }
        }
    }
}

@Composable
private fun DeviceRow(
    row: DeviceControlDeviceRow,
    onSetEnabled: (String, Boolean) -> Unit,
    onForget: (String) -> Unit,
) {
    var expanded by remember(row.deviceId) { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = row.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = "${row.os} · ${row.address}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = privilegeLabel(row.privilege),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = statusLabel(row.status),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = stringResource(Res.string.device_control_tool_count, row.toolNames.size),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = row.status != DeviceControlDeviceStatus.Disabled,
                onCheckedChange = { enabled -> onSetEnabled(row.deviceId, enabled) },
                modifier = Modifier.testTag("device_control_device_toggle_${row.deviceId}"),
            )
        }
        TextButton(
            onClick = { expanded = !expanded },
            modifier = Modifier.testTag("device_control_details_${row.deviceId}"),
        ) {
            Text(
                stringResource(
                    if (expanded) Res.string.device_control_details_hide else Res.string.device_control_details_show,
                ),
            )
        }
        if (expanded) {
            Column(modifier = Modifier.padding(start = 8.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(Res.string.device_control_tools_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                if (row.toolNames.isEmpty()) {
                    Text(
                        text = stringResource(Res.string.device_control_tools_none),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    row.toolNames.forEach { tool ->
                        Text(
                            text = tool,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (row.agentVersion.isNotBlank()) {
                    Text(
                        text = stringResource(Res.string.device_control_agent_version, row.agentVersion),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = stringResource(Res.string.device_control_fingerprint, row.fingerprint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(
                    onClick = { onForget(row.deviceId) },
                    modifier = Modifier.testTag("device_control_forget_${row.deviceId}"),
                ) {
                    Text(stringResource(Res.string.device_control_forget))
                }
            }
        }
    }
}

@Composable
private fun privilegeLabel(privilege: String): String = stringResource(
    when (privilege.lowercase()) {
        "root" -> Res.string.device_control_privilege_root
        "admin" -> Res.string.device_control_privilege_admin
        "user" -> Res.string.device_control_privilege_user
        else -> Res.string.device_control_privilege_unknown
    },
)

@Composable
private fun statusLabel(status: DeviceControlDeviceStatus): String = stringResource(
    when (status) {
        DeviceControlDeviceStatus.Enabled -> Res.string.device_control_status_enabled
        DeviceControlDeviceStatus.Disabled -> Res.string.device_control_status_disabled
        DeviceControlDeviceStatus.ToolsUnknown -> Res.string.device_control_status_unknown_tools
    },
)
