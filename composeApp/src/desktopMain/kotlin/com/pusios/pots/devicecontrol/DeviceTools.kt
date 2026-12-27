package com.pusios.pots.devicecontrol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.InputStream
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

const val DEVICE_AGENT_VERSION = "1.0"

/** The agent's audit log: every tool call with what it was and how it went. */
class DeviceAuditLog(private val file: File? = null) {
    private val entries = mutableListOf<DeviceAuditEntry>()

    @Synchronized
    fun record(entry: DeviceAuditEntry) {
        entries += entry
        file?.let { target ->
            target.parentFile?.mkdirs()
            target.appendText(DeviceControlJson.json.encodeToString(DeviceAuditEntry.serializer(), entry) + "\n")
        }
    }

    @Synchronized
    fun entries(): List<DeviceAuditEntry> = entries.toList()
}

/** One tool the agent exposes; annotations drive the controller's confirmation policy. */
class DeviceTool(
    val name: String,
    val description: String,
    val inputSchema: JsonObject,
    val readOnly: Boolean,
    val destructive: Boolean,
    val handler: (JsonObject) -> JsonObject,
)

class DeviceToolRegistry(tools: List<DeviceTool>) {
    private val ordered = tools
    private val byName = tools.associateBy { it.name }

    fun list(): List<DeviceTool> = ordered

    fun find(name: String): DeviceTool? = byName[name]
}

/**
 * The Phase 1 desktop tool set: device info, bounded shell, files, processes, network. Dangerous
 * surface (screen, input, power, installers) is a later phase and must not be advertised until
 * the operating-system hooks for it exist — the agent never claims a capability it lacks.
 */
object DeviceTools {
    const val MAX_OUTPUT_BYTES = 65_536
    const val MAX_READ_BYTES = 65_536
    const val MAX_EXEC_TIMEOUT_SECONDS = 60L
    const val MAX_LIST_ENTRIES = 500

    fun default(
        deviceId: String,
        controllerId: String,
        osName: String = System.getProperty("os.name").orEmpty(),
        osVersion: String = System.getProperty("os.version").orEmpty(),
        arch: String = System.getProperty("os.arch").orEmpty(),
        user: String = System.getProperty("user.name").orEmpty(),
        privilege: PrivilegeLevel = detectPrivilege(user),
        hostname: String = detectHostname(),
    ): DeviceToolRegistry = DeviceToolRegistry(
        listOf(
            deviceInfo(deviceId, controllerId, osName, osVersion, arch, user, privilege, hostname),
            execTool(),
            filesListTool(),
            filesReadTool(),
            processListTool(),
            networkInfoTool(),
        ),
    )

    fun detectPrivilege(user: String): PrivilegeLevel {
        if (user == "root") return PrivilegeLevel.Root
        if ("win" in System.getProperty("os.name").orEmpty().lowercase()) return detectWindowsPrivilege(user)
        return PrivilegeLevel.User
    }

    /**
     * Windows: the process token decides. SYSTEM and computer accounts are machine-wide admins;
     * for a normal account `whoami /groups` lists the Administrators SID as enabled only when
     * the process is elevated (otherwise it is marked "Group used for deny only", localized).
     * Nothing here tries to elevate — it only reports what the current process already has.
     */
    private fun detectWindowsPrivilege(user: String): PrivilegeLevel {
        if (user.equals("SYSTEM", ignoreCase = true) || user.endsWith("$")) return PrivilegeLevel.Admin
        val output =
            try {
                val process = ProcessBuilder("whoami", "/groups").redirectErrorStream(true).start()
                val text = process.inputStream.bufferedReader().readText()
                process.waitFor(5, TimeUnit.SECONDS)
                text
            } catch (_: Exception) {
                return PrivilegeLevel.User
            }
        return parseWindowsPrivilegeGroups(output)
    }

