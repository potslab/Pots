package com.pusios.pots.camera

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CameraQuotaTest {

    private fun CameraQuotaCheck.denied(): CameraLimitError = (this as CameraQuotaCheck.Denied).error

    @Test
    fun `one initial plus two retakes per request, the fourth call is denied`() {
        val quota = CameraQuota(CameraLimits())
        quota.beginRequest("r1")

        assertIs<CameraQuotaCheck.Allowed>(quota.consume(CameraCaptureKind.INITIAL, 0L))
        assertIs<CameraQuotaCheck.Allowed>(quota.consume(CameraCaptureKind.RETAKE, 3_000L))
        assertIs<CameraQuotaCheck.Allowed>(quota.consume(CameraCaptureKind.RETAKE, 6_000L))

        val denied = quota.consume(CameraCaptureKind.RETAKE, 9_000L).denied()
        assertEquals("request", denied.scope)
        assertEquals(CameraLimitError.CODE, denied.code)
    }

    @Test
    fun `context cap of three images wins over the retake counter`() {
        val quota = CameraQuota(CameraLimits(maxRetakesPerRequest = 5, maxImagesInContextPerRequest = 3))
        quota.beginRequest("r1")
        assertIs<CameraQuotaCheck.Allowed>(quota.consume(CameraCaptureKind.INITIAL, 0L))
        assertIs<CameraQuotaCheck.Allowed>(quota.consume(CameraCaptureKind.RETAKE, 3_000L))
        assertIs<CameraQuotaCheck.Allowed>(quota.consume(CameraCaptureKind.RETAKE, 6_000L))

        val denied = quota.consume(CameraCaptureKind.RETAKE, 9_000L).denied()
        assertEquals("context", denied.scope)
    }

    @Test
    fun `second initial in the same request is denied`() {
        val quota = CameraQuota(CameraLimits())
        quota.beginRequest("r1")
        assertIs<CameraQuotaCheck.Allowed>(quota.consume(CameraCaptureKind.INITIAL, 0L))

        assertEquals("request", quota.consume(CameraCaptureKind.INITIAL, 3_000L).denied().scope)
    }

    @Test
    fun `calls inside the cooldown are denied with retry delay`() {
        val quota = CameraQuota(CameraLimits())
        quota.beginRequest("r1")
        quota.consume(CameraCaptureKind.INITIAL, 1_000L)
        quota.beginRequest("r2")

        val denied = quota.consume(CameraCaptureKind.INITIAL, 2_500L).denied()
        assertEquals("cooldown", denied.scope)
        assertEquals(1_000L, assertNotNull(denied.retryAfterMs))
    }

    @Test
    fun `global window quota denies the seventh frame and reports retry`() {
        val quota = CameraQuota(CameraLimits())
        var now = 0L
        repeat(6) { index ->
            quota.beginRequest("r$index")
            assertIs<CameraQuotaCheck.Allowed>(quota.consume(CameraCaptureKind.INITIAL, now))
            now += 3_000L
        }
        quota.beginRequest("r6")

        val denied = quota.consume(CameraCaptureKind.INITIAL, now).denied()
        assertEquals("quota", denied.scope)
        // Six frames at 0, 3, …, 15 s; at 18 s the oldest still holds until 10 minutes after 0.
        assertEquals(600_000L - 18_000L, denied.retryAfterMs)
    }

    @Test
    fun `a new request resets the per-request counters`() {
        val quota = CameraQuota(CameraLimits())
        quota.beginRequest("r1")
        quota.consume(CameraCaptureKind.INITIAL, 0L)
        quota.consume(CameraCaptureKind.RETAKE, 3_000L)
        quota.consume(CameraCaptureKind.RETAKE, 6_000L)

        quota.beginRequest("r2")
        assertIs<CameraQuotaCheck.Allowed>(quota.consume(CameraCaptureKind.INITIAL, 60_000L))
        assertEquals("r2", quota.activeRequestId)

        quota.endRequest()
        assertTrue(quota.activeRequestId == null)
    }
}
