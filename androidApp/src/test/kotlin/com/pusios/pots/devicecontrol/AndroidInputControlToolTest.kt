// input_control through the agent's AccessibilityService seam: the capability follows the bound
// service, nothing is injected while the service is off, and every action is validated before
// it reaches the device.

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

class AndroidInputControlToolTest {
    private val root: File = Files.createTempDirectory("pots-android-input").toFile()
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

    private fun input(access: AndroidAgentAccess, args: String): JsonObject = tools(access).find("input_control")!!.handler(JsonObject(kotlinx.serialization.json.Json.parseToJsonElement(args).jsonObject))

    @Test
    fun `input_control is refused with instructions while the accessibility service is not connected`() {
        val input = FakeInput(connected = false)
        val access = AndroidAgentAccess(fileRoots = listOf(root), input = input)
        val tool = tools(access).find("input_control")!!
        assertTrue(tool.destructive, "input injection must be audited as destructive")
        assertFalse(tool.readOnly)
        val error = assertFailsWith<IllegalStateException> {
            tool.handler(
                buildJsonObject {
                    put("action", JsonPrimitive("tap"))
                    put("x", JsonPrimitive(10))
                    put("y", JsonPrimitive(20))
                },
            )
        }
        assertEquals(AndroidDeviceTools.INPUT_UNAVAILABLE_MESSAGE, error.message)
        assertTrue(error.message!!.contains("Settings → Accessibility"), error.message)
        assertTrue(error.message!!.contains("never enables accessibility"), error.message)
        assertTrue(input.taps.isEmpty(), "nothing may be injected while the service is off")
        assertFalse(detail(access)["accessibility"]!!.jsonPrimitive.content.toBoolean())
        assertFalse(detail(access)["input_control"]!!.jsonPrimitive.content.toBoolean())
        assertFalse("accessibility" in capabilities(access))
        assertFalse("input_control" in capabilities(access))
    }

    @Test
    fun `device_info reports accessibility and input_control only while the service is connected`() {
        val input = FakeInput(connected = true)
        val access = AndroidAgentAccess(fileRoots = listOf(root), input = input)
        assertTrue(detail(access)["accessibility"]!!.jsonPrimitive.content.toBoolean())
        assertTrue(detail(access)["input_control"]!!.jsonPrimitive.content.toBoolean())
        assertTrue("accessibility" in capabilities(access))
        assertTrue("input_control" in capabilities(access))
        assertTrue(detail(access)["accessibility_scope"]!!.jsonPrimitive.content.contains("AccessibilityService"))

        // The owner switches the service off: the next call reports false and refuses input.
        input.connected = false
        assertFalse(detail(access)["accessibility"]!!.jsonPrimitive.content.toBoolean())
        assertFalse("input_control" in capabilities(access))
        assertFailsWith<IllegalStateException> { input(access, """{"action":"key","key":"home"}""") }
    }

    @Test
    fun `tap and swipe reach the controller with clamped durations`() {
        val input = FakeInput(connected = true)
        val access = AndroidAgentAccess(fileRoots = listOf(root), input = input)
        val tapped = input(access, """{"action":"tap","x":120,"y":640}""")
        assertEquals("tap", tapped["action"]!!.jsonPrimitive.content)
        assertTrue(tapped["ok"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(listOf(120 to 640), input.taps)

        input(access, """{"action":"swipe","x":10,"y":20,"x2":30,"y2":40}""")
        input(access, """{"action":"swipe","x":10,"y":20,"x2":30,"y2":40,"duration_ms":1}""")
        input(access, """{"action":"swipe","x":10,"y":20,"x2":30,"y2":40,"duration_ms":999999}""")
        assertEquals(3, input.swipes.size)
        assertEquals(FakeSwipe(10, 20, 30, 40, AndroidDeviceTools.DEFAULT_INPUT_DURATION_MS), input.swipes[0])
        assertEquals(AndroidDeviceTools.MIN_INPUT_DURATION_MS, input.swipes[1].durationMs)
        assertEquals(AndroidDeviceTools.MAX_INPUT_DURATION_MS, input.swipes[2].durationMs)
    }

    @Test
    fun `every documented key maps to its wire name`() {
        val input = FakeInput(connected = true)
        val access = AndroidAgentAccess(fileRoots = listOf(root), input = input)
        assertEquals(
            listOf("back", "home", "recents", "notifications", "quick_settings", "lock_screen", "enter"),
            AndroidInputKey.wireNames,
        )
        for (wire in AndroidInputKey.wireNames) {
            input(access, """{"action":"key","key":"$wire"}""")
        }
        assertEquals(AndroidInputKey.entries.toList(), input.keys.toList())
    }

    @Test
    fun `text input is validated and forwarded`() {
        val input = FakeInput(connected = true)
        val access = AndroidAgentAccess(fileRoots = listOf(root), input = input)
        input(access, """{"action":"text","text":"привет, Pots"}""")
        assertEquals(listOf("привет, Pots"), input.texts)

        val empty = assertFailsWith<IllegalArgumentException> { input(access, """{"action":"text","text":""}""") }
        assertTrue(empty.message!!.contains("must not be empty"), empty.message)
        val long = assertFailsWith<IllegalArgumentException> {
            input(access, """{"action":"text","text":"${"a".repeat(AndroidDeviceTools.MAX_INPUT_TEXT_LENGTH + 1)}"}""")
        }
        assertTrue(long.message!!.contains("longer than ${AndroidDeviceTools.MAX_INPUT_TEXT_LENGTH}"), long.message)
        assertEquals(1, input.texts.size, "rejected text must never reach the device")
    }

    @Test
    fun `malformed actions and coordinates are rejected before the device is touched`() {
        val input = FakeInput(connected = true)
        val access = AndroidAgentAccess(fileRoots = listOf(root), input = input)

        val action = assertFailsWith<IllegalArgumentException> { input(access, """{"action":"pinch"}""") }
        assertTrue(action.message!!.contains("tap, swipe, key, text"), action.message)
        assertFailsWith<IllegalArgumentException> { input(access, """{}""") }
        assertFailsWith<IllegalArgumentException> { input(access, """{"action":"tap","x":1}""") }
        val negative = assertFailsWith<IllegalArgumentException> { input(access, """{"action":"tap","x":-5,"y":1}""") }
        assertTrue(negative.message!!.contains("non-negative"), negative.message)
        assertFailsWith<IllegalArgumentException> { input(access, """{"action":"swipe","x":1,"y":2,"x2":3}""") }
        val key = assertFailsWith<IllegalArgumentException> { input(access, """{"action":"key","key":"menu"}""") }
        assertTrue(key.message!!.contains("unknown key 'menu'"), key.message)
        assertTrue(key.message!!.contains("back, home, recents"), key.message)
        assertFailsWith<IllegalArgumentException> { input(access, """{"action":"key"}""") }
        assertTrue(input.taps.isEmpty() && input.swipes.isEmpty() && input.keys.isEmpty() && input.texts.isEmpty())
    }

    @Test
    fun `a refusal from the service is reported as an error`() {
        val input = FakeInput(connected = true)
        input.failure = IllegalStateException("tap at (5, 6) was not performed: the system cancelled the gesture")
        val access = AndroidAgentAccess(fileRoots = listOf(root), input = input)
        val error = assertFailsWith<IllegalStateException> { input(access, """{"action":"tap","x":5,"y":6}""") }
        assertTrue(error.message!!.contains("system cancelled the gesture"), error.message)
    }
}
