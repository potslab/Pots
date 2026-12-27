// Sharing the provisioned package from the Settings section: the controller publishes a one-time
// LAN URL whose manifest verifies against its key, the ZIP carries provisioning.json, and the
// share expires/revokes like the rest of DevicePackageServer.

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
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DeviceControlInstallerShareTest {
    private val now = 1_800_000_000L
    private val directory: File = Files.createTempDirectory("pots-device-share").toFile()
    private var manager: DesktopDeviceControlManager? = null

    private fun writeArtifacts(): DeviceArtifactStore {
        val root = File(directory, "artifacts").apply { mkdirs() }
        fun record(os: DeviceOs, filename: String, bytes: ByteArray, kind: String) =
            DeviceArtifactFile(
                os = os.wire,
                arch = "amd64",
                filename = filename,
                size = bytes.size.toLong(),
                sha256 = DeviceCrypto.sha256Hex(bytes),
                kind = kind,
                primary = true,
            )
        val linux = "pots-device-agent linux tar.gz payload".encodeToByteArray()
        val windows = "pots-device-agent windows zip payload".encodeToByteArray()
        val linuxName = "pots-device-agent-3.26.0-linux-amd64.tar.gz"
        val windowsName = "pots-device-agent-3.26.0-windows-amd64.zip"
        File(root, linuxName).writeBytes(linux)
        File(root, windowsName).writeBytes(windows)
        val catalog =
            DeviceArtifactCatalog(
                schema = 1,
                version = "3.26.0",
                generatedAt = "2026-12-27",
                artifacts = listOf(
                    record(DeviceOs.Linux, linuxName, linux, "tar.gz"),
                    record(DeviceOs.Windows, windowsName, windows, "zip"),
                ),
            )
        File(root, DeviceArtifactStore.MANIFEST_FILE)
            .writeText(DeviceControlJson.json.encodeToString(DeviceArtifactCatalog.serializer(), catalog))
        return DeviceArtifactStore(root)
    }

    @AfterTest
    fun tearDown() {
        manager?.stopSharing()
        directory.deleteRecursively()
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

    @Test
    fun `sharing publishes a verifiable one-time provisioning package on the LAN`() {
        val created = DesktopDeviceControlManager(directory, { now }, artifacts = writeArtifacts())
        manager = created

        val share = created.shareInstaller(DeviceOs.Linux).getOrThrow()

        assertEquals(DeviceOs.Linux, share.os)
        assertTrue(share.filename.endsWith(".zip"), share.filename)
        assertEquals("linux", DeviceOs.Linux.wire)
        assertTrue(share.artifactUrl.contains("/p/"), share.artifactUrl)
        assertTrue(share.manifestUrl.endsWith("/manifest.json"), share.manifestUrl)
        assertEquals(share.expiresAt, now + 600L)

        val (manifestStatus, manifestBytes) = get(loopback(share.manifestUrl))
        assertEquals(200, manifestStatus)
        val manifest = DeviceControlJson.json.decodeFromString(DeviceArtifactManifest.serializer(), manifestBytes.decodeToString())
        assertEquals("linux", manifest.os)
        assertEquals(share.filename, manifest.filename)
        assertEquals(created.controllerIdentity.controllerId, manifest.provisioning.controllerId)

        val (artifactStatus, artifact) = get(loopback(share.artifactUrl))
        assertEquals(200, artifactStatus)
        val provisioning = DeviceManifestVerifier.verify(manifest, artifact, now)
        assertEquals(created.controllerIdentity.controllerId, provisioning.controllerId)

        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(artifact)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                entries[entry.name] = zip.readBytes()
                entry = zip.nextEntry
            }
        }
        val provisioningJson = assertNotNull(entries["provisioning.json"], "package must carry provisioning.json")
        val embedded = DeviceControlJson.json.decodeFromString(DeviceProvisioning.serializer(), provisioningJson.decodeToString())
        assertEquals(provisioning.nonce, embedded.nonce)
        assertEquals(provisioning.controllerId, embedded.controllerId)
        val readme = assertNotNull(entries["README.txt"]).decodeToString()
        assertTrue(readme.contains("provisioning.json"), readme)

        assertEquals(410, get(loopback(share.artifactUrl)).first, "the package downloads exactly once")
    }

    @Test
    fun `stopping the share makes the old link dead and a new share gets a new token`() {
        val created = DesktopDeviceControlManager(directory, { now }, artifacts = writeArtifacts())
        manager = created
        val first = created.shareInstaller(DeviceOs.Windows).getOrThrow()

        created.stopSharing()
        // The package server is torn down with the share, so the old URL stops answering at all.
        assertTrue(runCatching { get(loopback(first.manifestUrl)) }.isFailure, "the old link must be dead after stopSharing")

        val second = created.shareInstaller(DeviceOs.Windows).getOrThrow()
        assertTrue(second.artifactUrl != first.artifactUrl)
        assertEquals(200, get(loopback(second.manifestUrl)).first)
    }
}
