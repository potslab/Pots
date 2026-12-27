package com.pusios.pots.devicecontrol

import java.io.File
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/**
 * The standalone agent's runtime: enrols once from `provisioning.json` (shipped inside the
 * installer), then on every later start reloads `agent-identity.json`, re-checks the provisioning
 * anchor (not its TTL), opens the mTLS MCP endpoint on a LAN address and announces itself over
 * mDNS.
 *
 * The CLI entry point (`main`) is a thin wrapper: signal handling and the blocking sleep live
 * there; everything testable is here.
 */
class DeviceAgentRuntime(
    private val dataDir: File,
    private val host: String = "0.0.0.0",
    private val port: Int = DeviceControlProtocol.DEFAULT_PORT,
    private val clock: () -> Long = { System.currentTimeMillis() / 1000 },
    private val os: DeviceOs = detectOs(),
    private val name: String = runCatching { InetAddress.getLocalHost().hostName }.getOrNull() ?: "pots-device",
    private val privilege: PrivilegeLevel = DeviceTools.detectPrivilege(System.getProperty("user.name").orEmpty()),
    private val enableMdns: Boolean = true,
) {
    private var server: DeviceAgentServer? = null
    private var responder: DeviceMdnsResponder? = null

    private val identityStore = AgentIdentityStore(File(dataDir, AGENT_IDENTITY_FILE))
    private val provisioningFile = File(dataDir, PROVISIONING_FILE)

    /** Enrols or reloads the identity and starts serving. Returns the running server. */
    fun start(): DeviceAgentServer {
        check(server == null) { "agent runtime already started" }
        val enrollmentStore = identityStore
        val enrolled =
            if (enrollmentStore.exists()) {
                DeviceAgentProvisioning.enroll(
                    store = enrollmentStore,
                    provisioning = loadStoredProvisioning(enrollmentStore),
                    os = os,
                    name = name,
                    privilege = privilege,
                    nowSeconds = clock(),
                )
            } else {
                val provisioning = loadProvisioningFile()
                DeviceAgentProvisioning.enroll(
                    store = enrollmentStore,
                    provisioning = provisioning,
                    os = os,
                    name = name,
                    privilege = privilege,
                    nowSeconds = clock(),
                )
            }
        val tools = DeviceTools.default(
            deviceId = enrolled.identity.deviceId,
            controllerId = enrolled.provisioning.controllerId,
            privilege = privilege,
            hostname = name,
        )
        val created =
            DeviceAgentServer(
                identity = enrolled.identity,
                provisioning = enrolled.provisioning,
                announcement = enrolled.announcement,
                tools = tools,
                audit = DeviceAuditLog(File(dataDir, AUDIT_FILE)),
                host = host,
                port = port,
                clock = clock,
            )
        created.start()
        server = created
        if (enableMdns) {
            startMdns(enrolled.announcement, created.boundPort)
        }
        return created
    }

    fun stop() {
        responder?.stop()
        responder = null
        server?.stop()
        server = null
    }

    private fun startMdns(
        announcement: DeviceAnnouncement,
        boundPort: Int,
    ) {
        // Loopback-only agents (tests, a local-only run) have nothing to announce on the LAN.
        if (host == "127.0.0.1" || host == "::1") return
        val ipv4 = lanIpv4() ?: return
        val created =
            DeviceMdnsResponder(
                announcement = announcement,
                port = boundPort,
                ipv4 = ipv4.address,
                hostName = "${name.lowercase().replace(Regex("[^a-z0-9-]"), "-")}.local",
            )
        try {
            created.start()
            responder = created
        } catch (_: Exception) {
            // No multicast on this host: the controller falls back to the address scan.
        }
    }

    private fun lanIpv4(): Inet4Address? = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { DeviceLanGuard.isLanOrLoopback(it) && !it.isLoopbackAddress }
    } catch (_: Exception) {
        null
    }

    private fun loadProvisioningFile(): DeviceProvisioning {
        if (!provisioningFile.isFile) {
            throw ProvisioningRejected(
                "no ${provisioningFile.name} in ${dataDir.absolutePath}: this device has not been provisioned by a Pots installation yet",
            )
        }
        return DeviceControlJson.json.decodeFromString(DeviceProvisioning.serializer(), provisioningFile.readText())
    }

    private fun loadStoredProvisioning(store: AgentIdentityStore): DeviceProvisioning = store.load()?.provisioning
        ?: throw ProvisioningRejected("${AGENT_IDENTITY_FILE} is unreadable")

    companion object {
        const val AGENT_IDENTITY_FILE = "agent-identity.json"
        const val PROVISIONING_FILE = "provisioning.json"
        const val AUDIT_FILE = "audit.jsonl"

        /** Version of the packaged agent distribution (filenames, `--version`). */
        const val PACKAGE_VERSION = "3.26.0"

        fun detectOs(): DeviceOs {
            val osName = System.getProperty("os.name").orEmpty().lowercase()
            return when {
                "win" in osName -> DeviceOs.Windows
                "mac" in osName || "darwin" in osName -> DeviceOs.MacOS
                else -> DeviceOs.Linux
            }
        }

        /** Writes the provisioning block where the first start expects it (installer payload). */
        fun writeProvisioning(
            dataDir: File,
            provisioning: DeviceProvisioning,
        ) {
            dataDir.mkdirs()
            val target = File(dataDir, PROVISIONING_FILE)
            target.writeText(DeviceControlJson.json.encodeToString(DeviceProvisioning.serializer(), provisioning))
            restrictOwnerOnly(target)
        }

        /**
         * Installs a provisioning block handed to the CLI/installer (`--provisioning FILE` or
         * `POTS_AGENT_PROVISIONING`) into the data directory. An already enrolled agent keeps its
         * identity and the incoming block is ignored: trust is anchored at first enrolment only.
         */
        fun importProvisioning(
            dataDir: File,
            source: File,
        ): Boolean {
            if (File(dataDir, AGENT_IDENTITY_FILE).isFile) return false
            if (!source.isFile) throw ProvisioningRejected("provisioning file ${source.absolutePath} does not exist")
            val provisioning =
                try {
                    DeviceControlJson.json.decodeFromString(DeviceProvisioning.serializer(), source.readText())
                } catch (e: Exception) {
                    throw ProvisioningRejected("provisioning file ${source.name} is not a valid provisioning block: ${e.message}")
                }
            writeProvisioning(dataDir, provisioning)
            return true
        }
    }
}

