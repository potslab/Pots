package com.pusios.pots.tools

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentResolver
import android.content.Context
import android.media.AudioAttributes
import android.net.Uri
import com.pusios.pots.shared.R
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.notification_channel_description
import pots.composeapp.generated.resources.notification_channel_name

/**
 * The one channel every Pots AI notification goes through: a Pulse report, the result of a
 * scheduled task, the AI's own `send_notification`.
 *
 * Its sound is PotsWatch's `message` cue (res/raw, rendered from the same recipes as the cube
 * plays), so the phone and the cube answer with one voice.
 *
 * Android fixes a channel's sound when the channel is created, and never again. So a new sound
 * can only arrive under a new id, and the old channel is retired on the way.
 */
internal object PotsNotificationChannel {
    const val ID = "pots_ai_notifications_v2"

    private const val RETIRED_ID = "pots_ai_notifications"

    fun ensure(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.deleteNotificationChannel(RETIRED_ID)
        if (manager.getNotificationChannel(ID) != null) return

        val name = runBlocking { getString(Res.string.notification_channel_name) }
        val description = runBlocking { getString(Res.string.notification_channel_description) }
        val sound = Uri.parse(
            ContentResolver.SCHEME_ANDROID_RESOURCE + "://" + context.packageName + "/" + R.raw.pots_notify_message,
        )
        manager.createNotificationChannel(
            NotificationChannel(ID, name, NotificationManager.IMPORTANCE_DEFAULT).apply {
                this.description = description
                setSound(
                    sound,
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
            },
        )
    }
}
