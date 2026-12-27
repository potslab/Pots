package com.pusios.pots.devicecontrol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.InetAddress
import java.net.NetworkInterface

/** Facts about the Android device, injected so host tests run without the Android framework. */
data class AndroidDeviceFacts(
    val osRelease: String,
    val sdkInt: Int,
    val manufacturer: String,
    val model: String,
    val arch: String,
    val hostname: String,
    val rootAvailable: Boolean = false,
) {
    /** The account the agent's tools really act as: `root` only when `su` exists. */
    val user: String get() = if (rootAvailable) "root" else "app"
}

data class AndroidExecResult(
    val exitCode: Int,
    val timedOut: Boolean,
    val truncated: Boolean,
    val output: String,
    val captureIncomplete: Boolean = false,
)

data class AndroidProcessEntry(
    val pid: Long,
    val command: String,
)

/**
 * What the Android agent may actually touch.
 *
 * Scoped Storage means the app only reaches its own directories, and only the dedicated
 * `files/device-agent/shared/` sandbox is handed to the file tools — the agent identity, the
 * controller identity and the rest of the app's private data are never reachable. The process
 * list is limited to what `/proc` exposes to the app uid; `exec` exists only when `su` is present
 * (root).
 *
 * The consent-gated hooks — [screenCapture] (MediaProjection), [input] (the owner-enabled
 * AccessibilityService), [apps] (PackageManager) and [clipboard] (ClipboardManager) — are wired
 * by [AndroidDeviceAgent.access]; a host test passes fakes. Each one reports its own live state
 * (`active`/`connected`/`canRead`), and `device_info` derives its capability flags from that
 * state at call time, so the agent never claims a consent or a service the device does not have
 * right now. The one capability that stays absent by decision is `app_install` (installing APKs
 * needs the owner's per-package consent and is not offered in 3.26).
 */
class AndroidAgentAccess(
    val fileRoots: List<File>,
    /** Present only when root is available; null means `exec` is advertised as unavailable. */
    val execute: ((command: String, cwd: File?, timeoutSeconds: Long) -> AndroidExecResult)? = null,
    val processes: () -> List<AndroidProcessEntry> = { emptyList() },
    val networkInterfaces: () -> List<NetworkInterface> = {
        try {
            NetworkInterface.getNetworkInterfaces().toList()
        } catch (_: Exception) {
            emptyList()
        }
    },
    /** MediaProjection hook; null means `screen_capture` is unavailable. */
    val screenCapture: AndroidScreenCapture? = null,
    /** AccessibilityService hook; null means `input_control` is unavailable. */
    val input: AndroidInputController? = null,
    /** PackageManager hook; null means `app_list`/`app_launch` are unavailable. */
    val apps: AndroidAppCatalog? = null,
    /** ClipboardManager hook; null means the clipboard tools are unavailable. */
    val clipboard: AndroidClipboard? = null,
)

/** The Android tool set: what a phone/tablet/TV agent honestly offers to its controller. */
object AndroidDeviceTools {
    const val MAX_OUTPUT_BYTES = 65_536
    const val MAX_READ_BYTES = 65_536
    const val MAX_EXEC_TIMEOUT_SECONDS = 60L
    const val MAX_LIST_ENTRIES = 500

    /**
     * Encoded screen frame budget. [DeviceMcpEndpoint.toolResult] serialises a tool result twice —
     * `content[0].text` and `structuredContent` — so the base64 frame travels twice in one
     * `tools/call` response body. 180 000 bytes → 240 000 base64 characters → 480 000 bytes for
     * both copies, leaving ~44 KiB under the endpoint's 512 KiB response cap
     * ([DeviceControlProtocol.MAX_RESPONSE_BYTES]) for the JSON envelope and `_meta`. A frame that
     * cannot fit is refused by the tool instead of being sent into that cap (an over-cap response
     * is replaced by `-32603`, losing the image). Checked through the real endpoint in
     * `AndroidScreenCaptureToolTest`.
     */
    const val MAX_SCREEN_FRAME_BYTES = 180_000
    const val MIN_SCREEN_MAX_SIDE = 200
    const val MAX_SCREEN_MAX_SIDE = 2000
    const val DEFAULT_SCREEN_MAX_SIDE = 1280

    const val MIN_INPUT_DURATION_MS = 50L
    const val MAX_INPUT_DURATION_MS = 5_000L
    const val DEFAULT_INPUT_DURATION_MS = 300L
    const val MAX_INPUT_TEXT_LENGTH = 1_000

    const val DEFAULT_APP_LIST_LIMIT = 200
    const val MAX_APP_LIST_ENTRIES = 500
    const val MAX_CLIPBOARD_TEXT_LENGTH = 100_000

