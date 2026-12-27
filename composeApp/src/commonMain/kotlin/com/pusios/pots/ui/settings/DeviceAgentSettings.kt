// The «Device agent» card in Settings → General: the in-app entry to the agent setup screen on
// the device that is being controlled. It exists because the agent notification's action is not
// reachable everywhere — Android TV shows no notification actions at all, and Android 13+ hides
// the notification when POST_NOTIFICATIONS is denied — so without this card the owner could not
// reach the AccessibilityService switch or the MediaProjection consent on those devices.
//
// Platform-neutral on purpose: the state and the screen it opens are `expect` declarations, and
// platforms without the Android device agent answer null, which hides the card.

package com.pusios.pots.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.jetbrains.compose.resources.stringResource
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.device_agent_settings_accessibility_off
import pots.composeapp.generated.resources.device_agent_settings_accessibility_on
import pots.composeapp.generated.resources.device_agent_settings_accessibility_pending
import pots.composeapp.generated.resources.device_agent_settings_agent_running
import pots.composeapp.generated.resources.device_agent_settings_agent_stopped
import pots.composeapp.generated.resources.device_agent_settings_body
import pots.composeapp.generated.resources.device_agent_settings_open
import pots.composeapp.generated.resources.device_agent_settings_screen_off
import pots.composeapp.generated.resources.device_agent_settings_screen_on
import pots.composeapp.generated.resources.device_agent_settings_title

/** Live state of the agent on this device, as the settings card shows it. */
data class DeviceAgentSettingsSummary(
    val enrolled: Boolean,
    val running: Boolean,
    val port: Int?,
    val accessibilityEnabled: Boolean,
    val accessibilityConnected: Boolean,
    val screenCaptureActive: Boolean,
)

/** Three honest Accessibility states: the owner's switch and whether Android bound the service. */
enum class DeviceAgentAccessibilityStatus {
    Off,
    EnabledNotConnected,
    Connected,
    ;

    companion object {
        fun of(
            enabled: Boolean,
            connected: Boolean,
        ): DeviceAgentAccessibilityStatus = when {
            connected -> Connected
            enabled -> EnabledNotConnected
            else -> Off
        }
    }
}

/**
 * Reads the live agent state; null on platforms that have no Android device agent, which hides
 * the card.
 */
expect fun deviceAgentSettingsSummary(): DeviceAgentSettingsSummary?

/** Opens the agent setup screen (Accessibility + MediaProjection consents); false if unavailable. */
expect fun openDeviceAgentSetup(): Boolean

/**
 * The «Device agent» settings card: service state, the two consents only the owner can give and
 * the button that opens the setup screen. Re-reads the state every time the screen resumes, so
 * the card follows the consents the owner just gave or revoked.
 */
@Composable
internal fun DeviceAgentSettingsCard() {
    val lifecycleOwner = LocalLifecycleOwner.current
    var resumeTick by remember { mutableStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) resumeTick += 1
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val summary = remember(resumeTick) { deviceAgentSettingsSummary() } ?: return

    SettingsCard {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(Res.string.device_agent_settings_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = stringResource(Res.string.device_agent_settings_body),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                text =
                if (summary.running) {
                    stringResource(Res.string.device_agent_settings_agent_running, summary.port ?: 0)
                } else {
                    stringResource(Res.string.device_agent_settings_agent_stopped)
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            val accessibility = DeviceAgentAccessibilityStatus.of(summary.accessibilityEnabled, summary.accessibilityConnected)
            Text(
                text = stringResource(
                    when (accessibility) {
                        DeviceAgentAccessibilityStatus.Connected -> Res.string.device_agent_settings_accessibility_on
                        DeviceAgentAccessibilityStatus.EnabledNotConnected -> Res.string.device_agent_settings_accessibility_pending
                        DeviceAgentAccessibilityStatus.Off -> Res.string.device_agent_settings_accessibility_off
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = stringResource(
                    if (summary.screenCaptureActive) {
                        Res.string.device_agent_settings_screen_on
                    } else {
                        Res.string.device_agent_settings_screen_off
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            Button(onClick = { openDeviceAgentSetup() }, modifier = Modifier.fillMaxWidth()) {
                Text(text = stringResource(Res.string.device_agent_settings_open))
            }
        }
    }
}
