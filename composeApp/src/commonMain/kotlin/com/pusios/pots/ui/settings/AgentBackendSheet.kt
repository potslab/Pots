// Backend editor for one agent profile (3.22.0): the engine choice, the connection fields of a
// non-native engine, and the secondary diagnostics. It lives in its own file because the body is
// also what the screenshot tests snapshot — plain state and callbacks, no ViewModel.
//
// Invariants the UI carries:
//  - POTS is the default and shows no extra fields: an existing profile looks exactly as before.
//  - The stored secret is never read back into the screen. The field starts empty and an empty
//    field on save means "keep the stored key", so a screenshot or a screenshot test cannot
//    contain it.
//  - A chosen backend that the app cannot serve yet says so in the UI instead of silently
//    answering from the native engine.

@file:OptIn(ExperimentalMaterial3Api::class)

package com.pusios.pots.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.pusios.pots.data.AgentBackend
import com.pusios.pots.data.AgentProfile
import com.pusios.pots.data.BackendAuth
import com.pusios.pots.data.BackendConnection
import com.pusios.pots.data.BackendProbeFailure
import com.pusios.pots.data.BackendProbeResult
import com.pusios.pots.data.BackendValidationError
import com.pusios.pots.data.isPlaintextOverNetwork
import com.pusios.pots.data.validateBackend
import com.pusios.pots.ui.PotsOutlinedTextField
import com.pusios.pots.ui.handCursor
import org.jetbrains.compose.resources.stringResource
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.settings_agent_backend
import pots.composeapp.generated.resources.settings_agent_backend_address
import pots.composeapp.generated.resources.settings_agent_backend_address_hint
import pots.composeapp.generated.resources.settings_agent_backend_auth
import pots.composeapp.generated.resources.settings_agent_backend_auth_basic
import pots.composeapp.generated.resources.settings_agent_backend_auth_bearer
import pots.composeapp.generated.resources.settings_agent_backend_check
import pots.composeapp.generated.resources.settings_agent_backend_check_ok
import pots.composeapp.generated.resources.settings_agent_backend_check_rejected
import pots.composeapp.generated.resources.settings_agent_backend_check_server
import pots.composeapp.generated.resources.settings_agent_backend_check_timeout
import pots.composeapp.generated.resources.settings_agent_backend_check_unreachable
import pots.composeapp.generated.resources.settings_agent_backend_checking
import pots.composeapp.generated.resources.settings_agent_backend_description
import pots.composeapp.generated.resources.settings_agent_backend_diagnostics
import pots.composeapp.generated.resources.settings_agent_backend_error_base_url
import pots.composeapp.generated.resources.settings_agent_backend_error_username
import pots.composeapp.generated.resources.settings_agent_backend_hermes
import pots.composeapp.generated.resources.settings_agent_backend_hermes_description
import pots.composeapp.generated.resources.settings_agent_backend_login
import pots.composeapp.generated.resources.settings_agent_backend_opencode
import pots.composeapp.generated.resources.settings_agent_backend_opencode_description
import pots.composeapp.generated.resources.settings_agent_backend_pi
import pots.composeapp.generated.resources.settings_agent_backend_pi_description
import pots.composeapp.generated.resources.settings_agent_backend_plaintext_warning
import pots.composeapp.generated.resources.settings_agent_backend_pots
import pots.composeapp.generated.resources.settings_agent_backend_pots_description
import pots.composeapp.generated.resources.settings_agent_backend_sandbox
import pots.composeapp.generated.resources.settings_agent_backend_sandbox_source
import pots.composeapp.generated.resources.settings_agent_backend_sandbox_use
import pots.composeapp.generated.resources.settings_agent_backend_secret
import pots.composeapp.generated.resources.settings_agent_backend_secret_hint
import pots.composeapp.generated.resources.settings_agent_backend_secret_keep
import pots.composeapp.generated.resources.settings_agent_backend_tls
import pots.composeapp.generated.resources.settings_agent_backend_unsupported
import pots.composeapp.generated.resources.settings_memories_edit_cancel
import pots.composeapp.generated.resources.settings_memories_edit_save

