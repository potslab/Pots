package com.pusios.pots.devicecontrol

import android.content.Context

/**
 * What the agent setup screen shows: the agent's own status plus the two consent-gated hooks
 * the owner has to switch on by hand (Accessibility service, MediaProjection grant).
 *
 * Every field is read from the live state — [AndroidDeviceAgent.status], the bound
 * AccessibilityService and the running capture session — so the screen never shows a consent
 * the device does not actually have.
 */
data class DeviceAgentSetupState(
    val enrolled: Boolean,
    val enabled: Boolean,
    val running: Boolean,
    val port: Int?,
    val deviceName: String?,
    val fingerprint: String?,
    val controllerId: String?,
    val privilege: String?,
    val lastError: String?,
    val accessibilityConnected: Boolean,
    val accessibilityEnabled: Boolean,
    val screenCaptureActive: Boolean,
) {
    /** Screen capture is offered only to a provisioned agent: consent without an identity is useless. */
    val screenCaptureOffered: Boolean get() = enrolled

    companion object {
        fun read(context: Context): DeviceAgentSetupState {
            val status = AndroidDeviceAgent.status(context)
            return DeviceAgentSetupState(
                enrolled = status.enrolled,
                enabled = status.enabled,
                running = status.running,
                port = status.port,
                deviceName = status.deviceName,
                fingerprint = status.fingerprint,
                controllerId = status.controllerId,
                privilege = status.privilege,
                lastError = status.lastError,
                accessibilityConnected = PotsAccessibilityService.connected,
                accessibilityEnabled = PotsAccessibilityService.isEnabledInSettings(context),
                screenCaptureActive = DeviceAgentScreenProjection.active,
            )
        }
    }
}
