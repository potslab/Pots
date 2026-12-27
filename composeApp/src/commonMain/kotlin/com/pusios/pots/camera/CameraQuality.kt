package com.pusios.pots.camera

import kotlin.math.abs

/**
 * Thresholds of the frame quality gate. Tuned so an ordinary indoor frame passes and the
 * obvious defects — a covered lens, a dark room, a motion blur, a repeated frame — trigger
 * a quick re-shot.
 */
data class CameraQualityPolicy(
    /** Laplacian variance below which a frame is unusable (covered lens, heavy blur). */
    val badSharpness: Float = 15f,
    /** Laplacian variance below which a frame is kept but flagged suspect. */
    val suspectSharpness: Float = 45f,
    val badDarkBrightness: Float = 18f,
    val badBrightBrightness: Float = 242f,
    val suspectDarkBrightness: Float = 40f,
    val suspectBrightBrightness: Float = 215f,
    /** Fraction of clipped pixels (near black or near white) that marks the frame bad. */
    val badClippingFraction: Float = 0.92f,
    val suspectClippingFraction: Float = 0.55f,
    /** Mean absolute difference below which two frames count as the same picture. */
    val duplicateMad: Float = 2.5f,
    /** Extra attempts after the first frame when the gate says [FrameQualityVerdict.BAD]. */
    val maxRetries: Int = 2,
)

/**
 * Pure quality gate over a [LumaPlane]. Kept free of platform image APIs so the policy is
 * the same on Android, desktop and in tests (synthetic planes).
 */
object CameraQualityAnalyzer {

    fun evaluate(
        luma: LumaPlane,
        previous: LumaPlane? = null,
        policy: CameraQualityPolicy = CameraQualityPolicy(),
    ): CameraQualityMetrics {
        val sharpness = laplacianVariance(luma)
        val mean = meanBrightness(luma)
        val clipping = clippingFraction(luma)
        val duplicate = previous != null && meanAbsoluteDifference(luma, previous) <= policy.duplicateMad

        val verdict = when {
            sharpness < policy.badSharpness ||
                mean < policy.badDarkBrightness ||
                mean > policy.badBrightBrightness ||
                clipping > policy.badClippingFraction -> FrameQualityVerdict.BAD

            duplicate ||
                sharpness < policy.suspectSharpness ||
                mean < policy.suspectDarkBrightness ||
                mean > policy.suspectBrightBrightness ||
                clipping > policy.suspectClippingFraction -> FrameQualityVerdict.SUSPECT

            else -> FrameQualityVerdict.GOOD
        }

        return CameraQualityMetrics(
            sharpness = sharpness,
            meanBrightness = mean,
            clippingFraction = clipping,
            duplicate = duplicate,
            verdict = verdict,
            score = score(sharpness, mean, clipping, duplicate),
        )
    }

    /**
     * Variance of the 4-neighbour Laplacian over the interior pixels. A flat (or heavily
     * blurred) plane has variance ~0; a sharp one is in the hundreds.
     */
    fun laplacianVariance(luma: LumaPlane): Float {
        val w = luma.width
        val h = luma.height
        if (w < 3 || h < 3) return 0f
        var sum = 0.0
        var sumSq = 0.0
        var count = 0
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val center = luma.pixel(x, y)
                val lap = luma.pixel(x - 1, y) + luma.pixel(x + 1, y) +
                    luma.pixel(x, y - 1) + luma.pixel(x, y + 1) - 4 * center
                sum += lap
                sumSq += lap.toDouble() * lap
                count++
            }
        }
        if (count == 0) return 0f
        val mean = sum / count
        val variance = sumSq / count - mean * mean
        return variance.coerceAtLeast(0.0).toFloat()
    }

    fun meanBrightness(luma: LumaPlane): Float {
        var total = 0L
        for (b in luma.data) total += (b.toInt() and 0xFF)
        return total.toFloat() / luma.data.size
    }

    /** Share of pixels crushed to black (`<= 8`) or blown out (`>= 247`). */
    fun clippingFraction(luma: LumaPlane): Float {
        var clipped = 0
        for (b in luma.data) {
            val v = b.toInt() and 0xFF
            if (v <= 8 || v >= 247) clipped++
        }
        return clipped.toFloat() / luma.data.size
    }

    fun meanAbsoluteDifference(a: LumaPlane, b: LumaPlane): Float {
        if (a.width != b.width || a.height != b.height) return Float.MAX_VALUE
        var total = 0L
        for (i in a.data.indices) {
            val av = a.data[i].toInt() and 0xFF
            val bv = b.data[i].toInt() and 0xFF
            total += abs(av - bv)
        }
        return total.toFloat() / a.data.size
    }

    private fun score(sharpness: Float, mean: Float, clipping: Float, duplicate: Boolean): Float {
        // Sharpness dominates (0..60), exposure closeness to mid-gray adds up to 25,
        // low clipping adds up to 15; a duplicate frame is penalised so a fresh shot wins.
        val sharpScore = (sharpness / (sharpness + 200f)) * 60f
        val exposure = (1f - abs(mean - 128f) / 128f).coerceIn(0f, 1f) * 25f
        val clippingScore = (1f - clipping.coerceIn(0f, 1f)) * 15f
        val penalty = if (duplicate) 10f else 0f
        return (sharpScore + exposure + clippingScore - penalty).coerceAtLeast(0f)
    }

    /** Picks the highest-scoring frame; the order of equal scores keeps the earliest shot. */
    fun best(frames: List<CameraFrame>): CameraFrame? = frames.maxByOrNull { it.quality.score }
}
