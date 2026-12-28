package com.pusios.pots.camera

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class HandsFreeCameraControllerTest {

    private val dispatcher = StandardTestDispatcher()
    private var now = 0L
    private val persistedLenses = mutableListOf<CameraLens>()

    private fun TestScope.createController(
        gateway: CameraGateway = FakeCameraGateway(),
        initialLens: CameraLens = CameraLens.Back,
        chatActive: Boolean = true,
        requestTimeoutMs: Long = HandsFreeCameraController.DEFAULT_REQUEST_TIMEOUT_MS,
    ): HandsFreeCameraController {
        val controller = HandsFreeCameraController(
            scope = CoroutineScope(SupervisorJob() + dispatcher),
            initialLens = initialLens,
            persistLens = { persistedLenses += it },
            requestTimeoutMs = requestTimeoutMs,
            nowMs = { now },
        )
        controller.bindGateway(gateway)
        controller.setChatActive(chatActive)
        return controller
    }

    @Test
    fun `toggle enables camera after permission and reports both lenses`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway()
        val controller = createController(gateway)

        // bindGateway already publishes support; the camera itself stays off until toggled.
        assertTrue(controller.state.value.supported)
        assertFalse(controller.state.value.enabled)

        controller.toggle()
        runCurrent()

        val state = controller.state.value
        assertTrue(state.supported)
        assertTrue(state.enabled)
        assertEquals(CameraLens.Back, state.lens)
        assertEquals(listOf(CameraLens.Back, CameraLens.Front), state.availableLenses)
        assertEquals(listOf(CameraLens.Back), gateway.started)
        assertTrue(state.canSwitchLens)
    }

    @Test
    fun `toggle off releases the camera`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway()
        val controller = createController(gateway)
        controller.toggle()
        runCurrent()

        controller.toggle()

        assertFalse(controller.state.value.enabled)
        assertEquals(1, gateway.stops)
    }

    @Test
    fun `permission denied keeps the camera off and reports the error`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway(permissionGranted = false)
        val controller = createController(gateway)

        controller.toggle()
        runCurrent()

        assertFalse(controller.state.value.enabled)
        assertEquals(CameraError.PermissionDenied, controller.state.value.error)
        assertTrue(gateway.started.isEmpty())
    }

    @Test
    fun `no camera lenses reports unavailable`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway(lenses = emptyList())
        val controller = createController(gateway)

        controller.toggle()
        runCurrent()

        assertFalse(controller.state.value.enabled)
        assertEquals(CameraError.NoCamera, controller.state.value.error)
    }

    @Test
    fun `camera cannot be enabled while the chat screen is not active`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway()
        val controller = createController(gateway, chatActive = false)

        controller.toggle()
        runCurrent()

        assertFalse(controller.state.value.enabled)
        assertTrue(gateway.started.isEmpty())
    }

    @Test
    fun `leaving the chat screen switches the camera off and releases it`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway()
        val controller = createController(gateway)
        controller.toggle()
        runCurrent()

        controller.setChatActive(false)

        assertFalse(controller.state.value.enabled)
        assertEquals(1, gateway.stops)
    }

    @Test
    fun `leaving the chat screen cancels an enable that has not finished yet`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway()
        val controller = createController(gateway)

        controller.toggle()
        controller.setChatActive(false)
        runCurrent()

        assertFalse(controller.state.value.enabled)
        assertTrue(gateway.started.isEmpty())
    }

    @Test
    fun `plain chat with the screen alive enables the camera and serves the send path and the agent`() = runTest(dispatcher) {
        // No hands-free anywhere: the only gate is the chat screen being on screen.
        val gateway = FakeCameraGateway()
        val controller = createController(gateway, chatActive = true)
        gateway.queued += sharpImage(tag = 1)
        gateway.queued += sharpImage(tag = 2)

        controller.toggle()
        runCurrent()

        assertTrue(controller.state.value.enabled)
        assertIs<CameraCaptureResult.Attached>(controller.captureForRequest())
        now = 3_000L
        assertIs<CameraCaptureResult.Attached>(controller.captureByAgent("посмотри"))
        assertEquals(2, gateway.captures)
    }

    @Test
    fun `long press switches lens and persists the choice`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway()
        val controller = createController(gateway)
        controller.toggle()
        runCurrent()

        controller.switchLens()
        runCurrent()

        assertEquals(CameraLens.Front, controller.state.value.lens)
        assertEquals(listOf(CameraLens.Front), persistedLenses)
        assertEquals(listOf(CameraLens.Back, CameraLens.Front), gateway.started)
    }

    @Test
    fun `single lens device ignores the lens switch`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway(lenses = listOf(CameraLens.Back))
        val controller = createController(gateway)
        controller.toggle()
        runCurrent()

        controller.switchLens()
        runCurrent()

        assertEquals(CameraLens.Back, controller.state.value.lens)
        assertTrue(persistedLenses.isEmpty())
    }

    @Test
    fun `initial lens falls back to what the device has`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway(lenses = listOf(CameraLens.Back))
        val controller = createController(gateway, initialLens = CameraLens.Front)

        controller.toggle()
        runCurrent()

        assertEquals(CameraLens.Back, controller.state.value.lens)
        assertEquals(listOf(CameraLens.Back), gateway.started)
    }

    @Test
    fun `capture for request with camera off is a no-op`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway()
        val controller = createController(gateway)

        assertIs<CameraCaptureResult.CameraOff>(controller.captureForRequest())
        assertEquals(0, gateway.captures)
    }

    @Test
    fun `capture for request attaches a sharp frame and updates state`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway()
        val controller = createController(gateway)
        controller.toggle()
        runCurrent()
        gateway.queued += sharpImage(tag = 7)

        val result = controller.captureForRequest()

        val attached = assertIs<CameraCaptureResult.Attached>(result)
        assertEquals(7.toByte(), attached.frame.jpegBytes.first())
        assertFalse(attached.frame.suspect)
        assertEquals(1, controller.state.value.framesCaptured)
        assertFalse(controller.state.value.lastFrameSuspect)
        assertNull(controller.state.value.error)
        assertEquals(1, gateway.captures)
    }

    @Test
    fun `blurry first shot triggers a retry and the sharp one wins`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway()
        val controller = createController(gateway)
        controller.toggle()
        runCurrent()
        gateway.queued += blurryImage(tag = 1)
        gateway.queued += sharpImage(tag = 2)

        val attached = assertIs<CameraCaptureResult.Attached>(controller.captureForRequest())

        assertEquals(2, gateway.captures)
        assertEquals(2.toByte(), attached.frame.jpegBytes.first())
        assertTrue(attached.frame.quality.verdict == FrameQualityVerdict.GOOD)
        assertFalse(attached.frame.suspect)
    }

    @Test
    fun `burst never exceeds three shots and keeps the best suspect frame`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway()
        val controller = createController(gateway)
        controller.toggle()
        runCurrent()
        gateway.queued += blurryImage(tag = 1)
        gateway.queued += darkImage(tag = 2)
        gateway.queued += blurryImage(tag = 3)

        val attached = assertIs<CameraCaptureResult.Attached>(controller.captureForRequest())

        assertEquals(3, gateway.captures)
        assertTrue(attached.frame.suspect)
        assertTrue(controller.state.value.lastFrameSuspect)
    }

    @Test
    fun `send capture is bounded by the request timeout`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway().apply { captureDelayMs = 5_000L }
        val controller = createController(gateway)
        controller.toggle()
        runCurrent()
        val startedAt = testScheduler.currentTime

        val result = controller.captureForRequest()

        assertIs<CameraCaptureResult.Failed>(result)
        assertEquals(CameraError.Timeout, (result as CameraCaptureResult.Failed).error)
        assertEquals(HandsFreeCameraController.DEFAULT_REQUEST_TIMEOUT_MS, testScheduler.currentTime - startedAt)
        assertFalse(controller.state.value.capturing)
    }

    @Test
    fun `burst timeout delivers the best frame already shot as suspect`() = runTest(dispatcher) {
        // First shot lands immediately (blurry, so the burst asks for a retry); the second
        // shutter does not fit the 1.2 s budget. The first frame must not be thrown away.
        val gateway = FakeCameraGateway()
        gateway.captureDelaysMs += listOf(0L, 5_000L)
        gateway.queued += blurryImage(tag = 1)
        val controller = createController(gateway)
        controller.toggle()
        runCurrent()
        val startedAt = testScheduler.currentTime

        val result = controller.captureForRequest()

        val attached = assertIs<CameraCaptureResult.Attached>(result)
        assertEquals(1.toByte(), attached.frame.jpegBytes.first())
        assertTrue(attached.frame.suspect)
        assertTrue(controller.state.value.lastFrameSuspect)
        assertEquals(1, controller.state.value.framesCaptured)
        assertEquals(HandsFreeCameraController.DEFAULT_REQUEST_TIMEOUT_MS, testScheduler.currentTime - startedAt)
        assertNull(controller.state.value.error)
        assertFalse(controller.state.value.capturing)
    }

    @Test
    fun `parallel captures are serialized so the shutter is never opened twice`() = runTest(dispatcher) {
        // A send-time capture takes 4 s; an agent retake arrives 3 s into it (past the 2.5 s
        // cooldown). Without the mutex around the whole capture the retake would open a second
        // shutter on top of the first one and race the quota counters.
        val gateway = FakeCameraGateway().apply { captureDelayMs = 4_000L }
        val controller = createController(gateway, requestTimeoutMs = 10_000L)
        controller.toggle()
        runCurrent()

        val sendJob = backgroundScope.launch { controller.captureForRequest() }
        runCurrent()
        advanceTimeBy(3_000L)
        runCurrent()
        now = 3_000L
        val retakeJob = backgroundScope.launch { controller.captureByAgent("ещё кадр") }
        runCurrent()

        assertEquals(1, gateway.maxConcurrentCaptures)
        assertEquals(1, gateway.captures, "the retake waits for the in-flight send capture")

        advanceTimeBy(6_000L)
        runCurrent()
        sendJob.join()
        retakeJob.join()

        assertEquals(1, gateway.maxConcurrentCaptures)
        assertEquals(2, gateway.captures)
        assertFalse(controller.state.value.capturing)
        assertFalse(controller.state.value.agentCapturing)
    }

    @Test
    fun `parallel agent captures are serialized so both shutters never overlap`() = runTest(dispatcher) {
        // Two camera_capture calls from the same assistant message: without the mutex around
        // the whole agent capture the second would open the shutter while the first is still
        // inside it and race the quota counters.
        val gateway = FakeCameraGateway().apply { captureDelayMs = 4_000L }
        val controller = createController(gateway, requestTimeoutMs = 10_000L)
        controller.toggle()
        runCurrent()

        val firstJob = backgroundScope.launch { controller.captureByAgent("первый кадр") }
        runCurrent()
        advanceTimeBy(3_000L)
        runCurrent()
        now = 3_000L
        val secondJob = backgroundScope.launch { controller.captureByAgent("второй кадр") }
        runCurrent()

        assertEquals(1, gateway.maxConcurrentCaptures)
        assertEquals(1, gateway.captures, "the second agent capture waits for the running shutter")

        advanceTimeBy(6_000L)
        runCurrent()
        firstJob.join()
        secondJob.join()

        assertEquals(1, gateway.maxConcurrentCaptures)
        assertEquals(2, gateway.captures)
        assertFalse(controller.state.value.capturing)
        assertFalse(controller.state.value.agentCapturing)
    }

    @Test
    fun `failed shutter does not spend the quota`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway().apply { captureFails = true }
        val controller = createController(gateway)
        controller.toggle()
        runCurrent()

        assertIs<CameraCaptureResult.Failed>(controller.captureForRequest())
        controller.clearError()

        // Same moment, no cooldown waited: a shutter that produced no frame must not burn
        // the request slot or start the global cooldown.
        gateway.captureFails = false
        assertIs<CameraCaptureResult.Attached>(controller.captureForRequest())
        assertEquals(1, controller.state.value.framesCaptured)
    }

    @Test
    fun `shutter failure returns a failed result and clears capturing`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway().apply { captureFails = true }
        val controller = createController(gateway)
        controller.toggle()
        runCurrent()

        val result = controller.captureForRequest()

        assertEquals(CameraError.CaptureFailed, (assertIs<CameraCaptureResult.Failed>(result)).error)
        assertEquals(CameraError.CaptureFailed, controller.state.value.error)
        assertFalse(controller.state.value.capturing)
        controller.clearError()
        assertNull(controller.state.value.error)
    }

    @Test
    fun `agent capture requires an enabled camera on an active chat screen`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway()
        val controller = createController(gateway)

        val off = assertIs<CameraCaptureResult.Failed>(controller.captureByAgent("нужно посмотреть"))
        assertEquals(CameraError.NotAvailable, off.error)
        assertNull(off.limit)

        controller.toggle()
        runCurrent()
        controller.setChatActive(false)
        val leftScreen = assertIs<CameraCaptureResult.Failed>(controller.captureByAgent("нужно посмотреть"))
        assertEquals(CameraError.NotAvailable, leftScreen.error)
        assertEquals(0, gateway.captures)
    }

    @Test
    fun `agent gets one initial plus two retakes then a structured limit error`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway()
        val controller = createController(gateway)
        controller.toggle()
        runCurrent()

        assertIs<CameraCaptureResult.Attached>(controller.captureForRequest())
        now = 3_000L
        assertIs<CameraCaptureResult.Attached>(controller.captureByAgent("пересъёмка 1"))
        now = 6_000L
        assertIs<CameraCaptureResult.Attached>(controller.captureByAgent("пересъёмка 2"))
        now = 9_000L

        val limited = assertIs<CameraCaptureResult.Failed>(controller.captureByAgent("пересъёмка 3"))
        val limit = assertNotNull(limited.limit)
        assertEquals(CameraLimitError.CODE, limit.code)
        assertEquals("request", limit.scope)
        assertEquals(3, gateway.captures)
        assertNull(controller.state.value.error)
    }

    @Test
    fun `agent retake inside the cooldown is denied without a shutter`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway()
        val controller = createController(gateway)
        controller.toggle()
        runCurrent()
        assertIs<CameraCaptureResult.Attached>(controller.captureForRequest())

        val limited = assertIs<CameraCaptureResult.Failed>(controller.captureByAgent("сразу же"))
        val limit = assertNotNull(limited.limit)
        assertEquals("cooldown", limit.scope)
        assertNotNull(limit.retryAfterMs)
        assertEquals(1, gateway.captures)
    }

    @Test
    fun `agent capture marks agentCapturing while the shutter is open`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway().apply { captureDelayMs = 100L }
        val controller = createController(gateway)
        controller.toggle()
        runCurrent()

        val job = backgroundScope.launch { controller.captureByAgent("кадр", waitMs = 200L) }
        advanceTimeBy(250L)
        runCurrent()

        assertTrue(controller.state.value.capturing)
        assertTrue(controller.state.value.agentCapturing)

        advanceTimeBy(1_000L)
        runCurrent()
        job.join()
        assertFalse(controller.state.value.capturing)
        assertFalse(controller.state.value.agentCapturing)
    }

    @Test
    fun `duplicate consecutive frames are flagged suspect`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway()
        val controller = createController(gateway)
        controller.toggle()
        runCurrent()
        gateway.queued += sharpImage(tag = 1)
        gateway.queued += sharpImage(tag = 1)
        gateway.queued += sharpImage(tag = 1)
        gateway.queued += sharpImage(tag = 1)

        val first = assertIs<CameraCaptureResult.Attached>(controller.captureForRequest())
        assertFalse(first.frame.suspect)

        now = 3_000L
        val second = assertIs<CameraCaptureResult.Attached>(controller.captureByAgent("ещё раз"))
        assertTrue(second.frame.quality.duplicate)
        assertTrue(second.frame.suspect)
    }

    @Test
    fun `selectLens front switches the gateway and persists the choice`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway()
        val controller = createController(gateway)
        controller.toggle()
        runCurrent()

        controller.selectLens(CameraLens.Front)
        runCurrent()

        assertEquals(CameraLens.Front, controller.state.value.lens)
        assertEquals(listOf(CameraLens.Front), persistedLenses)
        assertEquals(listOf(CameraLens.Back, CameraLens.Front), gateway.started)
        assertNull(controller.state.value.error)
    }

    @Test
    fun `selectLens back returns to the main camera`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway()
        val controller = createController(gateway)
        controller.toggle()
        runCurrent()
        controller.selectLens(CameraLens.Front)
        runCurrent()

        controller.selectLens(CameraLens.Back)
        runCurrent()

        assertEquals(CameraLens.Back, controller.state.value.lens)
        assertEquals(listOf(CameraLens.Front, CameraLens.Back), persistedLenses)
        assertEquals(listOf(CameraLens.Back, CameraLens.Front, CameraLens.Back), gateway.started)
    }

    @Test
    fun `selectLens with the lens already in use does not restart the gateway`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway()
        val controller = createController(gateway)
        controller.toggle()
        runCurrent()

        controller.selectLens(CameraLens.Back)
        runCurrent()

        assertEquals(listOf(CameraLens.Back), gateway.started)
        assertTrue(persistedLenses.isEmpty())
        assertEquals(CameraLens.Back, controller.state.value.lens)
    }

    @Test
    fun `selectLens of an unavailable lens is a no-op`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway(lenses = listOf(CameraLens.Back))
        val controller = createController(gateway)
        controller.toggle()
        runCurrent()

        controller.selectLens(CameraLens.Front)
        runCurrent()

        assertEquals(CameraLens.Back, controller.state.value.lens)
        assertEquals(listOf(CameraLens.Back), gateway.started)
        assertTrue(persistedLenses.isEmpty())
        assertNull(controller.state.value.error)
    }

    @Test
    fun `selectLens with the camera off is a no-op`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway()
        val controller = createController(gateway)

        controller.selectLens(CameraLens.Front)
        runCurrent()

        assertEquals(CameraLens.Back, controller.state.value.lens)
        assertTrue(gateway.started.isEmpty())
        assertTrue(persistedLenses.isEmpty())
        assertFalse(controller.state.value.enabled)
    }

    @Test
    fun `selectLens reports StartFailed and keeps the previous lens when the gateway refuses`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway()
        val controller = createController(gateway)
        controller.toggle()
        runCurrent()
        gateway.failStart = true

        controller.selectLens(CameraLens.Front)
        runCurrent()

        assertEquals(CameraError.StartFailed, controller.state.value.error)
        assertEquals(CameraLens.Back, controller.state.value.lens)
        assertTrue(persistedLenses.isEmpty())
    }

    @Test
    fun `send capture stamps the delivery time and is not marked as agent`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway()
        val controller = createController(gateway)
        controller.toggle()
        runCurrent()
        now = 4_200L

        assertIs<CameraCaptureResult.Attached>(controller.captureForRequest())

        val state = controller.state.value
        assertEquals(1, state.framesCaptured)
        assertEquals(4_200L, state.lastFrameDeliveredAtMs)
        assertFalse(state.lastFrameDeliveredByAgent)
    }

    @Test
    fun `agent capture stamps the delivery time and marks the frame as agent`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway()
        val controller = createController(gateway)
        controller.toggle()
        runCurrent()
        now = 1_000L
        assertIs<CameraCaptureResult.Attached>(controller.captureForRequest())

        now = 4_000L
        assertIs<CameraCaptureResult.Attached>(controller.captureByAgent("посмотри"))

        val state = controller.state.value
        assertEquals(2, state.framesCaptured)
        assertEquals(4_000L, state.lastFrameDeliveredAtMs)
        assertTrue(state.lastFrameDeliveredByAgent)
    }

    @Test
    fun `failed capture never moves the delivery signal`() = runTest(dispatcher) {
        val gateway = FakeCameraGateway().apply { captureFails = true }
        val controller = createController(gateway)
        controller.toggle()
        runCurrent()
        now = 9_000L

        assertIs<CameraCaptureResult.Failed>(controller.captureForRequest())

        assertEquals(0, controller.state.value.framesCaptured)
        assertNull(controller.state.value.lastFrameDeliveredAtMs)
        assertFalse(controller.state.value.lastFrameDeliveredByAgent)
    }
}
