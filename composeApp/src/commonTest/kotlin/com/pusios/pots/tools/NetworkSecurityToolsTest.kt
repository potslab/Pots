package com.pusios.pots.tools

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Pure rules and execution of `network_scan` / `network_probe`, driven by fake probes and a
 * Ktor MockEngine — no socket is opened and no real host is contacted.
 */
class NetworkScanTest {

    private class FakeProbe(
        private val open: Map<String, Set<Int>> = emptyMap(),
        private val errorHosts: Set<String> = emptySet(),
        private val delayMs: Long = 0,
    ) : NetworkProbe {
        val probed = mutableListOf<Pair<String, Int>>()

        override suspend fun tcp(host: String, port: Int, timeoutMs: Long): TcpProbe {
            probed += host to port
            if (delayMs > 0) kotlinx.coroutines.delay(delayMs)
            if (host in errorHosts) return TcpProbe(false, "timeout")
            return if (port in open[host].orEmpty()) TcpProbe(true, null, 2) else TcpProbe(false, "refused", 1)
        }

        override suspend fun dns(host: String): DnsLookup = DnsLookup(a = listOf("93.184.216.34"))

        override suspend fun tls(host: String, port: Int, timeoutMs: Long): TlsCertificate = TlsCertificate()
    }

    // --- target validation ---------------------------------------------------------------

    @Test
    fun `private ranges are accepted and expanded without network and broadcast`() {
        val small = parseScanTarget("192.168.1.0/30", maxHosts = 254) as ScanTargetResult.Ok
        assertEquals(listOf("192.168.1.1", "192.168.1.2"), small.hosts)

        val single = parseScanTarget("10.0.0.5", maxHosts = 254) as ScanTargetResult.Ok
        assertEquals(listOf("10.0.0.5"), single.hosts)

        val localhost = parseScanTarget("localhost", maxHosts = 254) as ScanTargetResult.Ok
        assertEquals(listOf("127.0.0.1"), localhost.hosts)

        val loopback = parseScanTarget("127.0.0.0/30", maxHosts = 254) as ScanTargetResult.Ok
        assertEquals(listOf("127.0.0.1", "127.0.0.2"), loopback.hosts)

        val linkLocal = parseScanTarget("169.254.0.0/30", maxHosts = 254) as ScanTargetResult.Ok
        assertEquals(listOf("169.254.0.1", "169.254.0.2"), linkLocal.hosts)

        val private172 = parseScanTarget("172.16.5.10", maxHosts = 254) as ScanTargetResult.Ok
        assertEquals(listOf("172.16.5.10"), private172.hosts)

        val slash32 = parseScanTarget("192.168.1.9/32", maxHosts = 254) as ScanTargetResult.Ok
        assertEquals(listOf("192.168.1.9"), slash32.hosts)
    }

    @Test
    fun `public and mixed ranges are refused before any connection`() {
        val publicIp = parseScanTarget("8.8.8.8", maxHosts = 254)
        assertTrue(publicIp is ScanTargetResult.Err && "not in a local/private range" in publicIp.message, "got $publicIp")

        val publicCidr = parseScanTarget("8.8.8.0/24", maxHosts = 254)
        assertTrue(publicCidr is ScanTargetResult.Err && "not inside a local/private network" in publicCidr.message, "got $publicCidr")

        // A /15 keeps 192.168 but also reaches 192.169 — refused as a whole.
        val mixed = parseScanTarget("192.168.0.0/15", maxHosts = 254)
        assertTrue(mixed is ScanTargetResult.Err, "mixed range must be refused: $mixed")

        val hostname = parseScanTarget("example.com", maxHosts = 254)
        assertTrue(hostname is ScanTargetResult.Err && "Hostnames are not resolved" in hostname.message, "got $hostname")

        val ipv6 = parseScanTarget("fe80::1", maxHosts = 254)
        assertTrue(ipv6 is ScanTargetResult.Err, "IPv6 must be refused: $ipv6")

        val tooBig = parseScanTarget("10.0.0.0/16", maxHosts = 254)
        assertTrue(tooBig is ScanTargetResult.Err && "above max_hosts" in tooBig.message, "got $tooBig")
    }

