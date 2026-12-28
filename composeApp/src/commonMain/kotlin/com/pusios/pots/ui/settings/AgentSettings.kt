@file:OptIn(ExperimentalMaterial3Api::class)

package com.pusios.pots.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Alignment.Companion.CenterHorizontally
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pusios.pots.LocalAppLanguageCode
import com.pusios.pots.data.AgentPersonaPresets
import com.pusios.pots.data.AgentTuning
import com.pusios.pots.data.AppSettings
import com.pusios.pots.data.MemoryEntry
import com.pusios.pots.data.ReasoningEffort
import com.pusios.pots.ui.PotsOutlinedTextField
import com.pusios.pots.ui.build.collapsePercentEscape
import com.pusios.pots.ui.components.PotsSlider
import com.pusios.pots.ui.components.SettingsListItem
import com.pusios.pots.ui.handCursor
import com.pusios.pots.ui.icons.Replay
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.default_soul
import pots.composeapp.generated.resources.settings_agent_auto_compact
import pots.composeapp.generated.resources.settings_agent_auto_compact_description
import pots.composeapp.generated.resources.settings_agent_backend
import pots.composeapp.generated.resources.settings_agent_compact_target
import pots.composeapp.generated.resources.settings_agent_compact_target_description
import pots.composeapp.generated.resources.settings_agent_compact_threshold
import pots.composeapp.generated.resources.settings_agent_compact_threshold_description
import pots.composeapp.generated.resources.settings_agent_keep_recent
import pots.composeapp.generated.resources.settings_agent_keep_recent_description
import pots.composeapp.generated.resources.settings_agent_max_iterations
import pots.composeapp.generated.resources.settings_agent_max_iterations_description
import pots.composeapp.generated.resources.settings_agent_max_parallel
import pots.composeapp.generated.resources.settings_agent_max_parallel_description
import pots.composeapp.generated.resources.settings_agent_parameters
import pots.composeapp.generated.resources.settings_agent_parameters_description
import pots.composeapp.generated.resources.settings_agent_presets
import pots.composeapp.generated.resources.settings_agent_profile_create
import pots.composeapp.generated.resources.settings_agent_profile_delete
import pots.composeapp.generated.resources.settings_agent_profile_delete_confirm
import pots.composeapp.generated.resources.settings_agent_profile_name
import pots.composeapp.generated.resources.settings_agent_profile_no_skills
import pots.composeapp.generated.resources.settings_agent_profile_rename
import pots.composeapp.generated.resources.settings_agent_profile_skills
import pots.composeapp.generated.resources.settings_agent_profiles_description
import pots.composeapp.generated.resources.settings_agent_profiles_title
import pots.composeapp.generated.resources.settings_agent_reasoning
import pots.composeapp.generated.resources.settings_agent_reasoning_auto
import pots.composeapp.generated.resources.settings_agent_reasoning_description
import pots.composeapp.generated.resources.settings_agent_reasoning_high
import pots.composeapp.generated.resources.settings_agent_reasoning_low
import pots.composeapp.generated.resources.settings_agent_reasoning_medium
import pots.composeapp.generated.resources.settings_agent_repeated
import pots.composeapp.generated.resources.settings_agent_repeated_description
import pots.composeapp.generated.resources.settings_agent_retries
import pots.composeapp.generated.resources.settings_agent_retries_description
import pots.composeapp.generated.resources.settings_agent_tool_rate
import pots.composeapp.generated.resources.settings_agent_tool_rate_description
import pots.composeapp.generated.resources.settings_agent_value_per_minute
import pots.composeapp.generated.resources.settings_agent_value_percent
import pots.composeapp.generated.resources.settings_memories
import pots.composeapp.generated.resources.settings_memories_all_title
import pots.composeapp.generated.resources.settings_memories_delete
import pots.composeapp.generated.resources.settings_memories_description
import pots.composeapp.generated.resources.settings_memories_edit_cancel
import pots.composeapp.generated.resources.settings_memories_edit_save
import pots.composeapp.generated.resources.settings_memories_edit_title
import pots.composeapp.generated.resources.settings_memories_show_all
import pots.composeapp.generated.resources.settings_soul
import pots.composeapp.generated.resources.settings_soul_description
import pots.composeapp.generated.resources.settings_soul_reset
import pots.composeapp.generated.resources.settings_soul_reset_cancel
import pots.composeapp.generated.resources.settings_soul_reset_confirm
import pots.composeapp.generated.resources.settings_soul_save
import kotlin.math.roundToInt

