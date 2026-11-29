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
import com.pusios.pots.build.SandboxHermesApi
import com.pusios.pots.build.SandboxHermesState
import com.pusios.pots.data.AgentBackend
import com.pusios.pots.data.AgentProfile
import com.pusios.pots.data.BackendAuth
import com.pusios.pots.data.BackendConnection
import com.pusios.pots.data.BackendProbeFailure
import com.pusios.pots.data.BackendProbeResult
import com.pusios.pots.data.BackendValidationError
import com.pusios.pots.data.isPlaintextOverNetwork
import com.pusios.pots.data.isSupported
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
import pots.composeapp.generated.resources.settings_agent_backend_sandbox_hermes_not_running
import pots.composeapp.generated.resources.settings_agent_backend_sandbox_install
import pots.composeapp.generated.resources.settings_agent_backend_sandbox_not_installed
import pots.composeapp.generated.resources.settings_agent_backend_sandbox_not_running
import pots.composeapp.generated.resources.settings_agent_backend_sandbox_source
import pots.composeapp.generated.resources.settings_agent_backend_sandbox_start
import pots.composeapp.generated.resources.settings_agent_backend_sandbox_use
import pots.composeapp.generated.resources.settings_agent_backend_secret
import pots.composeapp.generated.resources.settings_agent_backend_secret_hint
import pots.composeapp.generated.resources.settings_agent_backend_secret_keep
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

    /**
     * The draft with the sandbox's own Hermes filled in, when there is one and the address field
     * is still empty.
     *
     * Only an empty field is filled. A profile the owner pointed at an external Hermes — on the
     * LAN or on the internet — keeps what was typed: the suggestion is a suggestion, and an
     * address that rewrites itself under the cursor is worse than one that stays blank. Picking
     * the sandbox on purpose is the card's own "use it" button, which overwrites by design.
     */
    fun withSandboxDefaults(sandbox: SandboxHermesState): AgentBackendDraft {
        if (backend != AgentBackend.HERMES || baseUrl.isNotBlank()) return this
        val connection = (sandbox as? SandboxHermesState.Ready)?.connection ?: return this
        return copy(
            baseUrl = connection.baseUrl,
            auth = connection.auth,
            username = connection.username,
            verifyTls = connection.verifyTls,
        )
    }

    /** True for any engine this build cannot serve — the sheet must say so instead of falling back silently. */
    val unsupportedBackend: Boolean get() = !backend.isSupported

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
 * The key a save should store for [draft], or null when the profile keeps whatever it already has.
 *
 * The sandbox's address is served by the gateway Pots itself started, and the key is the one Pots
 * generated for it — the owner types nothing. Any other address is somebody else's server, whose
 * key only the owner knows, so an external Hermes is left alone.
 */
fun sandboxSecretFor(
    draft: AgentBackendDraft,
    sandbox: SandboxHermesState,
    api: SandboxHermesApi?,
): String? {
    if (draft.backend != AgentBackend.HERMES) return null
    val ready = sandbox as? SandboxHermesState.Ready ?: return null
    if (draft.connection?.baseUrl != ready.connection.baseUrl) return null
    return api?.key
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
    sandbox: SandboxHermesState,
    probe: AgentBackendProbeUiState,
    onDraftChange: (AgentBackendDraft) -> Unit,
    onCheck: () -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    diagnosticsExpanded: Boolean = false,
    onInstallSandboxHermes: () -> Unit = {},
    onStartSandboxHermes: () -> Unit = {},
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
                sandbox = sandbox,
                onDraftChange = onDraftChange,
                onInstallSandboxHermes = onInstallSandboxHermes,
                onStartSandboxHermes = onStartSandboxHermes,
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
                        BackendValidationError.INVALID_BASE_URL,
                        -> Res.string.settings_agent_backend_error_base_url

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
    sandbox: SandboxHermesState,
    onDraftChange: (AgentBackendDraft) -> Unit,
    onInstallSandboxHermes: () -> Unit,
    onStartSandboxHermes: () -> Unit,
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
        )
        // Under the field, not in its placeholder: M3 hides a placeholder while the field is empty
        // and unfocused, which is exactly the state "a key is stored" describes.
        Text(
            text = stringResource(
                if (hasStoredSecret) {
                    Res.string.settings_agent_backend_secret_keep
                } else {
                    Res.string.settings_agent_backend_secret_hint
                },
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, top = 4.dp),
        )

        if (draft.warnsAboutPlaintext) {
            Spacer(Modifier.height(8.dp))
            BackendNotice(
                text = stringResource(Res.string.settings_agent_backend_plaintext_warning),
                color = MaterialTheme.colorScheme.error,
            )
        }

        // The sandbox hosts Hermes and nothing else, so the card is Hermes-only: offering its
        // address to a Pi or OpenCode profile would suggest an engine that is not there.
        if (draft.backend == AgentBackend.HERMES) {
            SandboxHermesCard(
                sandbox = sandbox,
                onUse = { connection ->
                    onDraftChange(
                        draft.copy(
                            baseUrl = connection.baseUrl,
                            auth = connection.auth,
                            username = connection.username,
                            verifyTls = connection.verifyTls,
                        ),
                    )
                },
                onInstall = onInstallSandboxHermes,
                onStart = onStartSandboxHermes,
            )
        }
    }
}

