package com.pusios.pots.camera

import kotlinx.coroutines.delay

/** Uniform plane of one brightness value: zero sharpness, easy exposure control. */
fun uniformLuma(width: Int = 16, height: Int = 16, value: Int = 128): LumaPlane = LumaPlane(width, height, ByteArray(width * height) { value.toByte() })

/**
 * High-contrast checkerboard: interior Laplacian variance is huge and the mean sits near
 * mid-gray with no clipped pixels, so the quality gate calls it GOOD.
 */
fun checkerLuma(width: Int = 16, height: Int = 16, shift: Int = 0): LumaPlane = LumaPlane(
    width,
    height,
    ByteArray(width * height) { index ->
        val x = index % width
        val y = index / width
        (if ((x + y + shift) % 2 == 0) 40 else 215).toByte()
    },
)

fun sharpImage(tag: Byte = 1): CapturedImage = CapturedImage(
    jpeg = byteArrayOf(tag, 0xFF.toByte(), 0xD8.toByte()),
    width = 1600,
    height = 1200,
    // The shift makes frames with different tags look like different scenes, so the
    // duplicate detector does not flag a fresh shot as a repeat of the previous one.
    luma = checkerLuma(shift = tag.toInt()),
)

fun blurryImage(tag: Byte = 2): CapturedImage = CapturedImage(
    jpeg = byteArrayOf(tag, 0x00, 0x01),
    width = 1600,
    height = 1200,
    luma = uniformLuma(value = 128),
)

fun darkImage(tag: Byte = 3): CapturedImage = CapturedImage(
    jpeg = byteArrayOf(tag, 0x02, 0x03),
    width = 1600,
    height = 1200,
    luma = uniformLuma(value = 5),
)

/** In-memory gateway: scripted frames, counters and optional delays for timeout tests. */
class FakeCameraGateway(
    override val isSupported: Boolean = true,
    var permissionGranted: Boolean = true,
    var lenses: List<CameraLens> = listOf(CameraLens.Back, CameraLens.Front),
    var failStart: Boolean = false,
) : CameraGateway {

    val started = mutableListOf<CameraLens>()
    var stops = 0
    var captures = 0
    var captureDelayMs = 0L

    /** Per-call delays (front to back); falls back to [captureDelayMs] when empty. */
    val captureDelaysMs = ArrayDeque<Long>()

    /** Highest number of [capture] calls that were inside the shutter at the same time. */
    var maxConcurrentCaptures = 0
    private var activeCaptures = 0

    var captureFails = false
    val queued = ArrayDeque<CapturedImage>()

    override suspend fun requestPermission(): Boolean = permissionGranted

    override suspend fun availableLenses(): List<CameraLens> = lenses

    override suspend fun start(lens: CameraLens) {
        if (failStart) error("camera start failed")
        started += lens
    }

    override fun stop() {
        stops++
    }

    override suspend fun capture(lens: CameraLens): CapturedImage? {
        captures++
        activeCaptures++
        if (activeCaptures > maxConcurrentCaptures) maxConcurrentCaptures = activeCaptures
        try {
            val delayMs = captureDelaysMs.removeFirstOrNull() ?: captureDelayMs
            if (delayMs > 0L) delay(delayMs)
            if (captureFails) return null
            return queued.removeFirstOrNull() ?: sharpImage(tag = captures.toByte())
        } finally {
            activeCaptures--
        }
    }
}

fun testFrame(
    id: String = "frame-1",
    suspect: Boolean = false,
    reason: String? = null,
): CameraFrame {
    val metrics = CameraQualityAnalyzer.evaluate(checkerLuma())
    return CameraFrame(
        id = id,
        jpegBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()),
        width = 800,
        height = 600,
        lens = CameraLens.Back,
        quality = metrics,
        suspect = suspect,
        reason = reason,
    )
}