@Composable
internal fun AgentContent(uiState: SettingsUiState, actions: SettingsActions) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsCard {
            AgentProfilesSection(uiState = uiState, actions = actions)
        }
        StaggeredSettingsColumns(
            start = {
                SettingsCard {
                    SoulEditor(
                        profileId = uiState.activeAgentProfileId,
                        soulText = uiState.soulText,
                        onSaveSoul = actions.onSaveSoul,
                    )
                }
                SettingsCard {
                    ScheduledTaskList(
                        tasks = uiState.scheduledTasks,
                        heartbeatLog = uiState.heartbeatLog,
                        isSchedulingEnabled = uiState.isSchedulingEnabled,
                        onToggleScheduling = actions.onToggleScheduling,
                        onCancelTask = actions.onCancelTask,
                        onPauseTask = actions.onPauseTask,
                        onResumeTask = actions.onResumeTask,
                        onRunTaskNow = actions.onRunTaskNow,
                        onUpdateTask = actions.onUpdateTask,
                        onCreateTask = actions.onCreateTask,
                    )
                }
                SettingsCard {
                    MemoryList(
                        memories = uiState.memories,
                        onDeleteMemory = actions.onDeleteMemory,
                        onUpdateMemory = actions.onUpdateMemory,
                        isMemoryEnabled = uiState.isMemoryEnabled,
                        onToggleMemory = actions.onToggleMemory,
                    )
                }
            },
            end = {
                SettingsCard {
                    HeartbeatSection(
                        isHeartbeatEnabled = uiState.isHeartbeatEnabled,
                        heartbeatIntervalMinutes = uiState.heartbeatIntervalMinutes,
                        activeHoursStart = uiState.heartbeatActiveHoursStart,
                        activeHoursEnd = uiState.heartbeatActiveHoursEnd,
                        heartbeatPrompt = uiState.heartbeatPrompt,
                        heartbeatLog = uiState.heartbeatLog,
                        heartbeatServiceEntries = uiState.heartbeatServiceEntries,
                        heartbeatSelectedInstanceId = uiState.heartbeatSelectedInstanceId,
                        heartbeatFallbackInstanceId = uiState.heartbeatFallbackInstanceId,
                        isRefreshing = uiState.isRefreshingHeartbeat,
                        onToggleHeartbeat = actions.onToggleHeartbeat,
                        onChangeInterval = actions.onChangeHeartbeatInterval,
                        onChangeActiveHours = actions.onChangeHeartbeatActiveHours,
                        onSaveHeartbeatPrompt = actions.onSaveHeartbeatPrompt,
                        onChangeHeartbeatService = actions.onChangeHeartbeatService,
                        onChangeHeartbeatFallbackService = actions.onChangeHeartbeatFallbackService,
                        onRefresh = actions.onRefreshHeartbeat,
                    )
                }
                if (uiState.showEmailToggle) {
                    SettingsCard {
                        EmailSection(
                            isEmailEnabled = uiState.isEmailEnabled,
                            emailAccounts = uiState.emailAccounts,
                            pollIntervalMinutes = uiState.emailPollIntervalMinutes,
                            pendingCount = uiState.emailPendingCount,
                            syncStates = uiState.emailSyncStates,
                            refreshingAccountIds = uiState.refreshingEmailAccountIds,
                            onToggleEmail = actions.onToggleEmail,
                            onRemoveAccount = actions.onRemoveEmailAccount,
                            onChangePollInterval = actions.onChangeEmailPollInterval,
                            onRefreshAccount = actions.onRefreshEmailAccount,
                        )
                    }
                }
                if (uiState.showSmsSection) {
                    SettingsCard {
                        SmsSection(
                            isSmsEnabled = uiState.isSmsEnabled,
                            permissionGranted = uiState.smsPermissionGranted,
                            pollIntervalMinutes = uiState.smsPollIntervalMinutes,
                            pendingCount = uiState.smsPendingCount,
                            syncState = uiState.smsSyncState,
                            isRefreshing = uiState.isRefreshingSms,
                            isSmsSendEnabled = uiState.isSmsSendEnabled,
                            sendPermissionGranted = uiState.smsSendPermissionGranted,
                            onToggleSms = actions.onToggleSms,
                            onChangePollInterval = actions.onChangeSmsPollInterval,
                            onRefresh = actions.onRefreshSms,
                            onToggleSmsSend = actions.onToggleSmsSend,
                        )
                    }
                }
                if (uiState.showNotificationsSection) {
                    SettingsCard {
                        NotificationsSection(
                            isEnabled = uiState.isNotificationsEnabled,
                            accessGranted = uiState.notificationListenerAccessGranted,
                            listenerBound = uiState.notificationListenerBound,
                            pendingCount = uiState.notificationPendingCount,
                            onToggle = actions.onToggleNotifications,
                            onOpenAccessSettings = actions.onOpenNotificationListenerSettings,
                            onClearPending = actions.onClearPendingNotifications,
                        )
                    }
                }
            },
        )
        SettingsCard {
            AgentTuningSection(
                tuning = uiState.agentTuning,
                onChange = actions.onChangeAgentTuning,
            )
        }
    }
}