    const val EXEC_UNAVAILABLE_MESSAGE =
        "exec is unavailable on this Android device: the agent runs without root (no su binary), " +
            "and ADB is not reachable from inside the app. Use device_info to see the capabilities " +
            "this device advertises."

    const val SCREEN_CAPTURE_UNAVAILABLE_MESSAGE =
        "screen_capture is unavailable: the owner has not granted screen capture on this device, or " +
            "the capture session was stopped or revoked. Open Pots on the device → «Агент устройства» → " +
            "«Разрешить захват экрана» and answer the system consent dialog; the grant lasts only while " +
            "that capture foreground service runs. device_info shows capabilities_detail.screen_capture."

    const val INPUT_UNAVAILABLE_MESSAGE =
        "input_control is unavailable: Pots' AccessibilityService is not enabled on this device. Android " +
            "only lets the owner switch it on — Android Settings → Accessibility → Pots Device Agent. The " +
            "agent never enables accessibility itself. device_info shows capabilities_detail.accessibility."

    const val APPS_UNAVAILABLE_MESSAGE =
        "app_list/app_launch are unavailable on this device: the agent has no PackageManager hook."

    const val CLIPBOARD_UNAVAILABLE_MESSAGE =
        "clipboard is unavailable on this device: the agent has no ClipboardManager hook."

    const val CLIPBOARD_GET_BACKGROUND_MESSAGE =
        "clipboard_get is unavailable right now: Android 10+ only allows reading the clipboard from an app " +
            "with input focus, and the agent serves from the background. Open Pots on the agent device (the " +
            "clipboard is readable while Pots is in front) or use clipboard_set."

    const val CLIPBOARD_EMPTY_MESSAGE =
        "clipboard_get read nothing: the clipboard is empty or holds no plain text."

    const val SCREEN_CAPTURE_SCOPE =
        "MediaProjection: only while the owner granted screen capture on the device (Pots → «Агент устройства» → " +
            "«Разрешить захват экрана»); the grant lives as long as that capture foreground service and the " +
            "system's status-bar chip shows the mirror"

    const val ACCESSIBILITY_SCOPE =
        "AccessibilityService: only while the owner enabled Pots in Android Settings → Accessibility; the agent " +
            "never turns it on, performs taps/swipes/keys/text only, and does not report window content"

    const val CLIPBOARD_SCOPE =
        "ClipboardManager: clipboard_set works from the agent service; clipboard_get is false in the background " +
            "because Android 10+ denies background clipboard reads — it is true only while Pots is in front on " +
            "the device"

    const val APP_INSTALL_SCOPE =
        "not offered in 3.26: installing APKs needs the owner's per-package install consent " +
            "(ACTION_INSTALL_PACKAGE) and is not wired"

    fun default(
        deviceId: String,
        controllerId: String,
        facts: AndroidDeviceFacts,
        access: AndroidAgentAccess,
    ): DeviceToolRegistry = DeviceToolRegistry(
        listOf(
            deviceInfo(deviceId, controllerId, facts, access),
            execTool(access),
            filesListTool(access),
            filesReadTool(access),
            processListTool(access),
            networkInfoTool(facts, access),
            screenCaptureTool(access),
            inputControlTool(access),
            appListTool(access),
            appLaunchTool(access),
            clipboardGetTool(access),
            clipboardSetTool(access),
        ),
    )

