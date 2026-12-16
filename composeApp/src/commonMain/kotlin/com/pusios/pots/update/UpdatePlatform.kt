package com.pusios.pots.update

/**
 * A sequential writer for one file under the app files directory.
 *
 * The update is streamed to disk chunk by chunk: an APK is a quarter of a gigabyte, so it
 * must never be assembled in memory first.
 */
interface UpdateFileSink {
    /** Appends [length] bytes of [buffer]; false when the write failed. */
    fun write(buffer: ByteArray, length: Int): Boolean

    /** Flushes and closes the file; false when the last flush failed. */
    fun close(): Boolean

    /** Removes the partial file. Safe to call after [close]. */
    fun delete()

    /** Free bytes on the volume this file lives on, or -1 when the platform cannot tell. */
    fun freeSpaceBytes(): Long
}

/**
 * Opens `<app files>/updates/<fileName>` for writing, or null where Pots cannot self-update:
 * iOS installs through the App Store and the web build has no filesystem.
 */
expect fun openUpdateFileSink(fileName: String): UpdateFileSink?

/** CPU family of this device, so a Linux host never gets the tarball of another architecture. */
expect val hostArchitecture: UpdateArch

/**
 * Container preference order for [os] on this host, best first. On Linux it follows the
 * distro family (`/etc/os-release`), so an Ubuntu host gets its `.deb` first while an Arch
 * host starts with the portable AppImage.
 */
expect fun hostFormatPreference(os: UpdateOs): List<String>

/**
 * The installed build's own `versionCode`, where the platform tracks one (Android), or null.
 *
 * The update channel publishes a build number of its own; only a platform that can read the
 * installed one may compare the two — everywhere else the version name is the only scale.
 */
expect fun installedVersionCode(): Long?

/**
 * Lowercase hex SHA-256 of the certificate the installed package is signed with, or null where
 * the platform cannot tell. An update signed by another key cannot be installed over this app.
 */
expect fun installedSignatureSha256(): String?

/**
 * Hands a downloaded update to the platform installer: the APK package installer on Android,
 * the OS handler for `.dmg`/`.msi`/`.deb`/`.rpm`/`.AppImage` on desktop.
 *
 * False means nothing was launched — the UI then points the user at the saved file, since a
 * missing handler is not an error the app can fix.
 */
expect fun openDownloadedUpdate(fileName: String): Boolean
