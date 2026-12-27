package com.pusios.pots.tools

import com.pusios.pots.camera.CameraFrameInbox
import com.pusios.pots.camera.CameraLens
import com.pusios.pots.camera.FakeCameraGateway
import com.pusios.pots.camera.HandsFreeCameraController
import com.pusios.pots.camera.blurryImage
import com.pusios.pots.camera.sharpImage
import com.pusios.pots.network.tools.Tool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class CameraCaptureToolTest {

    private val dispatcher = StandardTestDispatcher()
    private var now = 0L
    private lateinit var gateway: FakeCameraGateway
    private lateinit var controller: HandsFreeCameraController
    private lateinit var inbox: CameraFrameInbox

    private fun TestScope.setUp(handsFreeActive: Boolean = true): Tool {
        gateway = FakeCameraGateway()
        inbox = CameraFrameInbox()
        controller = HandsFreeCameraController(
            scope = CoroutineScope(SupervisorJob() + dispatcher),
            nowMs = { now },
        )
        controller.bindGateway(gateway)
        controller.setHandsFreeActive(handsFreeActive)
        return CameraCaptureTool.create(controller, inbox)
    }

    private suspend fun Tool.call(vararg args: Pair<String, Any>): Map<String, Any> {
        @Suppress("UNCHECKED_CAST")
        return execute(mapOf(*args)) as Map<String, Any>
    }

    @Test
    fun `tool metadata advertises the id and toggleable flag`() {
        assertEquals("camera_capture", CameraCaptureTool.ID)
        assertEquals("camera_capture", CameraCaptureTool.toolInfo.id)
        assertTrue(CameraCaptureTool.toolInfo.userToggleable)
    }

    @Test
    fun `camera off returns a structured camera_unavailable error`() = runTest(dispatcher) {
        val tool = setUp()

        val result = tool.call("reason" to "прочитать этикетку")

        assertEquals(false, result["success"])
        assertEquals("camera_unavailable", result.errorCode())
    }

    @Test
    fun `missing reason is an invalid arguments error without a shutter`() = runTest(dispatcher) {
        val tool = setUp()
        controller.toggle()
        runCurrent()

        val result = tool.call()

        assertEquals(false, result["success"])
        assertEquals("invalid_arguments", result.errorCode())
        assertEquals(0, gateway.captures)
    }

    @Test
    fun `successful capture pushes the frame into the inbox and reports quality`() = runTest(dispatcher) {
        val tool = setUp()
        controller.toggle()
        runCurrent()
        gateway.queued += sharpImage()

        val result = tool.call("reason" to "прочитать этикетку", "note" to "наведи на штрих-код", "wait_ms" to 0)

        assertEquals(true, result["success"])
        assertEquals("image/jpeg", result["mime_type"])
        assertEquals("back", result["lens"])
        assertEquals(false, result["suspect"])
        assertEquals(true, result["image_attached"])
        val quality = result["quality"] as Map<*, *>
        assertEquals("good", quality["verdict"])
        assertFalse(quality["duplicate"] as Boolean)

        val frame = inbox.peek().single()
        assertEquals("frame-1", frame.id)
        assertTrue("прочитать этикетку" in (frame.reason ?: ""))
        assertTrue("наведи на штрих-код" in (frame.reason ?: ""))
    }

    @Test
    fun `blurry frame is retried inside one tool call and the sharp frame is stored`() = runTest(dispatcher) {
        val tool = setUp()
        controller.toggle()
        runCurrent()
        gateway.queued += blurryImage()
        gateway.queued += sharpImage()

        val result = tool.call("reason" to "посмотреть")

        assertEquals(true, result["success"])
        assertEquals(2, gateway.captures)
        assertEquals("good", (result["quality"] as Map<*, *>)["verdict"])
    }

    @Test
    fun `exhausted request limit returns camera_limit_reached with scope and retry delay`() = runTest(dispatcher) {
        val tool = setUp()
        controller.toggle()
        runCurrent()
        now = 0L
        assertTrue(controller.captureForRequest() is com.pusios.pots.camera.CameraCaptureResult.Attached)
        now = 3_000L
        assertEquals(true, tool.call("reason" to "1")["success"])
        now = 6_000L
        assertEquals(true, tool.call("reason" to "2")["success"])
        now = 9_000L

        val result = tool.call("reason" to "3")

        assertEquals(false, result["success"])
        assertEquals("camera_limit_reached", result.errorCode())
        val error = result["error"] as Map<*, *>
        assertEquals("request", error["scope"])
        assertEquals(3, gateway.captures)
    }

    @Test
    fun `cooldown returns retry_after_ms`() = runTest(dispatcher) {
        val tool = setUp()
        controller.toggle()
        runCurrent()
        assertTrue(controller.captureForRequest() is com.pusios.pots.camera.CameraCaptureResult.Attached)

        val result = tool.call("reason" to "сразу")

        assertEquals(false, result["success"])
        assertEquals("camera_limit_reached", result.errorCode())
        val error = result["error"] as Map<*, *>
        assertEquals("cooldown", error["scope"])
        assertEquals(2_500L, error["retry_after_ms"])
    }

    @Test
    fun `camera outside hands-free is unavailable even when support exists`() = runTest(dispatcher) {
        val tool = setUp(handsFreeActive = false)

        val result = tool.call("reason" to "снимок")

        assertEquals(false, result["success"])
        assertEquals("camera_unavailable", result.errorCode())
        assertEquals(0, gateway.captures)
    }

    @Test
    fun `tool is offered to the model only while the camera is switched on`() = runTest(dispatcher) {
        setUp()
        val settings = com.pusios.pots.data.AppSettings(com.russhwolf.settings.MapSettings())
        assertFalse(shouldOfferCameraTool(controller, settings))

        controller.setHandsFreeActive(true)
        controller.toggle()
        runCurrent()
        assertTrue(shouldOfferCameraTool(controller, settings))

        settings.setToolEnabled(CameraCaptureTool.ID, false)
        assertFalse(shouldOfferCameraTool(controller, settings))
        assertFalse(shouldOfferCameraTool(null, settings))
    }

    @Test
    fun `lens of the capture follows the selected camera`() = runTest(dispatcher) {
        val tool = setUp()
        controller.toggle()
        runCurrent()
        controller.switchLens()
        runCurrent()
        assertEquals(CameraLens.Front, controller.state.value.lens)

        val result = tool.call("reason" to "посмотреть")

        assertEquals("front", result["lens"])
    }

    private fun Map<String, Any>.errorCode(): String? = (this["error"] as? Map<*, *>)?.get("code") as? String
}