    private fun deviceInfo(
        deviceId: String,
        controllerId: String,
        facts: AndroidDeviceFacts,
        access: AndroidAgentAccess,
    ): DeviceTool {
        val execAvailable = access.execute != null
        return DeviceTool(
            name = "device_info",
            description =
            "Android device facts: OS release, SDK level, manufacturer/model, architecture, host " +
                "name, privilege level and the capabilities this agent really has right now.",
            inputSchema = objectSchema(),
            readOnly = true,
            destructive = false,
            handler = {
                // The consent-gated capabilities are read at call time: a grant revoked a second
                // ago or a service the owner just switched on is reflected in this answer.
                val screenCaptureActive = access.screenCapture?.active == true
                val inputConnected = access.input?.connected == true
                val appsAvailable = access.apps != null
                val clipboardWritable = access.clipboard != null
                val clipboardReadable = access.clipboard?.canRead == true
                val capabilities = buildList {
                    add("files")
                    add("network")
                    add("processes")
                    if (execAvailable) add("exec")
                    if (appsAvailable) {
                        add("app_list")
                        add("app_launch")
                    }
                    if (screenCaptureActive) {
                        add("screen_capture")
                        add("media_projection")
                    }
                    if (inputConnected) {
                        add("accessibility")
                        add("input_control")
                    }
                    if (clipboardWritable) add("clipboard_set")
                    if (clipboardReadable) add("clipboard_get")
                }
                buildJsonObject {
                    put("os", DeviceOs.Android.wire)
                    put("os_name", "Android")
                    put("os_version", facts.osRelease)
                    put("sdk_int", facts.sdkInt)
                    put("manufacturer", facts.manufacturer)
                    put("model", facts.model)
                    put("arch", facts.arch)
                    put("hostname", facts.hostname)
                    put("user", facts.user)
                    put("privilege", if (facts.rootAvailable) PrivilegeLevel.Root.wire else PrivilegeLevel.User.wire)
                    put("capabilities", JsonArray(capabilities.map(::JsonPrimitive)))
                    put(
                        "capabilities_detail",
                        buildJsonObject {
                            put("exec", JsonPrimitive(execAvailable))
                            put(
                                "files",
                                JsonPrimitive(
                                    "Scoped Storage: only the app's dedicated sandbox directory " +
                                        "device-agent/shared; the controller identity, the agent identity " +
                                        "and the rest of the app's private data are never reachable",
                                ),
                            )
                            put("processes", JsonPrimitive("own app process and processes readable under /proc"))
                            put("screen_capture", JsonPrimitive(screenCaptureActive))
                            put("media_projection", JsonPrimitive(screenCaptureActive))
                            put("input_control", JsonPrimitive(inputConnected))
                            put("accessibility", JsonPrimitive(inputConnected))
                            put("app_list", JsonPrimitive(appsAvailable))
                            put("app_launch", JsonPrimitive(appsAvailable))
                            put("app_install", JsonPrimitive(false))
                            put("clipboard_get", JsonPrimitive(clipboardReadable))
                            put("clipboard_set", JsonPrimitive(clipboardWritable))
                            put("screen_capture_scope", JsonPrimitive(SCREEN_CAPTURE_SCOPE))
                            put("accessibility_scope", JsonPrimitive(ACCESSIBILITY_SCOPE))
                            put("clipboard_scope", JsonPrimitive(CLIPBOARD_SCOPE))
                            put("app_install_scope", JsonPrimitive(APP_INSTALL_SCOPE))
                        },
                    )
                    put("agent_version", DEVICE_AGENT_VERSION)
                    put("protocol_version", DeviceControlProtocol.VERSION)
                    put("device_id", deviceId)
                    put("controller_id", controllerId)
                }
            },
        )
    }

    private fun execTool(access: AndroidAgentAccess): DeviceTool = DeviceTool(
        name = "exec",
        description =
        "Run a shell command with the agent's own privileges. On Android this works only when the " +
            "device is rooted (su is present); without root the call fails with a clear error. " +
            "Output (stdout+stderr) is capped at $MAX_OUTPUT_BYTES bytes, timeout 1–$MAX_EXEC_TIMEOUT_SECONDS s. " +
            "Destructive: the controller asks the owner before calling it.",
        inputSchema =
        buildJsonObject {
            put("type", JsonPrimitive("object"))
            put(
                "properties",
                buildJsonObject {
                    put(
                        "command",
                        buildJsonObject {
                            put("type", JsonPrimitive("string"))
                            put("description", JsonPrimitive("The command line to run"))
                        },
                    )
                    put(
                        "cwd",
                        buildJsonObject {
                            put("type", JsonPrimitive("string"))
                            put("description", JsonPrimitive("Working directory; defaults to the agent's"))
                        },
                    )
                    put(
                        "timeout_seconds",
                        buildJsonObject {
                            put("type", JsonPrimitive("integer"))
                            put("description", JsonPrimitive("Timeout between 1 and $MAX_EXEC_TIMEOUT_SECONDS"))
                        },
                    )
                },
            )
            put("required", JsonArray(listOf(JsonPrimitive("command"))))
        },
        readOnly = false,
        destructive = true,
        handler = { args ->
            val runner = access.execute
                ?: throw IllegalStateException(EXEC_UNAVAILABLE_MESSAGE)
            val command = args.stringArg("command") ?: throw IllegalArgumentException("command is required")
            val timeoutSeconds = (args.longArg("timeout_seconds") ?: 15L).coerceIn(1L, MAX_EXEC_TIMEOUT_SECONDS)
            val cwd = args.stringArg("cwd")?.let { File(it) }
            if (cwd != null && !cwd.isDirectory) throw IllegalArgumentException("cwd ${cwd.path} is not a directory")
            val result = runner(command, cwd, timeoutSeconds)
            buildJsonObject {
                put("exit_code", result.exitCode)
                put("timed_out", result.timedOut)
                put("truncated", result.truncated)
                put("output", result.output)
                if (result.captureIncomplete) put("capture_incomplete", true)
            }
        },
    )

