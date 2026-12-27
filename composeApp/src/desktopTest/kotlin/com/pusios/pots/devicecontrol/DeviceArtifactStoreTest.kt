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
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DeviceArtifactStoreTest {
    private val now = 1_800_000_000L
    private val workDir: File = Files.createTempDirectory("pots-artifacts-test").toFile()
    private var manager: DesktopDeviceControlManager? = null

    @AfterTest
    fun tearDown() {
        manager?.stopSharing()
        workDir.deleteRecursively()
    }

    private fun writeStore(entries: List<Triple<DeviceArtifactFile, ByteArray, String>>): DeviceArtifactStore {
        val root = File(workDir, "artifacts").apply { mkdirs() }
        val records = mutableListOf<DeviceArtifactFile>()
        for ((record, bytes, filename) in entries) {
            File(root, filename).writeBytes(bytes)
            records += record
        }
        val catalog = DeviceArtifactCatalog(schema = 1, version = "3.26.0", generatedAt = "2026-12-27", artifacts = records)
        File(root, DeviceArtifactStore.MANIFEST_FILE)
            .writeText(DeviceControlJson.json.encodeToString(DeviceArtifactCatalog.serializer(), catalog))
        return DeviceArtifactStore(root)
    }

    private fun record(
        os: DeviceOs,
        arch: String,
        filename: String,
        bytes: ByteArray,
        kind: String,
        primary: Boolean = false,
    ): DeviceArtifactFile = DeviceArtifactFile(
        os = os.wire,
        arch = arch,
        filename = filename,
        size = bytes.size.toLong(),
        sha256 = DeviceCrypto.sha256Hex(bytes),
        kind = kind,
        primary = primary,
    )

    private fun linuxPackage(): ByteArray = "pots-device-agent tar.gz payload".encodeToByteArray()

    private fun windowsPackage(): ByteArray = "pots-device-agent windows zip payload".encodeToByteArray()

    private fun androidPackage(): ByteArray = "apk bytes".encodeToByteArray()

    private fun sampleStore(): DeviceArtifactStore {
        val linux = linuxPackage()
        val windows = windowsPackage()
        val android = androidPackage()
        return writeStore(
            listOf(
                Triple(record(DeviceOs.Linux, "amd64", "pots-device-agent-3.26.0-linux-amd64.tar.gz", linux, "tar.gz", primary = true), linux, "pots-device-agent-3.26.0-linux-amd64.tar.gz"),
                Triple(record(DeviceOs.Linux, "amd64", "pots-device-agent-3.26.0-linux-amd64.deb", "deb bytes".encodeToByteArray(), "deb"), "deb bytes".encodeToByteArray(), "pots-device-agent-3.26.0-linux-amd64.deb"),
                Triple(record(DeviceOs.Windows, "amd64", "pots-device-agent-3.26.0-windows-amd64.zip", windows, "zip", primary = true), windows, "pots-device-agent-3.26.0-windows-amd64.zip"),
                Triple(record(DeviceOs.Android, DeviceArtifactStore.UNIVERSAL_ARCH, "pots-device-agent-android.apk", android, "apk", primary = true), android, "pots-device-agent-android.apk"),
            ),
        )
    }

    @Test
    fun `catalog picks the primary package per os and matches universal android`() {
        val store = sampleStore()
        assertEquals("tar.gz", store.find(DeviceOs.Linux)?.kind)
        assertEquals("tar.gz", store.find(DeviceOs.Linux, "amd64")?.kind)
        assertEquals("zip", store.find(DeviceOs.Windows)?.kind)
        assertEquals("apk", store.find(DeviceOs.Android, "arm64")?.kind)
        assertEquals(null, store.find(DeviceOs.MacOS), "macOS is not packaged in 3.26")
        assertEquals(null, store.find(DeviceOs.Linux, "arm64"), "no arm64 package is catalogued")
        assertEquals(listOf(DeviceOs.Windows, DeviceOs.Linux, DeviceOs.Android), DeviceOs.selectable)
    }

    @Test
    fun `a tampered or missing artifact fails the hash check`() {
        val store = sampleStore()
        val linux = assertNotNull(store.find(DeviceOs.Linux, "amd64"))
        File(store.root, linux.filename).writeBytes("tampered".encodeToByteArray())
        val failure = assertFailsWith<DeviceArtifactException> { store.read(linux) }
        assertTrue(failure.message!!.contains("size mismatch") || failure.message!!.contains("sha256 mismatch"), failure.message)
        assertFailsWith<DeviceArtifactException> { DeviceArtifactStore(File(workDir, "nowhere")).catalog() }
    }

    @Test
    fun `android share serves the apk itself with a signed manifest`() {
        val shared = startShare(DeviceOs.Android)
        assertEquals("pots-device-agent-android.apk", shared.first.filename)
        val manifest = manifestOf(shared.first)
        assertEquals("android", manifest.os)
        assertEquals(DeviceArtifactStore.UNIVERSAL_ARCH, manifest.arch)
        val apk = get(loopback(shared.first.artifactUrl)).second
        assertTrue(apk.contentEquals(androidPackage()), "the shared file is the APK bytes")
        assertEquals(DeviceCrypto.sha256Hex(apk), manifest.sha256)
        assertEquals(apk.size.toLong(), manifest.size)
        val provisioning = DeviceManifestVerifier.verify(manifest, apk, now)
        assertNotNull(provisioning.nonce)
    }

    @Test
    fun `linux share serves a provisioned zip with the real payload and provisioning block`() {
        val shared = startShare(DeviceOs.Linux)
        val share = shared.first
        assertTrue(share.filename.endsWith("-provisioned.zip"), share.filename)
        val manifest = manifestOf(share)
        assertEquals("linux", manifest.os)
        assertEquals("amd64", manifest.arch)
        val bytes = get(loopback(share.artifactUrl)).second
        val provisioning = DeviceManifestVerifier.verify(manifest, bytes, now)

        val entries = unzip(bytes)
        val embedded =
            DeviceControlJson.json.decodeFromString(
                DeviceProvisioning.serializer(),
                assertNotNull(entries[DeviceProvisionedPackage.PROVISIONING_ENTRY]).decodeToString(),
            )
        assertEquals(provisioning.nonce, embedded.nonce)
        assertEquals(manifest.provisioning.controllerId, embedded.controllerId)
        assertTrue(entries[DeviceProvisionedPackage.LINUX_WRAPPER] != null, "linux wrapper script is in the bundle")
        val payload = assertNotNull(entries["pots-device-agent-3.26.0-linux-amd64.tar.gz"])
        assertTrue(payload.contentEquals(linuxPackage()), "the real installer payload travels unchanged")
        val wrapper = entries.getValue(DeviceProvisionedPackage.LINUX_WRAPPER).decodeToString()
        assertTrue(wrapper.contains("pots-device-agent-3.26.0-linux-amd64.tar.gz"), wrapper)
        assertTrue(wrapper.contains("--provisioning"), wrapper)
        assertTrue(entries.getValue(DeviceProvisionedPackage.README_ENTRY).decodeToString().contains("install-from-package.sh"))
        assertEquals(410, get(loopback(share.artifactUrl)).first, "one-time download")
    }

    @Test
    fun `windows share serves the payload zip with a powershell wrapper`() {
        val shared = startShare(DeviceOs.Windows)
        val manifest = manifestOf(shared.first)
        assertEquals("windows", manifest.os)
        val bytes = get(loopback(shared.first.artifactUrl)).second
        DeviceManifestVerifier.verify(manifest, bytes, now)
        val entries = unzip(bytes)
        assertTrue(entries.getValue("pots-device-agent-3.26.0-windows-amd64.zip").contentEquals(windowsPackage()))
        val wrapper = entries.getValue(DeviceProvisionedPackage.WINDOWS_WRAPPER).decodeToString()
        assertTrue(wrapper.contains("Expand-Archive"), wrapper)
        assertTrue(wrapper.contains("-ProvisioningFile"), wrapper)
    }

    @Test
    fun `sharing an os without a package fails honestly and never starts a fake share`() {
        val manager = DesktopDeviceControlManager(File(workDir, "ctl"), { now }, artifacts = sampleStore())
        this.manager = manager
        val failure = manager.shareInstaller(DeviceOs.MacOS).exceptionOrNull()
        assertNotNull(failure)
        assertTrue(failure.message!!.contains("macos"), failure.message)

        val empty = DesktopDeviceControlManager(File(workDir, "ctl-empty"), { now }, artifacts = DeviceArtifactStore(File(workDir, "empty-store")))
        this.manager = empty
        val missing = empty.shareInstaller(DeviceOs.Linux).exceptionOrNull()
        assertNotNull(missing)
        assertTrue(missing.message!!.contains("manifest.json"), missing.message)
    }

    private fun startShare(os: DeviceOs): Pair<DeviceInstallerShare, DesktopDeviceControlManager> {
        val created = DesktopDeviceControlManager(File(workDir, "ctl"), { now }, artifacts = sampleStore())
        manager = created
        return created.shareInstaller(os).getOrThrow() to created
    }

    private fun manifestOf(share: DeviceInstallerShare): DeviceArtifactManifest {
        val (status, bytes) = get(loopback(share.manifestUrl))
        assertEquals(200, status)
        return DeviceControlJson.json.decodeFromString(DeviceArtifactManifest.serializer(), bytes.decodeToString())
    }

    private fun get(url: String): Pair<Int, ByteArray> {
        val connection = URL(url).openConnection() as HttpURLConnection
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
}
