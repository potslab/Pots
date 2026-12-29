package com.pusios.pots.speech.piper

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.Closeable
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Downloading and installing a Piper voice without the real 63 MB model: a
 * local HTTP server serves tiny stand-ins with Range support, drops
 * connections mid-body and hands out wrong bytes, so every failure path is
 * exercised fast and offline.
 */
class PiperVoiceInstallTest {

    private val servers = mutableListOf<TestServer>()
    private val dirs = mutableListOf<File>()

    @AfterTest
    fun tearDown() {
        servers.forEach { it.close() }
        dirs.forEach { it.deleteRecursively() }
    }

    private fun tempDir(): File {
        val dir = Files.createTempDirectory("piper-voice-test").toFile()
        dirs += dir
        return dir
    }

    private fun server(): TestServer = TestServer().also { servers += it }

    private val json = """
        {"phoneme_id_map":{"_":[0],"^":[1]," ":[3],"ц":[150]}}
    """.trimIndent().toByteArray()

    private val payload = ByteArray(50_000) { (it % 251).toByte() }

    private fun voiceFor(server: TestServer, onnx: ByteArray = payload, json: ByteArray = this.json): PiperVoice {
        val id = "ru_RU-test-medium"
        return PiperVoice(
            id = id,
            nameRu = "Тест",
            nameEn = "Test",
            sizeBytes = onnx.size.toLong(),
            jsonSizeBytes = json.size.toLong(),
            onnxUrl = server.url("/$id.onnx"),
            onnxJsonUrl = server.url("/$id.onnx.json"),
            onnxSha256 = sha256Hex(onnx),
            onnxJsonSha256 = sha256Hex(json),
            bundled = false,
        )
    }

    @Test
    fun `installs a voice from the server and generates tokens from its json`() {
        val server = server()
        server.serve("/ru_RU-test-medium.onnx", payload)
        server.serve("/ru_RU-test-medium.onnx.json", json)
        val voice = voiceFor(server)
        val dir = File(tempDir(), voice.id)
        val progress = mutableListOf<Int>()
        val downloader = PiperVoiceDownloader()

        val outcome = PiperVoiceFiles.installDownloaded(voice, dir, downloader, progress::add)

        assertEquals(PiperInstallOutcome.Installed, outcome)
        assertNull(downloader.lastFailure, "a clean install records no failure")
        assertNull(downloader.lastError)
        assertTrue(PiperVoiceFiles.isInstalled(voice, dir))
        assertContentEquals(payload, File(dir, "${voice.id}.onnx").readBytes())
        assertContentEquals(json, File(dir, "${voice.id}.onnx.json").readBytes())
        assertEquals("_ 0\n^ 1\n  3\nц 150\n", File(dir, "tokens.txt").readText())
        assertTrue(File(dir, ".verified").isFile)
        assertEquals(100, progress.last())
        assertEquals(progress.sorted(), progress, "progress must never go backwards")
    }

    @Test
    fun `resumes from the byte it stopped at after a dropped connection`() {
        val server = server()
        server.serve("/ru_RU-test-medium.onnx", payload, dropAfter = 12_000)
        server.serve("/ru_RU-test-medium.onnx.json", json)
        val voice = voiceFor(server)
        val dir = File(tempDir(), voice.id)

        val outcome = PiperVoiceFiles.installDownloaded(voice, dir, PiperVoiceDownloader(), {})

        assertEquals(PiperInstallOutcome.Installed, outcome)
        assertContentEquals(payload, File(dir, "${voice.id}.onnx").readBytes())
        val onnxRequests = server.requests.filter { it.path.endsWith(".onnx") }
        assertEquals(2, onnxRequests.size, "download must retry once: ${server.requests}")
        assertEquals(null, onnxRequests[0].range)
        val range = assertNotNull(onnxRequests[1].range)
        assertTrue(Regex("bytes=[1-9]\\d*-").matches(range), "second request must resume, got $range")
        assertEquals(payload.size.toLong(), server.bytesSent("/ru_RU-test-medium.onnx"))
    }

