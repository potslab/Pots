package com.pusios.pots.devicecontrol

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.pusios.pots.screencapture.MediaProjectionSession
import com.pusios.pots.shared.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/**
 * The device agent's screen capture session: a `mediaProjection` foreground service the owner
 * starts by granting the system consent dialog ([DeviceAgentScreenConsentActivity]).
 *
 * The platform order is the same as the Потсик screen mode's: start as a `mediaProjection`
 * foreground service first, then `getMediaProjection`, then the virtual display; the consent
 * token is spent once by the display and every `screen_capture` call reads a frame from that
 * same mirror. The permanent notification (with a Stop action) is the owner's visible reminder
 * that the screen is being mirrored; when the system revokes the projection the service stops
 * itself and the agent reports `screen_capture: false` again.
 */
class DeviceAgentScreenService : Service() {

    private val handler = Handler(Looper.getMainLooper())

    @Volatile
    private var session: MediaProjectionSession? = null

    /** True while the mirror is live and frames can be taken. */
    val ready: Boolean get() = session?.ready == true

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        if (intent?.action == ACTION_STOP) {
            // The owner's Stop button on the notification: end the mirror right now.
            stopSelf()
            return START_NOT_STICKY
        }
        val foreground = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            } else {
                startForeground(NOTIFICATION_ID, notification())
            }
        }.isSuccess
        // Already mirroring from an earlier consent: the token is spent and the running display
        // keeps serving; a second MediaProjection would only cost the owner another dialog.
        if (session?.ready == true) return START_NOT_STICKY
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0

        @Suppress("DEPRECATION")
        val data: Intent? = intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        if (!foreground || data == null) {
            AndroidDeviceAgent.recordError(this, "screen capture did not start: the consent result is missing")
            stopSelf()
            return START_NOT_STICKY
        }
        val created = MediaProjectionSession(
            context = this,
            handler = handler,
            displayName = VIRTUAL_DISPLAY_NAME,
            densityDpi = resources.configuration.densityDpi,
            onRevoked = {
                // The owner or the system took the projection away (status-bar chip, lock
                // screen). The session is gone; the agent must report screen_capture: false.
                DeviceAgentScreenProjection.detach(this)
                stopSelf()
            },
        )
        if (!created.start(resultCode, data)) {
            created.release()
            AndroidDeviceAgent.recordError(this, "screen capture did not start: the system refused the projection")
            stopSelf()
            return START_NOT_STICKY
        }
        session = created
        // The notification is the owner's reminder that the screen is mirrored right now.
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(active = true)) }
        DeviceAgentScreenProjection.attach(this)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        DeviceAgentScreenProjection.detach(this)
        session?.release()
        session = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    /**
     * One encoded frame for `screen_capture`: scaled so its longest side is at most
     * [AndroidScreenCaptureRequest.maxSide] and compressed until the bytes fit
     * [AndroidScreenCaptureRequest.maxBytes] (JPEG walks the quality ladder first, then both
     * formats shrink the frame; a frame that cannot fit is refused instead of being sent into
     * the endpoint's 512 KiB response cap).
     */
    suspend fun captureFrame(request: AndroidScreenCaptureRequest): AndroidScreenFrame {
        val live = session
        if (live == null || !live.ready) throw IllegalStateException(AndroidDeviceTools.SCREEN_CAPTURE_UNAVAILABLE_MESSAGE)
        return withContext(Dispatchers.Default) {
            val bitmap = live.captureBitmap()
                ?: throw IllegalStateException(
                    "screen capture failed: the screen mirror had no frame to give (the screen may be off or the device locked)",
                )
            encodeFrame(bitmap, request)
        }
    }

    private fun encodeFrame(
        bitmap: Bitmap,
        request: AndroidScreenCaptureRequest,
    ): AndroidScreenFrame {
        try {
            val sourceWidth = bitmap.width
            val sourceHeight = bitmap.height
            val longest = maxOf(sourceWidth, sourceHeight)
            var scale = minOf(1.0, request.maxSide.toDouble() / longest)
            repeat(SCALE_STEPS) {
                val width = maxOf(1, (sourceWidth * scale).roundToInt())
                val height = maxOf(1, (sourceHeight * scale).roundToInt())
                val scaled = if (width == sourceWidth && height == sourceHeight) {
                    bitmap
                } else {
                    Bitmap.createScaledBitmap(bitmap, width, height, true)
                }
                try {
                    val bytes = compressWithinBudget(scaled, request)
                    if (bytes != null) return AndroidScreenFrame(request.format, width, height, bytes)
                } finally {
                    if (scaled !== bitmap) scaled.recycle()
                }
                scale *= SHRINK_STEP
            }
            throw IllegalStateException(
                "screen capture frame does not fit in ${request.maxBytes} bytes even scaled down: " +
                    "ask for format=\"jpeg\" or a smaller max_side",
            )
        } finally {
            bitmap.recycle()
        }
    }

    private fun compressWithinBudget(
        bitmap: Bitmap,
        request: AndroidScreenCaptureRequest,
    ): ByteArray? {
        if (request.format == FORMAT_PNG) {
            val png = compress(bitmap, Bitmap.CompressFormat.PNG, 100)
            return png.takeIf { it.size <= request.maxBytes }
        }
        return androidScreenEncodeWithinBudget(request.maxBytes, ANDROID_SCREEN_JPEG_QUALITIES) { quality ->
            compress(bitmap, Bitmap.CompressFormat.JPEG, quality)
        }?.second
    }

    private fun compress(
        bitmap: Bitmap,
        format: Bitmap.CompressFormat,
        quality: Int,
    ): ByteArray = ByteArrayOutputStream().use { out ->
        bitmap.compress(format, quality, out)
        out.toByteArray()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.device_agent_screen_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.device_agent_screen_channel_description)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun notification(active: Boolean = false): Notification {
        val open = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = open?.let {
            PendingIntent.getActivity(
                this,
                0,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, DeviceAgentScreenService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
            getString(R.string.device_agent_screen_notification_stop),
            stopIntent,
        ).build()
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(
                getString(
                    if (active) R.string.device_agent_screen_notification_active else R.string.device_agent_screen_notification_text,
                ),
            )
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setContentIntent(contentIntent)
            .addAction(stop)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val EXTRA_RESULT_CODE = "com.pusios.pots.agent.screen.result_code"
        const val EXTRA_RESULT_DATA = "com.pusios.pots.agent.screen.result_data"
        const val ACTION_STOP = "com.pusios.pots.agent.screen.STOP"

        private const val CHANNEL_ID = "pots_device_agent_screen"
        private const val NOTIFICATION_ID = 9004
        private const val VIRTUAL_DISPLAY_NAME = "pots-agent-screen"
        private const val FORMAT_PNG = "png"

        /** How many times the frame is shrunk before the capture gives up honestly. */
        private const val SCALE_STEPS = 4

        /** Each step keeps 70 % of the previous size. */
        private const val SHRINK_STEP = 0.7
    }
}
