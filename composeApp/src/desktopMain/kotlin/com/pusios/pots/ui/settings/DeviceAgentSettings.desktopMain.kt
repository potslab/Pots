package com.pusios.pots.ui.settings

// The desktop app is a controller, not an Android agent device: there is no consent-gated
// agent here, so the «Device agent» settings card stays hidden.

actual fun deviceAgentSettingsSummary(): DeviceAgentSettingsSummary? = null

actual fun openDeviceAgentSetup(): Boolean = false
