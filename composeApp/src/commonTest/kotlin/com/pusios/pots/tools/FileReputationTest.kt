package com.pusios.pots.tools

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * `file_reputation` against a mocked VirusTotal v3 API: every request goes to a Ktor MockEngine,
 * so the suite asserts the exact URL/method/header flow (hash report → upload only with consent →
 * analysis poll; URL POST+GET; domain/IP GET) without any real network or API key.
 */
class FileReputationTest {

    private val apiKey = "test-vt-key"
    private val hash = "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824"
    private val helloBytes = "hello".toByteArray()

    private val fileReportJson = """
        {
          "data": {
            "id": "$hash",
            "type": "file",
            "attributes": {
              "sha256": "$hash",
              "meaningful_name": "evil.exe",
              "size": 1024,
              "type_description": "PE32 executable",
              "reputation": -42,
              "last_analysis_date": 1700000000,
              "last_analysis_stats": {"malicious": 2, "suspicious": 1, "harmless": 50, "undetected": 10, "timeout": 0, "failure": 0},
              "last_analysis_results": {
                "EngineA": {"category": "malicious", "result": "Trojan.Test", "method": "blacklist"},
                "EngineB": {"category": "suspicious", "result": "Susp.Behavior", "method": "heuristic"},
                "EngineC": {"category": "undetected", "result": null, "method": "blacklist"}
              }
            }
          }
        }
    """.trimIndent()

    private fun analysisJson(id: String, status: String = "completed", malicious: Int = 3) = """
        {"data": {"id": "$id", "attributes": {
          "status": "$status",
          "stats": {"malicious": $malicious, "suspicious": 0, "harmless": 10, "undetected": 2, "timeout": 0, "failure": 0},
          "results": {"EngineA": {"category": "malicious", "result": "Win32.Malware", "method": "blacklist"}}
        }}}
    """.trimIndent()

    private class Recorder {
        val requests = mutableListOf<Triple<HttpMethod, String, String?>>()
        fun record(request: HttpRequestData) {
            requests += Triple(request.method, request.url.toString(), request.headers["x-apikey"])
        }
    }

    private fun client(recorder: Recorder = Recorder(), handler: suspend MockRequestHandleScope.(HttpRequestData) -> io.ktor.client.request.HttpResponseData): HttpClient = HttpClient(
        MockEngine { request ->
            recorder.record(request)
            handler(request)
        },
    )

