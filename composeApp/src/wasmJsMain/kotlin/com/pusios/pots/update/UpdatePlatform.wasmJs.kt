package com.pusios.pots.update

/** The web build has no filesystem and is reloaded, not installed — nothing to download. */
actual fun openUpdateFileSink(fileName: String): UpdateFileSink? = null

actual val hostArchitecture: UpdateArch = UpdateArch.X64

/** The web build is reloaded, not installed: there is no versionCode or certificate to read. */
actual fun installedVersionCode(): Long? = null

/** The web build is not a signed package. */
actual fun installedSignatureSha256(): String? = null

/** Nothing to launch: the web build has no filesystem. */
actual fun openDownloadedUpdate(fileName: String): Boolean = false
