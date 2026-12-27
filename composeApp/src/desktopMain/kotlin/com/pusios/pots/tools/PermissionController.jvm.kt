package com.pusios.pots.tools

import androidx.compose.runtime.Composable

internal actual fun platformHasPermission(permission: AppPermission): Boolean = when (permission) {
    // Desktop has no runtime permissions for calendar or notifications.
    AppPermission.CALENDAR,
    AppPermission.POST_NOTIFICATIONS,
    -> true

    // No SMS support on desktop.
    AppPermission.READ_SMS,
    AppPermission.SEND_SMS,
    -> false

    // Desktop doesn't gate local network access.
    AppPermission.LOCAL_NETWORK -> true

    // No microphone permission on desktop.
    AppPermission.RECORD_AUDIO -> false

    // No live camera on desktop.
    AppPermission.CAMERA -> false

    // No photo library permission on desktop.
    AppPermission.READ_MEDIA_IMAGES -> true

    // Contacts are an Android-only feature; the tools aren't registered here.
    AppPermission.CONTACTS -> false
}

internal actual fun platformCanRequest(permission: AppPermission): Boolean = false

internal actual fun platformOpenAppSettings() {
    // No app permission settings screen on desktop.
}

@Composable
actual fun SetupPermissionHandler(controller: PermissionController) = Unit