    private fun MockRequestHandleScope.json(body: String) = respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))

    // --- pure helpers --------------------------------------------------------------------

    @Test
    fun `sha256 matches NIST vectors`() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Sha256.hex(ByteArray(0)))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Sha256.hex("abc".toByteArray()))
        assertEquals(hash, Sha256.hex(helloBytes))
        val long = "a".repeat(1000).toByteArray()
        assertEquals("41edece42d63e8d9bf515a9ba6932e1c20cbc9f5a5d134645adb5db1b9737ea3", Sha256.hex(long))
    }

    @Test
    fun `url id is base64url without padding`() {
        val id = urlIdFor("https://example.com/a?b=1")
        assertTrue(id.isNotEmpty())
        assertFalse('=' in id)
        assertFalse('+' in id)
        assertFalse('/' in id)
        assertEquals(urlIdFor("https://example.com/a?b=1"), id)
    }

    @Test
    fun `validators accept only well-formed indicators`() {
        assertTrue(isValidSha256(hash))
        assertFalse(isValidSha256("xyz"))
        assertTrue(isValidDomain("example.com"))
        assertFalse(isValidDomain("localhost"))
        assertFalse(isValidDomain("http://example.com"))
        assertTrue(isValidIpLiteral("8.8.8.8"))
        assertTrue(isValidIpLiteral("2001:4860:4860::8888"))
        assertFalse(isValidIpLiteral("not-an-ip"))
    }

    // --- file hash ------------------------------------------------------------------------

    @Test
    fun `hash report returns stats detections verdict and link without leaking the key`() = runTest {
        val recorder = Recorder()
        val tool = FileReputationTool.forTests(
            apiKey = { apiKey },
            client = client(recorder) { json(fileReportJson) },
        )

        val result = tool.execute(mapOf("file_hash" to hash)) as Map<*, *>

        assertEquals(true, result["success"])
        assertEquals(true, result["found"])
        assertEquals("malicious", result["verdict"])
        @Suppress("UNCHECKED_CAST")
        val stats = result["stats"] as Map<String, Any?>
        assertEquals(2, stats["malicious"])
        assertEquals(1, stats["suspicious"])
        assertEquals(50, stats["harmless"])
        assertEquals(10, stats["undetected"])
        val detections = result["detections"] as List<*>
        assertEquals(2, detections.size)
        @Suppress("UNCHECKED_CAST")
        val firstDetection = detections[0] as Map<String, Any?>
        assertEquals("EngineA", firstDetection["engine"])
        assertEquals("Trojan.Test", firstDetection["result"])
        assertEquals("https://www.virustotal.com/gui/file/$hash", result["link"])
        assertEquals("evil.exe", result["name"])
        assertTrue((result["privacy_warning"] as String).contains("public", ignoreCase = true))
        assertFalse(result.toString().contains(apiKey), "the API key must never appear in the result")
        assertEquals(HttpMethod.Get, recorder.requests.single().first)
        assertEquals("$TEST_BASE/api/v3/files/$hash", recorder.requests.single().second)
        assertEquals(apiKey, recorder.requests.single().third)
    }

    @Test
    fun `unknown hash reports not found without uploading`() = runTest {
        val recorder = Recorder()
        val tool = FileReputationTool.forTests(
            apiKey = { apiKey },
            client = client(recorder) { respond("", HttpStatusCode.NotFound) },
        )

        val result = tool.execute(mapOf("file_hash" to hash)) as Map<*, *>

        assertEquals(true, result["success"])
        assertEquals(false, result["found"])
        assertTrue("unknown to VirusTotal" in result["message"].toString())
        assertEquals(1, recorder.requests.size)
        assertTrue(recorder.requests.none { it.first == HttpMethod.Post })
    }

    // --- uploads --------------------------------------------------------------------------

    @Test
    fun `upload without confirmation is rejected before any request`() = runTest {
        val recorder = Recorder()
        val tool = FileReputationTool.forTests(
            apiKey = { apiKey },
            client = client(recorder) { respond("", HttpStatusCode.InternalServerError) },
            readFileSize = { 5L },
            readFileBytes = { _, _ -> helloBytes },
        )

        val result = tool.execute(mapOf("path" to "/tmp/sample.bin", "upload" to true)) as Map<*, *>

        assertEquals(false, result["success"])
        assertEquals("upload_requires_confirmation", result["error"])
        assertTrue(recorder.requests.isEmpty(), "a non-confirmed upload must not send anything")
    }

    @Test
    fun `confirm without upload is rejected`() = runTest {
        val tool = FileReputationTool.forTests(
            apiKey = { apiKey },
            client = client { json(fileReportJson) },
        )
        val result = tool.execute(mapOf("file_hash" to hash, "confirm_upload" to true)) as Map<*, *>
        assertEquals(false, result["success"])
        assertEquals("confirm_without_upload", result["error"])
    }

    @Test
    fun `small file uploads directly after the hash lookup misses`() = runTest {
        val recorder = Recorder()
        val tool = FileReputationTool.forTests(
            apiKey = { apiKey },
            client = client(recorder) { request ->
                when {
                    request.method == HttpMethod.Get && request.url.encodedPath == "/api/v3/files/$hash" ->
                        respond("", HttpStatusCode.NotFound)

                    request.method == HttpMethod.Post && request.url.encodedPath == "/api/v3/files" ->
                        json("""{"data":{"id":"analysis-small"}}""")

                    request.url.encodedPath == "/api/v3/analyses/analysis-small" -> json(analysisJson("analysis-small"))

                    else -> respond("", HttpStatusCode.NotFound)
                }
            },
            readFileSize = { 5L },
            readFileBytes = { _, _ -> helloBytes },
        )

        val result = tool.execute(
            mapOf("path" to "/tmp/sample.bin", "upload" to true, "confirm_upload" to true),
        ) as Map<*, *>

        assertEquals(true, result["success"])
        assertEquals(hash, result["sha256"])
        assertEquals(true, result["uploaded"])
        assertEquals("direct", result["upload_mode"])
        assertEquals("analysis-small", result["analysis_id"])
        assertEquals(true, result["found"])
        assertEquals("malicious", result["verdict"])
        assertEquals(
            listOf(
                "GET /api/v3/files/$hash",
                "POST /api/v3/files",
                "GET /api/v3/analyses/analysis-small",
            ),
            recorder.requests.map { "${it.first.value} ${it.second.substringAfter(TEST_BASE)}" },
        )
    }

    @Test
    fun `large file asks for upload_url then polls the analysis`() = runTest {
        val recorder = Recorder()
        val big = ByteArray(64) { it.toByte() }
        val tool = FileReputationTool.forTests(
            apiKey = { apiKey },
            client = client(recorder) { request ->
                when {
                    request.url.encodedPath == "/api/v3/files/upload_url" ->
                        json("""{"data":"https://upload.test/one-time"}""")

                    request.url.host == "upload.test" && request.method == HttpMethod.Post ->
                        json("""{"data":{"id":"analysis-large"}}""")

                    request.url.encodedPath == "/api/v3/analyses/analysis-large" -> json(analysisJson("analysis-large", malicious = 0))

                    else -> respond("", HttpStatusCode.NotFound)
                }
            },
            readFileSize = { 64L },
            readFileBytes = { _, _ -> big },
            directUploadLimit = 32L,
        )

        // The hash of `big` is computed locally; the mocked file report returns 404 and upload starts.
        val result = tool.execute(
            mapOf("path" to "/tmp/big.bin", "upload" to true, "confirm_upload" to true),
        ) as Map<*, *>

        assertEquals(true, result["success"])
        assertEquals(true, result["uploaded"])
        assertEquals("upload_url", result["upload_mode"])
        assertEquals("analysis-large", result["analysis_id"])
        val paths = recorder.requests.map { "${it.first.value} ${it.second}" }
        assertEquals(4, recorder.requests.size, "expected hash → upload_url → upload → analysis, got $paths")
        assertTrue(paths[0].startsWith("GET $TEST_BASE/api/v3/files/"))
        assertTrue(paths[1].endsWith("/api/v3/files/upload_url"))
        assertTrue(paths[2].startsWith("POST https://upload.test/one-time"))
        assertTrue(paths[3].endsWith("/api/v3/analyses/analysis-large"))
        assertEquals(apiKey, recorder.requests[2].third)
    }

    @Test
    fun `production poll delay waits between queued analyses and completes with stats`() = runTest {
        // Uses FileReputationTool.create (the exact path buildAgentToolSet takes) so the
        // production pollDelayMs is under test, not the zero-delay test default.
        val recorder = Recorder()
        val url = "https://evil.example/payload"
        val urlId = urlIdFor(url)
        var polls = 0
        val tool = FileReputationTool.create(
            apiKey = { apiKey },
            client = client(recorder) { request ->
                when {
                    request.method == HttpMethod.Post && request.url.encodedPath == "/api/v3/urls" ->
                        json("""{"data":{"id":"analysis-q"}}""")

                    request.url.encodedPath == "/api/v3/analyses/analysis-q" -> {
                        polls++
                        if (polls == 1) {
                            json(analysisJson("analysis-q", status = "queued", malicious = 0))
                        } else {
                            json(analysisJson("analysis-q", status = "completed", malicious = 4))
                        }
                    }

                    request.url.encodedPath == "/api/v3/urls/$urlId" -> respond("", HttpStatusCode.NotFound)

                    else -> respond("", HttpStatusCode.NotFound)
                }
            },
            baseUrl = TEST_BASE,
        )

        val started = testScheduler.currentTime
        val result = tool.execute(mapOf("url" to url)) as Map<*, *>
        val elapsed = testScheduler.currentTime - started

        assertEquals(true, result["success"])
        assertEquals(2, polls, "a queued analysis must be polled again after the delay")
        assertTrue(
            elapsed >= FileReputationLimits.POLL_DELAY_MS,
            "production polling must wait between attempts, elapsed=${elapsed}ms",
        )
        assertEquals("malicious", result["verdict"])
        assertEquals(4, (result["stats"] as Map<*, *>)["malicious"])
    }

    @Test
    fun `queued upload analysis becomes completed with stats and verdict after polling`() = runTest {
        val recorder = Recorder()
        var polls = 0
        val tool = FileReputationTool.forTests(
            apiKey = { apiKey },
            client = client(recorder) { request ->
                when {
                    request.method == HttpMethod.Get && request.url.encodedPath == "/api/v3/files/$hash" ->
                        respond("", HttpStatusCode.NotFound)

                    request.method == HttpMethod.Post && request.url.encodedPath == "/api/v3/files" ->
                        json("""{"data":{"id":"analysis-q"}}""")

                    request.url.encodedPath == "/api/v3/analyses/analysis-q" -> {
                        polls++
                        if (polls == 1) {
                            json(analysisJson("analysis-q", status = "queued", malicious = 0))
                        } else {
                            json(analysisJson("analysis-q", status = "completed", malicious = 5))
                        }
                    }

                    else -> respond("", HttpStatusCode.NotFound)
                }
            },
            pollAttempts = 3,
            pollDelayMs = 2_000L,
            readFileSize = { 5L },
            readFileBytes = { _, _ -> helloBytes },
        )

        val started = testScheduler.currentTime
        val result = tool.execute(
            mapOf("path" to "/tmp/sample.bin", "upload" to true, "confirm_upload" to true),
        ) as Map<*, *>

        assertEquals(2, polls)
        assertTrue(testScheduler.currentTime - started >= 2_000L)
        assertEquals(true, result["success"])
        assertEquals(true, result["uploaded"])
        assertEquals("completed", result["analysis_status"])
        assertEquals("malicious", result["verdict"])
        assertEquals(5, (result["stats"] as Map<*, *>)["malicious"])
    }

    @Test
    fun `local files above the hash limit are rejected before reading regardless of upload`() = runTest {
        var readBytes = false
        val tool = FileReputationTool.forTests(
            apiKey = { apiKey },
            client = client { respond("", HttpStatusCode.InternalServerError) },
            readFileSize = { FileReputationLimits.MAX_HASH_BYTES + 1 },
            readFileBytes = { _, _ ->
                readBytes = true
                helloBytes
            },
        )

        val lookup = tool.execute(mapOf("path" to "/tmp/big.bin")) as Map<*, *>
        assertEquals(false, lookup["success"])
        assertEquals("file_too_large_to_hash", lookup["error"])
        assertFalse(readBytes, "bytes must not be read above the hash limit")

        val upload = tool.execute(
            mapOf("path" to "/tmp/big.bin", "upload" to true, "confirm_upload" to true),
        ) as Map<*, *>
        assertEquals("file_too_large_to_hash", upload["error"])
        assertFalse(readBytes, "bytes must not be read above the hash limit")
    }

    @Test
    fun `local file exactly at the hash limit is still hashed and looked up`() = runTest {
        var seenMax = -1L
        val tool = FileReputationTool.forTests(
            apiKey = { apiKey },
            client = client { request ->
                if (request.url.encodedPath.startsWith("/api/v3/files/")) {
                    json(fileReportJson)
                } else {
                    respond("", HttpStatusCode.NotFound)
                }
            },
            readFileSize = { FileReputationLimits.MAX_HASH_BYTES },
            readFileBytes = { _, max ->
                seenMax = max
                helloBytes
            },
        )

        val result = tool.execute(mapOf("path" to "/tmp/edge.bin")) as Map<*, *>

        assertEquals(true, result["success"])
        assertEquals(FileReputationLimits.MAX_HASH_BYTES, seenMax)
        assertEquals(hash, result["sha256"])
    }

    // --- url / domain / ip ----------------------------------------------------------------

    @Test
    fun `url check posts the url, polls the analysis and reads the url report`() = runTest {
        val recorder = Recorder()
        val url = "https://evil.example/payload"
        val urlId = urlIdFor(url)
        val tool = FileReputationTool.forTests(
            apiKey = { apiKey },
            client = client(recorder) { request ->
                when {
                    request.method == HttpMethod.Post && request.url.encodedPath == "/api/v3/urls" ->
                        json("""{"data":{"id":"analysis-url"}}""")

                    request.url.encodedPath == "/api/v3/analyses/analysis-url" -> json(analysisJson("analysis-url"))

                    request.url.encodedPath == "/api/v3/urls/$urlId" -> json(
                        """{"data":{"id":"$urlId","attributes":{"last_analysis_stats":{"malicious":1,"suspicious":0,"harmless":60,"undetected":4},"reputation":-10}}}""",
                    )

                    else -> respond("", HttpStatusCode.NotFound)
                }
            },
        )

        val result = tool.execute(mapOf("url" to url)) as Map<*, *>

        assertEquals(true, result["success"])
        assertEquals("url", result["kind"])
        assertEquals(urlId, result["url_id"])
        assertEquals("analysis-url", result["analysis_id"])
        assertEquals(true, result["found"])
        assertTrue((result["stats"] as Map<*, *>)["malicious"] == 1)
        assertEquals(url, result["indicator"])
        assertTrue(recorder.requests.any { it.first == HttpMethod.Post && it.second.endsWith("/api/v3/urls") })
        assertTrue(recorder.requests.any { it.second.endsWith("/api/v3/urls/$urlId") })
    }

    @Test
    fun `domain and ip reports are fetched with GET`() = runTest {
        val recorder = Recorder()
        val tool = FileReputationTool.forTests(
            apiKey = { apiKey },
            client = client(recorder) { request ->
                when (request.url.encodedPath) {
                    "/api/v3/domains/example.com" -> json(
                        """{"data":{"id":"example.com","attributes":{"last_analysis_stats":{"malicious":0,"suspicious":0,"harmless":70,"undetected":3},"reputation":5}}}""",
                    )

                    "/api/v3/ip_addresses/8.8.8.8" -> json(
                        """{"data":{"id":"8.8.8.8","attributes":{"last_analysis_stats":{"malicious":0,"suspicious":0,"harmless":80,"undetected":1}}}}""",
                    )

                    else -> respond("", HttpStatusCode.NotFound)
                }
            },
        )

        val domain = tool.execute(mapOf("domain" to "Example.com.")) as Map<*, *>
        assertEquals(true, domain["success"])
        assertEquals(true, domain["found"])
        assertEquals("clean_or_undetected", domain["verdict"])
        assertEquals("https://www.virustotal.com/gui/domain/example.com", domain["link"])

        val ip = tool.execute(mapOf("ip" to "8.8.8.8")) as Map<*, *>
        assertEquals(true, ip["success"])
        assertEquals(true, ip["found"])
        assertEquals("https://www.virustotal.com/gui/ip-address/8.8.8.8", ip["link"])

        assertEquals(
            listOf("/api/v3/domains/example.com", "/api/v3/ip_addresses/8.8.8.8"),
            recorder.requests.map { it.second.substringAfter(TEST_BASE) },
        )
        assertTrue(recorder.requests.all { it.first == HttpMethod.Get })
    }

    // --- errors ---------------------------------------------------------------------------

    @Test
    fun `missing api key explains itself and still returns the local hash`() = runTest {
        val recorder = Recorder()
        val tool = FileReputationTool.forTests(
            apiKey = { "" },
            client = client(recorder) { respond("", HttpStatusCode.OK) },
            readFileSize = { 5L },
            readFileBytes = { _, _ -> helloBytes },
        )

        val pathResult = tool.execute(mapOf("path" to "/tmp/sample.bin")) as Map<*, *>
        assertEquals(false, pathResult["success"])
        assertEquals("no_api_key", pathResult["error"])
        assertEquals(hash, pathResult["sha256"])
        assertTrue("Settings" in pathResult["message"].toString())

        val hashResult = tool.execute(mapOf("file_hash" to hash)) as Map<*, *>
        assertEquals("no_api_key", hashResult["error"])
        assertEquals(hash, hashResult["sha256"])

        val urlResult = tool.execute(mapOf("url" to "https://example.com/x")) as Map<*, *>
        assertEquals("no_api_key", urlResult["error"])
        assertTrue((urlResult["url_id"] as String).isNotEmpty())

        assertTrue(recorder.requests.isEmpty(), "no request may leave the device without a key")
    }

    @Test
    fun `401 and 429 are reported with actionable error codes`() = runTest {
        val unauthorized = FileReputationTool.forTests(
            apiKey = { apiKey },
            client = client { respond("{\"error\":{\"code\":\"WrongCredentialsError\"}}", HttpStatusCode.Unauthorized, headersOf(HttpHeaders.ContentType, "application/json")) },
        )
        val r401 = unauthorized.execute(mapOf("file_hash" to hash)) as Map<*, *>
        assertEquals(false, r401["success"])
        assertEquals("unauthorized", r401["error"])
        assertFalse(r401.toString().contains(apiKey))

        val rateLimited = FileReputationTool.forTests(
            apiKey = { apiKey },
            client = client { respond("", HttpStatusCode.TooManyRequests) },
        )
        val r429 = rateLimited.execute(mapOf("file_hash" to hash)) as Map<*, *>
        assertEquals(false, r429["success"])
        assertEquals("rate_limited", r429["error"])
    }

    @Test
    fun `network failure is reported not thrown`() = runTest {
        val tool = FileReputationTool.forTests(
            apiKey = { apiKey },
            client = client { throw IllegalStateException("socket closed") },
        )
        val result = tool.execute(mapOf("file_hash" to hash)) as Map<*, *>
        assertEquals(false, result["success"])
        assertEquals("network", result["error"])
        assertTrue("socket closed" in result["message"].toString())
    }

    @Test
    fun `indicator validation rejects bad shapes and multiple indicators`() = runTest {
        val tool = FileReputationTool.forTests(
            apiKey = { apiKey },
            client = client { respond("", HttpStatusCode.OK) },
        )
        assertEquals("missing_indicator", (tool.execute(emptyMap()) as Map<*, *>)["error"])
        assertEquals("multiple_indicators", (tool.execute(mapOf("domain" to "example.com", "ip" to "8.8.8.8")) as Map<*, *>)["error"])
        assertEquals("invalid_hash", (tool.execute(mapOf("file_hash" to "abc")) as Map<*, *>)["error"])
        assertEquals("invalid_domain", (tool.execute(mapOf("domain" to "not a domain")) as Map<*, *>)["error"])
        assertEquals("invalid_ip", (tool.execute(mapOf("ip" to "999.1.1.1")) as Map<*, *>)["error"])
        assertEquals("invalid_url", (tool.execute(mapOf("url" to "ftp://example.com")) as Map<*, *>)["error"])
        assertEquals("invalid_url", (tool.execute(mapOf("url" to "https://user:pass@example.com/")) as Map<*, *>)["error"])
        assertEquals("upload_needs_path", (tool.execute(mapOf("file_hash" to hash, "upload" to true, "confirm_upload" to true)) as Map<*, *>)["error"])
    }

    private companion object {
        const val TEST_BASE = "https://vt.test"
    }
}
