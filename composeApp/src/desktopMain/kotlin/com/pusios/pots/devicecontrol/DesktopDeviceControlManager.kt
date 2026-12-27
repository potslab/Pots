package com.pusios.pots.devicecontrol

import java.io.File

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

    fun stopSharing() {
        packageServer?.stop()
        packageServer = null
    }
}
