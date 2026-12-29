package com.pusios.pots.camera

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Platform side of the live camera: permission, lens enumeration, binding the camera to
 * the screen lifecycle and taking one JPEG frame with a downsampled luma copy.
 *
 * The state machine, quality gate and limits live in [HandsFreeCameraController] in common
 * code; the platform only answers these four questions.
 */
interface CameraGateway {
    /** False on platforms without a live camera (desktop, web, iOS today). */
    val isSupported: Boolean

    /** Asks the OS for camera access; true when granted. */
    suspend fun requestPermission(): Boolean

    /** Cameras available on the device, in preference order (back first). */
    suspend fun availableLenses(): List<CameraLens>

    /** Opens [lens] and keeps the camera bound until [stop]. */
    suspend fun start(lens: CameraLens)

    /** Releases the camera; no frames after this call. */
    fun stop()

    /** Captures one JPEG at the best available quality; null when the shutter failed. */
    suspend fun capture(lens: CameraLens): CapturedImage?

    /**
     * Live preview of the bound camera for the mini viewfinder under the camera button.
     * Platforms without a live camera show nothing: the viewfinder frame stays empty.
     */
    @Composable
    fun CameraPreview(modifier: Modifier = Modifier) = Unit
}

/** Gateway for platforms without a camera implementation. */
object UnsupportedCameraGateway : CameraGateway {
    override val isSupported: Boolean = false
    override suspend fun requestPermission(): Boolean = false
    override suspend fun availableLenses(): List<CameraLens> = emptyList()
    override suspend fun start(lens: CameraLens) = Unit
    override fun stop() = Unit
    override suspend fun capture(lens: CameraLens): CapturedImage? = null
}

/** Creates the platform gateway for the current composition; remembered by the caller. */
@Composable
expect fun rememberCameraGateway(): CameraGateway
