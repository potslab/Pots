package com.pusios.pots.camera

import androidx.compose.runtime.Immutable

/** Which physical camera the live-camera mode is capturing from. */
enum class CameraLens {
    Back,
    Front,
}

/**
 * Downsampled grayscale copy of a captured frame.
 *
 * The quality gate (sharpness, exposure, duplicate check) runs in common code on this
 * small plane instead of on the full-resolution JPEG: the metrics are about the scene,
 * not about pixels, and a 128–256 px copy is cheap enough to compute right after the
 * shutter without blocking the request for long.
 */
@Immutable
class LumaPlane(
    val width: Int,
    val height: Int,
    val data: ByteArray,
) {
    init {
        require(width > 0 && height > 0) { "Luma plane must not be empty" }
        require(data.size == width * height) { "Luma plane size ${data.size} does not match ${width}x$height" }
    }

    fun pixel(x: Int, y: Int): Int = data[y * width + x].toInt() and 0xFF
}

/** A frame as the platform camera produced it, before the quality gate decides what to keep. */
class CapturedImage(
    val jpeg: ByteArray,
    val width: Int,
    val height: Int,
    val luma: LumaPlane,
)

/** Quality verdict of a single frame. [BAD] triggers a quick re-shot, never a blocked request. */
enum class FrameQualityVerdict {
    GOOD,
    SUSPECT,
    BAD,
}

/**
 * Quality measurements of one frame.
 *
 * [sharpness] is the variance of the discrete Laplacian — the classic blur detector: a
 * uniform or out-of-focus frame has a near-zero variance, a sharp one a high one.
 */
@Immutable
data class CameraQualityMetrics(
    val sharpness: Float,
    val meanBrightness: Float,
    val clippingFraction: Float,
    val duplicate: Boolean,
    val verdict: FrameQualityVerdict,
    val score: Float,
)

/** One captured frame with its quality measurements. Carried to the model or the tool result. */
class CameraFrame(
    val id: String,
    val jpegBytes: ByteArray,
    val width: Int,
    val height: Int,
    val lens: CameraLens,
    val quality: CameraQualityMetrics,
    val suspect: Boolean,
    val reason: String? = null,
) {
    val mimeType: String get() = "image/jpeg"

    /**
     * The same frame flagged suspect. Used when the send budget ran out mid-burst: the shot
     * is delivered anyway, and the observation tells the model it may be a bad one.
     */
    fun asSuspect(): CameraFrame = if (suspect) {
        this
    } else {
        CameraFrame(id, jpegBytes, width, height, lens, quality, suspect = true, reason = reason)
    }
}

/** Why the live camera could not deliver a frame. Shown softly; the request still goes out. */
enum class CameraError {
    PermissionDenied,
    NoCamera,
    StartFailed,
    CaptureFailed,
    Timeout,
    NotAvailable,
}

/** Result of a capture request (user send or agent tool call). */
sealed interface CameraCaptureResult {
    /** The camera is switched off, so nothing was attempted — the old behaviour applies. */
    data object CameraOff : CameraCaptureResult

    data class Attached(val frame: CameraFrame) : CameraCaptureResult

    data class Failed(
        val error: CameraError,
        val limit: CameraLimitError? = null,
    ) : CameraCaptureResult
}

/**
 * Structured "do not shoot so often" error. [code] is stable for the agent to branch on;
 * `camera_limit_reached` is the only code the tool maps rate limits to.
 */
@Immutable
data class CameraLimitError(
    val code: String = CODE,
    val scope: String,
    val message: String,
    val retryAfterMs: Long? = null,
) {
    companion object {
        const val CODE = "camera_limit_reached"
    }
}

/** UI-facing snapshot of the live camera mode. */
@Immutable
data class HandsFreeCameraState(
    val supported: Boolean = false,
    val enabled: Boolean = false,
    val lens: CameraLens = CameraLens.Back,
    val availableLenses: List<CameraLens> = emptyList(),
    /** True while a frame is being taken (manual send or agent call) — drives the button glow. */
    val capturing: Boolean = false,
    /** True when the capture was requested by the agent (`camera_capture`), not by the send path. */
    val agentCapturing: Boolean = false,
    val error: CameraError? = null,
    /** Audit counter: frames actually delivered since the controller was created. */
    val framesCaptured: Int = 0,
    /**
     * `nowMs` clock stamp of the last frame actually delivered (send path or `camera_capture`);
     * null before the first. The button's indicator dot keys its afterglow off this stamp —
     * `capturing` is over before the next frame renders and cannot prove delivery.
     */
    val lastFrameDeliveredAtMs: Long? = null,
    /** True when that last delivered frame was requested by the agent's `camera_capture`. */
    val lastFrameDeliveredByAgent: Boolean = false,
    /** True when the last delivered frame was flagged suspect (motion blur, dark, duplicate). */
    val lastFrameSuspect: Boolean = false,
) {
    val canSwitchLens: Boolean get() = enabled && availableLenses.size > 1
}

/** How long the delivered-frame afterglow stays lit on the camera button. */
const val CAMERA_FRAME_AFTERGLOW_MS: Long = 1_500L

/** What the camera button's indicator dot shows right now. */
enum class CameraFrameDotState {
    /** Camera on, nothing captured recently: the dot stays as a dim badge. */
    Idle,

    /** A shutter is open right now: lit and pulsing. */
    Capturing,

    /** A frame just reached the chat (send path or agent): lit afterglow. */
    Delivered,
}

/**
 * Dot state for a controller snapshot at [nowMs] on the same epoch clock the controller stamped
 * [HandsFreeCameraState.lastFrameDeliveredAtMs] with. Anchored to the delivery stamp, not to
 * `capturing`: the shutter flicker ends before the next frame renders.
 */
internal fun cameraFrameDotState(state: HandsFreeCameraState, nowMs: Long): CameraFrameDotState = when {
    state.capturing || state.agentCapturing -> CameraFrameDotState.Capturing
    state.lastFrameDeliveredAtMs?.let { nowMs - it in 0..CAMERA_FRAME_AFTERGLOW_MS } == true -> CameraFrameDotState.Delivered
    else -> CameraFrameDotState.Idle
}
