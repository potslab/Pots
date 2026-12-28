// Android controller installer sharing: the APK is served from its installed sourceDir as a
// file-backed payload (never loaded into memory), the bundled Linux/Windows packages are wrapped
// with a provisioning block, the manifest verifies against the controller key, a download works
// exactly once and a missing package fails with an OS-specific error instead of the generic
// "not available on this platform".

package com.pusios.pots.devicecontrol

import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.file.Files
import java.util.zip.ZipInputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AndroidDeviceControlManagerTest {
    private val now = 1_800_000_000L
    private val workDir: File = Files.createTempDirectory("pots-android-share").toFile()
    private var manager: AndroidDeviceControlManager? = null

    private val linuxBytes: ByteArray = "pots-device-agent linux tar.gz payload".encodeToByteArray()
    private val windowsBytes: ByteArray = "pots-device-agent windows zip payload".encodeToByteArray()
    private val linuxFileName = "pots-device-agent-3.26.0-linux-amd64.tar.gz"
    private val windowsFileName = "pots-device-agent-3.26.0-windows-amd64.zip"

    @AfterTest
    fun tearDown() {
        manager?.stopSharing()
        workDir.deleteRecursively()
    }

    private fun record(
        os: DeviceOs,
        filename: String,
        bytes: ByteArray,
        kind: String,
    ): DeviceArtifactFile = DeviceArtifactFile(
        os = os.wire,
        arch = "amd64",
        filename = filename,
        size = bytes.size.toLong(),
        sha256 = DeviceCrypto.sha256Hex(bytes),
        kind = kind,
        primary = true,
    )

    private fun writeStore(
        includeLinux: Boolean = true,
        includeWindows: Boolean = true,
        linuxPayload: ByteArray = linuxBytes,
        windowsPayload: ByteArray = windowsBytes,
        catalogOverrideLinux: DeviceArtifactFile? = null,
    ): DeviceArtifactStore {
        val root = File(workDir, "artifacts-${System.nanoTime()}").apply { mkdirs() }
        val records = mutableListOf<DeviceArtifactFile>()
        if (includeLinux) {
            val rec = catalogOverrideLinux ?: record(DeviceOs.Linux, linuxFileName, linuxPayload, "tar.gz")
            File(root, rec.asset.ifBlank { rec.filename }).writeBytes(linuxPayload)
            records += rec
        }
        if (includeWindows) {
            File(root, windowsFileName).writeBytes(windowsPayload)
            records += record(DeviceOs.Windows, windowsFileName, windowsPayload, "zip")
        }
        val catalog = DeviceArtifactCatalog(schema = 1, version = "3.26.0", generatedAt = "2026-12-28", artifacts = records)
        File(root, DeviceArtifactStore.MANIFEST_FILE)
            .writeText(DeviceControlJson.json.encodeToString(DeviceArtifactCatalog.serializer(), catalog))
        return DeviceArtifactStore(root)
    }

    private fun apkFile(bytes: ByteArray = ByteArray(96 * 1024) { index -> (index % 251).toByte() }): File = File(workDir, "installed-pots.apk").apply { writeBytes(bytes) }

    private fun createManager(
        store: DeviceArtifactSource? = writeStore(),
        apk: File? = apkFile(),
        host: () -> String? = { "192.168.1.50" },
    ): AndroidDeviceControlManager = AndroidDeviceControlManager(
        directory = File(workDir, "ctl"),
        installedApk = apk,
        builtInArtifacts = store,
        clock = { now },
        advertiseHost = host,
    ).also { manager = it }

    private fun get(url: String): Pair<Int, ByteArray> {
        val connection = URL(loopback(url)).openConnection() as HttpURLConnection
        connection.connectTimeout = 3_000
        connection.readTimeout = 3_000
        val status = connection.responseCode
        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
        val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
        connection.disconnect()
        return status to bytes
    }

    private fun loopback(url: String): String {
        val uri = URI(url)
        return "http://127.0.0.1:${uri.port}${uri.path}"
    }

    private fun manifestOf(share: DeviceInstallerShare): DeviceArtifactManifest {
        val (status, bytes) = get(share.manifestUrl)
        assertEquals(200, status)
        return DeviceControlJson.json.decodeFromString(DeviceArtifactManifest.serializer(), bytes.decodeToString())
    }

    private fun unzip(bytes: ByteArray): Map<String, ByteArray> {
        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                entries[entry.name] = zip.readBytes()
                entry = zip.nextEntry
            }
        }
        return entries
    }

    @Test
    fun `android share serves the installed apk with a lan link a signed manifest and one download`() {
        val apk = apkFile()
        val created = createManager(apk = apk)

        val share = created.shareInstaller(DeviceOs.Android).getOrThrow()

        assertEquals(DeviceOs.Android, share.os)
        assertEquals(AndroidDeviceControlManager.ANDROID_APK_FILENAME, share.filename)
        assertTrue(share.artifactUrl.startsWith("http://192.168.1.50:"), share.artifactUrl)
        assertTrue(share.artifactUrl.contains("/p/"), share.artifactUrl)
        assertTrue(share.manifestUrl.endsWith("/manifest.json"), share.manifestUrl)
        assertEquals(now + 600L, share.expiresAt)

        val manifest = manifestOf(share)
        assertEquals("android", manifest.os)
        assertEquals("universal", manifest.arch)
        assertEquals(share.filename, manifest.filename)
        assertEquals(apk.length(), manifest.size)
        assertEquals(DeviceCrypto.toHex(DeviceCrypto.sha256(apk.readBytes())), manifest.sha256)
        assertEquals(created.controllerIdentity.controllerId, manifest.provisioning.controllerId)

        val (status, artifact) = get(share.artifactUrl)
        assertEquals(200, status)
        assertTrue(artifact.contentEquals(apk.readBytes()), "the served bytes are the installed APK")
        val provisioning = DeviceManifestVerifier.verify(manifest, artifact, now)
        assertEquals(created.controllerIdentity.controllerId, provisioning.controllerId)

        assertEquals(410, get(share.artifactUrl).first, "the APK downloads exactly once")
        assertEquals(410, get(share.manifestUrl).first, "the share is revoked after the download")
    }

    @Test
    fun `bundled linux package becomes a provisioned zip with the real payload and wrapper`() {
        val created = createManager()

        val share = created.shareInstaller(DeviceOs.Linux).getOrThrow()

        assertEquals(DeviceOs.Linux, share.os)
        assertTrue(share.filename.endsWith("-provisioned.zip"), share.filename)
        val manifest = manifestOf(share)
        assertEquals("linux", manifest.os)
        assertEquals("amd64", manifest.arch)
        val bytes = get(share.artifactUrl).second
        val provisioning = DeviceManifestVerifier.verify(manifest, bytes, now)

        val entries = unzip(bytes)
        val embedded =
            DeviceControlJson.json.decodeFromString(
                DeviceProvisioning.serializer(),
                assertNotNull(entries[DeviceProvisionedPackage.PROVISIONING_ENTRY]).decodeToString(),
            )
        assertEquals(provisioning.nonce, embedded.nonce)
        assertEquals(manifest.provisioning.controllerId, embedded.controllerId)
        assertTrue(entries[DeviceProvisionedPackage.LINUX_WRAPPER] != null, "linux wrapper is in the bundle")
        assertTrue(assertNotNull(entries[linuxFileName]).contentEquals(linuxBytes))
        val wrapper = entries.getValue(DeviceProvisionedPackage.LINUX_WRAPPER).decodeToString()
        assertTrue(wrapper.contains(linuxFileName), wrapper)
        assertTrue(wrapper.contains("--provisioning"), wrapper)
        assertEquals(410, get(share.artifactUrl).first, "one-time download")
    }

    @Test
    fun `windows package becomes a provisioned zip with the powershell wrapper`() {
        val created = createManager()

        val share = created.shareInstaller(DeviceOs.Windows).getOrThrow()

        val manifest = manifestOf(share)
        assertEquals("windows", manifest.os)
        val bytes = get(share.artifactUrl).second
        DeviceManifestVerifier.verify(manifest, bytes, now)
        val entries = unzip(bytes)
        assertTrue(assertNotNull(entries[windowsFileName]).contentEquals(windowsBytes))
        val wrapper = entries.getValue(DeviceProvisionedPackage.WINDOWS_WRAPPER).decodeToString()
        assertTrue(wrapper.contains("Expand-Archive"), wrapper)
        assertTrue(wrapper.contains("-ProvisioningFile"), wrapper)
    }

    @Test
    fun `a renamed asset file is served under the catalog filename`() {
        val renamed = record(DeviceOs.Linux, linuxFileName, linuxBytes, "tar.gz").copy(asset = "$linuxFileName.bin")
        val store = writeStore(catalogOverrideLinux = renamed)
        val created = createManager(store = store)

        val share = created.shareInstaller(DeviceOs.Linux).getOrThrow()

        assertTrue(share.filename.endsWith("-provisioned.zip"), share.filename)
        val entries = unzip(get(share.artifactUrl).second)
        assertTrue(assertNotNull(entries[linuxFileName]).contentEquals(linuxBytes), "served name keeps the catalog's .tar.gz")
        assertEquals(false, linuxFileName + ".bin" in entries, "the asset alias must not leak into the served ZIP")
    }

    @Test
    fun `a tampered bundled package is refused and never published`() {
        val tamperedRecord = record(DeviceOs.Linux, linuxFileName, linuxBytes, "tar.gz").copy(sha256 = "0".repeat(64))
        val store = writeStore(catalogOverrideLinux = tamperedRecord)
        val created = createManager(store = store)

        val failure = assertFailsWith<DeviceArtifactException> { created.shareInstaller(DeviceOs.Linux).getOrThrow() }

        assertTrue(failure.message!!.contains("does not match its catalog entry"), failure.message)
    }

    @Test
    fun `an os without a bundled package fails with an os specific error`() {
        val created = createManager(store = writeStore(includeWindows = false))

        val failure = assertNotNull(created.shareInstaller(DeviceOs.Windows).exceptionOrNull())

        val unavailable = assertIs<DeviceInstallerUnavailableException>(failure)
        assertEquals(DeviceOs.Windows, unavailable.os)
        assertTrue(unavailable.message!!.contains("windows"), unavailable.message)
        assertFalse(unavailable.message!!.contains("not available on this platform"), unavailable.message)
    }

    @Test
    fun `a build without an asset catalog fails with the os specific error too`() {
        val created = createManager(store = null)

        val failure = assertNotNull(created.shareInstaller(DeviceOs.Linux).exceptionOrNull())

        val unavailable = assertIs<DeviceInstallerUnavailableException>(failure)
        assertEquals(DeviceOs.Linux, unavailable.os)
    }

    @Test
    fun `missing installed apk fails the android share with an os specific error`() {
        val created = createManager(apk = null)

        val failure = assertNotNull(created.shareInstaller(DeviceOs.Android).exceptionOrNull())

        val unavailable = assertIs<DeviceInstallerUnavailableException>(failure)
        assertEquals(DeviceOs.Android, unavailable.os)
    }

    @Test
    fun `macos is not bundled and reports the os specific error`() {
        val created = createManager()

        val failure = assertNotNull(created.shareInstaller(DeviceOs.MacOS).exceptionOrNull())

        val unavailable = assertIs<DeviceInstallerUnavailableException>(failure)
        assertEquals(DeviceOs.MacOS, unavailable.os)
    }

    @Test
    fun `without a lan address the share fails instead of handing out a loopback link`() {
        val created = createManager(host = { null })

        val failure = assertNotNull(created.shareInstaller(DeviceOs.Android).exceptionOrNull())

        assertTrue(failure.message!!.contains("LAN address"), failure.message)
    }

    @Test
    fun `stopping the share kills the server and removes the staged package`() {
        val created = createManager()
        val first = created.shareInstaller(DeviceOs.Linux).getOrThrow()
        val staging = File(File(workDir, "ctl"), "share")
        assertTrue(staging.listFiles().orEmpty().isNotEmpty(), "the provisioned zip was staged")

        created.stopSharing()

        assertTrue(runCatching { get(first.manifestUrl) }.isFailure, "the old link must be dead after stopSharing")
        assertFalse(staging.exists(), "staged packages are cleaned up with the share")

        val second = created.shareInstaller(DeviceOs.Linux).getOrThrow()
        assertTrue(second.artifactUrl != first.artifactUrl)
        assertEquals(200, get(second.manifestUrl).first)
    }
}