/**
 * Editable state of the sheet. [secret] starts empty on purpose: the stored key is never read back,
 * and an empty value on save means "keep it".
 */
@Immutable
data class AgentBackendDraft(
    val profileId: String,
    val backend: AgentBackend = AgentBackend.POTS,
    val baseUrl: String = "",
    val username: String = "",
    val auth: BackendAuth = BackendAuth.BEARER,
    val verifyTls: Boolean = true,
    val secret: String = "",
) {
    /** What the profile will store; null for POTS, which has nowhere to connect to. */
    val connection: BackendConnection?
        get() = if (backend == AgentBackend.POTS) {
            null
        } else {
            BackendConnection(baseUrl.trim(), username.trim(), verifyTls, auth)
        }

    val validationError: BackendValidationError? get() = validateBackend(backend, connection)

    /** Pi and OpenCode are in the model but have no adapter in 3.22.0 — the UI must say so. */
    val unsupportedBackend: Boolean get() = backend == AgentBackend.PI || backend == AgentBackend.OPENCODE

    val warnsAboutPlaintext: Boolean get() = connection?.isPlaintextOverNetwork() == true

    companion object {
        fun from(profile: AgentProfile): AgentBackendDraft = AgentBackendDraft(
            profileId = profile.id,
            backend = profile.backend,
            baseUrl = profile.connection?.baseUrl.orEmpty(),
            username = profile.connection?.username.orEmpty(),
            auth = profile.connection?.auth ?: BackendAuth.BEARER,
            verifyTls = profile.connection?.verifyTls ?: true,
        )
    }
}

/**
 * The sheet body. Public because the screenshot tests live in another module and compose this
 * directly (same reason `VaultRequestSheetContent` is public).
 *
 * [onCheck] is expected to run after the draft was saved — the check asks the address the profile
 * actually stores, not the one being typed. [diagnosticsExpanded] only seeds the collapsed block;
 * the user toggles it from there.
 */
@Composable
public fun AgentBackendSheetContent(
    draft: AgentBackendDraft,
    hasStoredSecret: Boolean,
    sandboxConnection: BackendConnection?,
    probe: AgentBackendProbeUiState,
    onDraftChange: (AgentBackendDraft) -> Unit,
    onCheck: () -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    diagnosticsExpanded: Boolean = false,
) {
    var diagnosticsOpen by rememberSaveable(draft.profileId) { mutableStateOf(diagnosticsExpanded) }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
    ) {
        Text(
            text = stringResource(Res.string.settings_agent_backend),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = stringResource(Res.string.settings_agent_backend_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
        )

        Column(modifier = Modifier.fillMaxWidth().selectableGroup()) {
            AgentBackend.entries.forEach { backend ->
                BackendOptionRow(
                    backend = backend,
                    selected = draft.backend == backend,
                    onSelect = { onDraftChange(draft.copy(backend = backend)) },
                )
            }
        }

        if (draft.backend != AgentBackend.POTS) {
            BackendConnectionFields(
                draft = draft,
                hasStoredSecret = hasStoredSecret,
                sandboxConnection = sandboxConnection,
                onDraftChange = onDraftChange,
            )
            Spacer(Modifier.height(12.dp))
            CollapsibleBlock(
                title = stringResource(Res.string.settings_agent_backend_diagnostics),
                expanded = diagnosticsOpen,
                onToggle = { diagnosticsOpen = !diagnosticsOpen },
            ) {
                BackendDiagnostics(draft = draft, probe = probe, onCheck = onCheck)
            }
        }

        draft.validationError?.let { error ->
            Text(
                text = stringResource(
                    when (error) {
                        BackendValidationError.MISSING_BASE_URL,
                        BackendValidationError.INVALID_BASE_URL -> Res.string.settings_agent_backend_error_base_url

                        BackendValidationError.MISSING_USERNAME -> Res.string.settings_agent_backend_error_username
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp).handCursor()) {
                Text(stringResource(Res.string.settings_memories_edit_cancel))
            }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = onSave,
                enabled = draft.validationError == null,
                modifier = Modifier.heightIn(min = 48.dp).handCursor(),
            ) {
                Text(stringResource(Res.string.settings_memories_edit_save))
            }
        }
    }
}

