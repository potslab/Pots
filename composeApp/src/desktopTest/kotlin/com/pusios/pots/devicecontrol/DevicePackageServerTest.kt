// The owner's phone hands a provisioned installer to their other device over the LAN: a
// one-time token URL with a signed manifest, verified signature and artifact hash, revoked after
// one download and after its TTL.

package com.pusios.pots.devicecontrol

import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DevicePackageServerTest {
    private var now = 1_800_000_000L
    private val controller = ControllerIdentity.create()
    private val server = DevicePackageServer(controller, clock = { now })
    private val artifact = "pots-device-agent-linux-amd64 installer bytes".encodeToByteArray()

    @BeforeTest
    fun setUp() {
        server.start("127.0.0.1", 0)
    }

    @AfterTest
    fun tearDown() {
        server.stop()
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

    @Test
    fun `a downloaded manifest verifies against the controller key and the artifact hash`() {
        val share =
            server.share(
                os = DeviceOs.Linux,
                arch = "amd64",
                filename = "pots-agent-linux-amd64.bin",
                artifact = artifact,
                advertiseHost = "127.0.0.1",
            )

        val (status, manifestBytes) = get(share.manifestUrl)
        assertEquals(200, status)
        val manifest = DeviceControlJson.json.decodeFromString(DeviceArtifactManifest.serializer(), manifestBytes.decodeToString())
        assertEquals("linux", manifest.os)
        assertEquals("amd64", manifest.arch)
        assertEquals(artifact.size.toLong(), manifest.size)
        assertEquals(controller.controllerId, manifest.provisioning.controllerId)

        val provisioning = DeviceManifestVerifier.verify(manifest, artifact, now)
        assertEquals(controller.controllerId, provisioning.controllerId)

        // A tampered artifact is caught by the hash in the signed manifest.
        val tampered = artifact + "x".encodeToByteArray()
        assertFailsWith<ProvisioningRejected> { DeviceManifestVerifier.verify(manifest, tampered, now) }
    }

    @Test
    fun `the artifact downloads once and the share is revoked afterwards`() {
        val share =
            server.share(
                os = DeviceOs.Windows,
                arch = "amd64",
                filename = "PotsAgentSetup.exe",
                artifact = artifact,
                advertiseHost = "127.0.0.1",
            )

        val (status, downloaded) = get(share.artifactUrl)
        assertEquals(200, status)
        assertTrue(downloaded.contentEquals(artifact), "the served bytes are the artifact")

        assertEquals(410, get(share.artifactUrl).first, "a second download must be gone")
        assertEquals(410, get(share.manifestUrl).first, "the whole share is revoked after the download")
    }

    @Test
    fun `unknown tokens are 404 and expired shares are 410`() {
        assertEquals(404, get("http://127.0.0.1:${server.boundPort}/p/deadbeef/manifest.json").first)

        val share =
            server.share(
                os = DeviceOs.MacOS,
                arch = "arm64",
                filename = "PotsAgent.pkg",
                artifact = artifact,
                advertiseHost = "127.0.0.1",
                shareTtlSeconds = 300,
            )
        assertEquals(200, get(share.manifestUrl).first)

        now += 301
        assertEquals(410, get(share.manifestUrl).first)
        assertEquals(410, get(share.artifactUrl).first)
    }

    @Test
    fun `stopping the server shuts its request pool down`() {
        val pools = mutableListOf<ExecutorService>()
        val local =
            DevicePackageServer(
                controller = controller,
                newExecutor = { Executors.newFixedThreadPool(2).also { pools += it } },
                clock = { now },
            )
        local.start("127.0.0.1", 0)
        val share =
            local.share(
                os = DeviceOs.Linux,
                arch = "amd64",
                filename = "pots-agent.bin",
                artifact = artifact,
                advertiseHost = "127.0.0.1",
            )
        val connection = URL(share.artifactUrl).openConnection() as HttpURLConnection
        connection.connectTimeout = 3_000
        connection.readTimeout = 3_000
        assertEquals(200, connection.responseCode)
        connection.inputStream.use { it.readBytes() }
        connection.disconnect()

        local.stop()

        val pool = pools.single()
        assertTrue(pool.isShutdown, "stop() must shut the request executor down")
        assertTrue(pool.awaitTermination(2, TimeUnit.SECONDS), "request pool threads must exit after stop()")
    }

    @Test
    fun `two concurrent downloads serve the artifact exactly once`() {
        val share =
            server.share(
                os = DeviceOs.Linux,
                arch = "amd64",
                filename = "pots-agent.bin",
                artifact = artifact,
                advertiseHost = "127.0.0.1",
            )
        val startBarrier = java.util.concurrent.CyclicBarrier(2)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            val futures =
                (1..2).map {
                    pool.submit<Int> {
                        startBarrier.await()
                        get(share.artifactUrl).first
                    }
                }
            val statuses = futures.map { it.get() }
            assertEquals(1, statuses.count { it == 200 }, "one-time download gave: $statuses")
            assertEquals(1, statuses.count { it == 410 }, "the loser sees the share as gone: $statuses")
        } finally {
            pool.shutdownNow()
        }
    }
}
