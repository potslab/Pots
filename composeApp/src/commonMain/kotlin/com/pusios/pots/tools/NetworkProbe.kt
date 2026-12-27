package com.pusios.pots.tools

import com.pusios.pots.httpClient
import com.pusios.pots.network.tools.ParameterSchema
import com.pusios.pots.network.tools.Tool
import com.pusios.pots.network.tools.ToolSchema
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.URLBuilder
import io.ktor.http.takeFrom
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * `network_probe`: checks a host, site or server layer by layer — DNS (A/AAAA), TCP ports, the
 * TLS certificate, HTTP status/redirects and security headers — and returns one JSON report.
 *
 * Read-only by construction: DNS and TCP/TLS go through the injected [NetworkProbe] (fake in
 * tests), HTTP goes through the injected Ktor client (MockEngine in tests). No authentication is
 * bypassed: a URL with embedded credentials is rejected, and redirects are followed only to record
 * the chain (max [MAX_REDIRECTS]), never with an Authorization header.
 */
internal class NetworkProbeTool(
    private val probe: NetworkProbe,
    private val client: HttpClient,
) : Tool {

    override val timeout = 60.seconds

    override val schema = ToolSchema(
        name = ID,
        description = "Probe a host, site or server: DNS A/AAAA, TCP ports, TLS certificate " +
            "(subject/issuer/SAN/validity/version), HTTP status, redirect chain and security " +
            "headers. Read-only diagnostics; does not bypass authorization. Returns a JSON report.",
        parameters = mapOf(
            "target" to ParameterSchema(
                type = "string",
                description = "Hostname, IP or URL, e.g. 'example.com' or 'https://example.com/path'",
                required = true,
            ),
            "ports" to ParameterSchema(
                type = "string",
                description = "Extra TCP ports to test, e.g. '80,443,8443'. Default: the URL port (or 443 and 80)",
                required = false,
            ),
            "http" to ParameterSchema(
                type = "boolean",
                description = "Perform the HTTP(S) check (default true)",
                required = false,
            ),
            "timeout_ms" to ParameterSchema(
                type = "number",
                description = "Per-check timeout in milliseconds (default 5000, max 15000)",
                required = false,
            ),
        ),
    )

    override suspend fun execute(args: Map<String, Any>): Any {
        val raw = args["target"]?.toString()?.trim().orEmpty()
        val parsed = when (val result = parseProbeTarget(raw)) {
            is ProbeTargetResult.Ok -> result.target
            is ProbeTargetResult.Err -> return mapOf("success" to false, "error" to result.message)
        }
        val timeoutMs = ((args["timeout_ms"] as? Number)?.toLong() ?: DEFAULT_TIMEOUT_MS)
            .coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS)
        val doHttp = when (val value = args["http"]) {
            is Boolean -> value
            is String -> value.equals("true", ignoreCase = true)
            else -> true
        }
        val ports: List<Int> = when (val portsArg = args["ports"]?.toString()?.trim()) {
            null, "" -> when (val explicit = parsed.port) {
                null -> listOf(443, 80)
                else -> listOf(explicit)
            }

            else -> when (val spec = parsePortSpec(portsArg)) {
                is PortSpecResult.Ok -> spec.ports
                is PortSpecResult.Err -> return mapOf("success" to false, "error" to spec.message)
            }
        }

        val errors = mutableListOf<String>()
        val isIp = parseIpv4(parsed.host) != null || parsed.host.contains(':')

        val dns = if (isIp) {
            DnsLookup(a = if (parseIpv4(parsed.host) != null) listOf(parsed.host) else emptyList(), aaaa = if (parsed.host.contains(':')) listOf(parsed.host) else emptyList())
        } else {
            probe.dns(parsed.host).also { if (it.error != null) errors += "dns: ${it.error}" }
        }

        val tcpReports = ports.map { port ->
            val result = probe.tcp(parsed.host, port, timeoutMs)
            if (!result.open && result.error != null && result.error != "refused") {
                errors += "tcp $port: ${result.error}"
            }
            mapOf(
                "port" to port,
                "open" to result.open,
                "error" to result.error,
                "elapsed_ms" to result.elapsedMs,
            )
        }

        val scheme = parsed.scheme ?: "https"
        val httpPort = parsed.port ?: if (scheme == "https") 443 else 80
        val tlsEnabled = scheme == "https" || ports.any { it == 443 || it == 8443 }
        val tls = if (tlsEnabled) {
            val tlsPort = if (ports.contains(httpPort) && httpPort != 80) httpPort else ports.firstOrNull { it == 443 || it == 8443 } ?: httpPort
            probe.tls(parsed.host, tlsPort, timeoutMs).also { if (it.error != null) errors += "tls: ${it.error}" }
        } else {
            null
        }

        val http = if (doHttp) {
            probeHttp(parsed, scheme, httpPort, timeoutMs, errors)
        } else {
            null
        }

        return buildMap<String, Any?> {
            put("success", true)
            put("target", raw)
            put("host", parsed.host)
            put("scheme", scheme)
            put("port", httpPort)
            put("dns", mapOf("a" to dns.a, "aaaa" to dns.aaaa, "error" to dns.error))
            put("tcp", tcpReports)
            put(
                "tls",
                tls?.let { cert ->
                    mapOf(
                        "present" to (cert.error == null),
                        "subject" to cert.subject,
                        "issuer" to cert.issuer,
                        "sans" to cert.sans,
                        "not_before" to cert.notBefore,
                        "not_after" to cert.notAfter,
                        "days_left" to cert.daysLeft,
                        "expired" to cert.expired,
                        "version" to cert.version,
                        "error" to cert.error,
                    )
                },
            )
            put("http", http)
            put("errors", errors)
        }
    }

    private suspend fun probeHttp(
        target: ProbeTarget,
        scheme: String,
        port: Int,
        timeoutMs: Long,
        errors: MutableList<String>,
    ): Map<String, Any?>? {
        val defaultPort = (scheme == "https" && port == 443) || (scheme == "http" && port == 80)
        val startUrl = buildString {
            append(scheme).append("://").append(target.host)
            if (!defaultPort) append(':').append(port)
            append(target.path.ifEmpty { "/" })
        }
        val redirects = mutableListOf<Map<String, Any?>>()
        var currentUrl = startUrl
        var hops = 0
        while (true) {
            val response = try {
                withTimeoutOrNull(timeoutMs.coerceAtLeast(200)) {
                    client.request(currentUrl) {
                        method = HttpMethod.Get
                        header(HttpHeaders.UserAgent, "Pots-network-probe/1.0")
                        header(HttpHeaders.Accept, "*/*")
                    }
                }
            } catch (e: Exception) {
                errors += "http: ${e.message?.take(120) ?: (e::class.simpleName ?: "error")}"
                return if (redirects.isEmpty()) {
                    null
                } else {
                    mapOf("start_url" to startUrl, "redirects" to redirects, "error" to (e.message?.take(160) ?: "error"))
                }
            } ?: run {
                errors += "http: timeout after ${timeoutMs}ms"
                return if (redirects.isEmpty()) {
                    null
                } else {
                    mapOf("start_url" to startUrl, "redirects" to redirects, "error" to "timeout")
                }
            }

            val status = response.status.value
            val location = response.headers[HttpHeaders.Location]
            if (status in 300..399 && !location.isNullOrBlank() && hops < MAX_REDIRECTS) {
                redirects += mapOf("url" to currentUrl, "status" to status, "location" to location)
                val next = resolveRedirect(currentUrl, location)
                // Never follow a redirect into a non-http(s) scheme.
                if (!next.startsWith("http://") && !next.startsWith("https://")) {
                    errors += "http: refused redirect to $next"
                    break
                }
                currentUrl = next
                hops += 1
                continue
            }
            val headers = response.headers.entries().associate { entry -> entry.key.lowercase() to entry.value.joinToString(", ") }
            val securityHeaders = SECURITY_HEADERS.mapNotNull { name -> headers[name]?.let { name to it } }.toMap()
            val missing = SECURITY_HEADERS.filterNot { it in headers }
            val keyHeaders = KEY_HEADERS.mapNotNull { name -> headers[name]?.let { name to it } }.toMap()
            return mapOf(
                "start_url" to startUrl,
                "final_url" to currentUrl,
                "status" to status,
                "redirects" to redirects,
                "content_type" to headers["content-type"],
                "server" to headers["server"],
                "key_headers" to keyHeaders,
                "security_headers" to securityHeaders,
                "missing_security_headers" to missing,
                "body_ignored" to true,
            )
        }
        // Loop exited because of a refused redirect: report what we have.
        return mapOf("start_url" to startUrl, "final_url" to currentUrl, "redirects" to redirects)
    }

    companion object {
        const val ID = "network_probe"
        const val DEFAULT_TIMEOUT_MS = 5_000L
        const val MIN_TIMEOUT_MS = 200L
        const val MAX_TIMEOUT_MS = 15_000L
        const val MAX_REDIRECTS = 5

        val SECURITY_HEADERS = listOf(
            "strict-transport-security",
            "content-security-policy",
            "x-content-type-options",
            "x-frame-options",
            "referrer-policy",
            "permissions-policy",
            "cross-origin-opener-policy",
            "x-xss-protection",
        )

        val KEY_HEADERS = listOf(
            "content-type",
            "server",
            "location",
            "content-length",
            "cache-control",
            "access-control-allow-origin",
        )

        fun create(probe: NetworkProbe = createNetworkProbe(), client: HttpClient = defaultProbeClient()): Tool = NetworkProbeTool(probe, client)

        private fun defaultProbeClient(): HttpClient = httpClient { followRedirects = false }
    }
}