    /** Parses `whoami /groups`: an enabled Administrators (or SYSTEM) SID means an elevated token. */
    internal fun parseWindowsPrivilegeGroups(groups: String): PrivilegeLevel {
        for (line in groups.lineSequence()) {
            if ("S-1-5-32-544" !in line && "S-1-5-18" !in line) continue
            val lower = line.lowercase()
            // Deny-only entries are present in every non-elevated admin user's token.
            if ("deny only" in lower || "запрет" in lower) continue
            return PrivilegeLevel.Admin
        }
        return PrivilegeLevel.User
    }

    fun wireOs(osName: String): String {
        val name = osName.lowercase()
        return when {
            "win" in name -> DeviceOs.Windows.wire
            "mac" in name || "darwin" in name -> DeviceOs.MacOS.wire
            else -> DeviceOs.Linux.wire
        }
    }

    private fun detectHostname(): String = try {
        InetAddress.getLocalHost().hostName
    } catch (_: Exception) {
        System.getenv("HOSTNAME") ?: "unknown"
    }

    private fun deviceInfo(
        deviceId: String,
        controllerId: String,
        osName: String,
        osVersion: String,
        arch: String,
        user: String,
        privilege: PrivilegeLevel,
        hostname: String,
    ) = DeviceTool(
        name = "device_info",
        description = "Operating system, architecture, host name, user, privilege level and the capabilities this agent has.",
        inputSchema = emptyObjectSchema(),
        readOnly = true,
        destructive = false,
        handler = {
            buildJsonObject {
                put("os", wireOs(osName))
                put("os_name", osName)
                put("os_version", osVersion)
                put("arch", arch)
                put("hostname", hostname)
                put("user", user)
                put("privilege", privilege.wire)
                put("capabilities", JsonArray(listOf("exec", "files", "processes", "network").map(::JsonPrimitive)))
                put("agent_version", DEVICE_AGENT_VERSION)
                put("protocol_version", DeviceControlProtocol.VERSION)
                put("device_id", deviceId)
                put("controller_id", controllerId)
            }
        },
    )

    private fun execTool() = DeviceTool(
        name = "exec",
        description =
        "Run a shell command with the agent's own privileges. Output (stdout+stderr) is " +
            "capped at $MAX_OUTPUT_BYTES bytes, timeout at $MAX_EXEC_TIMEOUT_SECONDS seconds. Destructive: " +
            "the controller asks the owner before calling it.",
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
        handler = ::runCommand,
    )

    private fun filesListTool() = DeviceTool(
        name = "files_list",
        description = "List a directory the agent's user can read. Up to $MAX_LIST_ENTRIES entries.",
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
                            put("description", JsonPrimitive("Directory path"))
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
            val directory = File(path)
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

    private fun filesReadTool() = DeviceTool(
        name = "files_read",
        description = "Read a text file (UTF-8) the agent's user can read; at most $MAX_READ_BYTES bytes.",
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
                            put("description", JsonPrimitive("File path"))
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
            val file = File(path)
            if (!file.isFile) throw IllegalArgumentException("$path is not a file")
            val limit = (args.longArg("max_bytes") ?: MAX_READ_BYTES.toLong()).coerceIn(1, MAX_READ_BYTES.toLong()).toInt()
            val bytes = file.inputStream().use { it.readNBytes(limit) }
            val truncated = file.length() > bytes.size
            buildJsonObject {
                put("path", file.absolutePath)
                put("size", file.length())
                put("truncated", truncated)
                put("content", bytes.decodeToString())
            }
        },
    )

    private fun processListTool() = DeviceTool(
        name = "process_list",
        description = "List processes visible to the agent's user (pid, command line).",
        inputSchema = emptyObjectSchema(),
        readOnly = true,
        destructive = false,
        handler = {
            val processes =
                ProcessHandle
                    .allProcesses()
                    .limit(MAX_LIST_ENTRIES.toLong())
                    .map { handle ->
                        val info = handle.info()
                        buildJsonObject {
                            put("pid", handle.pid())
                            put(
                                "command",
                                info.commandLine().orElse(info.command().orElse("")),
                            )
                        }
                    }.toList()
            buildJsonObject { put("processes", JsonArray(processes)) }
        },
    )

