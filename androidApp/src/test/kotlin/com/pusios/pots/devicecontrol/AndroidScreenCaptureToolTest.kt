// screen_capture through the agent's MediaProjection seam: the capability flag follows the live
// consent, a missing or revoked grant fails with an actionable error, and a frame is returned as
// bounded base64 that fits the agent's 512 KiB response cap.

package com.pusios.pots.devicecontrol

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AndroidScreenCaptureToolTest {
    private val root: File = Files.createTempDirectory("pots-android-screen").toFile()
    private val facts =
        AndroidDeviceFacts(
            osRelease = "15",
            sdkInt = 35,
            manufacturer = "Google",
            model = "Pixel 9",
            arch = "aarch64",
            hostname = "pixel",
            rootAvailable = false,
        )

    @AfterTest
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun tools(access: AndroidAgentAccess): DeviceToolRegistry = AndroidDeviceTools.default("did-1", "cid-1", facts, access)

    private fun info(access: AndroidAgentAccess): JsonObject = tools(access).find("device_info")!!.handler(JsonObject(emptyMap()))

    private fun detail(access: AndroidAgentAccess): JsonObject = info(access)["capabilities_detail"]!!.jsonObject

    private fun capabilities(access: AndroidAgentAccess): List<String> = info(access)["capabilities"]!!.jsonArray.map { it.jsonPrimitive.content }

    @Test
    fun `screen_capture is refused with an actionable error when no grant is active`() {
        val capture = FakeScreenCapture(active = false)
        val access = AndroidAgentAccess(fileRoots = listOf(root), screenCapture = capture)
        val error = assertFailsWith<IllegalStateException> {
            tools(access).find("screen_capture")!!.handler(JsonObject(emptyMap()))
        }
        assertTrue(error.message!!.contains("screen_capture is unavailable"), error.message)
        assertTrue(error.message!!.contains("Разрешить захват экрана"), "must point to the owner's consent screen: ${error.message}")
        assertTrue(error.message!!.contains("capabilities_detail.screen_capture"), error.message)
        assertTrue(capture.requests.isEmpty(), "no frame may be requested without an active grant")
        assertFalse(detail(access)["screen_capture"]!!.jsonPrimitive.content.toBoolean())
        assertFalse(detail(access)["media_projection"]!!.jsonPrimitive.content.toBoolean())
        assertFalse("screen_capture" in capabilities(access))
        assertFalse("media_projection" in capabilities(access))
    }

    @Test
    fun `screen_capture without any hook fails with the same honest error`() {
        val access = AndroidAgentAccess(fileRoots = listOf(root))
        val error = assertFailsWith<IllegalStateException> {
            tools(access).find("screen_capture")!!.handler(JsonObject(emptyMap()))
        }
        assertEquals(AndroidDeviceTools.SCREEN_CAPTURE_UNAVAILABLE_MESSAGE, error.message)
        assertFalse(detail(access)["screen_capture"]!!.jsonPrimitive.content.toBoolean())
    }

    @Test
    fun `device_info reports screen_capture only while the grant is active`() {
        val capture = FakeScreenCapture(active = true)
        val access = AndroidAgentAccess(fileRoots = listOf(root), screenCapture = capture)
        assertTrue(detail(access)["screen_capture"]!!.jsonPrimitive.content.toBoolean())
        assertTrue(detail(access)["media_projection"]!!.jsonPrimitive.content.toBoolean())
        assertTrue("screen_capture" in capabilities(access))
        assertTrue("media_projection" in capabilities(access))
        assertTrue(
            detail(access)["screen_capture_scope"]!!.jsonPrimitive.content.contains("MediaProjection"),
            "the scope note must say what the grant is",
        )

        // The owner stops the capture (or the system revokes it): the next call reports false.
        capture.active = false
        assertFalse(detail(access)["screen_capture"]!!.jsonPrimitive.content.toBoolean())
        assertFalse(detail(access)["media_projection"]!!.jsonPrimitive.content.toBoolean())
        assertFalse("screen_capture" in capabilities(access))
        assertFailsWith<IllegalStateException> {
            tools(access).find("screen_capture")!!.handler(JsonObject(emptyMap()))
        }
    }

    @Test
    fun `screen_capture returns a base64 frame bounded to the response budget`() {
        val bytes = ByteArray(64) { (it + 1).toByte() }
        val capture = FakeScreenCapture(active = true, frame = AndroidScreenFrame("png", 720, 1600, bytes))
        val access = AndroidAgentAccess(fileRoots = listOf(root), screenCapture = capture)
        val result = tools(access).find("screen_capture")!!.handler(
            buildJsonObject {
                put("format", JsonPrimitive("png"))
                put("max_side", JsonPrimitive(900))
            },
        )
        val request = capture.requests.single()
        assertEquals("png", request.format)
        assertEquals(900, request.maxSide)
        assertEquals(AndroidDeviceTools.MAX_SCREEN_FRAME_BYTES, request.maxBytes)
        assertEquals("png", result["format"]!!.jsonPrimitive.content)
        assertEquals(720, result["width"]!!.jsonPrimitive.content.toInt())
        assertEquals(1600, result["height"]!!.jsonPrimitive.content.toInt())
        assertEquals(bytes.size, result["size_bytes"]!!.jsonPrimitive.content.toInt())
        assertTrue(DeviceSecretEncoding.unb64(result["image_base64"]!!.jsonPrimitive.content).contentEquals(bytes))
    }

    @Test
    fun `screen_capture defaults to jpeg and clamps max_side to the documented range`() {
        val capture = FakeScreenCapture(active = true)
        val access = AndroidAgentAccess(fileRoots = listOf(root), screenCapture = capture)
        val tool = tools(access).find("screen_capture")!!
        tool.handler(JsonObject(emptyMap()))
        tool.handler(buildJsonObject { put("max_side", JsonPrimitive(9_999)) })
        tool.handler(buildJsonObject { put("max_side", JsonPrimitive(10)) })
        assertEquals("jpeg", capture.requests[0].format)
        assertEquals(AndroidDeviceTools.DEFAULT_SCREEN_MAX_SIDE, capture.requests[0].maxSide)
        assertEquals(AndroidDeviceTools.MAX_SCREEN_MAX_SIDE, capture.requests[1].maxSide)
        assertEquals(AndroidDeviceTools.MIN_SCREEN_MAX_SIDE, capture.requests[2].maxSide)
    }

    @Test
    fun `screen_capture rejects an unknown format and an oversize or empty frame`() {
        val capture = FakeScreenCapture(active = true)
        val access = AndroidAgentAccess(fileRoots = listOf(root), screenCapture = capture)
        val tool = tools(access).find("screen_capture")!!

        val format = assertFailsWith<IllegalArgumentException> {
            tool.handler(buildJsonObject { put("format", JsonPrimitive("gif")) })
        }
        assertTrue(format.message!!.contains("jpeg"), format.message)

        capture.frame = AndroidScreenFrame("jpeg", 1080, 2400, ByteArray(AndroidDeviceTools.MAX_SCREEN_FRAME_BYTES + 1))
        val oversize = assertFailsWith<IllegalStateException> { tool.handler(JsonObject(emptyMap())) }
        assertTrue(oversize.message!!.contains("${AndroidDeviceTools.MAX_SCREEN_FRAME_BYTES}-byte budget"), oversize.message)
        assertTrue(oversize.message!!.contains("max_side"), oversize.message)

        capture.frame = AndroidScreenFrame("jpeg", 1080, 2400, ByteArray(0))
        val empty = assertFailsWith<IllegalStateException> { tool.handler(JsonObject(emptyMap())) }
        assertTrue(empty.message!!.contains("empty frame"), empty.message)
    }

    @Test
    fun `a revoked session error from the hook reaches the controller unchanged`() {
        val capture = FakeScreenCapture(active = true)
        capture.failure = IllegalStateException("screen capture failed: the screen mirror had no frame to give")
        val access = AndroidAgentAccess(fileRoots = listOf(root), screenCapture = capture)
        val error = assertFailsWith<IllegalStateException> {
            tools(access).find("screen_capture")!!.handler(JsonObject(emptyMap()))
        }
        assertTrue(error.message!!.contains("no frame to give"), error.message)
    }

    @Test
    fun `the frame budget keeps the response under the endpoint limit`() {
        // base64 is 4/3 of the bytes; the endpoint refuses bodies over MAX_RESPONSE_BYTES.
        val worstCaseBase64 = ((AndroidDeviceTools.MAX_SCREEN_FRAME_BYTES + 2) / 3) * 4
        assertTrue(worstCaseBase64 < DeviceControlProtocol.MAX_RESPONSE_BYTES, "base64 $worstCaseBase64 over the cap")
        val overhead = 512
        assertTrue(worstCaseBase64 + overhead < DeviceControlProtocol.MAX_RESPONSE_BYTES, "no room for the JSON envelope")
    }
}