    @Test
    fun `keeps an existing partial file and asks for the rest with Range`() {
        val server = server()
        server.serve("/ru_RU-test-medium.onnx", payload)
        server.serve("/ru_RU-test-medium.onnx.json", json)
        val voice = voiceFor(server)
        val dir = File(tempDir(), voice.id).apply { mkdirs() }
        val half = payload.size / 2
        File(dir, "${voice.id}.onnx.part").writeBytes(payload.copyOfRange(0, half))

        val outcome = PiperVoiceFiles.installDownloaded(voice, dir, PiperVoiceDownloader(), {})

        assertEquals(PiperInstallOutcome.Installed, outcome)
        val range = assertNotNull(server.requests.first { it.path.endsWith(".onnx") }.range)
        assertEquals("bytes=$half-", range)
        assertEquals(payload.size.toLong() - half, server.bytesSent("/ru_RU-test-medium.onnx"))
        assertContentEquals(payload, File(dir, "${voice.id}.onnx").readBytes())
    }

    @Test
    fun `restarts from zero when the server ignores Range and answers 200`() {
        val server = server()
        server.serve("/ru_RU-test-medium.onnx", payload, ignoreRange = true)
        server.serve("/ru_RU-test-medium.onnx.json", json)
        val voice = voiceFor(server)
        val dir = File(tempDir(), voice.id).apply { mkdirs() }
        File(dir, "${voice.id}.onnx.part").writeBytes(payload.copyOfRange(0, 10_000))

        val outcome = PiperVoiceFiles.installDownloaded(voice, dir, PiperVoiceDownloader(), {})

        assertEquals(PiperInstallOutcome.Installed, outcome)
        assertContentEquals(payload, File(dir, "${voice.id}.onnx").readBytes())
        assertEquals(payload.size.toLong(), server.bytesSent("/ru_RU-test-medium.onnx"))
    }

    @Test
    fun `wrong checksum installs nothing and a retry with good bytes succeeds`() {
        val server = server()
        val corrupted = payload.copyOf().also { it[100] = (it[100] + 1).toByte() }
        server.serve("/ru_RU-test-medium.onnx", corrupted)
        server.serve("/ru_RU-test-medium.onnx.json", json)
        val voice = voiceFor(server)
        val dir = File(tempDir(), voice.id)
        val downloader = PiperVoiceDownloader()

        val failed = PiperVoiceFiles.installDownloaded(voice, dir, downloader, {})

        assertEquals(PiperInstallOutcome.Failed, failed)
        assertEquals(PiperDownloadFailure.Checksum, downloader.lastFailure)
        assertEquals(PiperVoiceError.Checksum, downloader.lastErrorKind(), "checksum mismatch must not look like a network error")
        assertTrue(downloader.lastError.orEmpty().contains("checksum"), "diagnostic keeps the reason: ${downloader.lastError}")
        assertFalse(PiperVoiceFiles.isInstalled(voice, dir))
        assertFalse(File(dir, ".verified").exists())
        assertFalse(File(dir, "${voice.id}.onnx").exists())
        assertFalse(File(dir, "${voice.id}.onnx.part").exists(), "a mismatching part must not be kept")

        server.serve("/ru_RU-test-medium.onnx", payload)
        val retried = PiperVoiceFiles.installDownloaded(voice, dir, PiperVoiceDownloader(), {})

        assertEquals(PiperInstallOutcome.Installed, retried)
        assertTrue(PiperVoiceFiles.isInstalled(voice, dir))
        assertContentEquals(payload, File(dir, "${voice.id}.onnx").readBytes())
    }

    @Test
    fun `a missing file is reported as a network failure`() {
        val server = server()
        val voice = voiceFor(server)
        val dir = File(tempDir(), voice.id)
        val downloader = PiperVoiceDownloader()

        val outcome = PiperVoiceFiles.installDownloaded(voice, dir, downloader, {})

        assertEquals(PiperInstallOutcome.Failed, outcome)
        assertEquals(PiperDownloadFailure.Network, downloader.lastFailure)
        assertEquals(PiperVoiceError.Network, downloader.lastErrorKind())
        assertTrue(downloader.lastError.orEmpty().contains("404"), "diagnostic keeps the status: ${downloader.lastError}")
    }

