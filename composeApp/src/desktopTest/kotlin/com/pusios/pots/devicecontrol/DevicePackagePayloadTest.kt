// File-backed payloads of the LAN share: a big file is hashed and streamed in chunks (never a
// ByteArray), the manifest signs its real size and SHA-256, a live stream is closed on stop, and
// the streaming provisioned-ZIP builder checks the catalog while copying.

package com.pusios.pots.devicecontrol

import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DevicePackagePayloadTest {
    private val now = 1_800_000_000L
    private val controller = ControllerIdentity.create()
    private val workDir: File = Files.createTempDirectory("pots-payload-test").toFile()
    private var server: DevicePackageServer? = null

    @AfterTest
    fun tearDown() {
        server?.stop()
        workDir.deleteRecursively()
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

    private fun file(bytes: ByteArray): File = File(workDir, "payload-${System.nanoTime()}.bin").apply { writeBytes(bytes) }

    @Test
    fun `a file backed payload signs the real size and sha256 and streams the file once`() {
        val content = ByteArray(512 * 1024) { index -> (index * 31 % 251).toByte() }
        val file = file(content)
        val payload = DevicePackagePayload.ofFile(file)
        assertEquals(content.size.toLong(), payload.size)
        assertEquals(DeviceCrypto.sha256Hex(content), payload.sha256)
        // Every download opens an independent stream over the file.
        val first = payload.openStream()
        val second = payload.openStream()
        assertTrue(first !== second)
        first.close()
        second.close()

        val active = DevicePackageServer(controller, clock = { now })
        server = active
        active.start("127.0.0.1", 0)
        val share =
            active.sharePayload(
                os = DeviceOs.Android,
                arch = DeviceArtifactStore.UNIVERSAL_ARCH,
                filename = "pots-device-agent-android.apk",
                payload = payload,
                advertiseHost = "127.0.0.1",
            )

        val manifest = DeviceControlJson.json.decodeFromString(DeviceArtifactManifest.serializer(), get(share.manifestUrl).second.decodeToString())
        assertEquals(content.size.toLong(), manifest.size)
        assertEquals(DeviceCrypto.sha256Hex(content), manifest.sha256)

        val (status, downloaded) = get(share.artifactUrl)
        assertEquals(200, status)
        assertTrue(downloaded.contentEquals(content), "the served bytes are the file's bytes")
        val provisioning = DeviceManifestVerifier.verify(manifest, downloaded, now)
        assertEquals(controller.controllerId, provisioning.controllerId)
        assertEquals(410, get(share.artifactUrl).first, "one-time download")
    }

    @Test
    fun `ofFile refuses a file that drifted from the catalogued size or sha256`() {
        val content = "catalogued bytes".encodeToByteArray()
        val file = file(content)
        val digest = DeviceCrypto.digestFile(file)
        assertEquals(content.size.toLong(), digest.size)
        assertEquals(DeviceCrypto.sha256Hex(content), digest.sha256)

        // The matching expectation passes and reports the file's real size and hash.
        val matching = DevicePackagePayload.ofFile(file, digest.size, digest.sha256)
        assertEquals(digest.size, matching.size)
        assertEquals(digest.sha256, matching.sha256)

        assertFailsWith<DeviceArtifactException> { DevicePackagePayload.ofFile(file, digest.size + 1, digest.sha256) }
        assertFailsWith<DeviceArtifactException> { DevicePackagePayload.ofFile(file, digest.size, "0".repeat(64)) }
        assertFailsWith<DeviceArtifactException> { DevicePackagePayload.ofFile(File(workDir, "gone.bin")) }
    }

    @Test
    fun `stopping the server closes a payload stream that is still being sent`() {
        val opened = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val unblock = CountDownLatch(1)
        val payload =
            DevicePackagePayload(size = 1_000_000L, sha256 = "0".repeat(64)) {
                opened.countDown()
                object : InputStream() {
                    override fun read(): Int {
                        unblock.await(5, TimeUnit.SECONDS)
                        return -1
                    }

                    override fun read(
                        b: ByteArray,
                        off: Int,
                        len: Int,
                    ): Int = read()

                    override fun close() {
                        closed.countDown()
                        unblock.countDown()
                    }
                }
            }
        val active = DevicePackageServer(controller, clock = { now })
        server = active
        active.start("127.0.0.1", 0)
        val share =
            active.sharePayload(
                os = DeviceOs.Linux,
                arch = "amd64",
                filename = "slow-payload.bin",
                payload = payload,
                advertiseHost = "127.0.0.1",
            )
        val client =
            Thread {
                runCatching {
                    val connection = URL(share.artifactUrl).openConnection() as HttpURLConnection
                    connection.connectTimeout = 3_000
                    connection.readTimeout = 5_000
                    connection.responseCode
                    connection.inputStream.use { it.readBytes() }
                    connection.disconnect()
                }
            }.apply {
                isDaemon = true
                start()
            }

        assertTrue(opened.await(3, TimeUnit.SECONDS), "the handler opened the payload stream")
        active.stop()
        assertTrue(closed.await(3, TimeUnit.SECONDS), "stop() must close the stream the handler holds")
        client.join(3_000)
    }

    @Test
    fun `buildToFile streams the provisioned zip and matches the in-memory build`() {
        val payload = "pots-device-agent linux tar.gz payload".encodeToByteArray()
        val record =
            DeviceArtifactFile(
                os = DeviceOs.Linux.wire,
                arch = "amd64",
                filename = "pots-device-agent-3.26.0-linux-amd64.tar.gz",
                size = payload.size.toLong(),
                sha256 = DeviceCrypto.sha256Hex(payload),
                kind = "tar.gz",
                primary = true,
            )
        val provisioning = controller.issueProvisioning(nowSeconds = now, ttlSeconds = 600)
        val target = File(workDir, "out/provisioned.zip")

        val built =
            DeviceProvisionedPackage.buildToFile(
                record = record,
                provisioning = provisioning,
                version = "3.26.0",
                target = target,
                openPayload = { ByteArrayInputStream(payload) },
            )

        assertEquals(target.absolutePath, built.absolutePath)
        val expected = DeviceProvisionedPackage.build(record, payload, provisioning, "3.26.0")
        assertEquals(unzip(expected).keys, unzip(target.readBytes()).keys)
        val entries = unzip(target.readBytes())
        assertTrue(assertNotNull(entries[record.filename]).contentEquals(payload))
        val embedded =
            DeviceControlJson.json.decodeFromString(
                DeviceProvisioning.serializer(),
                assertNotNull(entries[DeviceProvisionedPackage.PROVISIONING_ENTRY]).decodeToString(),
            )
        assertEquals(provisioning.nonce, embedded.nonce)
        assertTrue(entries[DeviceProvisionedPackage.LINUX_WRAPPER] != null)
        assertEquals(DeviceProvisionedPackage.README_ENTRY in entries, true)
        assertTrue(!File(workDir, "out/provisioned.zip.part").exists(), "no partial file is left behind")
    }

    @Test
    fun `buildToFile refuses a tampered payload and leaves no published file`() {
        val payload = "pots-device-agent linux tar.gz payload".encodeToByteArray()
        val record =
            DeviceArtifactFile(
                os = DeviceOs.Linux.wire,
                arch = "amd64",
                filename = "pots-device-agent-3.26.0-linux-amd64.tar.gz",
                size = payload.size.toLong(),
                sha256 = "f".repeat(64),
                kind = "tar.gz",
                primary = true,
            )
        val provisioning = controller.issueProvisioning(nowSeconds = now, ttlSeconds = 600)
        val target = File(workDir, "out/tampered.zip")

        assertFailsWith<DeviceArtifactException> {
            DeviceProvisionedPackage.buildToFile(
                record = record,
                provisioning = provisioning,
                version = "3.26.0",
                target = target,
                openPayload = { ByteArrayInputStream(payload) },
            )
        }

        assertTrue(!target.exists(), "a package that failed the catalog check must not be published")
        assertTrue(!File(workDir, "out/tampered.zip.part").exists(), "the partial file is cleaned up")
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
