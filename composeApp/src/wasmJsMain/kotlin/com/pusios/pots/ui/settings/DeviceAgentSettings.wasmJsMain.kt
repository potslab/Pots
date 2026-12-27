package com.pusios.pots.ui.settings

// Web has no Android device agent: the «Device agent» settings card stays hidden.

actual fun deviceAgentSettingsSummary(): DeviceAgentSettingsSummary? = null

actual fun openDeviceAgentSetup(): Boolean = false