    @Test
    fun `cancel deletes the partial install and marks nothing installed`() {
        val server = server()
        server.serve("/ru_RU-test-medium.onnx", payload, chunkDelayMs = 20)
        server.serve("/ru_RU-test-medium.onnx.json", json)
        val voice = voiceFor(server)
        val dir = File(tempDir(), voice.id)
        val downloader = PiperVoiceDownloader()
        var cancelled = false

        val outcome = PiperVoiceFiles.installDownloaded(voice, dir, downloader) { progress ->
            if (!cancelled && progress > 0) {
                cancelled = true
                downloader.cancel()
            }
        }

        assertEquals(PiperInstallOutcome.Cancelled, outcome)
        assertTrue(cancelled, "progress callback never fired before cancel")
        assertFalse(PiperVoiceFiles.isInstalled(voice, dir))
        assertFalse(File(dir, ".verified").exists())
        assertFalse(File(dir, "${voice.id}.onnx.part").exists())
    }

    @Test
    fun `json without a phoneme map installs nothing`() {
        val server = server()
        val badJson = """{"audio":{"sample_rate":22050}}""".toByteArray()
        server.serve("/ru_RU-test-medium.onnx", payload)
        server.serve("/ru_RU-test-medium.onnx.json", badJson)
        val voice = voiceFor(server, json = badJson)
        val dir = File(tempDir(), voice.id)

        val outcome = PiperVoiceFiles.installDownloaded(voice, dir, PiperVoiceDownloader(), {})

        assertEquals(PiperInstallOutcome.Failed, outcome)
        assertFalse(PiperVoiceFiles.isInstalled(voice, dir))
        assertFalse(File(dir, ".verified").exists())
        assertFalse(File(dir, "tokens.txt").exists())
    }

    @Test
    fun `installation status requires marker matching pinned hashes and full sizes`() {
        val server = server()
        server.serve("/ru_RU-test-medium.onnx", payload)
        server.serve("/ru_RU-test-medium.onnx.json", json)
        val voice = voiceFor(server)
        val dir = File(tempDir(), voice.id)
        assertEquals(PiperInstallOutcome.Installed, PiperVoiceFiles.installDownloaded(voice, dir, PiperVoiceDownloader(), {}))
        assertTrue(PiperVoiceFiles.isInstalled(voice, dir))

        File(dir, ".verified").delete()
        assertFalse(PiperVoiceFiles.isInstalled(voice, dir), "no marker means not installed")
        File(dir, ".verified").writeText(PiperVoiceFiles.markerText(voice))
        assertTrue(PiperVoiceFiles.isInstalled(voice, dir))

        File(dir, ".verified").writeText("0000  ${voice.id}.onnx\n")
        assertFalse(PiperVoiceFiles.isInstalled(voice, dir), "foreign marker must not count")
        File(dir, ".verified").writeText(PiperVoiceFiles.markerText(voice))

        val onnx = File(dir, "${voice.id}.onnx")
        val saved = onnx.readBytes()
        onnx.writeBytes(saved.copyOf(saved.size - 1))
        assertFalse(PiperVoiceFiles.isInstalled(voice, dir), "truncated model must not count")
        onnx.writeBytes(saved)

        File(dir, "tokens.txt").delete()
        assertFalse(PiperVoiceFiles.isInstalled(voice, dir), "missing tokens must not count")
    }

    @Test
    fun `free space check keeps a reserve beyond the download size`() {
        val voice = PiperVoiceCatalog.default
        val minimum = voice.totalBytes + PiperVoiceFiles.FREE_SPACE_RESERVE_BYTES

        assertTrue(PiperVoiceFiles.hasEnoughSpace(minimum, voice))
        assertFalse(PiperVoiceFiles.hasEnoughSpace(minimum - 1, voice))
        assertFalse(PiperVoiceFiles.hasEnoughSpace(voice.totalBytes, voice))
    }

