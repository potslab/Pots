package com.pusios.pots.camera

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The camera button's indicator dot: lit while a shutter is open, lit for a short afterglow
 * once a frame actually reached the chat, dim otherwise. Anchored to the delivery stamp, never
 * to `capturing` alone.
 */
class CameraFrameDotStateTest {

    private fun delivered(atMs: Long) = HandsFreeCameraState(
        supported = true,
        enabled = true,
        lens = CameraLens.Back,
        availableLenses = listOf(CameraLens.Back, CameraLens.Front),
        framesCaptured = 1,
        lastFrameDeliveredAtMs = atMs,
    )

    @Test
    fun `camera on without a delivery shows the idle badge`() {
        val state = HandsFreeCameraState(supported = true, enabled = true)
        assertEquals(CameraFrameDotState.Idle, cameraFrameDotState(state, nowMs = 10_000L))
    }

    @Test
    fun `open shutter wins over the afterglow`() {
        val capturing = delivered(atMs = 1_000L).copy(capturing = true)
        assertEquals(CameraFrameDotState.Capturing, cameraFrameDotState(capturing, nowMs = 1_100L))

        val agentCapturing = delivered(atMs = 1_000L).copy(agentCapturing = true)
        assertEquals(CameraFrameDotState.Capturing, cameraFrameDotState(agentCapturing, nowMs = 1_100L))
    }

    @Test
    fun `delivered frame glows through the afterglow window and then fades`() {
        val state = delivered(atMs = 1_000L)

        assertEquals(CameraFrameDotState.Delivered, cameraFrameDotState(state, nowMs = 1_000L))
        assertEquals(CameraFrameDotState.Delivered, cameraFrameDotState(state, nowMs = 1_000L + CAMERA_FRAME_AFTERGLOW_MS))
        assertEquals(CameraFrameDotState.Idle, cameraFrameDotState(state, nowMs = 1_001L + CAMERA_FRAME_AFTERGLOW_MS))
    }

    @Test
    fun `agent delivery uses the same afterglow as the send path`() {
        val agent = delivered(atMs = 5_000L).copy(lastFrameDeliveredByAgent = true)

        assertEquals(CameraFrameDotState.Delivered, cameraFrameDotState(agent, nowMs = 5_400L))
        assertEquals(CameraFrameDotState.Idle, cameraFrameDotState(agent, nowMs = 6_600L))
    }

    @Test
    fun `a clock reading before the stamp is treated as idle`() {
        val state = delivered(atMs = 5_000L)
        assertEquals(CameraFrameDotState.Idle, cameraFrameDotState(state, nowMs = 4_000L))
    }
}
