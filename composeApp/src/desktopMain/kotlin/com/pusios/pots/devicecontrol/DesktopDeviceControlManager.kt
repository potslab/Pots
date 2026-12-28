package com.pusios.pots.devicecontrol

import java.io.File

/**
 * Desktop controller-side device control: the shared [DeviceControlManager] plus installer
 * sharing over the LAN from the local artifact catalog (`DevicePackageServer`).
 */
class DesktopDeviceControlManager(
    directory: File,
    clock: () -> Long = { System.currentTimeMillis() / 1000 },
    port: Int = DeviceControlProtocol.DEFAULT_PORT,
    probeTimeoutMillis: Int = 2_000,
    callTimeoutMillis: Int = 10_000,
    mdnsQueryMillis: Long = 800,
    /** Local packages for other OSes shipped next to the app; defaults to `artifacts/` in [directory]. */
    private val artifacts: DeviceArtifactStore? = null,
) : DeviceControlManager(directory, clock, port, probeTimeoutMillis, callTimeoutMillis, mdnsQueryMillis) {

    private var packageServer: DevicePackageServer? = null

    private val artifactStore: DeviceArtifactStore by lazy { artifacts ?: DeviceArtifactStore.defaultFor(directory) }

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
     * Publishes the real provisioned package for [os] on the LAN: the catalogued installer
     * (self-contained runtime included) wrapped together with a freshly signed provisioning block
     * into one ZIP, or the APK itself for Android. The signed manifest commits to the SHA-256 of
     * the served file, so a tampered download is rejected on the receiver.
     */
    override fun shareInstaller(os: DeviceOs): Result<DeviceInstallerShare> = try {
        val store = artifactStore
        val record =
            store.find(os)
                ?: throw DeviceArtifactException("no ${os.wire} package in the artifact catalog at ${store.root.absolutePath}")
        val version = store.catalog().version
        val payload = store.read(record)
        val filename = DeviceProvisionedPackage.servedFilename(record, version)
        val server =
            packageServer ?: DevicePackageServer(controllerIdentity, clock).also { created ->
                created.start("0.0.0.0", 0)
                packageServer = created
            }
        val advertiseHost = localLanIpv4() ?: "127.0.0.1"
        val share =
            server.shareProvisioned(
                os = os,
                arch = record.arch,
                filename = filename,
                advertiseHost = advertiseHost,
            ) { provisioning -> DevicePackagePayload.ofBytes(DeviceProvisionedPackage.build(record, payload, provisioning, version)) }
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
}
