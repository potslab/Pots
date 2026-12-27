package com.pusios.pots.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import com.pusios.pots.screencapture.MediaProjectionSession
import com.pusios.pots.shared.R
import com.pusios.pots.ui.potsik.PotsikShot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * The screen-capture session: a foreground service of type `mediaProjection`
 * that owns one projection and one virtual display, and hands out a frame on
 * demand.
 *
 * Why a service of its own instead of the cloud's window:
 *
 * - since Android 14 a projection has to live under a foreground service of
 *   type `mediaProjection`, started **after** the consent dialog answered and
 *   **before** `getMediaProjection()`; the overlay's service is `specialUse`
 *   and has to outlive the mode, so it cannot be the one;
 * - leaving the screen mode then has a literal meaning: this service ends, its
 *   notification goes, and the projection is released.
 *
 * The mirror itself (projection, virtual display, frame repacking) is
 * [MediaProjectionSession], shared with the device agent's screen capture; the
 * virtual display is created **once** and kept: the consent token is spent
 * by `createVirtualDisplay`, and a second call throws `SecurityException`. Every
 * tap on «Экран» inside the mode reads the latest frame from the same display
 * instead of asking again — which is the whole point of consent per mode.
 */
class PotsikScreenCaptureService : Service() {

    private val handler = Handler(Looper.getMainLooper())

    @Volatile
    private var session: MediaProjectionSession? = null

    /** True while the display mirrors: the mode can take frames. */
    val ready: Boolean get() = session?.ready == true

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // The foreground service comes first: `getMediaProjection()` is allowed
        // only from a service of type `mediaProjection`, and a service that is
        // slow to become one is killed by the system.
        val foreground = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            } else {
                // The type arrived in API 29; below it a projection needs no
                // foreground service at all.
                startForeground(NOTIFICATION_ID, notification())
            }
        }.isSuccess
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0

        @Suppress("DEPRECATION")
        val data: Intent? = intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        if (!foreground || data == null || !startSession(resultCode, data)) {
            Log.w(TAG, "capture service failed to start (foreground=$foreground, data=${data != null})")
            PotsikScreenProjection.onSessionFailed()
            stopSelf()
            return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    private fun startSession(
        resultCode: Int,
        data: Intent,
    ): Boolean {
        val created = MediaProjectionSession(
            context = this,
            handler = handler,
            displayName = VIRTUAL_DISPLAY_NAME,
            densityDpi = resources.configuration.densityDpi,
            onRevoked = {
                // The lock screen or the system took the projection away; our own
                // teardown never reaches here (the session filters it out).
                PotsikScreenProjection.onRevoked()
                stopSelf()
            },
        )
        if (!created.start(resultCode, data)) {
            created.release()
            return false
        }
        session = created
        PotsikScreenProjection.attach(this)
        // The dialog has just been answered, and the activity that raised it is
        // finishing on this same thread: its task is leaving the front and the
        // screen underneath is being redrawn. A frame asked for right now can
        // still catch the consent window — or whatever was behind it — instead
        // of the screen the user was on, so the first frame is asked for once a
        // couple of frames have been drawn.
        handler.postDelayed(
            {
                if (ready) {
                    Log.i(TAG, "virtual display ${created.frameWidth}x${created.frameHeight} ready")
                    PotsikScreenProjection.onReady()
                }
            },
            CONSENT_SETTLE_MS,
        )
        return true
    }

    /**
     * One frame, as a PNG.
     *
     * Null means "the mirror had nothing to give": the reader is empty, the
     * session is gone, or the plane could not be read. The caller turns that
     * into the pill's own error instead of sending a broken picture.
     */
    suspend fun capture(): PotsikShot? {
        val live = session ?: return null
        if (!live.ready) return null
        // The repack and the PNG encode are megabytes of pixels: keep them off the caller's
        // dispatcher (the screen mode's state machine), as before the mirror was extracted.
        return withContext(Dispatchers.Default) {
            val bitmap = live.captureBitmap() ?: return@withContext null
            try {
                val png = ByteArrayOutputStream().use { out ->
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                    out.toByteArray()
                }
                PotsikShot(width = live.frameWidth, height = live.frameHeight, png = png)
            } catch (_: Throwable) {
                null
            } finally {
                bitmap.recycle()
            }
        }
    }

    override fun onDestroy() {
        PotsikScreenProjection.detach(this)
        session?.release()
        session = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL,
            getString(R.string.potsik_screen_channel_name),
            NotificationManager.IMPORTANCE_MIN,
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun notification(): Notification {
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
        return Notification.Builder(this, CHANNEL)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.potsik_screen_notification))
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val TAG = "PotsikScreen"
        const val EXTRA_RESULT_CODE = "com.pusios.pots.screen.result_code"
        const val EXTRA_RESULT_DATA = "com.pusios.pots.screen.result_data"

        private const val CHANNEL = "potsik_screen"
        private const val NOTIFICATION_ID = 4242
        private const val VIRTUAL_DISPLAY_NAME = "potsik-screen"

        /**
         * Three frames at 50 Hz, two at 60: enough for the consent window to
         * leave the screen and for the app under it to redraw before the first
         * frame is taken. Only the first frame after the consent pays it.
         */
        private const val CONSENT_SETTLE_MS = 150L
    }
}