    @Test
    fun `port spec parsing validates ranges and enforces the cap`() {
        assertEquals(listOf(22, 80, 443, 8000, 8001), (parsePortSpec("443, 22,80,8000-8001,80") as PortSpecResult.Ok).ports)
        assertTrue(parsePortSpec("0") is PortSpecResult.Err)
        assertTrue(parsePortSpec("70000") is PortSpecResult.Err)
        assertTrue(parsePortSpec("90-80") is PortSpecResult.Err)
        assertTrue(parsePortSpec("abc") is PortSpecResult.Err)
        assertTrue(parsePortSpec("1-70") is PortSpecResult.Err, "more than MAX_PORTS must fail")
    }

    // --- network_scan tool ----------------------------------------------------------------

    @Test
    fun `scan reports open ports grouped by host and never probes outside the target`() = runTest {
        val probe = FakeProbe(open = mapOf("192.168.1.1" to setOf(80, 443), "192.168.1.2" to setOf(22)))
        val tool = NetworkScanTool(probe)

        val result = tool.execute(mapOf("target" to "192.168.1.0/30", "ports" to "22,80,443")) as Map<*, *>

        assertEquals(true, result["success"])
        assertEquals(2, result["hosts_scanned"])
        val openHosts = result["open_hosts"] as List<*>
        assertEquals(2, openHosts.size)
        @Suppress("UNCHECKED_CAST")
        val first = openHosts[0] as Map<String, Any?>
        assertEquals("192.168.1.1", first["host"])
        val ports = (first["ports"] as List<*>).map { (it as Map<*, *>)["port"] }
        assertEquals(listOf(80, 443), ports)
        assertEquals(3, probe.probed.count { it.first == "192.168.1.1" })
        assertTrue(probe.probed.all { it.first.startsWith("192.168.1.") })
    }

    @Test
    fun `scan refuses a public target without probing anything`() = runTest {
        val probe = FakeProbe(open = mapOf("8.8.8.8" to setOf(53)))
        val tool = NetworkScanTool(probe)

        val result = tool.execute(mapOf("target" to "8.8.8.0/30", "ports" to "53", "max_hosts" to 4)) as Map<*, *>

        assertEquals(false, result["success"])
        assertTrue("not inside a local/private network" in result["error"].toString())
        assertTrue(probe.probed.isEmpty(), "no connection may be attempted for a public range")
    }

    @Test
    fun `scan with no open ports returns an empty host list`() = runTest {
        val probe = FakeProbe()
        val result = NetworkScanTool(probe).execute(mapOf("target" to "192.168.1.10", "ports" to "22")) as Map<*, *>

        assertEquals(true, result["success"])
        assertEquals(0, result["open_port_count"])
        assertTrue((result["open_hosts"] as List<*>).isEmpty())
        assertEquals(1, probe.probed.size)
    }

    @Test
    fun `timeouts are silent not-open results and oversized scans are rejected`() = runTest {
        val probe = FakeProbe(open = mapOf("10.0.0.2" to setOf(80)), errorHosts = setOf("10.0.0.1"))
        val tool = NetworkScanTool(probe)
        val result = tool.execute(mapOf("target" to "10.0.0.0/30", "ports" to "80", "timeout_ms" to 50)) as Map<*, *>
        assertEquals(true, result["success"])
        assertEquals(1, result["open_port_count"])

        val tooLarge = tool.execute(
            mapOf("target" to "10.0.0.0/22", "ports" to "1-64", "max_hosts" to 1024),
        ) as Map<*, *>
        assertEquals(false, tooLarge["success"])
        assertTrue("Scan too large" in tooLarge["error"].toString())
    }

    @Test
    fun `scan is cancellable through coroutine cancellation`() = runTest {
        val probe = FakeProbe(open = mapOf("192.168.1.1" to setOf(80)), delayMs = 10_000)
        val tool = NetworkScanTool(probe)
        var cancelled = false
        val job = launch {
            try {
                tool.execute(mapOf("target" to "192.168.1.1", "ports" to "80", "timeout_ms" to 1000))
            } catch (_: CancellationException) {
                cancelled = true
            }
        }
        advanceTimeBy(50)
        job.cancel()
        job.join()
        assertTrue(cancelled)
    }
}