/**
 * CLI entry point of the standalone agent:
 * `pots-device-agent [--data-dir DIR] [--provisioning FILE] [--host 0.0.0.0] [--port 47100]
 * [--name NAME] [--no-mdns] [--version]`.
 *
 * The same knobs are accepted from the environment for service units that cannot pass arguments
 * easily: `POTS_AGENT_DATA_DIR`, `POTS_AGENT_PROVISIONING`, `POTS_AGENT_HOST`, `POTS_AGENT_PORT`,
 * `POTS_AGENT_NAME`, `POTS_AGENT_NO_MDNS=1`. Runs in the foreground until the process is stopped;
 * the OS service wrapper (systemd unit, Task Scheduler, LaunchAgent) keeps it alive.
 */
object DeviceAgentMain {
    @JvmStatic
    fun main(args: Array<String>) {
        val options = parseArgs(args)
        if (options.containsKey("version")) {
            println(
                "pots-device-agent ${DeviceAgentRuntime.PACKAGE_VERSION} " +
                    "(agent $DEVICE_AGENT_VERSION, protocol ${DeviceControlProtocol.VERSION})",
            )
            return
        }
        val dataDir = File(options["data-dir"] ?: env("POTS_AGENT_DATA_DIR") ?: defaultDataDir())
        val provisioning = options["provisioning"] ?: env("POTS_AGENT_PROVISIONING")
        try {
            if (provisioning != null) DeviceAgentRuntime.importProvisioning(dataDir, File(provisioning))
            val runtime =
                DeviceAgentRuntime(
                    dataDir = dataDir,
                    host = options["host"] ?: env("POTS_AGENT_HOST") ?: "0.0.0.0",
                    port = (options["port"] ?: env("POTS_AGENT_PORT"))?.toIntOrNull() ?: DeviceControlProtocol.DEFAULT_PORT,
                    name = options["name"] ?: env("POTS_AGENT_NAME") ?: defaultHostName(),
                    enableMdns = options["no-mdns"] == null && env("POTS_AGENT_NO_MDNS") != "1",
                )
            val server = runtime.start()
            println("Pots Device Agent listening on ${server.url} (data: ${dataDir.absolutePath})")
            System.out.flush()
            val latch = java.util.concurrent.CountDownLatch(1)
            Runtime.getRuntime().addShutdownHook(
                Thread {
                    runtime.stop()
                    latch.countDown()
                },
            )
            latch.await()
        } catch (e: ProvisioningRejected) {
            System.err.println("pots-device-agent: provisioning rejected: ${e.message}")
            kotlin.system.exitProcess(2)
        } catch (e: Exception) {
            System.err.println("pots-device-agent: ${e.message ?: e::class.simpleName}")
            kotlin.system.exitProcess(1)
        }
    }

    internal fun parseArgs(args: Array<String>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        var index = 0
        while (index < args.size) {
            val arg = args[index]
            if (arg.startsWith("--")) {
                val key = arg.removePrefix("--")
                val next = args.getOrNull(index + 1)
                if (next != null && !next.startsWith("--")) {
                    out[key] = next
                    index += 2
                } else {
                    out[key] = "true"
                    index += 1
                }
            } else {
                index += 1
            }
        }
        return out
    }

    private fun env(name: String): String? = System.getenv(name)?.takeIf { it.isNotBlank() }

    private fun defaultHostName(): String = runCatching { InetAddress.getLocalHost().hostName }.getOrNull() ?: "pots-device"

    private fun defaultDataDir(): String {
        val base =
            env("POTS_AGENT_DATA_DIR")
                ?: when (DeviceAgentRuntime.detectOs()) {
                    DeviceOs.Windows -> (System.getenv("LOCALAPPDATA") ?: System.getProperty("user.home")) + "\\.pots-agent"

                    DeviceOs.MacOS -> System.getProperty("user.home") + "/Library/Application Support/pots-agent"

                    else -> env("XDG_DATA_HOME")?.let { "$it/pots-agent" }
                        ?: System.getProperty("user.home") + "/.local/share/pots-agent"
                }
        return base
    }
}