    private fun filesListTool(access: AndroidAgentAccess): DeviceTool = DeviceTool(
        name = "files_list",
        description =
        "List a directory inside the agent's shared sandbox (files/device-agent/shared; relative " +
            "paths resolve against that sandbox, Scoped Storage keeps the rest of the phone and " +
            "the app's other private data out of reach). Up to $MAX_LIST_ENTRIES entries.",
        inputSchema =
        buildJsonObject {
            put("type", JsonPrimitive("object"))
            put(
                "properties",
                buildJsonObject {
                    put(
                        "path",
                        buildJsonObject {
                            put("type", JsonPrimitive("string"))
                            put("description", JsonPrimitive("Directory path inside the app's directories"))
                        },
                    )
                },
            )
            put("required", JsonArray(listOf(JsonPrimitive("path"))))
        },
        readOnly = true,
        destructive = false,
        handler = { args ->
            val path = args.stringArg("path") ?: throw IllegalArgumentException("path is required")
            val directory = resolveWithinRoots(access.fileRoots, path)
            if (!directory.isDirectory) throw IllegalArgumentException("$path is not a directory")
            val children = directory.listFiles()?.sortedBy { it.name }?.take(MAX_LIST_ENTRIES).orEmpty()
            buildJsonObject {
                put("path", directory.absolutePath)
                put(
                    "entries",
                    JsonArray(
                        children.map { child ->
                            buildJsonObject {
                                put("name", child.name)
                                put("type", if (child.isDirectory) "directory" else "file")
                                put("size", child.length())
                            }
                        },
                    ),
                )
            }
        },
    )

    private fun filesReadTool(access: AndroidAgentAccess): DeviceTool = DeviceTool(
        name = "files_read",
        description =
        "Read a UTF-8 text file inside the agent's shared sandbox (files/device-agent/shared; " +
            "relative paths resolve against that sandbox); at most $MAX_READ_BYTES bytes. Paths " +
            "outside the sandbox are refused.",
        inputSchema =
        buildJsonObject {
            put("type", JsonPrimitive("object"))
            put(
                "properties",
                buildJsonObject {
                    put(
                        "path",
                        buildJsonObject {
                            put("type", JsonPrimitive("string"))
                            put("description", JsonPrimitive("File path inside the app's directories"))
                        },
                    )
                    put(
                        "max_bytes",
                        buildJsonObject {
                            put("type", JsonPrimitive("integer"))
                            put("description", JsonPrimitive("Upper bound, capped at $MAX_READ_BYTES"))
                        },
                    )
                },
            )
            put("required", JsonArray(listOf(JsonPrimitive("path"))))
        },
        readOnly = true,
        destructive = false,
        handler = { args ->
            val path = args.stringArg("path") ?: throw IllegalArgumentException("path is required")
            val file = resolveWithinRoots(access.fileRoots, path)
            if (!file.isFile) throw IllegalArgumentException("$path is not a file")
            val limit = (args.longArg("max_bytes") ?: MAX_READ_BYTES.toLong()).coerceIn(1, MAX_READ_BYTES.toLong()).toInt()
            val bytes = file.inputStream().use { stream -> readBounded(stream, limit) }
            val truncated = file.length() > bytes.size
            buildJsonObject {
                put("path", file.absolutePath)
                put("size", file.length())
                put("truncated", truncated)
                put("content", bytes.decodeToString())
            }
        },
    )

    private fun processListTool(access: AndroidAgentAccess): DeviceTool = DeviceTool(
        name = "process_list",
        description =
        "List processes visible to the app uid: the app's own process and whatever /proc exposes " +
            "to it (Android hides other apps' processes). Up to $MAX_LIST_ENTRIES entries.",
        inputSchema = objectSchema(),
        readOnly = true,
        destructive = false,
        handler = {
            val processes =
                access.processes()
                    .take(MAX_LIST_ENTRIES)
                    .map { entry ->
                        buildJsonObject {
                            put("pid", entry.pid)
                            put("command", entry.command)
                        }
                    }
            buildJsonObject {
                put("processes", JsonArray(processes))
                put("restricted", JsonPrimitive(true))
                put("scope", JsonPrimitive("own app process and processes readable under /proc"))
            }
        },
    )

    private fun networkInfoTool(
        facts: AndroidDeviceFacts,
        access: AndroidAgentAccess,
    ): DeviceTool = DeviceTool(
        name = "network_info",
        description = "Host name and network interfaces with their addresses.",
        inputSchema = objectSchema(),
        readOnly = true,
        destructive = false,
        handler = {
            buildJsonObject {
                put("hostname", facts.hostname)
                put(
                    "interfaces",
                    JsonArray(
                        access.networkInterfaces().map { iface ->
                            buildJsonObject {
                                put("name", iface.name)
                                put("up", iface.isUp)
                                put("loopback", iface.isLoopback)
                                put(
                                    "addresses",
                                    JsonArray(
                                        iface.inetAddresses.toList().map { address ->
                                            buildJsonObject {
                                                put("address", address.hostAddress.orEmpty())
                                                put("family", if (address.address.size == 4) "ipv4" else "ipv6")
                                            }
                                        },
                                    ),
                                )
                            }
                        },
                    ),
                )
            }
        },
    )

