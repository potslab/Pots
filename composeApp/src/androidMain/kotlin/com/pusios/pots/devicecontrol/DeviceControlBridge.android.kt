package com.pusios.pots.devicecontrol

import android.content.Context
import com.pusios.pots.getAppFilesDirectory
import org.koin.java.KoinJavaComponent.inject
import java.io.File

// Android controller: the shared manager plus installer sharing from the app's own APK
// (`applicationInfo.sourceDir`) and the Linux/Windows packages bundled in the APK assets.
// Discovery uses mDNS first (best effort: Android needs a Wi-Fi multicast lock) and falls back to
// the pinned TLS address scan.
actual fun createDeviceControlBridge(): DeviceControlBridge? {
    val context: Context by inject(Context::class.java)
    return AndroidDeviceControlManager(
        directory = File(getAppFilesDirectory(), "device-control"),
        installedApk = context.applicationInfo.sourceDir?.let(::File),
        builtInArtifacts = AndroidAssetArtifactSource(context.assets),
    )
}
