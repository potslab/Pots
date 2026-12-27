package com.pusios.pots.devicecontrol

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Brings an enrolled, enabled agent back after a reboot. Nothing is escalated: the receiver starts
 * the same foreground service the settings toggle starts, and only when the user left the agent
 * enrolled and enabled. Without an enrolment there is nothing to restore.
 */
class DeviceAgentBootReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (!AndroidDeviceAgent.isEnrolled(context) || !AndroidDeviceAgent.isEnabled(context)) return
        runCatching { AndroidDeviceAgent.start(context) }
            .onFailure { error -> AndroidDeviceAgent.recordError(context, error.message ?: "device agent did not start after reboot") }
    }
}
