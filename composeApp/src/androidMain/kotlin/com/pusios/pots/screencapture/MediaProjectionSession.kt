package com.pusios.pots.screencapture

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.view.WindowManager
import com.pusios.pots.ui.potsik.potsikRepackRgba
import kotlinx.coroutines.delay
import java.nio.ByteBuffer

/**
 * One live screen mirror: a MediaProjection, a VirtualDisplay and an ImageReader, created from
 * the owner's consent result and kept until [release] or until the system takes the projection
 * away.
 *
 * Shared by both screen consumers of the app — the Потсик screen mode and the device agent's
 * `screen_capture` tool — because the platform's rules are the same for both: the caller must
 * already be a `mediaProjection` foreground service, `getMediaProjection` comes **after**
 * `startForeground`, and the consent token is spent by `createVirtualDisplay` (a second call
 * throws `SecurityException`), so the display is created once and every frame is read from the
 * same display instead of asking for consent again.
 */
class MediaProjectionSession(
    private val context: Context,
    private val handler: Handler,
    private val displayName: String,
    private val densityDpi: Int,
    private val onRevoked: () -> Unit,
) {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var width = 0
    private var height = 0

    /** Set while we tear the session down, so our own `stop()` is not read as a revoke. */
    @Volatile
    private var stopping = false

    /** Set the moment the system takes the projection away. */
    @Volatile
    private var stopped = false

    /** True while the display mirrors: frames can be taken. */
    val ready: Boolean get() = display != null && !stopped && !stopping

    val frameWidth: Int get() = width

    val frameHeight: Int get() = height

    /** Callback, then projection, then display — the platform's order, exactly. */
    fun start(
        resultCode: Int,
        data: Intent,
    ): Boolean {
        val manager = context.getSystemService(MediaProjectionManager::class.java) ?: return false
        val projection = runCatching { manager.getMediaProjection(resultCode, data) }.getOrNull() ?: return false
        this.projection = projection
        // Mandatory before createVirtualDisplay: without a callback registered the platform
        // throws IllegalStateException.
        projection.registerCallback(callback, handler)
        val (w, h) = screenSize()
        width = w
        height = h
        val reader = runCatching { ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2) }.getOrNull()
        if (reader == null) {
            release()
            return false
        }
        this.reader = reader
        val display = runCatching {
            projection.createVirtualDisplay(
                displayName,
                w,
                h,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler,
            )
        }.getOrNull()
        if (display == null) {
            release()
            return false
        }
        this.display = display
        return true
    }

    /**
     * One frame as a bitmap, or null when the mirror has nothing to give (no session, the reader
     * is empty, the plane could not be read). The frame's planes arrive padded to the row stride
     * and may be interleaved, so they are repacked into packed RGBA before decoding.
     */
    suspend fun captureBitmap(): Bitmap? {
        if (!ready) return null
        val image = awaitImage() ?: return null
        try {
            val plane = image.planes[0]
            val buffer = plane.buffer.also { it.rewind() }
            val bytes = ByteArray(buffer.remaining())
            buffer.get(bytes)
            val packed = potsikRepackRgba(
                source = bytes,
                width = width,
                height = height,
                rowStride = plane.rowStride,
                pixelStride = plane.pixelStride,
            )
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(packed))
            return bitmap
        } catch (_: Throwable) {
            return null
        } finally {
            image.close()
        }
    }

    /**
     * The first frame of a fresh mirror is often not there yet: the display has to draw
     * something before the reader has an image to give.
     */
    private suspend fun awaitImage(): Image? {
        val reader = reader ?: return null
        repeat(FIRST_FRAME_ATTEMPTS) {
            reader.acquireLatestImage()?.let { return it }
            delay(FIRST_FRAME_DELAY_MS)
        }
        return null
    }

    /**
     * The lock screen (Android 15 QPR1+), the status-bar chip, or the system taking the
     * projection away for its own reasons. Our own teardown is not a revoke and is filtered out
     * by [stopping].
     */
    private val callback = object : MediaProjection.Callback() {
        override fun onStop() {
            if (stopping || display == null) return
            stopped = true
            onRevoked()
        }
    }

    /** Releases the display, the reader and the projection — the consent token is spent here. */
    fun release() {
        stopping = true
        display?.release()
        display = null
        reader?.close()
        reader = null
        projection?.let { projection ->
            runCatching { projection.unregisterCallback(callback) }
            runCatching { projection.stop() }
        }
        projection = null
    }

    private fun screenSize(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = context.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
            return bounds.width() to bounds.height()
        }
        val metrics = context.resources.displayMetrics
        return metrics.widthPixels to metrics.heightPixels
    }

    private companion object {
        /** 20 × 50 ms: a second for the first frame, then an honest failure. */
        const val FIRST_FRAME_ATTEMPTS = 20
        const val FIRST_FRAME_DELAY_MS = 50L
    }
}