class NetworkProbeToolTest {

    private class FakeProbe(
        private val dns: DnsLookup = DnsLookup(a = listOf("93.184.216.34"), aaaa = listOf("2606:2800:220:1:248:1893:25c8:1946")),
        private val tcpOpen: Set<Int> = setOf(443),
        private val cert: TlsCertificate = TlsCertificate(
            subject = "CN=example.com",
            issuer = "CN=Example CA",
            sans = listOf("DNS:example.com"),
            notBefore = "2026-01-01T00:00:00Z",
            notAfter = "2026-12-31T00:00:00Z",
            version = "3",
            expired = false,
            daysLeft = 4,
        ),
    ) : NetworkProbe {
        override suspend fun tcp(host: String, port: Int, timeoutMs: Long): TcpProbe = if (port in tcpOpen) TcpProbe(true, null, 3) else TcpProbe(false, "refused", 1)

        override suspend fun dns(host: String): DnsLookup = dns

        override suspend fun tls(host: String, port: Int, timeoutMs: Long): TlsCertificate = cert
    }

    @Test
    fun `target parsing accepts host port url and rejects credentials or bad schemes`() {
        val host = parseProbeTarget("example.com") as ProbeTargetResult.Ok
        assertEquals("example.com", host.target.host)
        assertEquals(null, host.target.port)
        assertEquals("/", host.target.path)
        assertEquals(null, host.target.scheme)

        val withPort = parseProbeTarget("example.com:8443/health") as ProbeTargetResult.Ok
        assertEquals("example.com", withPort.target.host)
        assertEquals(8443, withPort.target.port)
        assertEquals("/health", withPort.target.path)

        val url = parseProbeTarget("https://example.com/x?q=1") as ProbeTargetResult.Ok
        assertEquals("https", url.target.scheme)
        assertEquals("example.com", url.target.host)
        assertEquals("/x?q=1", url.target.path)

        assertTrue(parseProbeTarget("ftp://example.com") is ProbeTargetResult.Err)
        assertTrue(parseProbeTarget("https://user:pass@example.com") is ProbeTargetResult.Err)
        assertTrue(parseProbeTarget("") is ProbeTargetResult.Err)
        assertTrue(parseProbeTarget("exa mple.com") is ProbeTargetResult.Err)
        assertTrue(parseProbeTarget("example.com:99999") is ProbeTargetResult.Err)
    }

    @Test
    fun `probe report covers dns tcp tls and http security headers`() = runBlocking {
        val http = HttpClient(
            MockEngine { _ ->
                respond(
                    content = "<html></html>",
                    status = HttpStatusCode.OK,
                    headers = headersOf(
                        HttpHeaders.ContentType to listOf("text/html"),
                        "Server" to listOf("nginx"),
                        "Strict-Transport-Security" to listOf("max-age=31536000"),
                        "X-Content-Type-Options" to listOf("nosniff"),
                    ),
                )
            },
        )
        val tool = NetworkProbeTool(FakeProbe(), http)

        val result = tool.execute(mapOf("target" to "https://example.com/", "timeout_ms" to 2000)) as Map<*, *>

        assertEquals(true, result["success"])
        assertEquals("example.com", result["host"])
        @Suppress("UNCHECKED_CAST")
        val dns = result["dns"] as Map<String, Any?>
        assertEquals(listOf("93.184.216.34"), dns["a"])
        assertEquals(listOf("2606:2800:220:1:248:1893:25c8:1946"), dns["aaaa"])

        val tcp = result["tcp"] as List<*>
        val tcpPorts = tcp.map { (it as Map<*, *>)["port"] }
        assertEquals(listOf(443, 80), tcpPorts)
        assertEquals(true, (tcp[0] as Map<*, *>)["open"])
        assertEquals(false, (tcp[1] as Map<*, *>)["open"])

        @Suppress("UNCHECKED_CAST")
        val tls = result["tls"] as Map<String, Any?>
        assertEquals(true, tls["present"])
        assertEquals("CN=example.com", tls["subject"])
        assertEquals("CN=Example CA", tls["issuer"])
        assertEquals(listOf("DNS:example.com"), tls["sans"])
        assertEquals("3", tls["version"])
        assertEquals(false, tls["expired"])

        @Suppress("UNCHECKED_CAST")
        val httpMap = result["http"] as? Map<String, Any?>
        assertTrue(httpMap != null, "http probe failed: $result")
        assertEquals(200, httpMap["status"])
        assertEquals("nginx", httpMap["server"])
        @Suppress("UNCHECKED_CAST")
        val securityHeaders = httpMap["security_headers"] as Map<String, String>
        assertEquals("max-age=31536000", securityHeaders["strict-transport-security"])
        assertEquals("nosniff", securityHeaders["x-content-type-options"])
        assertTrue("content-security-policy" in (httpMap["missing_security_headers"] as List<*>))
        assertEquals(true, httpMap["body_ignored"])
    }

