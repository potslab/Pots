package com.pusios.pots.devicecontrol

import com.pusios.pots.getAppFilesDirectory
import java.io.File

// Android controller: the shared JVM manager over the app's private files directory. Discovery
// uses mDNS first (best effort: Android needs a Wi-Fi multicast lock) and falls back to the
// pinned TLS address scan; installer sharing stays desktop-only in this slice.
actual fun createDeviceControlBridge(): DeviceControlBridge? = DeviceControlManager(File(getAppFilesDirectory(), "device-control"))
