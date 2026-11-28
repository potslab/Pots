package com.pusios.pots.update

/**
 * A desktop install is owned by the OS package (deb/rpm/AppImage/tarball): the app can read
 * neither an installed versionCode nor its own signing certificate, so both checks stay off and
 * the version name is the only scale left to compare.
 */
actual fun installedVersionCode(): Long? = null

/** Nothing on desktop signs the running build in a way this app can read. */
actual fun installedSignatureSha256(): String? = null