    private fun screenCaptureTool(access: AndroidAgentAccess): DeviceTool = DeviceTool(
        name = "screen_capture",
        description =
        "Screenshot of the device screen through the owner's MediaProjection consent. Returns " +
            "{format, width, height, size_bytes, image_base64}; JPEG by default (or PNG), the longest " +
            "side is capped at max_side (default $DEFAULT_SCREEN_MAX_SIDE px) and the encoded frame is " +
            "bounded to $MAX_SCREEN_FRAME_BYTES bytes so the whole response (the result is serialised " +
            "twice, as text and as structuredContent) stays under the agent's 512 KiB limit; a larger " +
            "frame is refused, not truncated. Works only " +
            "while the owner's screen capture grant is active on the device (a mediaProjection foreground " +
            "service with its own notification); without it the call fails with a clear error. Sensitive: " +
            "the controller asks the owner before calling it, and every call is audited.",
        inputSchema =
        buildJsonObject {
            put("type", JsonPrimitive("object"))
            put(
                "properties",
                buildJsonObject {
                    put(
                        "format",
                        buildJsonObject {
                            put("type", JsonPrimitive("string"))
                            put("enum", JsonArray(listOf("jpeg", "png").map { JsonPrimitive(it) }))
                            put("description", JsonPrimitive("Image format: jpeg (default, smaller) or png"))
                        },
                    )
                    put(
                        "max_side",
                        buildJsonObject {
                            put("type", JsonPrimitive("integer"))
                            put(
                                "description",
                                JsonPrimitive("Longest side of the frame, $MIN_SCREEN_MAX_SIDE–$MAX_SCREEN_MAX_SIDE px (default $DEFAULT_SCREEN_MAX_SIDE)"),
                            )
                        },
                    )
                },
            )
            put("required", JsonArray(emptyList()))
        },
        readOnly = false,
        destructive = false,
        handler = { args ->
            val capture = access.screenCapture
            if (capture == null || !capture.active) throw IllegalStateException(SCREEN_CAPTURE_UNAVAILABLE_MESSAGE)
            val format = (args.stringArg("format") ?: "jpeg").lowercase()
            if (format != "jpeg" && format != "png") throw IllegalArgumentException("format must be \"jpeg\" or \"png\"")
            val maxSide = (args.longArg("max_side") ?: DEFAULT_SCREEN_MAX_SIDE.toLong())
                .coerceIn(MIN_SCREEN_MAX_SIDE.toLong(), MAX_SCREEN_MAX_SIDE.toLong())
                .toInt()
            val frame = capture.capture(
                AndroidScreenCaptureRequest(format = format, maxSide = maxSide, maxBytes = MAX_SCREEN_FRAME_BYTES),
            )
            if (frame.bytes.isEmpty()) throw IllegalStateException("screen capture returned an empty frame")
            if (frame.bytes.size > MAX_SCREEN_FRAME_BYTES) {
                throw IllegalStateException(
                    "screen capture frame is ${frame.bytes.size} bytes, over the $MAX_SCREEN_FRAME_BYTES-byte budget " +
                        "the agent can return: ask for format=\"jpeg\" or a smaller max_side",
                )
            }
            buildJsonObject {
                put("format", frame.format)
                put("width", frame.width)
                put("height", frame.height)
                put("size_bytes", frame.bytes.size)
                put("image_base64", DeviceSecretEncoding.b64(frame.bytes))
            }
        },
    )