/** Resolves a `Location` header (absolute or relative) against the current URL. */
internal fun resolveRedirect(baseUrl: String, location: String): String = try {
    URLBuilder(baseUrl).takeFrom(location).buildString()
} catch (_: Exception) {
    location
}

data class ProbeTarget(val scheme: String?, val host: String, val port: Int?, val path: String)

sealed interface ProbeTargetResult {
    data class Ok(val target: ProbeTarget) : ProbeTargetResult
    data class Err(val message: String) : ProbeTargetResult
}

/**
 * Parses the `target` argument of `network_probe`. Accepts `host`, `host:port`, `host/path` and
 * full `http(s)://…` URLs. Embedding credentials (`user:pass@host`) is rejected: the probe must
 * not perform authenticated requests on the model's behalf.
 */
internal fun parseProbeTarget(input: String): ProbeTargetResult {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return ProbeTargetResult.Err("Missing 'target' (hostname, IP or URL).")
    if (trimmed.any { it.isWhitespace() }) return ProbeTargetResult.Err("Target contains whitespace.")
    if ("://" in trimmed) {
        val scheme = trimmed.substringBefore("://").lowercase()
        if (scheme != "http" && scheme != "https") {
            return ProbeTargetResult.Err("Unsupported scheme '$scheme': only http and https are probed.")
        }
        val rest = trimmed.substringAfter("://")
        val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        if ('@' in authority) return ProbeTargetResult.Err("Credentials in the URL are not supported by network_probe.")
        val hostPort = splitHostPort(authority) ?: return ProbeTargetResult.Err("Invalid host or port in '$input'.")
        val path = rest.removePrefix(authority).ifEmpty { "/" }
        return ProbeTargetResult.Ok(ProbeTarget(scheme, hostPort.first, hostPort.second, path))
    }
    val authority = trimmed.substringBefore('/').substringBefore('?').substringBefore('#')
    if ('@' in authority) return ProbeTargetResult.Err("Credentials in the target are not supported by network_probe.")
    val hostPort = splitHostPort(authority) ?: return ProbeTargetResult.Err("Invalid host or port in '$input'.")
    val path = trimmed.removePrefix(authority).ifEmpty { "/" }
    return ProbeTargetResult.Ok(ProbeTarget(null, hostPort.first, hostPort.second, path))
}

