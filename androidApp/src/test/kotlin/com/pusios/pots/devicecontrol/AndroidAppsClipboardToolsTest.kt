// app_list/app_launch and clipboard_get/clipboard_set: the PackageManager and ClipboardManager
// seams, with the Android 10+ clipboard focus rule reported honestly instead of faked.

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

class AndroidAppsClipboardToolsTest {
    private val root: File = Files.createTempDirectory("pots-android-apps").toFile()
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

    private fun call(
        access: AndroidAgentAccess,
        tool: String,
        args: JsonObject = JsonObject(emptyMap()),
    ): JsonObject = tools(access).find(tool)!!.handler(args)

    @Test
    fun `app_list returns launchable apps and filters case-insensitively`() {
        val apps = FakeApps()
        val access = AndroidAgentAccess(fileRoots = listOf(root), apps = apps)
        assertTrue(detail(access)["app_list"]!!.jsonPrimitive.content.toBoolean())
        assertTrue(detail(access)["app_launch"]!!.jsonPrimitive.content.toBoolean())
        assertFalse(detail(access)["app_install"]!!.jsonPrimitive.content.toBoolean(), "app_install is never offered")
        assertTrue(detail(access)["app_install_scope"]!!.jsonPrimitive.content.contains("not offered"), "scope note")
        assertTrue("app_list" in capabilities(access))
        assertTrue("app_launch" in capabilities(access))
        assertFalse("app_install" in capabilities(access))

        val all = call(access, "app_list")
        val packages = all["apps"]!!.jsonArray.map { it.jsonObject["package"]!!.jsonPrimitive.content }
        assertEquals(listOf("com.example.notes", "org.mozilla.firefox"), packages)
        assertEquals(2, all["total"]!!.jsonPrimitive.content.toInt())
        assertFalse(all["truncated"]!!.jsonPrimitive.content.toBoolean())
        assertEquals("Notes", all["apps"]!!.jsonArray[0].jsonObject["label"]!!.jsonPrimitive.content)

        val filtered = call(access, "app_list", buildJsonObject { put("query", JsonPrimitive("FIRE")) })
        assertEquals(1, filtered["total"]!!.jsonPrimitive.content.toInt())
        assertEquals(
            "org.mozilla.firefox",
            filtered["apps"]!!.jsonArray.single().jsonObject["package"]!!.jsonPrimitive.content,
        )
        val byPackage = call(access, "app_list", buildJsonObject { put("query", JsonPrimitive("example")) })
        assertEquals(1, byPackage["total"]!!.jsonPrimitive.content.toInt())

        val limited = call(access, "app_list", buildJsonObject { put("limit", JsonPrimitive(1)) })
        assertEquals(1, limited["apps"]!!.jsonArray.size)
        assertTrue(limited["truncated"]!!.jsonPrimitive.content.toBoolean())
    }

    @Test
    fun `app_list and app_launch fail honestly without a PackageManager hook`() {
        val access = AndroidAgentAccess(fileRoots = listOf(root))
        assertFalse(detail(access)["app_list"]!!.jsonPrimitive.content.toBoolean())
        assertFalse(detail(access)["app_launch"]!!.jsonPrimitive.content.toBoolean())
        val list = assertFailsWith<IllegalStateException> { call(access, "app_list") }
        assertEquals(AndroidDeviceTools.APPS_UNAVAILABLE_MESSAGE, list.message)
        val launch = assertFailsWith<IllegalStateException> {
            call(access, "app_launch", buildJsonObject { put("package", JsonPrimitive("com.example.notes")) })
        }
        assertEquals(AndroidDeviceTools.APPS_UNAVAILABLE_MESSAGE, launch.message)
    }

    @Test
    fun `app_launch starts only launchable apps`() {
        val apps = FakeApps()
        val access = AndroidAgentAccess(fileRoots = listOf(root), apps = apps)
        val launched = call(access, "app_launch", buildJsonObject { put("package", JsonPrimitive("com.example.notes")) })
        assertEquals("com.example.notes", launched["launched"]!!.jsonPrimitive.content)
        assertEquals(listOf("com.example.notes"), apps.launched)

        val unknown = assertFailsWith<IllegalArgumentException> {
            call(access, "app_launch", buildJsonObject { put("package", JsonPrimitive("com.evil.injector")) })
        }
        assertTrue(unknown.message!!.contains("not a launchable app"), unknown.message)
        assertTrue(unknown.message!!.contains("app_install is not offered"), unknown.message)
        assertEquals(listOf("com.example.notes"), apps.launched, "a refused package must never be started")

        assertFailsWith<IllegalArgumentException> { call(access, "app_launch") }
        apps.failure = IllegalStateException("app 'com.example.notes' has no launcher activity the agent can start")
        val failed = assertFailsWith<IllegalStateException> {
            call(access, "app_launch", buildJsonObject { put("package", JsonPrimitive("com.example.notes")) })
        }
        assertTrue(failed.message!!.contains("no launcher activity"), failed.message)
    }

