package com.pusios.pots.devicecontrol

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.runBlocking

/**
 * The agent's screen capture handle: the one live [DeviceAgentScreenService], if any.
 *
 * The session (and with it the owner's MediaProjection consent) lives in the service, which
 * mirrors the screen until the owner stops it, the system revokes the projection (lock screen,
 * status-bar chip) or the process goes away — there is no hidden capture and nothing runs
 * between tool calls except the foreground service with its own notification.
 */
object DeviceAgentScreenProjection {
    @Volatile
    private var service: DeviceAgentScreenService? = null

    /** True only while the capture foreground service mirrors the screen. */
    val active: Boolean get() = service?.ready == true

    internal fun attach(service: DeviceAgentScreenService) {
        this.service = service
    }

    internal fun detach(service: DeviceAgentScreenService) {
        if (this.service === service) this.service = null
    }

    /** Stops the capture session (the owner's switch on the agent setup screen). */
    fun stop(context: Context) {
        context.stopService(Intent(context, DeviceAgentScreenService::class.java))
    }

    suspend fun capture(request: AndroidScreenCaptureRequest): AndroidScreenFrame {
        val live = service
        if (live == null || !live.ready) throw IllegalStateException(AndroidDeviceTools.SCREEN_CAPTURE_UNAVAILABLE_MESSAGE)
        return live.captureFrame(request)
    }
}

/**
 * [AndroidScreenCapture] over [DeviceAgentScreenProjection]: the agent tool set only asks this
 * object, so its `active` flag is the real state of the capture service at the moment of the
 * call. `runBlocking` is safe here: tool calls are served on the agent's socket worker thread,
 * never on the main thread.
 */
object AndroidDeviceScreenCapture : AndroidScreenCapture {
    override val active: Boolean get() = DeviceAgentScreenProjection.active

    override fun capture(request: AndroidScreenCaptureRequest): AndroidScreenFrame = runBlocking {
        DeviceAgentScreenProjection.capture(request)
    }
}
