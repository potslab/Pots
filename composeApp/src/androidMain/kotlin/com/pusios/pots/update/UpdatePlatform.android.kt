package com.pusios.pots.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import org.koin.java.KoinJavaComponent.inject
import java.security.MessageDigest

// Android ships a single APK; the format order is the OS default.
actual fun hostFormatPreference(os: UpdateOs): List<String> = os.formats

/** The APK's own versionCode — the number the manifest publishes for comparison. */
actual fun installedVersionCode(): Long? = try {
    val context: Context by inject(Context::class.java)
    val info = context.packageManager.getPackageInfo(context.packageName, 0)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else legacyVersionCode(info)
} catch (_: Exception) {
    null
}

/** The certificate the installed APK is signed with; null when the package manager refuses. */
actual fun installedSignatureSha256(): String? = try {
    val context: Context by inject(Context::class.java)
    val certificate = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        context.packageManager
            .getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            .signingInfo
            ?.apkContentsSigners
            ?.firstOrNull()
    } else {
        legacySignature(context)
    }
    certificate?.let { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).toHex() }
} catch (_: Exception) {
    null
}

@Suppress("DEPRECATION")
private fun legacyVersionCode(info: PackageInfo): Long = info.versionCode.toLong()

@Suppress("DEPRECATION")
private fun legacySignature(context: Context) = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures?.firstOrNull()

private fun ByteArray.toHex(): String = joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
