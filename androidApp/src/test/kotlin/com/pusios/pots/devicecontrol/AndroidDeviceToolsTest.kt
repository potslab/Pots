// Android agent tool set: what a phone/tablet/TV agent honestly offers. Scoped Storage bounds
// files to the app's own directories, `exec` works only with root and otherwise says why, and
// screen/input capabilities are not claimed because the OS hooks do not exist in this slice.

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

class AndroidDeviceToolsTest {
    private companion object {
        /** Same directory name the Android controller bridge uses for its identity. */
        const val CONTROLLER_DATA_DIRECTORY = "device-control"
    }

    private val root: File = Files.createTempDirectory("pots-android-tools").toFile()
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

    private fun registry(
        access: AndroidAgentAccess,
        facts: AndroidDeviceFacts = this.facts,
    ): DeviceToolRegistry = AndroidDeviceTools.default("did-1", "cid-1", facts, access)

    private fun call(
        registry: DeviceToolRegistry,
        name: String,
        args: JsonObject = JsonObject(emptyMap()),
    ): JsonObject = registry.find(name)!!.handler(args)

    @Test
    fun `device_info reports android facts and only the capabilities that exist`() {
        val info = call(registry(AndroidAgentAccess(fileRoots = listOf(root))), "device_info")
        assertEquals("android", info["os"]!!.jsonPrimitive.content)
        assertEquals("Android", info["os_name"]!!.jsonPrimitive.content)
        assertEquals("Pixel 9", info["model"]!!.jsonPrimitive.content)
        assertEquals(35, info["sdk_int"]!!.jsonPrimitive.content.toInt())
        assertEquals("user", info["privilege"]!!.jsonPrimitive.content)
        assertEquals("did-1", info["device_id"]!!.jsonPrimitive.content)
        val capabilities = info["capabilities"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertFalse("exec" in capabilities, "no root means exec is not advertised: $capabilities")
        assertTrue(capabilities.containsAll(listOf("files", "network", "processes")), capabilities.toString())
        val detail = info["capabilities_detail"]!!.jsonObject
        assertFalse(detail["exec"]!!.jsonPrimitive.content.toBoolean())
        assertFalse(detail["screen_capture"]!!.jsonPrimitive.content.toBoolean())
        assertFalse(detail["input_control"]!!.jsonPrimitive.content.toBoolean())
        assertFalse(detail["accessibility"]!!.jsonPrimitive.content.toBoolean())
        assertFalse(detail["media_projection"]!!.jsonPrimitive.content.toBoolean())
        val filesDetail = detail["files"]!!.jsonPrimitive.content
        assertTrue(filesDetail.contains("device-agent/shared"), "files scope must name the sandbox: $filesDetail")
        assertTrue(filesDetail.contains("Scoped Storage"), filesDetail)
        assertEquals("app", info["user"]!!.jsonPrimitive.content)
    }

    @Test
    fun `exec without root fails with a clear message and is marked destructive`() {
        val tools = registry(AndroidAgentAccess(fileRoots = listOf(root)))
        val exec = tools.find("exec")!!
        assertTrue(exec.destructive)
        assertFalse(exec.readOnly)
        val error =
            assertFailsWith<IllegalStateException> {
                exec.handler(buildJsonObject { put("command", JsonPrimitive("id")) })
            }
        assertTrue(error.message!!.contains("exec is unavailable on this Android device"), error.message)
        assertTrue(error.message!!.contains("no su binary"), error.message)
        assertTrue(error.message!!.contains("device_info"), error.message)
    }

    @Test
    fun `device_info advertises exec and the root privilege when root is present`() {
        val rooted = facts.copy(rootAvailable = true)
        val access = AndroidAgentAccess(fileRoots = listOf(root), execute = { _, _, _ -> AndroidExecResult(0, false, false, "uid=0") })
        val tools = registry(access, rooted)
        val info = call(tools, "device_info")
        assertEquals("root", info["privilege"]!!.jsonPrimitive.content)
        assertEquals("root", info["user"]!!.jsonPrimitive.content, "root privilege must be reported as user=root")
        assertTrue(info["capabilities"]!!.jsonArray.map { it.jsonPrimitive.content }.contains("exec"))
        val result = call(tools, "exec", buildJsonObject { put("command", JsonPrimitive("id")) })
        assertEquals(0, result["exit_code"]!!.jsonPrimitive.content.toInt())
        assertEquals("uid=0", result["output"]!!.jsonPrimitive.content)
    }

    @Test
    fun `exec clamps the timeout and reports timeout and truncation honestly`() {
        var seenTimeout = 0L
        val access =
            AndroidAgentAccess(
                fileRoots = listOf(root),
                execute = { _, _, timeout ->
                    seenTimeout = timeout
                    AndroidExecResult(-1, timedOut = true, truncated = true, output = "part", captureIncomplete = true)
                },
            )
        val tools = registry(access)
        val result =
            call(
                tools,
                "exec",
                buildJsonObject {
                    put("command", JsonPrimitive("sleep 500"))
                    put("timeout_seconds", JsonPrimitive(5_000))
                },
            )
        assertEquals(AndroidDeviceTools.MAX_EXEC_TIMEOUT_SECONDS, seenTimeout)
        assertTrue(result["timed_out"]!!.jsonPrimitive.content.toBoolean())
        assertTrue(result["truncated"]!!.jsonPrimitive.content.toBoolean())
        assertTrue(result["capture_incomplete"]!!.jsonPrimitive.content.toBoolean())
        assertEquals("part", result["output"]!!.jsonPrimitive.content)
    }

    @Test
    fun `files_list and files_read stay inside the app directories`() {
        val sub = File(root, "notes").apply { mkdirs() }
        File(sub, "hello.txt").writeText("hello android")
        File(root, "root.txt").writeText("root file")
        val tools = registry(AndroidAgentAccess(fileRoots = listOf(root)))

        val listing = call(tools, "files_list", buildJsonObject { put("path", JsonPrimitive(sub.absolutePath)) })
        val names = listing["entries"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }
        assertEquals(listOf("hello.txt"), names)

        val read = call(tools, "files_read", buildJsonObject { put("path", JsonPrimitive(File(sub, "hello.txt").absolutePath)) })
        assertEquals("hello android", read["content"]!!.jsonPrimitive.content)
        assertFalse(read["truncated"]!!.jsonPrimitive.content.toBoolean())

        val truncated =
            call(
                tools,
                "files_read",
                buildJsonObject {
                    put("path", JsonPrimitive(File(sub, "hello.txt").absolutePath))
                    put("max_bytes", JsonPrimitive(4))
                },
            )
        assertEquals("hell", truncated["content"]!!.jsonPrimitive.content)
        assertTrue(truncated["truncated"]!!.jsonPrimitive.content.toBoolean())
    }

    @Test
    fun `relative paths resolve inside the sandbox root`() {
        val notes = File(root, "notes").apply { mkdirs() }
        File(notes, "todo.txt").writeText("buy milk")
        val tools = registry(AndroidAgentAccess(fileRoots = listOf(root)))
        val read = call(tools, "files_read", buildJsonObject { put("path", JsonPrimitive("notes/todo.txt")) })
        assertEquals("buy milk", read["content"]!!.jsonPrimitive.content)
        val listed = call(tools, "files_list", buildJsonObject { put("path", JsonPrimitive("notes")) })
        val names = listed["entries"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }
        assertEquals(listOf("todo.txt"), names)
        assertEquals(root.canonicalFile, AndroidDeviceTools.resolveWithinRoots(listOf(root), "."))
    }

    @Test
    fun `the shared file sandbox never exposes the controller or agent identity files`() {
        val files = File(root, "files").apply { mkdirs() }
        val shared = File(File(files, AndroidDeviceAgent.DATA_DIRECTORY), AndroidDeviceAgent.SHARED_DIRECTORY).apply { mkdirs() }
        File(shared, "notes.txt").writeText("shared note")
        val controllerDir = File(files, CONTROLLER_DATA_DIRECTORY).apply { mkdirs() }
        val controllerIdentity = File(controllerDir, "controller-identity.json").apply { writeText("{\"private_key\":\"CONTROLLER-SECRET\"}") }
        val agentIdentity = File(File(files, AndroidDeviceAgent.DATA_DIRECTORY), AndroidDeviceAgent.AGENT_IDENTITY_FILE).apply {
            writeText("{\"private_key\":\"sealed:v1:AGENT-SECRET\"}")
        }
        val tools = registry(AndroidAgentAccess(fileRoots = listOf(shared)))

        for (secret in listOf(controllerIdentity, agentIdentity)) {
            val read =
                assertFailsWith<IllegalArgumentException> {
                    call(tools, "files_read", buildJsonObject { put("path", JsonPrimitive(secret.absolutePath)) })
                }
            assertTrue(read.message!!.contains("Scoped Storage"), read.message)
            assertFalse(read.message!!.contains("SECRET"), "the refusal must not echo file contents: ${read.message}")
            val listed =
                assertFailsWith<IllegalArgumentException> {
                    call(tools, "files_list", buildJsonObject { put("path", JsonPrimitive(requireNotNull(secret.parentFile).absolutePath)) })
                }
            assertTrue(listed.message!!.contains("Scoped Storage"), listed.message)
        }
        // Relative paths resolve against the sandbox root, so `..` cannot climb out of it either.
        assertFailsWith<IllegalArgumentException> {
            call(tools, "files_read", buildJsonObject { put("path", JsonPrimitive("../${AndroidDeviceAgent.AGENT_IDENTITY_FILE}")) })
        }
        assertFailsWith<IllegalArgumentException> {
            call(tools, "files_list", buildJsonObject { put("path", JsonPrimitive("../..")) })
        }
        // What is inside the sandbox is still readable.
        val allowed = call(tools, "files_read", buildJsonObject { put("path", JsonPrimitive("notes.txt")) })
        assertEquals("shared note", allowed["content"]!!.jsonPrimitive.content)
    }

    @Test
    fun `files_read walks the stream in bounded chunks and reports truncation`() {
        val big = File(root, "big").apply { mkdirs() }
        val text = buildString { repeat(9_000) { append('a' + it % 26) } }
        File(big, "big.txt").writeText(text)
        val tools = registry(AndroidAgentAccess(fileRoots = listOf(root)))

        // 9 000 bytes is larger than the 8 KiB read buffer: the loop has to walk it in two reads.
        val whole =
            call(
                tools,
                "files_read",
                buildJsonObject {
                    put("path", JsonPrimitive("big/big.txt"))
                    put("max_bytes", JsonPrimitive(9_000))
                },
            )
        assertEquals(text, whole["content"]!!.jsonPrimitive.content)
        assertFalse(whole["truncated"]!!.jsonPrimitive.content.toBoolean())

        val capped =
            call(
                tools,
                "files_read",
                buildJsonObject {
                    put("path", JsonPrimitive("big/big.txt"))
                    put("max_bytes", JsonPrimitive(65_536))
                },
            )
        assertEquals(text, capped["content"]!!.jsonPrimitive.content)
        assertFalse(capped["truncated"]!!.jsonPrimitive.content.toBoolean())

        // An upper bound below the file size cuts the content and says so in `truncated`.
        val cut =
            call(
                tools,
                "files_read",
                buildJsonObject {
                    put("path", JsonPrimitive("big/big.txt"))
                    put("max_bytes", JsonPrimitive(500))
                },
            )
        assertEquals(text.take(500), cut["content"]!!.jsonPrimitive.content)
        assertTrue(cut["truncated"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(9_000, cut["size"]!!.jsonPrimitive.content.toLong().toInt())
    }

    @Test
    fun `paths outside the app directories are refused with a Scoped Storage error`() {
        val outside = File(root.parentFile, "outside-${root.name}.txt").apply { writeText("secret") }
        try {
            val tools = registry(AndroidAgentAccess(fileRoots = listOf(root)))
            val read = assertFailsWith<IllegalArgumentException> {
                call(tools, "files_read", buildJsonObject { put("path", JsonPrimitive(outside.absolutePath)) })
            }
            assertTrue(read.message!!.contains("Scoped Storage"), read.message)
            assertTrue(read.message!!.contains("app-private storage"), read.message)

            val listed = assertFailsWith<IllegalArgumentException> {
                call(tools, "files_list", buildJsonObject { put("path", JsonPrimitive(requireNotNull(root.parentFile).absolutePath)) })
            }
            assertTrue(listed.message!!.contains("Scoped Storage"), listed.message)
        } finally {
            outside.delete()
        }
    }

    @Test
    fun `a traversal or symlink escape is resolved and refused`() {
        val sub = File(root, "sub").apply { mkdirs() }
        File(root, "inside.txt").writeText("ok")
        val outside = File(root.parentFile, "escape-${root.name}.txt").apply { writeText("secret") }
        val link = File(sub, "link.txt")
        try {
            // `..` traversal back out of the root.
            val traversal = File(sub, "../..").canonicalPath + "/" + outside.name
            assertFailsWith<IllegalArgumentException> {
                AndroidDeviceTools.resolveWithinRoots(listOf(root), traversal)
            }
            // A symlink inside the root that points outside it must not be followed.
            Files.createSymbolicLink(link.toPath(), outside.toPath())
            assertFailsWith<IllegalArgumentException> {
                AndroidDeviceTools.resolveWithinRoots(listOf(root), link.absolutePath)
            }
            // A sibling directory whose name starts with the root path is not inside it.
            val sibling = File(requireNotNull(root.parentFile), root.name + "-sibling").apply { mkdirs() }
            try {
                assertFailsWith<IllegalArgumentException> {
                    AndroidDeviceTools.resolveWithinRoots(listOf(root), sibling.absolutePath)
                }
            } finally {
                sibling.deleteRecursively()
            }
            // The root itself and a real file inside it are accepted.
            assertEquals(root.canonicalFile, AndroidDeviceTools.resolveWithinRoots(listOf(root), root.absolutePath))
            assertEquals(File(root, "inside.txt").canonicalFile, AndroidDeviceTools.resolveWithinRoots(listOf(root), File(root, "inside.txt").absolutePath))
        } finally {
            link.delete()
            outside.delete()
        }
    }

    @Test
    fun `process_list is honest about the visibility limit`() {
        val access =
            AndroidAgentAccess(
                fileRoots = listOf(root),
                processes = { listOf(AndroidProcessEntry(1234, "com.pusios.pots")) },
            )
        val list = call(registry(access), "process_list")
        assertTrue(list["restricted"]!!.jsonPrimitive.content.toBoolean())
        assertTrue(list["scope"]!!.jsonPrimitive.content.contains("/proc"))
        val processes = list["processes"]!!.jsonArray
        assertEquals(1, processes.size)
        assertEquals(1234, processes[0].jsonObject["pid"]!!.jsonPrimitive.content.toInt())
        assertEquals("com.pusios.pots", processes[0].jsonObject["command"]!!.jsonPrimitive.content)
    }

    @Test
    fun `network_info reports hostname and interfaces`() {
        val access =
            AndroidAgentAccess(
                fileRoots = listOf(root),
                networkInterfaces = {
                    val loopback = java.net.NetworkInterface.getByName("lo")
                    if (loopback != null) listOf(loopback) else emptyList()
                },
            )
        val info = call(registry(access), "network_info")
        assertEquals("pixel", info["hostname"]!!.jsonPrimitive.content)
        val interfaces = info["interfaces"]!!.jsonArray
        assertTrue(interfaces.isNotEmpty(), "loopback interface must be reported when the host has lo")
        assertTrue(interfaces[0].jsonObject["addresses"]!!.jsonArray.isNotEmpty())
    }

    @Test
    fun `the registry exposes exactly the documented tools with honest annotations`() {
        val tools = registry(AndroidAgentAccess(fileRoots = listOf(root)))
        assertEquals(
            listOf(
                "device_info",
                "exec",
                "files_list",
                "files_read",
                "process_list",
                "network_info",
                "screen_capture",
                "input_control",
                "app_list",
                "app_launch",
                "clipboard_get",
                "clipboard_set",
            ),
            tools.list().map { it.name },
        )
        val annotations = tools.list().associate { it.name to (it.readOnly to it.destructive) }
        assertEquals(true to false, annotations["device_info"])
        assertEquals(true to false, annotations["files_list"])
        assertEquals(true to false, annotations["files_read"])
        assertEquals(true to false, annotations["process_list"])
        assertEquals(true to false, annotations["network_info"])
        assertEquals(true to false, annotations["app_list"])
        assertEquals(false to true, annotations["exec"])
        assertEquals(false to true, annotations["input_control"])
        // The consent-gated and changing tools run only after the owner confirms on the controller.
        assertEquals(false to false, annotations["screen_capture"])
        assertEquals(false to false, annotations["app_launch"])
        assertEquals(false to false, annotations["clipboard_get"])
        assertEquals(false to false, annotations["clipboard_set"])
    }
}