    @Test
    fun `redirect chain is recorded and followed up to the hop limit`() = runBlocking {
        val requested = mutableListOf<String>()
        val http = HttpClient(
            MockEngine { request ->
                requested += request.url.toString()
                when {
                    request.url.encodedPath == "/old" -> respond(
                        content = "",
                        status = HttpStatusCode.MovedPermanently,
                        headers = headersOf(HttpHeaders.Location, "/new"),
                    )

                    request.url.encodedPath == "/new" -> respond(
                        content = "ok",
                        status = HttpStatusCode.OK,
                        headers = headersOf("Content-Type", "text/plain"),
                    )

                    else -> respond("", HttpStatusCode.NotFound)
                }
            },
        ) { followRedirects = false }
        val tool = NetworkProbeTool(FakeProbe(), http)

        val result = tool.execute(mapOf("target" to "http://example.com/old", "http" to true, "ports" to "80")) as Map<*, *>

        @Suppress("UNCHECKED_CAST")
        val httpMap = result["http"] as Map<String, Any?>
        assertEquals(200, httpMap["status"])
        assertEquals("http://example.com/new", httpMap["final_url"])
        val redirects = httpMap["redirects"] as List<*>
        assertEquals(1, redirects.size)
        assertEquals(301, (redirects[0] as Map<*, *>)["status"])
        assertEquals(2, requested.size)
    }

    @Test
    fun `http failures land in the errors list instead of throwing`() = runTest {
        val http = HttpClient(MockEngine { throw IllegalStateException("connection reset") })
        val tool = NetworkProbeTool(FakeProbe(), http)

        val result = tool.execute(mapOf("target" to "https://example.com", "timeout_ms" to 500)) as Map<*, *>

        assertEquals(true, result["success"])
        val errors = result["errors"] as List<*>
        assertTrue(errors.any { it.toString().startsWith("http:") }, "expected an http error in $errors")
    }

    @Test
    fun `ip target skips dns resolution and http=false omits the http check`() = runTest {
        val dnsProbe = object : NetworkProbe {
            var dnsCalled = false
            override suspend fun tcp(host: String, port: Int, timeoutMs: Long): TcpProbe = TcpProbe(false, "refused", 1)
            override suspend fun dns(host: String): DnsLookup {
                dnsCalled = true
                return DnsLookup(error = "should not be called")
            }
            override suspend fun tls(host: String, port: Int, timeoutMs: Long): TlsCertificate = TlsCertificate(error = "timeout")
        }
        val tool = NetworkProbeTool(dnsProbe, HttpClient(MockEngine { respond("", HttpStatusCode.OK) }))

        val result = tool.execute(mapOf("target" to "192.168.1.1", "http" to false, "ports" to "80")) as Map<*, *>

        assertFalse(dnsProbe.dnsCalled)
        @Suppress("UNCHECKED_CAST")
        val dns = result["dns"] as Map<String, Any?>
        assertEquals(listOf("192.168.1.1"), dns["a"])
        assertTrue(result.containsKey("http"))
        assertEquals(null, result["http"])
    }

    @Test
    fun `redirect resolver handles relative and absolute locations`() {
        assertEquals("https://example.com/new", resolveRedirect("https://example.com/old", "/new"))
        assertEquals("https://other.example/x", resolveRedirect("https://example.com/old", "https://other.example/x"))
        assertEquals("http://example.com:8080/y", resolveRedirect("http://example.com/y", "http://example.com:8080/y"))
    }
}