    private fun networkInfoTool() = DeviceTool(
        name = "network_info",
        description = "Host name and network interfaces with their addresses.",
        inputSchema = emptyObjectSchema(),
        readOnly = true,
        destructive = false,
        handler = {
            val interfaces =
                try {
                    NetworkInterface.getNetworkInterfaces().toList()
                } catch (_: Exception) {
                    emptyList()
                }
            buildJsonObject {
                put("hostname", detectHostname())
                put(
                    "interfaces",
                    JsonArray(
                        interfaces.map { iface ->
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
                                                put(
                                                    "family",
                                                    if (address.address.size == 4) "ipv4" else "ipv6",
                                                )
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

    private fun emptyObjectSchema(): JsonObject = buildJsonObject {
        put("type", JsonPrimitive("object"))
        put("properties", buildJsonObject {})
        put("additionalProperties", JsonPrimitive(false))
    }

    private fun runCommand(args: JsonObject): JsonObject {
        val command = args.stringArg("command") ?: throw IllegalArgumentException("command is required")
        val timeoutSeconds =
            (args.longArg("timeout_seconds") ?: 15L).coerceIn(1L, MAX_EXEC_TIMEOUT_SECONDS)
        val cwd = args.stringArg("cwd")?.let { File(it) }
        if (cwd != null && !cwd.isDirectory) throw IllegalArgumentException("cwd ${cwd.path} is not a directory")

        val shell = System.getProperty("os.name").orEmpty().lowercase().contains("win")
        val processBuilder =
            if (shell) {
                ProcessBuilder("cmd.exe", "/c", command)
            } else {
                ProcessBuilder("/bin/sh", "-c", command)
            }
        processBuilder.redirectErrorStream(true)
        if (cwd != null) processBuilder.directory(cwd)
        val process = processBuilder.start()

        val captured = ByteArray(MAX_OUTPUT_BYTES)
        // The reader thread publishes its outcome as one immutable object through an atomic
        // reference: reading the plain counters after a timed join could observe 0/empty even
        // when the thread had already captured output.
        val outcome = AtomicReference<ExecOutcome?>(null)
        val reader =
            thread(isDaemon = true, name = "pots-agent-exec-reader") {
                var total = 0
                try {
                    process.inputStream.use { stream -> total = drain(stream, captured, maxBytes = MAX_OUTPUT_BYTES) }
                } catch (_: Exception) {
                    // The process died mid-read: whatever was captured still reports honestly.
                }
                outcome.set(ExecOutcome(captured.copyOf(minOf(total, MAX_OUTPUT_BYTES)), total > MAX_OUTPUT_BYTES))
            }
        val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
        }
        reader.join(2_000)
        val exitCode = if (finished) process.exitValue() else -1
        val result = outcome.get()
        return buildJsonObject {
            put("exit_code", exitCode)
            put("timed_out", !finished)
            put("truncated", result?.overflowed ?: true)
            put("output", result?.output?.decodeToString().orEmpty())
            if (result == null) put("capture_incomplete", true)
        }
    }

    private class ExecOutcome(val output: ByteArray, val overflowed: Boolean)

    /** Reads at most [maxBytes] into [target], then drains the rest so the child never blocks. */
    private fun drain(
        stream: InputStream,
        target: ByteArray,
        maxBytes: Int,
    ): Int {
        var total = 0
        val buffer = ByteArray(8192)
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            if (total < maxBytes) {
                val copy = minOf(read, maxBytes - total)
                System.arraycopy(buffer, 0, target, total, copy)
            }
            total += read
        }
        return total
    }

    private fun JsonObject.stringArg(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.longArg(name: String): Long? = (this[name] as? JsonPrimitive)?.content?.toLongOrNull()
}
