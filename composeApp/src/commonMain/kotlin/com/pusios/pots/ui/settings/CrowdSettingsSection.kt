package com.pusios.pots.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.pusios.pots.crowd.CrowdSettings
import com.pusios.pots.crowd.CrowdTuningOverride
import com.pusios.pots.data.AgentProfile
import com.pusios.pots.data.AgentTuning
import com.pusios.pots.ui.PotsOutlinedTextField
import com.pusios.pots.ui.handCursor
import org.jetbrains.compose.resources.stringResource
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.settings_agent_max_iterations
import pots.composeapp.generated.resources.settings_agent_max_parallel
import pots.composeapp.generated.resources.settings_agent_repeated
import pots.composeapp.generated.resources.settings_agent_retries
import pots.composeapp.generated.resources.settings_agent_tool_rate
import pots.composeapp.generated.resources.settings_agent_value_per_minute
import pots.composeapp.generated.resources.settings_crowd
import pots.composeapp.generated.resources.settings_crowd_description
import pots.composeapp.generated.resources.settings_crowd_enable
import pots.composeapp.generated.resources.settings_crowd_limit_iterations_description
import pots.composeapp.generated.resources.settings_crowd_limit_parallel_description
import pots.composeapp.generated.resources.settings_crowd_limit_repeated_description
import pots.composeapp.generated.resources.settings_crowd_limit_retries_description
import pots.composeapp.generated.resources.settings_crowd_limit_tool_rate_description
import pots.composeapp.generated.resources.settings_crowd_limits_description
import pots.composeapp.generated.resources.settings_crowd_limits_title
import pots.composeapp.generated.resources.settings_crowd_max_concurrent
import pots.composeapp.generated.resources.settings_crowd_max_concurrent_description
import pots.composeapp.generated.resources.settings_crowd_state_collapsed
import pots.composeapp.generated.resources.settings_crowd_state_expanded
import pots.composeapp.generated.resources.settings_crowd_status_on
import pots.composeapp.generated.resources.settings_crowd_sub_prompt
import pots.composeapp.generated.resources.settings_crowd_sub_prompt_description
import pots.composeapp.generated.resources.settings_crowd_sub_prompt_reset
import pots.composeapp.generated.resources.settings_crowd_timeout
import pots.composeapp.generated.resources.settings_crowd_timeout_description
import pots.composeapp.generated.resources.settings_crowd_timeout_value
import pots.composeapp.generated.resources.settings_crowd_use_profiles
import pots.composeapp.generated.resources.settings_crowd_use_profiles_description
import pots.composeapp.generated.resources.settings_crowd_use_profiles_empty
import pots.composeapp.generated.resources.settings_crowd_warning
import pots.composeapp.generated.resources.settings_soul_save

/**
 * Настройки → Общие → «Толпа»: the experimental crowd mode, collapsed by default.
 *
 * The mode is experimental, so the screen leads with its title and a red warning and keeps the
 * switch and every knob out of sight until the header is tapped. While the mode is on, the
 * collapsed header shows an "on" marker so a closed section never hides an enabled mode.
 * The warning, the header and the whole body read their colours from the theme's error and
 * surface tokens so both the light and the dark/OLED schemes stay legible.
 *
 * [baseTuning] is the main agent's tuning; a limit shows its inherited value until the user
 * changes it here, and only the changed field is stored as an override.
 */
@Composable
internal fun CrowdSettingsSection(
    settings: CrowdSettings,
    profiles: List<AgentProfile>,
    baseTuning: AgentTuning,
    onChange: (CrowdSettings) -> Unit,
    onResetSubPrompt: () -> Unit,
) {
    // Screen-local on purpose: every entry into Settings starts collapsed, the state is never
    // written to the app settings.
    var expanded by remember { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth()) {
        CrowdSectionHeader(
            expanded = expanded,
            enabled = settings.enabled,
            onToggle = { expanded = !expanded },
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(Res.string.settings_crowd_warning),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.fillMaxWidth(),
        )
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Spacer(Modifier.height(8.dp))
                ToggleableHeadline(
                    title = stringResource(Res.string.settings_crowd_enable),
                    description = stringResource(Res.string.settings_crowd_description),
                    checked = settings.enabled,
                    onCheckedChange = { onChange(settings.copy(enabled = it)) },
                )
                if (settings.enabled) {
                    CrowdControls(
                        settings = settings,
                        profiles = profiles,
                        baseTuning = baseTuning,
                        onChange = onChange,
                        onResetSubPrompt = onResetSubPrompt,
                    )
                }
            }
        }
    }
}

