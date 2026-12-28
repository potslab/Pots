package com.pusios.pots.devicecontrol

import java.io.File

/**
 * Android controller: the shared [DeviceControlManager] plus LAN installer sharing for the three
 * OSes the Settings picker offers.
 *
 * - Android: the installed APK itself (`ApplicationInfo.sourceDir`), hashed and streamed from
 *   disk — never copied into memory or assets.
 * - Windows/Linux: the primary packages bundled in the APK
 *   (`assets/device-control/artifacts/`), verified against their catalog and wrapped in a
 *   provisioned ZIP exactly like the desktop path.
 *
 * The HTTP carrier is the shared NanoHTTPD [DevicePackageServer]; `advertiseHost` resolves the
 * LAN IPv4 when the share starts, so a phone that joins Wi-Fi after opening Settings still hands
 * out a reachable link.
 */
class AndroidDeviceControlManager(
    directory: File,
    private val installedApk: File?,
    private val builtInArtifacts: DeviceArtifactSource?,
    clock: () -> Long = { System.currentTimeMillis() / 1000 },
    port: Int = DeviceControlProtocol.DEFAULT_PORT,
    probeTimeoutMillis: Int = 2_000,
    callTimeoutMillis: Int = 10_000,
    mdnsQueryMillis: Long = 800,
    private val advertiseHost: () -> String? = { localLanIpv4() },
) : DeviceControlManager(directory, clock, port, probeTimeoutMillis, callTimeoutMillis, mdnsQueryMillis) {

    /** Provisioned ZIPs built for the current share; deleted when the share stops. */
    private val staging = File(directory, "share")
    private var packageServer: DevicePackageServer? = null

    /**
     * Publishes a provisioned installer over the LAN. Blocking (hashing/streaming the package is
     * disk and network work) — call it off the main thread.
     */
    override fun shareInstaller(os: DeviceOs): Result<DeviceInstallerShare> = try {
        val host = advertiseHost()
            ?: throw IllegalStateException("This device has no LAN address; connect it to Wi-Fi and try again")
        val server = server()
        val share =
            when (os) {
                DeviceOs.Android -> shareAndroidApk(server, host)
                DeviceOs.Linux, DeviceOs.Windows -> shareBuiltIn(server, host, os)
                DeviceOs.MacOS -> throw DeviceInstallerUnavailableException(os)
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
        staging.deleteRecursively()
    }

    private fun server(): DevicePackageServer {
        packageServer?.let { return it }
        // A fresh server means the previous share is over: drop its provisioned ZIPs first.
        staging.deleteRecursively()
        val created = DevicePackageServer(controllerIdentity, clock)
        created.start("0.0.0.0", 0)
        packageServer = created
        return created
    }

    private fun shareAndroidApk(
        server: DevicePackageServer,
        host: String,
    ): DevicePackageServer.Share {
        val apk = installedApk?.takeIf { it.isFile } ?: throw DeviceInstallerUnavailableException(DeviceOs.Android)
        // File-backed: the APK (260+ MB in release) is hashed and served in chunks, never loaded whole.
        val payload = DevicePackagePayload.ofFile(apk)
        return server.sharePayload(
            os = DeviceOs.Android,
            arch = DeviceArtifactStore.UNIVERSAL_ARCH,
            filename = ANDROID_APK_FILENAME,
            payload = payload,
            advertiseHost = host,
        )
    }

    private fun shareBuiltIn(
        server: DevicePackageServer,
        host: String,
        os: DeviceOs,
    ): DevicePackageServer.Share {
        val source = builtInArtifacts ?: throw DeviceInstallerUnavailableException(os)
        val catalog =
            try {
                source.catalog()
            } catch (e: DeviceArtifactException) {
                // A build without the asset catalog has no installers at all; a corrupt catalog
                // or a mismatching package is a real failure and must stay visible.
                if (e.message?.startsWith("no ") == true) throw DeviceInstallerUnavailableException(os, e)
                throw e
            }
        val record = catalog.primaryRecord(os) ?: throw DeviceInstallerUnavailableException(os)
        val version = catalog.version
        val filename = DeviceProvisionedPackage.servedFilename(record, version)
        val target = File(staging, "${DeviceCrypto.randomHex(6)}-$filename")
        return server.shareProvisioned(
            os = os,
            arch = record.arch,
            filename = filename,
            advertiseHost = host,
        ) { provisioning ->
            DeviceProvisionedPackage.buildToFile(
                record = record,
                provisioning = provisioning,
                version = version,
                target = target,
                openPayload = { source.open(record) },
            )
            DevicePackagePayload.ofFile(target)
        }
    }

    private fun DeviceArtifactCatalog.primaryRecord(os: DeviceOs): DeviceArtifactFile? {
        val candidates = artifacts.filter { it.os == os.wire }
        return candidates.firstOrNull { it.primary } ?: candidates.firstOrNull()
    }

    companion object {
        /** Name the Android installer travels under (the catalog's Android entry uses the same). */
        const val ANDROID_APK_FILENAME = "pots-device-agent-android.apk"
    }
}