/** Room for the avatar, the name, the 48 dp backend badge and the 32 dp icon row. */
private val PROFILE_CARD_HEIGHT = 200.dp

@Composable
private fun AgentProfilesSection(uiState: SettingsUiState, actions: SettingsActions) {
    var showCreateDialog by remember { mutableStateOf(false) }
    var createDraft by remember { mutableStateOf("") }
    var profileToRename by remember { mutableStateOf<com.pusios.pots.data.AgentProfile?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var profileToDelete by remember { mutableStateOf<com.pusios.pots.data.AgentProfile?>(null) }
    var profileForSkills by remember { mutableStateOf<com.pusios.pots.data.AgentProfile?>(null) }
    var profileForBackend by remember { mutableStateOf<com.pusios.pots.data.AgentProfile?>(null) }

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(Res.string.settings_agent_profiles_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = stringResource(Res.string.settings_agent_profiles_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 10.dp),
        )

        val allCards = uiState.agentProfiles + null
        allCards.chunked(2).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                row.forEach { profile ->
                    Box(modifier = Modifier.weight(1f)) {
                        if (profile == null) {
                            AddProfileCard(onClick = {
                                createDraft = ""
                                showCreateDialog = true
                            })
                        } else {
                            ProfileCard(
                                profile = profile,
                                isActive = profile.id == uiState.activeAgentProfileId,
                                skills = uiState.skills,
                                onActivate = { actions.onActivateAgentProfile(profile.id) },
                                onRename = {
                                    profileToRename = profile
                                    renameDraft = profile.name
                                },
                                onSkills = { profileForSkills = profile },
                                onBackend = { profileForBackend = profile },
                                onDelete = { profileToDelete = profile },
                                canDelete = profile.id != "default" && uiState.agentProfiles.size > 1,
                            )
                        }
                    }
                }
                if (row.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }

    if (showCreateDialog) {
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text(stringResource(Res.string.settings_agent_profile_create)) },
            text = {
                PotsOutlinedTextField(
                    modifier = Modifier.fillMaxWidth(),
                    value = createDraft,
                    onValueChange = { createDraft = it.take(60) },
                    singleLine = true,
                    label = { Text(stringResource(Res.string.settings_agent_profile_name)) },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        actions.onCreateAgentProfile(createDraft)
                        showCreateDialog = false
                    },
                    enabled = createDraft.isNotBlank(),
                    modifier = Modifier.handCursor(),
                ) {
                    Text(stringResource(Res.string.settings_agent_profile_create))
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }, modifier = Modifier.handCursor()) {
                    Text(stringResource(Res.string.settings_memories_edit_cancel))
                }
            },
        )
    }

    profileToRename?.let { profile ->
        AlertDialog(
            onDismissRequest = { profileToRename = null },
            title = { Text(stringResource(Res.string.settings_agent_profile_rename)) },
            text = {
                PotsOutlinedTextField(
                    modifier = Modifier.fillMaxWidth(),
                    value = renameDraft,
                    onValueChange = { renameDraft = it.take(60) },
                    singleLine = true,
                    label = { Text(stringResource(Res.string.settings_agent_profile_name)) },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        actions.onRenameAgentProfile(profile.id, renameDraft)
                        profileToRename = null
                    },
                    enabled = renameDraft.isNotBlank() && renameDraft != profile.name,
                    modifier = Modifier.handCursor(),
                ) {
                    Text(stringResource(Res.string.settings_agent_profile_rename))
                }
            },
            dismissButton = {
                TextButton(onClick = { profileToRename = null }, modifier = Modifier.handCursor()) {
                    Text(stringResource(Res.string.settings_memories_edit_cancel))
                }
            },
        )
    }

    profileToDelete?.let { profile ->
        AlertDialog(
            onDismissRequest = { profileToDelete = null },
            title = { Text(stringResource(Res.string.settings_agent_profile_delete)) },
            text = { Text(stringResource(Res.string.settings_agent_profile_delete_confirm)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        profileToDelete = null
                        actions.onDeleteAgentProfile(profile.id)
                    },
                    modifier = Modifier.handCursor(),
                ) {
                    Text(stringResource(Res.string.settings_agent_profile_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { profileToDelete = null }, modifier = Modifier.handCursor()) {
                    Text(stringResource(Res.string.settings_soul_reset_cancel))
                }
            },
        )
    }

    profileForSkills?.let { profile ->
        AgentProfileSkillsDialog(
            profile = profile,
            skills = uiState.skills,
            onDismiss = { profileForSkills = null },
            onSave = { ids ->
                actions.onSetAgentProfileSkills(profile.id, ids)
                profileForSkills = null
            },
        )
    }

    profileForBackend?.let { profile ->
        AgentBackendSheet(
            profile = profile,
            hasStoredSecret = profile.id in uiState.agentProfilesWithBackendSecret,
            sandbox = uiState.sandboxHermes,
            probe = uiState.agentBackendProbes[profile.id] ?: AgentBackendProbeUiState(),
            onSave = actions.onSaveAgentBackend,
            onCheck = actions.onCheckAgentBackend,
            onDismiss = { profileForBackend = null },
            onInstallSandboxHermes = actions.onInstallSandboxHermes,
            onStartSandboxHermes = actions.onStartSandboxHermes,
        )
    }
}