private fun splitHostPort(authority: String): Pair<String, Int?>? {
    if (authority.isEmpty()) return null
    if (authority.startsWith("[")) {
        val end = authority.indexOf(']')
        if (end < 0) return null
        val host = authority.substring(1, end)
        if (host.isEmpty()) return null
        val tail = authority.substring(end + 1)
        if (tail.isEmpty()) return host to null
        if (!tail.startsWith(':')) return null
        val port = tail.substring(1).toIntOrNull() ?: return null
        if (port !in 1..65_535) return null
        return host to port
    }
    val colonCount = authority.count { it == ':' }
    if (colonCount == 0) {
        if (!isValidHostname(authority)) return null
        return authority to null
    }
    if (colonCount > 1) {
        // Bare IPv6 literal without brackets.
        if (authority.any { it !in "0123456789abcdefABCDEF:" }) return null
        return authority to null
    }
    val host = authority.substringBefore(':')
    val port = authority.substringAfter(':').toIntOrNull() ?: return null
    if (port !in 1..65_535) return null
    if (!isValidHostname(host)) return null
    return host to port
}

private fun isValidHostname(host: String): Boolean {
    if (host.isEmpty() || host.length > 253) return false
    if (parseIpv4(host) != null) return true
    return host.split('.').all { label ->
        label.isNotEmpty() && label.length <= 63 &&
            label.all { it.isLetterOrDigit() || it == '-' || it == '_' } &&
            !label.startsWith('-') && !label.endsWith('-')
    }
}