/**
 * The tappable header: a 48 dp row that expands and collapses the section. It is a `Button` for
 * accessibility and announces whether the section is expanded, so a screen reader never has to
 * guess what a tap will do.
 */
@Composable
private fun CrowdSectionHeader(
    expanded: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
) {
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "crowdChevronRotation",
    )
    val stateLabel = stringResource(
        if (expanded) {
            Res.string.settings_crowd_state_expanded
        } else {
            Res.string.settings_crowd_state_collapsed
        },
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics { stateDescription = stateLabel }
            .handCursor(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(Res.string.settings_crowd),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.weight(1f),
        )
        if (enabled) {
            Text(
                text = stringResource(Res.string.settings_crowd_status_on),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 8.dp, end = 4.dp),
            )
        }
        Icon(
            imageVector = Icons.Filled.ExpandMore,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .size(24.dp)
                .graphicsLayer { rotationZ = chevronRotation },
        )
    }
}

/** Everything that only matters while the mode is on; shown only inside the expanded section. */
@Composable
private fun CrowdControls(
    settings: CrowdSettings,
    profiles: List<AgentProfile>,
    baseTuning: AgentTuning,
    onChange: (CrowdSettings) -> Unit,
    onResetSubPrompt: () -> Unit,
) {
    Spacer(Modifier.height(12.dp))
    StepperSetting(
        title = stringResource(Res.string.settings_crowd_max_concurrent),
        description = stringResource(Res.string.settings_crowd_max_concurrent_description),
        value = settings.maxConcurrent,
        range = CrowdSettings.MIN_MAX_CONCURRENT..CrowdSettings.MAX_MAX_CONCURRENT,
        onChange = { onChange(settings.copy(maxConcurrent = it)) },
    )
    StepperSetting(
        title = stringResource(Res.string.settings_crowd_timeout),
        description = stringResource(Res.string.settings_crowd_timeout_description),
        value = settings.timeoutSeconds,
        range = CrowdSettings.MIN_TIMEOUT_SECONDS..CrowdSettings.MAX_TIMEOUT_SECONDS,
        step = 30,
        valueLabel = stringResource(Res.string.settings_crowd_timeout_value, settings.timeoutSeconds),
        onChange = { onChange(settings.copy(timeoutSeconds = it)) },
    )

    val profileNames = if (profiles.isEmpty()) {
        stringResource(Res.string.settings_crowd_use_profiles_empty)
    } else {
        profiles.joinToString(", ") { it.name }
    }
    val profilesDescription = stringResource(Res.string.settings_crowd_use_profiles_description, profileNames)
    if (profiles.isEmpty()) {
        // Nothing to pick from: a switch here would promise a choice that does not exist.
        // Sub-agents fall back to the main agent's profile snapshot (spec §4 п.3).
        Text(
            text = stringResource(Res.string.settings_crowd_use_profiles),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = profilesDescription,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
    } else {
        ToggleableHeadline(
            title = stringResource(Res.string.settings_crowd_use_profiles),
            description = profilesDescription,
            checked = settings.useProfiles,
            onCheckedChange = { onChange(settings.copy(useProfiles = it)) },
        )
    }

    Spacer(Modifier.height(12.dp))
    HorizontalDivider()
    Spacer(Modifier.height(12.dp))
    CrowdSubPromptEditor(
        subPrompt = settings.subPrompt,
        onSave = { onChange(settings.copy(subPrompt = it)) },
        onReset = onResetSubPrompt,
    )

    Spacer(Modifier.height(12.dp))
    HorizontalDivider()
    Spacer(Modifier.height(12.dp))
    Text(
        text = stringResource(Res.string.settings_crowd_limits_title),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onBackground,
    )
    Text(
        text = stringResource(Res.string.settings_crowd_limits_description),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 2.dp, bottom = 4.dp),
    )
    CrowdLimits(tuning = settings.tuning, baseTuning = baseTuning, onChange = { onChange(settings.copy(tuning = it)) })
}

