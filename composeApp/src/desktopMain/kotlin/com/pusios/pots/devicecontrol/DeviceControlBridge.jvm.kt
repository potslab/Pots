package com.pusios.pots.devicecontrol

import com.pusios.pots.getAppFilesDirectory
import java.io.File

actual fun createDeviceControlBridge(): DeviceControlBridge? = DesktopDeviceControlManager(File(getAppFilesDirectory(), "device-control"))