    @Test
    fun `clipboard_get is reported false in the background on Android 10 plus`() {
        val clipboard = FakeClipboard(canRead = false)
        val access = AndroidAgentAccess(fileRoots = listOf(root), clipboard = clipboard)
        assertFalse(detail(access)["clipboard_get"]!!.jsonPrimitive.content.toBoolean())
        assertTrue(detail(access)["clipboard_set"]!!.jsonPrimitive.content.toBoolean())
        assertFalse("clipboard_get" in capabilities(access))
        assertTrue("clipboard_set" in capabilities(access))
        assertTrue(detail(access)["clipboard_scope"]!!.jsonPrimitive.content.contains("Android 10+"))

        val error = assertFailsWith<IllegalStateException> { call(access, "clipboard_get") }
        assertEquals(AndroidDeviceTools.CLIPBOARD_GET_BACKGROUND_MESSAGE, error.message)
        assertTrue(error.message!!.contains("input focus"), error.message)

        // Writing needs no focus and still works from the agent service.
        val written = call(access, "clipboard_set", buildJsonObject { put("text", JsonPrimitive("hello")) })
        assertTrue(written["ok"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(5, written["length"]!!.jsonPrimitive.content.toInt())
        assertEquals(listOf("hello"), clipboard.written)
    }

    @Test
    fun `clipboard_get reads while Pots is in the foreground`() {
        val clipboard = FakeClipboard(canRead = true, content = "secret note")
        val access = AndroidAgentAccess(fileRoots = listOf(root), clipboard = clipboard)
        assertTrue(detail(access)["clipboard_get"]!!.jsonPrimitive.content.toBoolean())
        assertTrue("clipboard_get" in capabilities(access))
        val read = call(access, "clipboard_get")
        assertEquals("secret note", read["text"]!!.jsonPrimitive.content)
        assertEquals(11, read["length"]!!.jsonPrimitive.content.toInt())

        clipboard.canRead = false
        assertFalse(detail(access)["clipboard_get"]!!.jsonPrimitive.content.toBoolean())
        assertFailsWith<IllegalStateException> { call(access, "clipboard_get") }

        clipboard.canRead = true
        clipboard.content = null
        val empty = assertFailsWith<IllegalStateException> { call(access, "clipboard_get") }
        assertEquals(AndroidDeviceTools.CLIPBOARD_EMPTY_MESSAGE, empty.message)
    }

    @Test
    fun `clipboard_set validates its text and is refused without a hook`() {
        val clipboard = FakeClipboard(canRead = true)
        val access = AndroidAgentAccess(fileRoots = listOf(root), clipboard = clipboard)
        assertFailsWith<IllegalArgumentException> { call(access, "clipboard_set") }
        val empty = assertFailsWith<IllegalArgumentException> {
            call(access, "clipboard_set", buildJsonObject { put("text", JsonPrimitive("")) })
        }
        assertTrue(empty.message!!.contains("must not be empty"), empty.message)
        val long = assertFailsWith<IllegalArgumentException> {
            call(
                access,
                "clipboard_set",
                buildJsonObject { put("text", JsonPrimitive("x".repeat(AndroidDeviceTools.MAX_CLIPBOARD_TEXT_LENGTH + 1))) },
            )
        }
        assertTrue(long.message!!.contains("${AndroidDeviceTools.MAX_CLIPBOARD_TEXT_LENGTH}"), long.message)
        assertTrue(clipboard.written.isEmpty())

        val bare = AndroidAgentAccess(fileRoots = listOf(root))
        assertFalse(detail(bare)["clipboard_get"]!!.jsonPrimitive.content.toBoolean())
        assertFalse(detail(bare)["clipboard_set"]!!.jsonPrimitive.content.toBoolean())
        val get = assertFailsWith<IllegalStateException> { call(bare, "clipboard_get") }
        assertEquals(AndroidDeviceTools.CLIPBOARD_UNAVAILABLE_MESSAGE, get.message)
        val set = assertFailsWith<IllegalStateException> {
            call(bare, "clipboard_set", buildJsonObject { put("text", JsonPrimitive("x")) })
        }
        assertEquals(AndroidDeviceTools.CLIPBOARD_UNAVAILABLE_MESSAGE, set.message)
    }

    @Test
    fun `screen frame encoder takes the first quality that fits the budget`() {
        val tried = ArrayList<Int>()
        val chosen = androidScreenEncodeWithinBudget(10, listOf(85, 70, 55)) { quality ->
            tried += quality
            ByteArray(if (quality == 70) 4 else 100)
        }
        assertEquals(listOf(85, 70), tried)
        assertEquals(70, chosen?.first)
        assertEquals(4, chosen?.second?.size)

        val none = androidScreenEncodeWithinBudget(3, listOf(85, 70)) { ByteArray(10) }
        assertEquals(null, none)
        val first = androidScreenEncodeWithinBudget(100, ANDROID_SCREEN_JPEG_QUALITIES) { ByteArray(5) }
        assertEquals(ANDROID_SCREEN_JPEG_QUALITIES.first(), first?.first)
    }
}
