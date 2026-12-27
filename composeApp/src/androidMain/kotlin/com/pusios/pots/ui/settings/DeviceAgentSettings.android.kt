package com.pusios.pots.ui.settings

import android.content.Context
import com.pusios.pots.devicecontrol.DeviceAgentSetupState
import com.pusios.pots.devicecontrol.deviceAgentSetupIntent
import org.koin.java.KoinJavaComponent.inject

private fun deviceAgentContextOrNull(): Context? = try {
    val context: Context by inject(Context::class.java)
    context
} catch (_: Exception) {
    null
}

/** Pure mapping from the setup screen's snapshot to what the settings card shows. */
fun DeviceAgentSetupState.toDeviceAgentSettingsSummary(): DeviceAgentSettingsSummary = DeviceAgentSettingsSummary(
    enrolled = enrolled,
    running = running,
    port = port,
    accessibilityEnabled = accessibilityEnabled,
    accessibilityConnected = accessibilityConnected,
    screenCaptureActive = screenCaptureActive,
)

actual fun deviceAgentSettingsSummary(): DeviceAgentSettingsSummary? {
    val context = deviceAgentContextOrNull() ?: return null
    return DeviceAgentSetupState.read(context).toDeviceAgentSettingsSummary()
}

actual fun openDeviceAgentSetup(): Boolean {
    val context = deviceAgentContextOrNull() ?: return false
    return runCatching { context.startActivity(deviceAgentSetupIntent(context)) }.isSuccess
}