@Composable
private fun ProfileCard(
    profile: com.pusios.pots.data.AgentProfile,
    isActive: Boolean,
    skills: ImmutableList<com.pusios.pots.skills.SkillManifest>,
    onActivate: () -> Unit,
    onRename: () -> Unit,
    onSkills: () -> Unit,
    onBackend: () -> Unit,
    onDelete: () -> Unit,
    canDelete: Boolean,
) {
    Surface(
        onClick = onActivate,
        modifier = Modifier.fillMaxWidth().height(PROFILE_CARD_HEIGHT).handCursor(),
        color = if (isActive) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.7f)
        },
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(
            1.dp,
            if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        ),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Top,
        ) {
            Spacer(Modifier.height(10.dp))
            Box(contentAlignment = Alignment.Center) {
                com.pusios.pots.ui.potsik.PotsikAvatar(
                    look = profile.potsikLook.portrait(),
                    phase = com.pusios.pots.ui.potsik.PotsikPhase.IDLE,
                    size = 58.dp,
                    modifier = Modifier.size(58.dp),
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = profile.name,
                style = MaterialTheme.typography.titleSmall,
                color = if (isActive) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            BackendBadge(backend = profile.backend, onClick = onBackend)
            Spacer(Modifier.weight(1f))
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(onClick = onRename, modifier = Modifier.size(32.dp).handCursor()) {
                    Icon(Icons.Default.Edit, contentDescription = stringResource(Res.string.settings_agent_profile_rename), modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = onSkills, modifier = Modifier.size(32.dp).handCursor()) {
                    Icon(Icons.Default.List, contentDescription = stringResource(Res.string.settings_agent_profile_skills), modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (canDelete) {
                    IconButton(onClick = onDelete, modifier = Modifier.size(32.dp).handCursor()) {
                        Icon(Icons.Default.Delete, contentDescription = stringResource(Res.string.settings_agent_profile_delete), modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                    }
                } else {
                    Spacer(Modifier.size(32.dp))
                }
            }
        }
    }
}

/**
 * The card's way into the backend sheet, and the profile's answer to "who answers my chat" at a
 * glance. 48 dp tall because it is the only tap target in the card that is not a 32 dp icon.
 */
@Composable
private fun BackendBadge(backend: com.pusios.pots.data.AgentBackend, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).handCursor(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Outlined.Dns,
                contentDescription = stringResource(Res.string.settings_agent_backend),
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = backendLabel(backend),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AddProfileCard(onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(PROFILE_CARD_HEIGHT).handCursor(),
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.45f),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                Icons.Default.Add,
                contentDescription = stringResource(Res.string.settings_agent_profile_create),
                modifier = Modifier.size(36.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(Res.string.settings_agent_profile_create),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun AgentProfileSkillsDialog(
    profile: com.pusios.pots.data.AgentProfile,
    skills: ImmutableList<com.pusios.pots.skills.SkillManifest>,
    onDismiss: () -> Unit,
    onSave: (Set<String>) -> Unit,
) {
    val initial = remember(profile.id) {
        if (profile.skillSelectionConfigured) profile.enabledSkillIds.toSet() else skills.map { it.id }.toSet()
    }
    var selected by remember(profile.id) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(profile.name) },
        text = {
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                if (skills.isEmpty()) {
                    Text(
                        text = stringResource(Res.string.settings_agent_profile_no_skills),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    skills.forEach { skill ->
                        val checked = skill.id in selected
                        Row(
                            modifier = Modifier.fillMaxWidth().handCursor(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { enabled ->
                                    val next = selected.toMutableSet()
                                    if (enabled) next += skill.id else next -= skill.id
                                    selected = next
                                },
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(skill.displayName, style = MaterialTheme.typography.bodyMedium)
                                Text(skill.id, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(selected) }, modifier = Modifier.handCursor()) {
                Text(stringResource(Res.string.settings_memories_edit_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.handCursor()) {
                Text(stringResource(Res.string.settings_soul_reset_cancel))
            }
        },
    )
}

@Composable
private fun AgentTuningSection(
    tuning: AgentTuning,
    onChange: (AgentTuning) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(Res.string.settings_agent_parameters),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = stringResource(Res.string.settings_agent_parameters_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
        )

        ToggleableHeadline(
            title = stringResource(Res.string.settings_agent_auto_compact),
            description = stringResource(Res.string.settings_agent_auto_compact_description),
            checked = tuning.autoCompact,
            onCheckedChange = { onChange(tuning.copy(autoCompact = it)) },
        )

        if (tuning.autoCompact) {
            Spacer(Modifier.height(12.dp))
            PercentTuningSlider(
                title = stringResource(Res.string.settings_agent_compact_threshold),
                description = stringResource(Res.string.settings_agent_compact_threshold_description),
                value = tuning.compactThresholdPercent,
                range = 30..95,
                onChange = { onChange(tuning.copy(compactThresholdPercent = it)) },
            )
            Spacer(Modifier.height(12.dp))
            PercentTuningSlider(
                title = stringResource(Res.string.settings_agent_compact_target),
                description = stringResource(Res.string.settings_agent_compact_target_description),
                value = tuning.compactTargetPercent.coerceAtMost(tuning.compactThresholdPercent),
                range = 10..tuning.compactThresholdPercent,
                onChange = { onChange(tuning.copy(compactTargetPercent = it)) },
            )
            Spacer(Modifier.height(8.dp))
            StepperSetting(
                title = stringResource(Res.string.settings_agent_keep_recent),
                description = stringResource(Res.string.settings_agent_keep_recent_description),
                value = tuning.compactKeepRecentTurns,
                range = 1..20,
                onChange = { onChange(tuning.copy(compactKeepRecentTurns = it)) },
            )
        }

        Spacer(Modifier.height(8.dp))
        HorizontalDivider()
        Spacer(Modifier.height(8.dp))

        StepperSetting(
            title = stringResource(Res.string.settings_agent_max_iterations),
            description = stringResource(Res.string.settings_agent_max_iterations_description),
            value = tuning.maxToolIterations,
            range = 1..100,
            step = 5,
            onChange = { onChange(tuning.copy(maxToolIterations = it)) },
        )
        StepperSetting(
            title = stringResource(Res.string.settings_agent_max_parallel),
            description = stringResource(Res.string.settings_agent_max_parallel_description),
            value = tuning.maxParallelToolCalls,
            range = 1..16,
            onChange = { onChange(tuning.copy(maxParallelToolCalls = it)) },
        )
        StepperSetting(
            title = stringResource(Res.string.settings_agent_tool_rate),
            description = stringResource(Res.string.settings_agent_tool_rate_description),
            value = tuning.toolCallsPerMinute,
            range = 0..600,
            step = 15,
            valueLabel = if (tuning.toolCallsPerMinute == 0) {
                "∞"
            } else {
                stringResource(Res.string.settings_agent_value_per_minute, tuning.toolCallsPerMinute)
            },
            onChange = { onChange(tuning.copy(toolCallsPerMinute = it)) },
        )
        StepperSetting(
            title = stringResource(Res.string.settings_agent_repeated),
            description = stringResource(Res.string.settings_agent_repeated_description),
            value = tuning.maxRepeatedToolCalls,
            range = 2..10,
            onChange = { onChange(tuning.copy(maxRepeatedToolCalls = it)) },
        )
        StepperSetting(
            title = stringResource(Res.string.settings_agent_retries),
            description = stringResource(Res.string.settings_agent_retries_description),
            value = tuning.maxApiRetries,
            range = 0..5,
            onChange = { onChange(tuning.copy(maxApiRetries = it)) },
        )

        Spacer(Modifier.height(8.dp))
        HorizontalDivider()
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(Res.string.settings_agent_reasoning),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = stringResource(Res.string.settings_agent_reasoning_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val options = listOf(
                ReasoningEffort.AUTO to stringResource(Res.string.settings_agent_reasoning_auto),
                ReasoningEffort.LOW to stringResource(Res.string.settings_agent_reasoning_low),
                ReasoningEffort.MEDIUM to stringResource(Res.string.settings_agent_reasoning_medium),
                ReasoningEffort.HIGH to stringResource(Res.string.settings_agent_reasoning_high),
            )
            options.forEach { (effort, label) ->
                FilterChip(
                    selected = tuning.reasoningEffort == effort,
                    onClick = { onChange(tuning.copy(reasoningEffort = effort)) },
                    label = { Text(label) },
                    modifier = Modifier.handCursor(),
                )
            }
        }
    }
}

@Composable
private fun PercentTuningSlider(
    title: String,
    description: String,
    value: Int,
    range: IntRange,
    onChange: (Int) -> Unit,
) {
    var sliderValue by remember(value, range) { mutableStateOf(value.toFloat()) }
    val step = 5
    val steps = (((range.last - range.first) / step) - 1).coerceAtLeast(0)

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = stringResource(Res.string.settings_agent_value_percent, value).collapsePercentEscape(),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        PotsSlider(
            value = sliderValue,
            onValueChange = { sliderValue = it },
            onValueChangeFinished = {
                val rounded = (sliderValue / step).roundToInt() * step
                onChange(rounded.coerceIn(range))
            },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            steps = steps,
        )
    }
}

@Composable
internal fun StepperSetting(
    title: String,
    description: String,
    value: Int,
    range: IntRange,
    step: Int = 1,
    valueLabel: String = value.toString(),
    onChange: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(8.dp))
        TextButton(
            onClick = { onChange((value - step).coerceAtLeast(range.first)) },
            enabled = value > range.first,
            modifier = Modifier.widthIn(min = 40.dp).handCursor(),
        ) {
            Text("−", style = MaterialTheme.typography.titleMedium)
        }
        Text(
            text = valueLabel,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(min = 48.dp),
        )
        TextButton(
            onClick = { onChange((value + step).coerceAtMost(range.last)) },
            enabled = value < range.last,
            modifier = Modifier.widthIn(min = 40.dp).handCursor(),
        ) {
            Text("+", style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun SoulEditor(
    profileId: String,
    soulText: String,
    onSaveSoul: (String) -> Unit,
) {
    val appSettings = if (LocalInspectionMode.current) null else koinInject<AppSettings>()
    var presetId by remember(profileId, appSettings) {
        mutableStateOf(appSettings?.getSoulPresetId() ?: AgentPersonaPresets.ASSISTANT)
    }
    val localizedDefault = stringResource(Res.string.default_soul)
    val displayText = soulText.ifEmpty { localizedDefault }
    var editedText by remember(displayText) { mutableStateOf(displayText) }
    val hasChanges = editedText != displayText
    val maxChars = 4000

    var showResetDialog by remember { mutableStateOf(false) }
    var presetMenuExpanded by remember { mutableStateOf(false) }

    fun selectPreset(id: String) {
        presetId = id
        appSettings?.setSoulPresetId(id)
        if (id != AgentPersonaPresets.CUSTOM) {
            val text = AgentPersonaPresets.soulText(id)
            appSettings?.setSoulText(text)
            onSaveSoul(text)
            editedText = text.ifEmpty { localizedDefault }
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(Res.string.settings_agent_presets),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = "Выберите готовый характер. «Свой» позволяет написать свой.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
        )
        ExposedDropdownMenuBox(
            expanded = presetMenuExpanded,
            onExpandedChange = { presetMenuExpanded = it },
        ) {
            OutlinedTextField(
                value = AgentPersonaPresets.presetName(presetId, LocalAppLanguageCode.current),
                onValueChange = {},
                readOnly = true,
                label = { Text(stringResource(Res.string.settings_agent_presets)) },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = presetMenuExpanded) },
                modifier = Modifier
                    .fillMaxWidth()
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                    .handCursor(),
                shape = RoundedCornerShape(14.dp),
            )
            ExposedDropdownMenu(
                expanded = presetMenuExpanded,
                onDismissRequest = { presetMenuExpanded = false },
            ) {
                AgentPersonaPresets.all.forEach { id ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(AgentPersonaPresets.presetName(id, LocalAppLanguageCode.current))
                                Text(
                                    text = AgentPersonaPresets.presetDescription(id, LocalAppLanguageCode.current),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        },
                        onClick = {
                            selectPreset(id)
                            presetMenuExpanded = false
                        },
                        modifier = Modifier.handCursor(),
                    )
                }
            }
        }
        Surface(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
        ) {
            Text(
                text = AgentPersonaPresets.presetDescription(presetId, LocalAppLanguageCode.current),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            )
        }

        if (presetId == AgentPersonaPresets.CUSTOM) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(Res.string.settings_soul),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f),
                )
                if (soulText.isNotEmpty()) {
                    IconButton(
                        onClick = { showResetDialog = true },
                        modifier = Modifier.handCursor(),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Replay,
                            contentDescription = stringResource(Res.string.settings_soul_reset),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Text(
                text = stringResource(Res.string.settings_soul_description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))

            PotsOutlinedTextField(
                modifier = Modifier.fillMaxWidth(),
                value = editedText,
                onValueChange = { if (it.length <= maxChars) editedText = it },
                minLines = 8,
                maxLines = 8,
                label = {
                    Text(
                        stringResource(Res.string.settings_soul),
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                },
            )

            Text(
                text = "${editedText.length}/$maxChars",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.End,
            )

            if (hasChanges) {
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { onSaveSoul(editedText.trim()) },
                    modifier = Modifier.align(CenterHorizontally).handCursor(),
                ) {
                    Text(stringResource(Res.string.settings_soul_save))
                }
            }
        }
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text(stringResource(Res.string.settings_soul_reset)) },
            text = { Text(stringResource(Res.string.settings_soul_reset_confirm)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showResetDialog = false
                        onSaveSoul("")
                        editedText = localizedDefault
                    },
                    modifier = Modifier.handCursor(),
                ) {
                    Text(stringResource(Res.string.settings_soul_reset))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showResetDialog = false },
                    modifier = Modifier.handCursor(),
                ) {
                    Text(stringResource(Res.string.settings_soul_reset_cancel))
                }
            },
        )
    }
}

@Composable
private fun MemoryList(
    memories: ImmutableList<MemoryEntry>,
    onDeleteMemory: (String) -> Unit,
    onUpdateMemory: (String, String) -> Unit,
    isMemoryEnabled: Boolean,
    onToggleMemory: (Boolean) -> Unit,
) {
    var showAllDialog by remember { mutableStateOf(false) }
    var editingMemory by remember { mutableStateOf<MemoryEntry?>(null) }

    val sortedMemories = remember(memories) {
        memories.sortedByDescending { it.updatedAt }.toImmutableList()
    }
    val previewMemories = remember(sortedMemories) { sortedMemories.take(5).toImmutableList() }

    Column(modifier = Modifier.fillMaxWidth()) {
        ToggleableHeadline(
            title = stringResource(Res.string.settings_memories),
            description = stringResource(Res.string.settings_memories_description),
            checked = isMemoryEnabled,
            onCheckedChange = onToggleMemory,
        )
        Spacer(Modifier.height(12.dp))

        if (isMemoryEnabled) {
            previewMemories.forEach { memory ->
                SettingsListItem(
                    title = memory.key,
                    subtitle = memory.content,
                    onDelete = { onDeleteMemory(memory.key) },
                    deleteContentDescription = stringResource(Res.string.settings_memories_delete),
                    subtitleMaxLines = 3,
                    onClick = { editingMemory = memory },
                )
                Spacer(Modifier.height(8.dp))
            }
            if (sortedMemories.size > previewMemories.size) {
                OutlinedButton(
                    onClick = { showAllDialog = true },
                    modifier = Modifier.align(CenterHorizontally).handCursor(),
                ) {
                    Text(stringResource(Res.string.settings_memories_show_all, sortedMemories.size))
                }
            }
        }
    }

    if (showAllDialog) {
        AllMemoriesSheet(
            memories = sortedMemories,
            onDismiss = { showAllDialog = false },
            onDeleteMemory = onDeleteMemory,
            onEditMemory = { editingMemory = it },
        )
    }

    editingMemory?.let { memory ->
        EditMemorySheet(
            memory = memory,
            onDismiss = { editingMemory = null },
            onSave = { newContent ->
                onUpdateMemory(memory.key, newContent)
                editingMemory = null
            },
        )
    }
}

@Composable
private fun AllMemoriesSheet(
    memories: ImmutableList<MemoryEntry>,
    onDismiss: () -> Unit,
    onDeleteMemory: (String) -> Unit,
    onEditMemory: (MemoryEntry) -> Unit,
) {
    val deleteContentDescription = stringResource(Res.string.settings_memories_delete)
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
            Text(
                text = stringResource(Res.string.settings_memories_all_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(12.dp))
            memories.forEach { memory ->
                SettingsListItem(
                    title = memory.key,
                    subtitle = memory.content,
                    onDelete = { onDeleteMemory(memory.key) },
                    deleteContentDescription = deleteContentDescription,
                    subtitleMaxLines = 3,
                    onClick = { onEditMemory(memory) },
                )
                Spacer(Modifier.height(8.dp))
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun EditMemorySheet(
    memory: MemoryEntry,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var content by remember(memory.key) { mutableStateOf(memory.content) }
    val hasChanges = content != memory.content && content.isNotBlank()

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
            Text(
                text = stringResource(Res.string.settings_memories_edit_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = memory.key,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(8.dp))
            PotsOutlinedTextField(
                modifier = Modifier.fillMaxWidth(),
                value = content,
                onValueChange = { content = it },
                minLines = 4,
                maxLines = 10,
            )
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.handCursor(),
                ) {
                    Text(stringResource(Res.string.settings_memories_edit_cancel))
                }
                Spacer(Modifier.width(8.dp))
                TextButton(
                    onClick = { onSave(content.trim()) },
                    enabled = hasChanges,
                    modifier = Modifier.handCursor(),
                ) {
                    Text(stringResource(Res.string.settings_memories_edit_save))
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}