    @Test
    fun `delete removes the downloaded voice directory`() {
        val server = server()
        server.serve("/ru_RU-test-medium.onnx", payload)
        server.serve("/ru_RU-test-medium.onnx.json", json)
        val voice = voiceFor(server)
        val dir = File(tempDir(), voice.id)
        assertEquals(PiperInstallOutcome.Installed, PiperVoiceFiles.installDownloaded(voice, dir, PiperVoiceDownloader(), {}))

        PiperVoiceFiles.delete(dir)

        assertFalse(dir.exists())
        assertFalse(PiperVoiceFiles.isInstalled(voice, dir))
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}

/** A tiny scripted HTTP server with Range support and failure injection. */
private class TestServer : Closeable {

    data class Request(val path: String, val range: String?)

    private class Resource(
        var bytes: ByteArray,
        val dropAfter: Int? = null,
        val ignoreRange: Boolean = false,
        val chunkDelayMs: Int? = null,
    )

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val resources = HashMap<String, Resource>()
    val requests: MutableList<Request> = Collections.synchronizedList(mutableListOf())
    private val sent = HashMap<String, Long>()
    private val dropBudget = AtomicInteger(1)
    private val pool = Executors.newCachedThreadPool()

    init {
        server.executor = pool
        server.start()
    }

    private val contexts = HashSet<String>()

    fun url(path: String): String = "http://127.0.0.1:${server.address.port}$path"

    fun serve(path: String, bytes: ByteArray, dropAfter: Int? = null, ignoreRange: Boolean = false, chunkDelayMs: Int? = null) {
        resources[path] = Resource(bytes, dropAfter, ignoreRange, chunkDelayMs)
        if (contexts.add(path)) server.createContext(path) { exchange -> handle(exchange, path) }
    }

    fun bytesSent(path: String): Long = synchronized(sent) { sent[path] ?: 0L }

    private fun record(path: String, n: Long) = synchronized(sent) { sent[path] = (sent[path] ?: 0L) + n }

    private fun handle(exchange: HttpExchange, path: String) {
        val resource = resources[path] ?: run {
            exchange.sendResponseHeaders(404, -1)
            exchange.close()
            return
        }
        val rangeHeader = exchange.requestHeaders.getFirst("Range")
        requests += Request(path, rangeHeader)
        val bytes = resource.bytes
        var start = 0
        if (rangeHeader != null && !resource.ignoreRange) {
            val prefix = rangeHeader.removePrefix("bytes=").substringBefore('-')
            start = prefix.toIntOrNull() ?: 0
            if (start < 0 || start > bytes.size) start = 0
        }
        val code = if (start > 0) 206 else 200
        val length = bytes.size - start
        val drop = resource.dropAfter?.takeIf { dropBudget.getAndDecrement() > 0 }
        val toWrite = if (drop != null) minOf(drop, length) else length
        try {
            exchange.responseHeaders.add("Accept-Ranges", "bytes")
            exchange.responseHeaders.add("Content-Type", "application/octet-stream")
            if (code == 206) {
                exchange.responseHeaders.add("Content-Range", "bytes $start-${bytes.size - 1}/${bytes.size}")
            }
            // Declare the full remaining body even when this attempt is cut short:
            // the client then sees a truncated response, not a smaller file.
            exchange.sendResponseHeaders(code, length.toLong())
            exchange.responseBody.use { out ->
                var written = 0
                while (written < toWrite) {
                    val chunk = minOf(if (resource.chunkDelayMs != null) 1024 else 8192, toWrite - written)
                    out.write(bytes, start + written, chunk)
                    out.flush()
                    written += chunk
                    record(path, chunk.toLong())
                    resource.chunkDelayMs?.let { Thread.sleep(it.toLong()) }
                }
                if (drop != null && toWrite < length) {
                    // Dropped connection: close without filling the declared body.
                    Thread.sleep(50)
                    exchange.close()
                    return
                }
            }
            exchange.close()
        } catch (_: Throwable) {
            runCatching { exchange.close() }
        }
    }

    override fun close() {
        server.stop(0)
        pool.shutdownNow()
    }
}
