package com.pusios.pots.devicecontrol

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.pusios.pots.shared.R
import com.pusios.pots.ui.DarkColorScheme
import com.pusios.pots.ui.LightColorScheme
import com.pusios.pots.ui.settings.DeviceAgentAccessibilityStatus

/**
 * The owner's screen on the agent device: agent status, and the two things only the owner can
 * switch on by hand — the AccessibilityService (input control) and the MediaProjection consent
 * (screen capture) — with the exact state of each.
 *
 * It exists because neither consent can be raised from the agent's background service: the
 * accessibility service is enabled in Android's system settings, and a MediaProjection dialog
 * needs an activity. The persistent agent notification opens this screen; without the consents
 * the agent still serves the read-only tools and reports `capabilities_detail` honestly.
 */
class DeviceAgentSetupActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) DarkColorScheme else LightColorScheme) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    DeviceAgentSetupScreen()
                }
            }
        }
    }
}

@Composable
private fun DeviceAgentSetupScreen() {
    val context = LocalContext.current
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var refresh by remember { mutableStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) refresh += 1
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val state = remember(refresh) { DeviceAgentSetupState.read(context) }

    Column(
        modifier =
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = context.getString(R.string.device_agent_setup_title),
            style = MaterialTheme.typography.headlineSmall,
        )
        AgentStatusSection(
            state = state,
            onToggle = { checked ->
                AndroidDeviceAgent.setEnabled(context, checked)
                if (checked) AndroidDeviceAgent.start(context) else AndroidDeviceAgent.stop(context)
                refresh += 1
            },
        )
        if (!state.enrolled) {
            Text(
                text = context.getString(R.string.device_agent_setup_not_enrolled),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        AccessibilitySection(
            state = state,
            onOpenSettings = {
                runCatching { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            },
        )
        ScreenCaptureSection(
            state = state,
            onGrant = {
                context.startActivity(Intent(context, DeviceAgentScreenConsentActivity::class.java))
                refresh += 1
            },
            onStop = {
                DeviceAgentScreenProjection.stop(context)
                refresh += 1
            },
        )
        Text(
            text = context.getString(R.string.device_agent_setup_clipboard_note),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun AgentStatusSection(
    state: DeviceAgentSetupState,
    onToggle: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = context.getString(R.string.device_agent_setup_status_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = if (state.running) {
                    val port = state.port ?: 0
                    context.getString(R.string.device_agent_setup_running, port)
                } else {
                    context.getString(R.string.device_agent_setup_not_running)
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Switch(
            checked = state.enabled,
            enabled = state.enrolled,
            onCheckedChange = onToggle,
        )
    }
    state.deviceName?.takeIf { it.isNotBlank() }?.let { name ->
        Text(
            text = context.getString(R.string.device_agent_setup_device_name, name),
            style = MaterialTheme.typography.bodySmall,
        )
    }
    state.fingerprint?.takeIf { it.isNotBlank() }?.let { fingerprint ->
        Text(
            text = context.getString(R.string.device_agent_setup_fingerprint, fingerprint.take(32)),
            style = MaterialTheme.typography.bodySmall,
        )
    }
    state.lastError?.takeIf { it.isNotBlank() }?.let { error ->
        Text(
            text = context.getString(R.string.device_agent_setup_last_error, error),
            style = MaterialTheme.typography.bodySmall,
        )
    }
    Spacer(modifier = Modifier.height(4.dp))
}

@Composable
private fun AccessibilitySection(
    state: DeviceAgentSetupState,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    Text(
        text = context.getString(R.string.device_agent_setup_accessibility_title),
        style = MaterialTheme.typography.titleMedium,
    )
    val accessibility = DeviceAgentAccessibilityStatus.of(state.accessibilityEnabled, state.accessibilityConnected)
    Text(
        text = context.getString(
            when (accessibility) {
                DeviceAgentAccessibilityStatus.Connected -> R.string.device_agent_setup_accessibility_on
                DeviceAgentAccessibilityStatus.EnabledNotConnected -> R.string.device_agent_setup_accessibility_pending
                DeviceAgentAccessibilityStatus.Off -> R.string.device_agent_setup_accessibility_off
            },
        ),
        style = MaterialTheme.typography.bodyMedium,
    )
    Text(
        text = context.getString(R.string.device_agent_setup_accessibility_body),
        style = MaterialTheme.typography.bodySmall,
    )
    Button(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
        Text(text = context.getString(R.string.device_agent_setup_accessibility_open))
    }
}

@Composable
private fun ScreenCaptureSection(
    state: DeviceAgentSetupState,
    onGrant: () -> Unit,
    onStop: () -> Unit,
) {
    val context = LocalContext.current
    Text(
        text = context.getString(R.string.device_agent_setup_screen_title),
        style = MaterialTheme.typography.titleMedium,
    )
    Text(
        text = context.getString(
            if (state.screenCaptureActive) {
                R.string.device_agent_setup_screen_on
            } else {
                R.string.device_agent_setup_screen_off
            },
        ),
        style = MaterialTheme.typography.bodyMedium,
    )
    Text(
        text = context.getString(R.string.device_agent_setup_screen_body),
        style = MaterialTheme.typography.bodySmall,
    )
    if (state.screenCaptureActive) {
        OutlinedButton(onClick = onStop, modifier = Modifier.fillMaxWidth()) {
            Text(text = context.getString(R.string.device_agent_setup_screen_stop))
        }
    } else {
        Button(onClick = onGrant, enabled = state.screenCaptureOffered, modifier = Modifier.fillMaxWidth()) {
            Text(text = context.getString(R.string.device_agent_setup_screen_grant))
        }
    }
}

/** Opens the agent setup screen (from the persistent agent notification). */
internal fun deviceAgentSetupIntent(context: Context): Intent = Intent(context, DeviceAgentSetupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