    private fun inputControlTool(access: AndroidAgentAccess): DeviceTool = DeviceTool(
        name = "input_control",
        description =
        "Inject input through Pots' AccessibilityService (the owner enables it in Android Settings → " +
            "Accessibility; the agent never turns it on). action=tap (x,y), swipe (x,y,x2,y2,duration_ms, " +
            "50–$MAX_INPUT_DURATION_MS ms), key (back, home, recents, notifications, quick_settings, " +
            "lock_screen, enter — enter needs Android 11+) or text (replaces the focused field's text, at " +
            "most $MAX_INPUT_TEXT_LENGTH characters). The gestures are Android's own dispatchGesture / " +
            "performGlobalAction / ACTION_SET_TEXT, no hidden accessibility hacks; a refusal from the " +
            "system is reported as an error. Destructive: the controller asks the owner before calling it.",
        inputSchema =
        buildJsonObject {
            put("type", JsonPrimitive("object"))
            put(
                "properties",
                buildJsonObject {
                    put(
                        "action",
                        buildJsonObject {
                            put("type", JsonPrimitive("string"))
                            put("enum", JsonArray(listOf("tap", "swipe", "key", "text").map { JsonPrimitive(it) }))
                            put("description", JsonPrimitive("What to perform"))
                        },
                    )
                    put(
                        "x",
                        buildJsonObject {
                            put("type", JsonPrimitive("integer"))
                            put("description", JsonPrimitive("Tap X, or the swipe start X, in screen pixels"))
                        },
                    )
                    put(
                        "y",
                        buildJsonObject {
                            put("type", JsonPrimitive("integer"))
                            put("description", JsonPrimitive("Tap Y, or the swipe start Y, in screen pixels"))
                        },
                    )
                    put(
                        "x2",
                        buildJsonObject {
                            put("type", JsonPrimitive("integer"))
                            put("description", JsonPrimitive("Swipe end X, in screen pixels"))
                        },
                    )
                    put(
                        "y2",
                        buildJsonObject {
                            put("type", JsonPrimitive("integer"))
                            put("description", JsonPrimitive("Swipe end Y, in screen pixels"))
                        },
                    )
                    put(
                        "duration_ms",
                        buildJsonObject {
                            put("type", JsonPrimitive("integer"))
                            put("description", JsonPrimitive("Swipe duration, $MIN_INPUT_DURATION_MS–$MAX_INPUT_DURATION_MS ms (default $DEFAULT_INPUT_DURATION_MS)"))
                        },
                    )
                    put(
                        "key",
                        buildJsonObject {
                            put("type", JsonPrimitive("string"))
                            put("enum", JsonArray(AndroidInputKey.wireNames.map { JsonPrimitive(it) }))
                            put("description", JsonPrimitive("The key for action=key"))
                        },
                    )
                    put(
                        "text",
                        buildJsonObject {
                            put("type", JsonPrimitive("string"))
                            put("description", JsonPrimitive("The text for action=text"))
                        },
                    )
                },
            )
            put("required", JsonArray(listOf(JsonPrimitive("action"))))
        },
        readOnly = false,
        destructive = true,
        handler = { args ->
            val controller = access.input
            if (controller == null || !controller.connected) throw IllegalStateException(INPUT_UNAVAILABLE_MESSAGE)
            val action = args.stringArg("action")?.lowercase()
            when (action) {
                "tap" -> {
                    val x = args.intArg("x") ?: throw IllegalArgumentException("x is required for action=tap")
                    val y = args.intArg("y") ?: throw IllegalArgumentException("y is required for action=tap")
                    requireCoordinate("x", x)
                    requireCoordinate("y", y)
                    controller.tap(x, y)
                }

                "swipe" -> {
                    val x1 = args.intArg("x") ?: throw IllegalArgumentException("x is required for action=swipe")
                    val y1 = args.intArg("y") ?: throw IllegalArgumentException("y is required for action=swipe")
                    val x2 = args.intArg("x2") ?: throw IllegalArgumentException("x2 is required for action=swipe")
                    val y2 = args.intArg("y2") ?: throw IllegalArgumentException("y2 is required for action=swipe")
                    for ((name, value) in listOf("x" to x1, "y" to y1, "x2" to x2, "y2" to y2)) requireCoordinate(name, value)
                    val duration = (args.longArg("duration_ms") ?: DEFAULT_INPUT_DURATION_MS)
                        .coerceIn(MIN_INPUT_DURATION_MS, MAX_INPUT_DURATION_MS)
                    controller.swipe(x1, y1, x2, y2, duration)
                }

                "key" -> {
                    val wire = args.stringArg("key")?.lowercase()
                        ?: throw IllegalArgumentException("key is required for action=key")
                    val key = AndroidInputKey.fromWire(wire)
                        ?: throw IllegalArgumentException(
                            "unknown key '$wire'; supported: ${AndroidInputKey.wireNames.joinToString(", ")}",
                        )
                    controller.key(key)
                }

                "text" -> {
                    val text = args.stringArg("text") ?: throw IllegalArgumentException("text is required for action=text")
                    if (text.isEmpty()) throw IllegalArgumentException("text must not be empty")
                    if (text.length > MAX_INPUT_TEXT_LENGTH) {
                        throw IllegalArgumentException("text is longer than $MAX_INPUT_TEXT_LENGTH characters")
                    }
                    controller.text(text)
                }

                else -> throw IllegalArgumentException(
                    "action must be one of tap, swipe, key, text (got '${action ?: "null"}')",
                )
            }
            buildJsonObject {
                put("ok", JsonPrimitive(true))
                put("action", JsonPrimitive(action.orEmpty()))
            }
        },
    )

