package com.pusios.pots.camera

/**
 * Size/compression policy for a frame sent to a vision model.
 *
 * A long side of ~1568 px and JPEG quality 85 keeps text and object detail while staying
 * well under the 1.5–2 MB provider attachment limit; the luma plane used by the quality
 * gate is a ~128 px copy, enough for blur/exposure metrics and cheap to compute.
 */
object CameraFramePolicy {
    const val MAX_SIDE_PX = 1568
    const val JPEG_QUALITY = 85
    const val LUMA_MAX_SIDE_PX = 128

    /**
     * Total budget of the send-time camera prologue: the shutter (including a burst retry)
     * and the local vision description share this one window, so the reply never waits more
     * than ~1.2 s for the camera, whatever the route.
     */
    const val SEND_BUDGET_MS = 1_200L

    /** Total budget of one tool-loop drain of queued frame inbox entries (all frames). */
    const val TOOL_DRAIN_BUDGET_MS = 1_200L

    /** Scales [width]x[height] down to fit [maxSide] while keeping the aspect ratio. */
    fun scaledSize(width: Int, height: Int, maxSide: Int): Pair<Int, Int> {
        require(width > 0 && height > 0 && maxSide > 0) { "Dimensions must be positive" }
        val longest = maxOf(width, height)
        if (longest <= maxSide) return width to height
        val scale = maxSide.toDouble() / longest
        return (width * scale).toInt().coerceAtLeast(1) to (height * scale).toInt().coerceAtLeast(1)
    }
}
