package com.pusios.pots.devicecontrol

// Android's controller side arrives with the Android agent card; until then the section shows
// no devices and the device tools stay out of the agent's set.
actual fun createDeviceControlBridge(): DeviceControlBridge? = null