/**
 * The sandbox's Hermes as a suggestion under the fields.
 *
 * Four answers for four states: a running Hermes offers the address Pots itself started, an agent
 * that is not installed offers the install flow, a sandbox that is down offers to start it, and an
 * installed Hermes that is not running offers the same. None of them is a connection error — the
 * owner is one tap away from each, and a "could not connect" line would send them looking for a
 * network problem that does not exist.
 */
@Composable
private fun SandboxHermesCard(
    sandbox: SandboxHermesState,
    onUse: (BackendConnection) -> Unit,
    onInstall: () -> Unit,
    onStart: () -> Unit,
) {
    when (sandbox) {
        SandboxHermesState.Unavailable -> Unit

        is SandboxHermesState.Ready -> SandboxReadyCard(sandbox.connection, onUse)

        SandboxHermesState.NotInstalled -> SandboxActionCard(
            text = stringResource(Res.string.settings_agent_backend_sandbox_not_installed),
            action = stringResource(Res.string.settings_agent_backend_sandbox_install),
            onAction = onInstall,
        )

        SandboxHermesState.SandboxNotReady -> SandboxActionCard(
            text = stringResource(Res.string.settings_agent_backend_sandbox_not_running),
            action = stringResource(Res.string.settings_agent_backend_sandbox_start),
            onAction = onStart,
        )

        SandboxHermesState.NotRunning -> SandboxActionCard(
            text = stringResource(Res.string.settings_agent_backend_sandbox_hermes_not_running),
            action = stringResource(Res.string.settings_agent_backend_sandbox_start),
            onAction = onStart,
        )
    }
}

@Composable
private fun SandboxReadyCard(connection: BackendConnection, onUse: (BackendConnection) -> Unit) {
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
                text = connection.baseUrl,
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
                onClick = { onUse(connection) },
                modifier = Modifier.heightIn(min = 48.dp).handCursor(),
            ) {
                Text(stringResource(Res.string.settings_agent_backend_sandbox_use))
            }
        }
    }
}

@Composable
private fun SandboxActionCard(text: String, action: String, onAction: () -> Unit) {
    Spacer(Modifier.height(12.dp))
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.6f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            TextButton(onClick = onAction, modifier = Modifier.heightIn(min = 48.dp).handCursor()) {
                Text(action)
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
        // The newest attempt is the same value [probe.result] already shows above; printing it here
        // too made every check look like it ran twice.
        val earlier = probe.attempts.dropLast(1)
        if (earlier.isNotEmpty()) {
            // One Text per attempt: a composable cannot be called inside map's lambda result.
            earlier.forEach { attempt ->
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
    sandbox: SandboxHermesState,
    probe: AgentBackendProbeUiState,
    onSave: (AgentBackendDraft) -> Unit,
    onCheck: (String) -> Unit,
    onDismiss: () -> Unit,
    onInstallSandboxHermes: () -> Unit,
    onStartSandboxHermes: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    // Choosing Hermes fills the sandbox's address by itself — "nothing to type" is the point of
    // the sandbox option — while an address that is already there stays untouched.
    var draft by remember(profile.id) {
        mutableStateOf(AgentBackendDraft.from(profile).withSandboxDefaults(sandbox))
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        AgentBackendSheetContent(
            draft = draft,
            hasStoredSecret = hasStoredSecret,
            sandbox = sandbox,
            probe = probe,
            onDraftChange = { draft = it.withSandboxDefaults(sandbox) },
            onCheck = {
                onSave(draft)
                onCheck(profile.id)
            },
            onSave = {
                onSave(draft)
                onDismiss()
            },
            onDismiss = onDismiss,
            onInstallSandboxHermes = onInstallSandboxHermes,
            onStartSandboxHermes = onStartSandboxHermes,
        )
    }
}