@Composable
private fun CrowdLimits(
    tuning: CrowdTuningOverride,
    baseTuning: AgentTuning,
    onChange: (CrowdTuningOverride) -> Unit,
) {
    val callsPerMinute = tuning.toolCallsPerMinute ?: baseTuning.toolCallsPerMinute
    StepperSetting(
        title = stringResource(Res.string.settings_agent_tool_rate),
        description = stringResource(Res.string.settings_crowd_limit_tool_rate_description),
        value = callsPerMinute,
        range = 0..600,
        step = 15,
        valueLabel = if (callsPerMinute == 0) {
            "∞"
        } else {
            stringResource(Res.string.settings_agent_value_per_minute, callsPerMinute)
        },
        onChange = { onChange(tuning.copy(toolCallsPerMinute = it)) },
    )
    StepperSetting(
        title = stringResource(Res.string.settings_agent_repeated),
        description = stringResource(Res.string.settings_crowd_limit_repeated_description),
        value = tuning.maxRepeatedToolCalls ?: baseTuning.maxRepeatedToolCalls,
        range = 2..10,
        onChange = { onChange(tuning.copy(maxRepeatedToolCalls = it)) },
    )
    StepperSetting(
        title = stringResource(Res.string.settings_agent_max_iterations),
        description = stringResource(Res.string.settings_crowd_limit_iterations_description),
        value = tuning.maxToolIterations ?: baseTuning.maxToolIterations,
        range = 1..100,
        step = 5,
        onChange = { onChange(tuning.copy(maxToolIterations = it)) },
    )
    StepperSetting(
        title = stringResource(Res.string.settings_agent_max_parallel),
        description = stringResource(Res.string.settings_crowd_limit_parallel_description),
        value = tuning.maxParallelToolCalls ?: baseTuning.maxParallelToolCalls,
        range = 1..16,
        onChange = { onChange(tuning.copy(maxParallelToolCalls = it)) },
    )
    StepperSetting(
        title = stringResource(Res.string.settings_agent_retries),
        description = stringResource(Res.string.settings_crowd_limit_retries_description),
        value = tuning.maxApiRetries ?: baseTuning.maxApiRetries,
        range = 0..5,
        onChange = { onChange(tuning.copy(maxApiRetries = it)) },
    )
}

/**
 * The shared sub-prompt: multi-line, saved by an explicit button so typing never writes settings
 * on every keystroke, with a reset to the built-in instruction next to it.
 */
@Composable
private fun CrowdSubPromptEditor(
    subPrompt: String,
    onSave: (String) -> Unit,
    onReset: () -> Unit,
) {
    var draft by remember(subPrompt) { mutableStateOf(subPrompt) }

    Text(
        text = stringResource(Res.string.settings_crowd_sub_prompt),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onBackground,
    )
    Text(
        text = stringResource(Res.string.settings_crowd_sub_prompt_description),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
    )
    PotsOutlinedTextField(
        modifier = Modifier.fillMaxWidth(),
        value = draft,
        onValueChange = { draft = it },
        minLines = 5,
        maxLines = 10,
    )
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onReset, modifier = Modifier.heightIn(min = 48.dp).handCursor()) {
            Text(stringResource(Res.string.settings_crowd_sub_prompt_reset))
        }
        Spacer(Modifier.weight(1f))
        TextButton(
            onClick = { onSave(draft) },
            enabled = draft != subPrompt,
            modifier = Modifier.heightIn(min = 48.dp).handCursor(),
        ) {
            Text(stringResource(Res.string.settings_soul_save))
        }
    }
}
