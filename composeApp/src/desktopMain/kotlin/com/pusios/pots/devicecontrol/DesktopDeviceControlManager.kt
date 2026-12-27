package com.pusios.pots.devicecontrol

import com.pusios.pots.mcp.McpToolDefinition
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Desktop controller-side device control: the persisted identity and device registry under
 * `~/.pots/device-control`, LAN discovery via pinned TLS probes, and tool calls over a fresh
 * pinned mTLS connection per call.
 *
 * The registry stores only public device records (address, id, fingerprint, name, os, privilege,
 * enabled) and the last known MCP tool list (public metadata) — no keys. Trust comes from the
 * controller identity on disk and from the pinned fingerprint, so editing the JSON cannot add a
 * device the agent would accept.
 */
class DesktopDeviceControlManager(
    private val directory: File,
    private val clock: () -> Long = { System.currentTimeMillis() / 1000 },
    private val port: Int = DeviceControlProtocol.DEFAULT_PORT,
    private val probeTimeoutMillis: Int = 2_000,
    private val callTimeoutMillis: Int = 10_000,
    private val mdnsQueryMillis: Long = 800,
) : DeviceControlBridge {

    @Serializable
    private data class StoredRegistry(
        val devices: List<DeviceControlEntry> = emptyList(),
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private val identityStore = ControllerIdentityStore(File(directory, "controller-identity.json"))
    private val registryFile = File(directory, "devices.json")

    /** Loaded on first use, persisted by [ControllerIdentityStore]; never leaves this machine. */
    val controllerIdentity: ControllerIdentity by lazy { identityStore.loadOrCreate() }

    private val _devices = MutableStateFlow(loadRegistry())

    override val devices: StateFlow<List<DeviceControlEntry>> = _devices.asStateFlow()

    private val toolCache = ConcurrentHashMap<String, List<McpToolDefinition>>()

    private var packageServer: DevicePackageServer? = null

    // ------------------------------------------------------------------ discovery & registry

    /**
     * Probes [hosts] (or, when null: mDNS first, then every private /24 this machine is on plus
     * loopback) for agents bound to this installation and remembers the ones that answer. Other
     * installations' agents refuse our client certificate at TLS, so they never appear.
     */
    override suspend fun discover(hosts: List<String>?): List<DeviceControlEntry> {
        if (hosts == null && discoverViaMdns().isNotEmpty()) {
            warmTools()
            return _devices.value
        }
        val targets = hosts ?: defaultHosts()
        val found = DeviceDiscovery(controllerIdentity, clock).scan(targets, port)
        if (found.isNotEmpty()) remember(found)
        warmTools()
        return _devices.value
    }

    /**
     * Discovery is the only path the agent has, so it must leave the device tools usable: every
     * enabled device without a known tool list gets one right away (a failure is not fatal —
     * the device stays known, just without tools until the next discovery or explicit connect).
     */
    private suspend fun warmTools() {
        for (entry in _devices.value) {
            if (!entry.enabled) continue
            if (entry.tools.isNotEmpty() || toolCache.containsKey(entry.device.deviceId)) continue
            connect(entry.device.deviceId)
        }
    }

    /**
     * mDNS is an advertisement, not trust: each announced host is probed with the announced
     * fingerprint pinned, so a spoofed record fails the pin check or the controller id check.
     */
    private suspend fun discoverViaMdns(): List<DeviceRecord> {
        // The querier parks on a blocking MulticastSocket.receive for the whole window: keep it off
        // the caller's dispatcher so a UI-triggered discovery never freezes the frame loop.
        val services =
            try {
                withContext(Dispatchers.IO) { DeviceMdnsQuerier().query(mdnsQueryMillis) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        if (services.isEmpty()) return emptyList()
        val discovery = DeviceDiscovery(controllerIdentity, clock)
        val found = mutableListOf<DeviceRecord>()
        for (service in services) {
            if (service.announcement.cid != controllerIdentity.controllerId) continue
            val record =
                discovery.probe(
                    host = service.host,
                    port = service.port,
                    expectedFingerprint = service.announcement.fp,
                    timeoutMillis = probeTimeoutMillis,
                )
            if (record != null) found += record
        }
        if (found.isNotEmpty()) remember(found)
        return found
    }

    /** Adds or refreshes device records; an already-known device keeps its enabled switch. */
    fun remember(records: List<DeviceRecord>) {
        synchronized(this) {
            val byId = _devices.value.associateBy { it.device.deviceId }.toMutableMap()
            for (record in records) {
                val existing = byId[record.deviceId]
                byId[record.deviceId] =
                    DeviceControlEntry(record, existing?.enabled ?: true, existing?.tools.orEmpty())
            }
            _devices.value = byId.values.sortedWith(compareBy({ it.device.name }, { it.device.deviceId }))
            persistRegistry()
        }
    }

    override fun setEnabled(deviceId: String, enabled: Boolean) {
        synchronized(this) {
            _devices.value = _devices.value.map { entry ->
                if (entry.device.deviceId == deviceId) entry.copy(enabled = enabled) else entry
            }
            if (!enabled) toolCache.remove(deviceId)
            persistRegistry()
        }
    }

    override fun forget(deviceId: String) {
        synchronized(this) {
            _devices.value = _devices.value.filterNot { it.device.deviceId == deviceId }
            toolCache.remove(deviceId)
            persistRegistry()
        }
    }

    private fun persistRegistry() {
        directory.mkdirs()
        val temp = File(directory, "devices.json.tmp")
        temp.writeText(json.encodeToString(StoredRegistry.serializer(), StoredRegistry(_devices.value)))
        restrictOwnerOnly(temp)
        if (!temp.renameTo(registryFile)) {
            registryFile.writeText(temp.readText())
            temp.delete()
            restrictOwnerOnly(registryFile)
        }
    }

    private fun loadRegistry(): List<DeviceControlEntry> = try {
        if (!registryFile.isFile) {
            emptyList()
        } else {
            json.decodeFromString(StoredRegistry.serializer(), registryFile.readText()).devices
        }
    } catch (_: Exception) {
        emptyList()
    }

    // ------------------------------------------------------------------ connection & tools

    override suspend fun connect(deviceId: String): Result<List<McpToolDefinition>> {
        val entry = requireUsable(deviceId) ?: return Result.failure(IllegalStateException("Device $deviceId is not available"))
        val connector = DeviceMcpConnector(controllerIdentity, entry.device, callTimeoutMillis)
        return try {
            val tools = connector.connect()
            toolCache[deviceId] = tools
            rememberTools(deviceId, tools)
            Result.success(tools)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Result.failure(e)
        } finally {
            connector.close()
        }
    }

    override suspend fun callTool(
        deviceId: String,
        toolName: String,
        arguments: JsonObject,
    ): String {
        val entry = requireUsable(deviceId) ?: throw IllegalStateException("Device $deviceId is not available")
        val connector = DeviceMcpConnector(controllerIdentity, entry.device, callTimeoutMillis)
        return try {
            connector.connect()
            connector.callTool(toolName, arguments)
        } finally {
            connector.close()
        }
    }

    override fun toolsFor(deviceId: String): List<McpToolDefinition> {
        toolCache[deviceId]?.let { return it }
        val entry = _devices.value.firstOrNull { it.device.deviceId == deviceId } ?: return emptyList()
        return if (entry.enabled) entry.tools else emptyList()
    }

    /** Persists the tool list with the registry so a restart does not need a fresh `tools/list`. */
    private fun rememberTools(
        deviceId: String,
        tools: List<McpToolDefinition>,
    ) {
        synchronized(this) {
            if (_devices.value.none { it.device.deviceId == deviceId }) return
            _devices.value =
                _devices.value.map { entry ->
                    if (entry.device.deviceId == deviceId) entry.copy(tools = tools) else entry
                }
            persistRegistry()
        }
    }

    private fun requireUsable(deviceId: String): DeviceControlEntry? {
        val entry = _devices.value.firstOrNull { it.device.deviceId == deviceId } ?: return null
        return entry.takeIf { it.enabled }
    }

    // ------------------------------------------------------------------ installer sharing

    /**
     * Publishes a provisioned installer over the LAN and returns the one-time URLs the QR code
     * encodes. The artifact itself is produced by the caller (packaging task); what this adds is
     * the provisioning block signed by this installation's controller key and the signed manifest.
     */
    fun shareInstaller(
        os: DeviceOs,
        arch: String,
        filename: String,
        artifact: ByteArray,
        shareTtlSeconds: Long = 600L,
    ): DevicePackageServer.Share {
        val server = packageServer ?: DevicePackageServer(controllerIdentity, clock).also { created ->
            created.start("0.0.0.0", 0)
            packageServer = created
        }
        val advertiseHost = localLanIpv4() ?: "127.0.0.1"
        return server.share(
            os = os,
            arch = arch,
            filename = filename,
            artifact = artifact,
            advertiseHost = advertiseHost,
            shareTtlSeconds = shareTtlSeconds,
        )
    }

    override fun stopSharing() {
        packageServer?.stop()
        packageServer = null
    }

    /**
     * Publishes the provisioned package for [os] on the LAN: a ZIP with the signed
     * `provisioning.json` and a short README, served under a one-time URL whose manifest is signed
     * by this controller key. The OS installer that unpacks this is a packaging task of its own —
     * this is the package the installer (or the agent started by hand) consumes.
     */
    override fun shareInstaller(os: DeviceOs): Result<DeviceInstallerShare> = try {
        val server = packageServer ?: DevicePackageServer(controllerIdentity, clock).also { created ->
            created.start("0.0.0.0", 0)
            packageServer = created
        }
        val arch = defaultArch()
        val filename = "pots-device-agent-${os.wire}-$arch-provisioning.zip"
        val advertiseHost = localLanIpv4() ?: "127.0.0.1"
        val share = server.sharePayload(
            os = os,
            arch = arch,
            filename = filename,
            advertiseHost = advertiseHost,
        ) { provisioning ->
            provisioningPackage(os, arch, provisioning)
        }
        Result.success(
            DeviceInstallerShare(
                os = os,
                filename = share.filename,
                artifactUrl = share.artifactUrl,
                manifestUrl = share.manifestUrl,
                expiresAt = share.expiresAt,
            ),
        )
    } catch (e: Exception) {
        Result.failure(e)
    }

    private fun defaultArch(): String {
        val arch = System.getProperty("os.arch").orEmpty().lowercase()
        return when {
            "aarch64" in arch || "arm64" in arch -> "arm64"
            else -> "amd64"
        }
    }

    private fun provisioningPackage(os: DeviceOs, arch: String, provisioning: DeviceProvisioning): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("provisioning.json"))
            zip.write(DeviceControlJson.json.encodeToString(DeviceProvisioning.serializer(), provisioning).encodeToByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("README.txt"))
            zip.write(provisioningReadme(os, arch, provisioning).encodeToByteArray())
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    private fun provisioningReadme(os: DeviceOs, arch: String, provisioning: DeviceProvisioning): String {
        val dataDir = when (os) {
            DeviceOs.Windows -> "%LOCALAPPDATA%\\pots-agent"
            DeviceOs.MacOS -> "~/Library/Application Support/pots-agent"
            DeviceOs.Linux -> "~/.local/share/pots-agent (or \$XDG_DATA_HOME/pots-agent)"
            DeviceOs.Android -> "the agent app's private files directory"
        }
        return buildString {
            appendLine("Pots Device Agent — provisioning package")
            appendLine("OS: ${os.label} ($arch)")
            appendLine()
            appendLine("provisioning.json in this archive was issued by this Pots installation.")
            appendLine("It carries only public material (controller public key and certificate, a")
            appendLine("one-time nonce and an expiry) — no private keys.")
            appendLine()
            appendLine("1. Unpack provisioning.json into the agent data directory: $dataDir")
            appendLine("2. Start the agent (pots-device-agent). On its first start it verifies the")
            appendLine("   provisioning block and enrols this device; the block is accepted once.")
            appendLine("3. In Pots open Settings → Device control and run «Find devices on the network».")
            appendLine()
            appendLine("The provisioning block expires at ${provisioning.expiresAt} (Unix seconds).")
            appendLine("The OS installer that performs these steps automatically ships in a later build.")
        }
    }

    companion object {
        /** Cap on hosts per scan so a /8 interface never turns into a sweep. */
        const val MAX_DEFAULT_SCAN_HOSTS = 512

        /** Loopback plus the /24 of every private IPv4 address this machine holds. */
        fun defaultHosts(): List<String> {
            val hosts = linkedSetOf("127.0.0.1")
            val interfaces =
                try {
                    NetworkInterface.getNetworkInterfaces().toList()
                } catch (_: Exception) {
                    emptyList()
                }
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback) continue
                for (address in iface.inetAddresses.toList()) {
                    if (address !is Inet4Address) continue
                    if (!DeviceLanGuard.isLanOrLoopback(address) || address.isLoopbackAddress) continue
                    val bytes = address.address
                    for (last in 1..254) {
                        hosts += "${bytes[0].toInt() and 0xFF}.${bytes[1].toInt() and 0xFF}.${bytes[2].toInt() and 0xFF}.$last"
                        if (hosts.size >= MAX_DEFAULT_SCAN_HOSTS) return hosts.toList()
                    }
                }
            }
            return hosts.toList()
        }

        /** The first private IPv4 address of this machine, or null when offline. */
        fun localLanIpv4(): String? = try {
            NetworkInterface.getNetworkInterfaces().toList()
                .asSequence()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList().asSequence() }
                .filterIsInstance<Inet4Address>()
                .map { it.hostAddress ?: "" }
                .firstOrNull { it.isNotBlank() && DeviceLanGuard.isLanOrLoopback(java.net.InetAddress.getByName(it)) && !it.startsWith("127.") }
        } catch (_: Exception) {
            null
        }
    }
}
