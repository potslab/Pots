package com.pusios.pots.update

/**
 * iOS has no self-update: builds are installed through the App Store, so there is nothing
 * for the app to download and hand over.
 */
actual fun openUpdateFileSink(fileName: String): UpdateFileSink? = null

actual val hostArchitecture: UpdateArch = UpdateArch.Arm64

/** iOS builds arrive through the App Store; no per-distro preference applies. */
actual fun hostFormatPreference(os: UpdateOs): List<String> = os.formats

/** The App Store owns the installed build; there is no versionCode or certificate to read. */
actual fun installedVersionCode(): Long? = null

/** The App Store owns signing; nothing here can be compared with a channel's APK certificate. */
actual fun installedSignatureSha256(): String? = null

/** Nothing to launch: the App Store owns installation. */
actual fun openDownloadedUpdate(fileName: String): Boolean = false
