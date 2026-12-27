package com.pusios.pots.camera

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CameraQualityAnalyzerTest {

    @Test
    fun `sharp checkerboard frame passes the gate`() {
        val metrics = CameraQualityAnalyzer.evaluate(checkerLuma())

        assertEquals(FrameQualityVerdict.GOOD, metrics.verdict)
        assertFalse(metrics.duplicate)
        assertTrue(metrics.sharpness > 1000f)
    }

    @Test
    fun `flat frame is bad on sharpness and flagged suspect`() {
        val metrics = CameraQualityAnalyzer.evaluate(uniformLuma(value = 128))

        assertEquals(FrameQualityVerdict.BAD, metrics.verdict)
        assertTrue(metrics.sharpness < 1f)
    }

    @Test
    fun `dark and blown out frames are bad`() {
        assertEquals(FrameQualityVerdict.BAD, CameraQualityAnalyzer.evaluate(uniformLuma(value = 5)).verdict)
        assertEquals(FrameQualityVerdict.BAD, CameraQualityAnalyzer.evaluate(uniformLuma(value = 252)).verdict)
    }

    @Test
    fun `same frame twice is a duplicate and never good`() {
        val first = CameraQualityAnalyzer.evaluate(checkerLuma())
        val second = CameraQualityAnalyzer.evaluate(checkerLuma(), previous = checkerLuma())

        assertEquals(FrameQualityVerdict.GOOD, first.verdict)
        assertTrue(second.duplicate)
        assertEquals(FrameQualityVerdict.SUSPECT, second.verdict)
        assertTrue(second.score < first.score)
    }

    @Test
    fun `different size planes are never duplicates`() {
        val metrics = CameraQualityAnalyzer.evaluate(checkerLuma(16, 16), previous = checkerLuma(8, 8))
        assertFalse(metrics.duplicate)
    }

    @Test
    fun `best picks the highest score frame`() {
        val badMetrics = CameraQualityAnalyzer.evaluate(uniformLuma(value = 128))
        val goodMetrics = CameraQualityAnalyzer.evaluate(checkerLuma())
        val bad = CameraFrame("bad", byteArrayOf(1), 16, 16, CameraLens.Back, badMetrics, suspect = true)
        val good = CameraFrame("good", byteArrayOf(2), 16, 16, CameraLens.Back, goodMetrics, suspect = false)

        assertSame(good, CameraQualityAnalyzer.best(listOf(bad, good)))
    }

    @Test
    fun `frame policy scales down keeping aspect ratio and leaves small frames`() {
        assertEquals(1568 to 1176, CameraFramePolicy.scaledSize(4000, 3000, 1568))
        assertEquals(1176 to 1568, CameraFramePolicy.scaledSize(3000, 4000, 1568))
        assertEquals(640 to 480, CameraFramePolicy.scaledSize(640, 480, 1568))
    }
}