    private fun appListTool(access: AndroidAgentAccess): DeviceTool = DeviceTool(
        name = "app_list",
        description =
        "List the launchable apps on this Android device (PackageManager query for MAIN/LAUNCHER; " +
            "Android 11+ visibility comes from the manifest's <queries> entry, so the list is what the " +
            "system exposes to the app, not a rooted inventory). Optional case-insensitive `query` filters " +
            "by label or package; at most $MAX_APP_LIST_ENTRIES entries.",
        inputSchema =
        buildJsonObject {
            put("type", JsonPrimitive("object"))
            put(
                "properties",
                buildJsonObject {
                    put(
                        "query",
                        buildJsonObject {
                            put("type", JsonPrimitive("string"))
                            put("description", JsonPrimitive("Case-insensitive filter on the app label or package"))
                        },
                    )
                    put(
                        "limit",
                        buildJsonObject {
                            put("type", JsonPrimitive("integer"))
                            put("description", JsonPrimitive("Entries to return, 1–$MAX_APP_LIST_ENTRIES (default $DEFAULT_APP_LIST_LIMIT)"))
                        },
                    )
                },
            )
            put("required", JsonArray(emptyList()))
        },
        readOnly = true,
        destructive = false,
        handler = { args ->
            val catalog = access.apps ?: throw IllegalStateException(APPS_UNAVAILABLE_MESSAGE)
            val query = args.stringArg("query")?.trim()?.lowercase().orEmpty()
            val limit = (args.longArg("limit") ?: DEFAULT_APP_LIST_LIMIT.toLong()).coerceIn(1L, MAX_APP_LIST_ENTRIES.toLong()).toInt()
            val matched = catalog.listLaunchable().filter { entry ->
                query.isEmpty() || entry.label.lowercase().contains(query) || entry.packageName.lowercase().contains(query)
            }
            val shown = matched.take(limit)
            buildJsonObject {
                put(
                    "apps",
                    JsonArray(
                        shown.map { entry ->
                            buildJsonObject {
                                put("package", entry.packageName)
                                put("label", entry.label)
                            }
                        },
                    ),
                )
                put("total", matched.size)
                put("truncated", matched.size > shown.size)
            }
        },
    )

    private fun appLaunchTool(access: AndroidAgentAccess): DeviceTool = DeviceTool(
        name = "app_launch",
        description =
        "Start a launchable app on the Android device by package name, through its launcher intent " +
            "(FLAG_ACTIVITY_NEW_TASK). The package must be one app_list reports as launchable. Changing what " +
            "is in front is the owner's call: the controller asks before calling it. app_install is not " +
            "offered.",
        inputSchema =
        buildJsonObject {
            put("type", JsonPrimitive("object"))
            put(
                "properties",
                buildJsonObject {
                    put(
                        "package",
                        buildJsonObject {
                            put("type", JsonPrimitive("string"))
                            put("description", JsonPrimitive("Package name as app_list reports it"))
                        },
                    )
                },
            )
            put("required", JsonArray(listOf(JsonPrimitive("package"))))
        },
        readOnly = false,
        destructive = false,
        handler = { args ->
            val catalog = access.apps ?: throw IllegalStateException(APPS_UNAVAILABLE_MESSAGE)
            val packageName = args.stringArg("package")?.trim().orEmpty()
            if (packageName.isEmpty()) throw IllegalArgumentException("package is required")
            val launchable = catalog.listLaunchable().any { it.packageName == packageName }
            if (!launchable) {
                throw IllegalArgumentException(
                    "'$packageName' is not a launchable app on this device: app_list shows the launcher apps " +
                        "Android exposes through the manifest's <queries> entry, and app_install is not offered",
                )
            }
            catalog.launch(packageName)
            buildJsonObject {
                put("launched", packageName)
            }
        },
    )

    private fun clipboardGetTool(access: AndroidAgentAccess): DeviceTool = DeviceTool(
        name = "clipboard_get",
        description =
        "Read the text on the Android clipboard. Android 10+ denies clipboard reads to background apps, " +
            "so this works only while Pots itself is in the foreground on the device (the capability " +
            "clipboard_get in capabilities_detail follows that); in the background the call fails with the " +
            "exact reason instead of returning an empty string. Sensitive: the controller asks the owner " +
            "before calling it, and every call is audited.",
        inputSchema = objectSchema(),
        readOnly = false,
        destructive = false,
        handler = {
            val clipboard = access.clipboard ?: throw IllegalStateException(CLIPBOARD_UNAVAILABLE_MESSAGE)
            if (!clipboard.canRead) throw IllegalStateException(CLIPBOARD_GET_BACKGROUND_MESSAGE)
            val text = clipboard.getText() ?: throw IllegalStateException(CLIPBOARD_EMPTY_MESSAGE)
            buildJsonObject {
                put("text", text)
                put("length", text.length)
            }
        },
    )

