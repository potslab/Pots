package com.pusios.pots.devicecontrol

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Desktop controller-side device control: the shared [DeviceControlManager] plus installer
 * sharing over the LAN (the package server is the JDK HTTP server, which Android does not have).
 */
class DesktopDeviceControlManager(
    directory: File,
    clock: () -> Long = { System.currentTimeMillis() / 1000 },
    port: Int = DeviceControlProtocol.DEFAULT_PORT,
    probeTimeoutMillis: Int = 2_000,
    callTimeoutMillis: Int = 10_000,
    mdnsQueryMillis: Long = 800,
) : DeviceControlManager(directory, clock, port, probeTimeoutMillis, callTimeoutMillis, mdnsQueryMillis) {

    private var packageServer: DevicePackageServer? = null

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

    override fun stopSharing() {
        packageServer?.stop()
        packageServer = null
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
}
