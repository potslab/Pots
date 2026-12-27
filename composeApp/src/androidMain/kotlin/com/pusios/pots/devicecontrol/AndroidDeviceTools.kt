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
 * (root). Everything else the spec lists for desktops (screen capture, input injection, services,
 * power) is not advertised because the OS hooks do not exist in this slice — the agent never
 * claims a capability it does not have.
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
)

/** The Android tool set: what a phone/tablet/TV agent honestly offers to its controller. */
object AndroidDeviceTools {
    const val MAX_OUTPUT_BYTES = 65_536
    const val MAX_READ_BYTES = 65_536
    const val MAX_EXEC_TIMEOUT_SECONDS = 60L
    const val MAX_LIST_ENTRIES = 500

    const val EXEC_UNAVAILABLE_MESSAGE =
        "exec is unavailable on this Android device: the agent runs without root (no su binary), " +
            "and ADB is not reachable from inside the app. Use device_info to see the capabilities " +
            "this device advertises."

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
        ),
    )

    private fun deviceInfo(
        deviceId: String,
        controllerId: String,
        facts: AndroidDeviceFacts,
        access: AndroidAgentAccess,
    ): DeviceTool {
        val execAvailable = access.execute != null
        val capabilities = buildList {
            add("files")
            add("network")
            add("processes")
            if (execAvailable) add("exec")
        }
        return DeviceTool(
            name = "device_info",
            description =
            "Android device facts: OS release, SDK level, manufacturer/model, architecture, host " +
                "name, privilege level and the capabilities this agent really has.",
            inputSchema = objectSchema(),
            readOnly = true,
            destructive = false,
            handler = {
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
                            put("screen_capture", JsonPrimitive(false))
                            put("input_control", JsonPrimitive(false))
                            put("accessibility", JsonPrimitive(false))
                            put("media_projection", JsonPrimitive(false))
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

    internal fun hostnameOf(fallback: String): String = try {
        InetAddress.getLocalHost().hostName?.takeIf { it.isNotBlank() } ?: fallback
    } catch (_: Exception) {
        fallback
    }
}