    private fun clipboardSetTool(access: AndroidAgentAccess): DeviceTool = DeviceTool(
        name = "clipboard_set",
        description =
        "Put plain text on the Android clipboard (ClipboardManager.setPrimaryClip). Writing needs no focus, " +
            "so it works from the agent service on Android 10+; the text is capped at $MAX_CLIPBOARD_TEXT_LENGTH " +
            "characters. Overwriting the clipboard is the owner's call: the controller asks before calling it.",
        inputSchema =
        buildJsonObject {
            put("type", JsonPrimitive("object"))
            put(
                "properties",
                buildJsonObject {
                    put(
                        "text",
                        buildJsonObject {
                            put("type", JsonPrimitive("string"))
                            put("description", JsonPrimitive("Plain text to place on the clipboard"))
                        },
                    )
                },
            )
            put("required", JsonArray(listOf(JsonPrimitive("text"))))
        },
        readOnly = false,
        destructive = false,
        handler = { args ->
            val clipboard = access.clipboard ?: throw IllegalStateException(CLIPBOARD_UNAVAILABLE_MESSAGE)
            val text = args.stringArg("text") ?: throw IllegalArgumentException("text is required")
            if (text.isEmpty()) throw IllegalArgumentException("text must not be empty")
            if (text.length > MAX_CLIPBOARD_TEXT_LENGTH) {
                throw IllegalArgumentException("text is longer than $MAX_CLIPBOARD_TEXT_LENGTH characters")
            }
            clipboard.setText(text)
            buildJsonObject {
                put("ok", JsonPrimitive(true))
                put("length", text.length)
            }
        },
    )

    /**
     * Resolves [requested] to a canonical file that lies inside one of [roots]. A relative path
     * resolves against the first root, so a controller does not have to know the device's absolute
     * sandbox path. Canonical paths close the `..` traversal and symlink escape: a path that
     * leaves the sandbox is refused with an explicit Scoped Storage message instead of an OS
     * permission error.
     */
    fun resolveWithinRoots(
        roots: List<File>,
        requested: String,
    ): File {
        if (roots.isEmpty()) {
            throw IllegalArgumentException("Scoped Storage: this app exposes no readable directories")
        }
        val canonicalRoots =
            roots.map { root ->
                runCatching { root.canonicalFile }.getOrElse { _ -> root.absoluteFile }
            }
        val candidate = File(requested)
        val base = if (candidate.isAbsolute) candidate else File(canonicalRoots.first(), requested)
        val target = runCatching { base.canonicalFile }.getOrElse { _ -> base.absoluteFile }
        val inside =
            canonicalRoots.any { root ->
                target.path == root.path || target.path.startsWith(root.path + File.separator)
            }
        if (!inside) {
            throw IllegalArgumentException(
                "Scoped Storage: '$requested' is outside the directories this app can read " +
                    "(${canonicalRoots.joinToString { it.path }}). On Android the agent only accesses " +
                    "app-private storage: its own sandbox directory (files/device-agent/shared).",
            )
        }
        return target
    }

    /**
     * Reads at most [limit] bytes in bounded chunks. `InputStream.readNBytes` is API 33+ while the
     * agent runs from Android 10 (API 29), and a missing method there is a `NoSuchMethodError`
     * (an `Error`, not an exception the JSON-RPC layer could turn into a tool error).
     */
    private fun readBounded(
        input: InputStream,
        limit: Int,
    ): ByteArray {
        val output = ByteArrayOutputStream(minOf(limit, READ_BUFFER_BYTES))
        val buffer = ByteArray(READ_BUFFER_BYTES)
        var remaining = limit
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size, remaining))
            if (read < 0) break
            output.write(buffer, 0, read)
            remaining -= read
        }
        return output.toByteArray()
    }

    private const val READ_BUFFER_BYTES = 8_192

    private fun JsonObject.stringArg(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.longArg(name: String): Long? = (this[name] as? JsonPrimitive)?.content?.toLongOrNull()

    private fun JsonObject.intArg(name: String): Int? = (this[name] as? JsonPrimitive)?.content?.toIntOrNull()

    private fun requireCoordinate(
        name: String,
        value: Int,
    ) {
        if (value < 0) throw IllegalArgumentException("$name must be a non-negative screen coordinate (got $value)")
    }

    internal fun hostnameOf(fallback: String): String = try {
        InetAddress.getLocalHost().hostName?.takeIf { it.isNotBlank() } ?: fallback
    } catch (_: Exception) {
        fallback
    }
}
