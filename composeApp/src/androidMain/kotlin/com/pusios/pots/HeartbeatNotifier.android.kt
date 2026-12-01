package com.pusios.pots

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.pusios.pots.shared.R
import com.pusios.pots.tools.PotsNotificationChannel
import org.koin.java.KoinJavaComponent.inject

/**
 * Intent extra read by MainActivity when the user taps a heartbeat notification. The
 * receiver forwards the signal to `DataRepository.requestOpenHeartbeat()` so the
 * ChatViewModel observer can load the heartbeat conversation.
 */
const val EXTRA_OPEN_HEARTBEAT = "com.pusios.pots.OPEN_HEARTBEAT"

/**
 * Fixed ID so a new heartbeat report replaces any earlier unread one in the tray
 * instead of piling up. The app only ever has one pending heartbeat conversation.
 */
private const val HEARTBEAT_NOTIFICATION_ID = 9002

actual fun sendHeartbeatNotification(title: String, body: String) {
    val context: Context by inject(Context::class.java)
    val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    PotsNotificationChannel.ensure(context)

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

    val notification = NotificationCompat.Builder(context, PotsNotificationChannel.ID)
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