@Composable
private fun BackendConnectionFields(
    draft: AgentBackendDraft,
    hasStoredSecret: Boolean,
    sandboxConnection: BackendConnection?,
    onDraftChange: (AgentBackendDraft) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        if (draft.unsupportedBackend) {
            BackendNotice(
                text = stringResource(Res.string.settings_agent_backend_unsupported),
                color = MaterialTheme.colorScheme.tertiary,
            )
            Spacer(Modifier.height(10.dp))
        }

        PotsOutlinedTextField(
            value = draft.baseUrl,
            onValueChange = { onDraftChange(draft.copy(baseUrl = it)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stringResource(Res.string.settings_agent_backend_address)) },
            placeholder = { Text(stringResource(Res.string.settings_agent_backend_address_hint)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )

        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(Res.string.settings_agent_backend_auth),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
            FilterChip(
                selected = draft.auth == BackendAuth.BEARER,
                onClick = { onDraftChange(draft.copy(auth = BackendAuth.BEARER)) },
                label = { Text(stringResource(Res.string.settings_agent_backend_auth_bearer)) },
                modifier = Modifier.heightIn(min = 48.dp).handCursor(),
            )
            FilterChip(
                selected = draft.auth == BackendAuth.BASIC,
                onClick = { onDraftChange(draft.copy(auth = BackendAuth.BASIC)) },
                label = { Text(stringResource(Res.string.settings_agent_backend_auth_basic)) },
                modifier = Modifier.heightIn(min = 48.dp).handCursor(),
            )
        }

        if (draft.auth == BackendAuth.BASIC) {
            Spacer(Modifier.height(8.dp))
            PotsOutlinedTextField(
                value = draft.username,
                onValueChange = { onDraftChange(draft.copy(username = it)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(Res.string.settings_agent_backend_login)) },
            )
        }

        Spacer(Modifier.height(8.dp))
        PotsOutlinedTextField(
            value = draft.secret,
            onValueChange = { onDraftChange(draft.copy(secret = it)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            label = { Text(stringResource(Res.string.settings_agent_backend_secret)) },
            placeholder = {
                Text(
                    stringResource(
                        if (hasStoredSecret) {
                            Res.string.settings_agent_backend_secret_keep
                        } else {
                            Res.string.settings_agent_backend_secret_hint
                        },
                    ),
                )
            },
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable { onDraftChange(draft.copy(verifyTls = !draft.verifyTls)) }
                .handCursor(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(Res.string.settings_agent_backend_tls),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = draft.verifyTls,
                onCheckedChange = { onDraftChange(draft.copy(verifyTls = it)) },
            )
        }

        if (draft.warnsAboutPlaintext) {
            Spacer(Modifier.height(8.dp))
            BackendNotice(
                text = stringResource(Res.string.settings_agent_backend_plaintext_warning),
                color = MaterialTheme.colorScheme.error,
            )
        }

        sandboxConnection?.let { sandbox ->
            Spacer(Modifier.height(12.dp))
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.6f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = stringResource(Res.string.settings_agent_backend_sandbox),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = sandbox.baseUrl,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    Text(
                        text = stringResource(Res.string.settings_agent_backend_sandbox_source),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    // Fills the fields only on this tap: the sandbox may be down while the owner is
                    // editing, and an address that rewrites itself under the cursor is worse than a
                    // button.
                    TextButton(
                        onClick = {
                            onDraftChange(
                                draft.copy(
                                    baseUrl = sandbox.baseUrl,
                                    auth = sandbox.auth,
                                    username = sandbox.username,
                                    verifyTls = sandbox.verifyTls,
                                ),
                            )
                        },
                        modifier = Modifier.heightIn(min = 48.dp).handCursor(),
                    ) {
                        Text(stringResource(Res.string.settings_agent_backend_sandbox_use))
                    }
                }
            }
        }
    }
}

@Composable
private fun BackendDiagnostics(
    draft: AgentBackendDraft,
    probe: AgentBackendProbeUiState,
    onCheck: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Button(
            onClick = onCheck,
            enabled = draft.validationError == null && !probe.inFlight,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).handCursor(),
        ) {
            Text(
                stringResource(
                    if (probe.inFlight) {
                        Res.string.settings_agent_backend_checking
                    } else {
                        Res.string.settings_agent_backend_check
                    },
                ),
            )
        }
        probe.result?.let { result ->
            Text(
                text = probeResultText(result),
                style = MaterialTheme.typography.bodySmall,
                color = if (result is BackendProbeResult.Connected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.error
                },
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        if (probe.attempts.isNotEmpty()) {
            // One Text per attempt: a composable cannot be called inside map's lambda result.
            probe.attempts.forEach { attempt ->
                Text(
                    text = probeResultText(attempt),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun BackendOptionRow(backend: AgentBackend, selected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton)
            .handCursor(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(
                text = backendLabel(backend),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = backendDescription(backend),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun BackendNotice(text: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = color.copy(alpha = 0.12f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
internal fun backendLabel(backend: AgentBackend): String = stringResource(
    when (backend) {
        AgentBackend.POTS -> Res.string.settings_agent_backend_pots
        AgentBackend.HERMES -> Res.string.settings_agent_backend_hermes
        AgentBackend.PI -> Res.string.settings_agent_backend_pi
        AgentBackend.OPENCODE -> Res.string.settings_agent_backend_opencode
    },
)

@Composable
private fun backendDescription(backend: AgentBackend): String = stringResource(
    when (backend) {
        AgentBackend.POTS -> Res.string.settings_agent_backend_pots_description
        AgentBackend.HERMES -> Res.string.settings_agent_backend_hermes_description
        AgentBackend.PI -> Res.string.settings_agent_backend_pi_description
        AgentBackend.OPENCODE -> Res.string.settings_agent_backend_opencode_description
    },
)

@Composable
private fun probeResultText(result: BackendProbeResult): String = stringResource(
    when (result) {
        BackendProbeResult.Connected -> Res.string.settings_agent_backend_check_ok
        BackendProbeResult.Rejected -> Res.string.settings_agent_backend_check_rejected
        is BackendProbeResult.Failed -> when (result.reason) {
            BackendProbeFailure.TIMEOUT -> Res.string.settings_agent_backend_check_timeout
            BackendProbeFailure.UNREACHABLE -> Res.string.settings_agent_backend_check_unreachable
            BackendProbeFailure.SERVER -> Res.string.settings_agent_backend_check_server
        }
    },
)

/**
 * Sheet host: keeps the draft for the lifetime of one open sheet and hands it to the body. Save and
 * check both go through [onSave] first, so a check never asks an address the profile does not store.
 */
@Composable
internal fun AgentBackendSheet(
    profile: AgentProfile,
    hasStoredSecret: Boolean,
    sandboxConnection: BackendConnection?,
    probe: AgentBackendProbeUiState,
    onSave: (AgentBackendDraft) -> Unit,
    onCheck: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var draft by remember(profile.id) { mutableStateOf(AgentBackendDraft.from(profile)) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        AgentBackendSheetContent(
            draft = draft,
            hasStoredSecret = hasStoredSecret,
            sandboxConnection = sandboxConnection,
            probe = probe,
            onDraftChange = { draft = it },
            onCheck = {
                onSave(draft)
                onCheck(profile.id)
            },
            onSave = {
                onSave(draft)
                onDismiss()
            },
            onDismiss = onDismiss,
        )
    }
}
