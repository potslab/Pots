// screen_capture through the agent's MediaProjection seam: the capability flag follows the live
// consent, a missing or revoked grant fails with an actionable error, and a frame is returned as
// bounded base64 that fits the agent's 512 KiB response cap.

package com.pusios.pots.devicecontrol

import kotlinx.serialization.json.Json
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
import kotlin.test.assertNotNull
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

    private fun endpointFor(tools: DeviceToolRegistry): DeviceMcpEndpoint {
        val controller = ControllerIdentity.create()
        val provisioned =
            DeviceAgentProvisioning.provision(
                provisioning = controller.issueProvisioning(nowSeconds = NOW),
                os = DeviceOs.Android,
                name = "Pixel 9",
                privilege = PrivilegeLevel.User,
                nowSeconds = NOW,
                identity = AgentIdentity.generate(),
            )
        return DeviceMcpEndpoint(provisioned.announcement, tools, DeviceAuditLog(), clock = { NOW })
    }

    /** One real `tools/call` for `screen_capture`, exactly as the controller sends it. */
    private fun screenCall(endpoint: DeviceMcpEndpoint): DeviceHttpResponse {
        val body =
            buildJsonObject {
                put("jsonrpc", JsonPrimitive("2.0"))
                put("id", JsonPrimitive(1))
                put("method", JsonPrimitive("tools/call"))
                put(
                    "params",
                    buildJsonObject {
                        put("name", JsonPrimitive("screen_capture"))
                        put("arguments", JsonObject(emptyMap()))
                        put(
                            "_meta",
                            buildJsonObject {
                                put("io.modelcontextprotocol/protocolVersion", JsonPrimitive(DeviceControlProtocol.VERSION))
                                put("io.modelcontextprotocol/clientCapabilities", buildJsonObject {})
                            },
                        )
                    },
                )
            }.toString()
        return endpoint.handle(
            DeviceHttpRequest(
                method = "POST",
                headers =
                mapOf(
                    "mcp-protocol-version" to DeviceControlProtocol.VERSION,
                    "mcp-method" to "tools/call",
                    "mcp-name" to "screen_capture",
                ),
                body = body,
            ),
        )
    }

    private fun JsonObject.resultOrNull(): JsonObject? = this["result"]?.jsonObject

    private fun JsonObject.toolText(): String = this["content"]!!.jsonArray.single().jsonObject["text"]!!.jsonPrimitive.content

    @Test
    fun `a frame at the budget survives the real endpoint with both copies of the result`() {
        // The endpoint serialises a tool result twice (content[0].text and structuredContent), so
        // the base64 frame travels twice in one response body. The budget only means something
        // when measured through the real endpoint, not by hand arithmetic on a single copy.
        val frame = ByteArray(AndroidDeviceTools.MAX_SCREEN_FRAME_BYTES) { (it % 251).toByte() }
        val capture = FakeScreenCapture(active = true, frame = AndroidScreenFrame("jpeg", 720, 1600, frame))
        val endpoint = endpointFor(tools(AndroidAgentAccess(fileRoots = listOf(root), screenCapture = capture)))

        val response = screenCall(endpoint)
        assertEquals(200, response.status)
        val bodyBytes = response.body.encodeToByteArray().size
        assertTrue(
            bodyBytes <= DeviceControlProtocol.MAX_RESPONSE_BYTES,
            "a frame at the budget produced $bodyBytes bytes, over the ${DeviceControlProtocol.MAX_RESPONSE_BYTES}-byte cap",
        )
        assertFalse(
            response.body.contains("exceeds the agent limit"),
            "the endpoint replaced the result: ${response.body.take(200)}",
        )
        val result = assertNotNull(Json.parseToJsonElement(response.body).jsonObject.resultOrNull())
        assertEquals(false, result["isError"]!!.jsonPrimitive.content.toBoolean(), response.body.take(300))
        val expected = DeviceSecretEncoding.b64(frame)
        assertTrue(
            bodyBytes > 2 * expected.length,
            "the body must carry both copies of the frame: $bodyBytes bytes for ${expected.length} base64 chars",
        )
        val structured = result["structuredContent"]!!.jsonObject
        assertEquals(expected, structured["image_base64"]!!.jsonPrimitive.content)
        val text = Json.parseToJsonElement(result.toolText()).jsonObject
        assertEquals(expected, text["image_base64"]!!.jsonPrimitive.content)
        assertEquals(AndroidDeviceTools.MAX_SCREEN_FRAME_BYTES, structured["size_bytes"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun `a frame one byte over the budget is refused by the tool, not by the endpoint`() {
        val frame = ByteArray(AndroidDeviceTools.MAX_SCREEN_FRAME_BYTES + 1)
        val capture = FakeScreenCapture(active = true, frame = AndroidScreenFrame("jpeg", 720, 1600, frame))
        val endpoint = endpointFor(tools(AndroidAgentAccess(fileRoots = listOf(root), screenCapture = capture)))

        val response = screenCall(endpoint)
        assertEquals(200, response.status)
        assertFalse(
            response.body.contains("exceeds the agent limit"),
            "the endpoint must not be the one refusing an oversized frame: ${response.body.take(200)}",
        )
        val result = assertNotNull(Json.parseToJsonElement(response.body).jsonObject.resultOrNull())
        assertEquals(true, result["isError"]!!.jsonPrimitive.content.toBoolean())
        assertTrue(
            result.toolText().contains("${AndroidDeviceTools.MAX_SCREEN_FRAME_BYTES}-byte budget"),
            result.toolText(),
        )
    }

    private companion object {
        const val NOW = 1_800_000_000L
    }
}
