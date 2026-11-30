package com.pusios.pots

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.pusios.pots.shared.R
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import org.koin.java.KoinJavaComponent.inject
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.notification_channel_description
import pots.composeapp.generated.resources.notification_channel_name

/**
 * Intent extra read by MainActivity when the user taps a heartbeat notification. The
 * receiver forwards the signal to `DataRepository.requestOpenHeartbeat()` so the
 * ChatViewModel observer can load the heartbeat conversation.
 */
const val EXTRA_OPEN_HEARTBEAT = "com.pusios.pots.OPEN_HEARTBEAT"

/** Shared with the AI `send_notification` tool — ensures the channel is created once. */
private const val CHANNEL_ID = "pots_ai_notifications"

/**
 * Fixed ID so a new heartbeat report replaces any earlier unread one in the tray
 * instead of piling up. The app only ever has one pending heartbeat conversation.
 */
private const val HEARTBEAT_NOTIFICATION_ID = 9002

actual fun sendHeartbeatNotification(title: String, body: String) {
    val context: Context by inject(Context::class.java)
    val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    ensureChannel(notificationManager)

    val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra(EXTRA_OPEN_HEARTBEAT, true)
    }
    val pendingIntent = PendingIntent.getActivity(
        context,
        HEARTBEAT_NOTIFICATION_ID,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    val notification = NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(title)
        .setContentText(body)
        .setStyle(NotificationCompat.BigTextStyle().bigText(body))
        .setPriority(NotificationCompat.PRIORITY_DEFAULT)
        .setContentIntent(pendingIntent)
        .setAutoCancel(true)
        .build()

    notificationManager.notify(HEARTBEAT_NOTIFICATION_ID, notification)
}

private fun ensureChannel(manager: NotificationManager) {
    if (manager.getNotificationChannel(CHANNEL_ID) != null) return
    val name = runBlocking { getString(Res.string.notification_channel_name) }
    val description = runBlocking { getString(Res.string.notification_channel_description) }
    manager.createNotificationChannel(
        NotificationChannel(CHANNEL_ID, name, NotificationManager.IMPORTANCE_DEFAULT).apply {
            this.description = description
        },
    )
}

/**
 * Hands a background message to the cube when one is paired and connected. The
 * bridge is a singleton of the live companion link: a heartbeat or a scheduled
 * task knows nothing about BLE, it only knows the message.
 */
actual fun sendCompanionMessage(title: String, text: String, cue: String) {
    try {
        com.pusios.pots.companion.cophone.CoPhoneDialog.live?.pushMessage(title, text, cue)
    } catch (t: Throwable) {
        // The device is an extra surface, never the only one: a dead link must
        // not take the heartbeat down with it.
        android.util.Log.w("CoPhoneDialog", "companion push failed", t)
    }
}

/**
 * Names the tool being executed so the cube's character mimes that task. Same
 * singleton, same rule: a dead link is not an error worth failing a tool for.
 */
actual fun sendCompanionTool(name: String) {
    try {
        com.pusios.pots.companion.cophone.CoPhoneDialog.live?.pushTool(name)
    } catch (t: Throwable) {
        android.util.Log.w("CoPhoneDialog", "companion tool frame failed", t)
    }
}
