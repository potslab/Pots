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

    private fun TestScope.setUp(
        chatActive: Boolean = true,
        delivery: () -> com.pusios.pots.camera.CameraDeliveryInfo = {
            com.pusios.pots.camera.CameraDeliveryInfo(
                route = com.pusios.pots.camera.CameraVisionRoute.DIRECT_IMAGE,
                inCurrentTurn = true,
            )
        },
    ): Tool {
        gateway = FakeCameraGateway()
        inbox = CameraFrameInbox()
        controller = HandsFreeCameraController(
            scope = CoroutineScope(SupervisorJob() + dispatcher),
            nowMs = { now },
        )
        controller.bindGateway(gateway)
        controller.setChatActive(chatActive)
        return CameraCaptureTool.create(controller, inbox, delivery)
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
    fun `tool contract speaks about the chat and never about Hands-Free`() = runTest(dispatcher) {
        val tool = setUp()

        assertFalse("Hands-Free" in CameraCaptureTool.toolInfo.description)
        assertFalse("Hands-Free" in tool.schema.description)

        val result = tool.call("reason" to "посмотреть")

        assertEquals("camera_unavailable", result.errorCode())
        val message = (result["error"] as Map<*, *>)["message"] as String
        assertFalse("Hands-Free" in message)
        assertTrue("кнопкой камеры" in message, message)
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
        assertEquals("direct_image", result["delivery"])
        assertEquals(true, result["visible_in_current_turn"])
        val quality = result["quality"] as Map<*, *>
        assertEquals("good", quality["verdict"])
        assertFalse(quality["duplicate"] as Boolean)

        val frame = inbox.peek().single()
        assertEquals("frame-1", frame.id)
        assertTrue("прочитать этикетку" in (frame.reason ?: ""))
        assertTrue("наведи на штрих-код" in (frame.reason ?: ""))
    }

    @Test
    fun `text only route does not claim the picture is attached`() = runTest(dispatcher) {
        val tool = setUp(
            delivery = {
                com.pusios.pots.camera.CameraDeliveryInfo(
                    route = com.pusios.pots.camera.CameraVisionRoute.TEXT_ONLY,
                    inCurrentTurn = true,
                )
            },
        )
        controller.toggle()
        runCurrent()
        gateway.queued += sharpImage()

        val result = tool.call("reason" to "посмотреть")

        assertEquals(true, result["success"])
        assertEquals(false, result["image_attached"])
        assertEquals("text_only", result["delivery"])
        val note = result["note"] as String
        assertTrue("not attached" in note, note)
        assertTrue("text only" in note, note)
    }

    @Test
    fun `local description route reports that the image itself is not attached`() = runTest(dispatcher) {
        val tool = setUp(
            delivery = {
                com.pusios.pots.camera.CameraDeliveryInfo(
                    route = com.pusios.pots.camera.CameraVisionRoute.LOCAL_DESCRIPTION,
                    inCurrentTurn = true,
                )
            },
        )
        controller.toggle()
        runCurrent()
        gateway.queued += sharpImage()

        val result = tool.call("reason" to "посмотреть")

        assertEquals(true, result["success"])
        assertEquals(false, result["image_attached"])
        assertEquals("local_description", result["delivery"])
        val note = result["note"] as String
        assertTrue("not attached" in note, note)
        assertTrue("local vision description" in note, note)
    }

    @Test
    fun `on-device route says the frame is visible on the next turn`() = runTest(dispatcher) {
        val tool = setUp(
            delivery = {
                com.pusios.pots.camera.CameraDeliveryInfo(
                    route = com.pusios.pots.camera.CameraVisionRoute.DIRECT_IMAGE,
                    inCurrentTurn = false,
                )
            },
        )
        controller.toggle()
        runCurrent()
        gateway.queued += sharpImage()

        val result = tool.call("reason" to "посмотреть")

        assertEquals(true, result["image_attached"])
        assertEquals(false, result["visible_in_current_turn"])
        assertTrue("next turn" in (result["note"] as String))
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
    fun `camera capture is unavailable when the chat screen is not active`() = runTest(dispatcher) {
        val tool = setUp(chatActive = false)

        controller.toggle()
        runCurrent()
        assertFalse(controller.state.value.enabled, "a screen that is gone cannot switch the camera on")

        val result = tool.call("reason" to "снимок")

        assertEquals(false, result["success"])
        assertEquals("camera_unavailable", result.errorCode())
        assertEquals(0, gateway.captures)
    }

    @Test
    fun `capture works in the plain chat while the camera is on`() = runTest(dispatcher) {
        val tool = setUp()
        controller.toggle()
        runCurrent()
        gateway.queued += sharpImage()

        val result = tool.call("reason" to "прочитать этикетку")

        assertEquals(true, result["success"])
        assertEquals("frame-1", inbox.peek().single().id)
    }

    @Test
    fun `tool is offered to the model only while the camera is switched on`() = runTest(dispatcher) {
        setUp()
        val settings = com.pusios.pots.data.AppSettings(com.russhwolf.settings.MapSettings())
        assertFalse(shouldOfferCameraTool(controller, settings))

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
