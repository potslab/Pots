package com.pusios.pots.tools

import com.pusios.pots.network.tools.ParameterSchema
import com.pusios.pots.network.tools.Tool
import com.pusios.pots.network.tools.ToolSchema
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlin.time.Duration.Companion.seconds

/**
 * `network_scan`: discovers live hosts and open TCP ports on the LOCAL network.
 *
 * Scope is enforced in pure Kotlin before any socket is opened: only IPv4 addresses inside the
 * private/loopback/link-local blocks are accepted (10/8, 172.16/12, 192.168/16, 127/8 and
 * 169.254/16 — the last one is the direct L2 segment, never routed beyond the link). Public,
 * multicast and reserved ranges are refused with a clear error, so a mistyped `8.8.8.0/24` never
 * turns into a port scan of somebody else's network. The scan is plain TCP connect only: no
 * payloads, no banners, no exploitation.
 *
 * Limits are hard-capped (hosts, ports, probes, timeout, concurrency) and every probe goes through
 * the injected [NetworkProbe], so the whole tool is testable with a fake probe and no network.
 */
internal class NetworkScanTool(
    private val probe: NetworkProbe,
) : Tool {

    override val timeout = 120.seconds

    override val schema = ToolSchema(
        name = ID,
        description = "Scan the LOCAL network for live hosts and open TCP ports. Accepts one IPv4 " +
            "address, a private IPv4 CIDR (10/8, 172.16/12, 192.168/16, 127/8, 169.254/16) or " +
            "'localhost'; public/routable ranges are refused before any connection. Plain TCP " +
            "connect only — no payloads, banners or exploits. Bounded by max_hosts, ports, " +
            "timeout_ms and concurrency; cancellable from the caller.",
        parameters = mapOf(
            "target" to ParameterSchema(
                type = "string",
                description = "IPv4 host or CIDR in a private/local range, e.g. 192.168.1.0/24 or 192.168.1.10",
                required = true,
            ),
            "ports" to ParameterSchema(
                type = "string",
                description = "Comma-separated ports or ranges, e.g. '22,80,443,8000-8010'. Default: $DEFAULT_PORTS_TEXT (max $MAX_PORTS ports)",
                required = false,
            ),
            "timeout_ms" to ParameterSchema(
                type = "number",
                description = "Per-connection timeout in milliseconds (default 500, max 5000)",
                required = false,
            ),
            "concurrency" to ParameterSchema(
                type = "number",
                description = "Parallel probes in flight (default 32, max $MAX_CONCURRENCY)",
                required = false,
            ),
            "max_hosts" to ParameterSchema(
                type = "number",
                description = "Maximum hosts to scan (default 254, max $HARD_MAX_HOSTS)",
                required = false,
            ),
        ),
    )

    override suspend fun execute(args: Map<String, Any>): Any {
        val spec = args["target"]?.toString()?.trim().orEmpty()
        if (spec.isEmpty()) return error("Missing 'target' (IPv4 address, CIDR or 'localhost').")
        val timeoutMs = ((args["timeout_ms"] as? Number)?.toLong() ?: DEFAULT_TIMEOUT_MS)
            .coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS)
        val concurrency = ((args["concurrency"] as? Number)?.toInt() ?: DEFAULT_CONCURRENCY)
            .coerceIn(1, MAX_CONCURRENCY)
        val maxHosts = ((args["max_hosts"] as? Number)?.toInt() ?: DEFAULT_MAX_HOSTS)
            .coerceIn(1, HARD_MAX_HOSTS)

        val hosts = when (val parsed = parseScanTarget(spec, maxHosts)) {
            is ScanTargetResult.Ok -> parsed.hosts
            is ScanTargetResult.Err -> return error(parsed.message)
        }
        val ports = when (val parsed = parsePortSpec(args["ports"]?.toString() ?: DEFAULT_PORTS)) {
            is PortSpecResult.Ok -> parsed.ports
            is PortSpecResult.Err -> return error(parsed.message)
        }
        val totalProbes = hosts.size.toLong() * ports.size
        if (totalProbes > MAX_PROBES) {
            return error(
                "Scan too large: ${hosts.size} hosts × ${ports.size} ports = $totalProbes probes " +
                    "(limit $MAX_PROBES). Narrow the target or the port list.",
            )
        }

        val permits = Semaphore(concurrency)
        data class Hit(val host: String, val port: Int, val elapsedMs: Long?)
        val hits: List<Hit> = coroutineScope {
            hosts.flatMap { host ->
                ports.map { port ->
                    async {
                        permits.withPermit {
                            val result = probe.tcp(host, port, timeoutMs)
                            if (result.open) Hit(host, port, result.elapsedMs) else null
                        }
                    }
                }
            }.awaitAll().filterNotNull()
        }
        val byHost = hits.groupBy { it.host }
        val openHosts = byHost.entries
            .sortedBy { ipToLong(it.key) }
            .map { (host, found) ->
                mapOf(
                    "host" to host,
                    "ports" to found.sortedBy { it.port }.map { hit ->
                        mapOf(
                            "port" to hit.port,
                            "state" to "open",
                            "elapsed_ms" to hit.elapsedMs,
                        )
                    },
                )
            }
        return mapOf(
            "success" to true,
            "target" to spec,
            "hosts_scanned" to hosts.size,
            "ports_scanned" to ports.size,
            "probes" to totalProbes,
            "open_hosts" to openHosts,
            "open_port_count" to hits.size,
            "local_only" to true,
            "note" to "Only local/private ranges were scanned; plain TCP connect, no exploitation.",
        )
    }

    private fun error(message: String): Map<String, Any> = mapOf("success" to false, "error" to message)

    companion object {
        const val ID = "network_scan"
        const val DEFAULT_PORTS = "22,53,80,443,445,554,5555,7680,8000,8080,8443"
        const val DEFAULT_PORTS_TEXT = "22,53,80,443,445,554,5555,7680,8000,8080,8443"
        const val DEFAULT_TIMEOUT_MS = 500L
        const val MIN_TIMEOUT_MS = 50L
        const val MAX_TIMEOUT_MS = 5_000L
        const val DEFAULT_CONCURRENCY = 32
        const val MAX_CONCURRENCY = 128
        const val DEFAULT_MAX_HOSTS = 254
        const val HARD_MAX_HOSTS = 1024
        const val MAX_PORTS = 64
        const val MAX_PROBES = 4096L

        fun create(probe: NetworkProbe = createNetworkProbe()): Tool = NetworkScanTool(probe)
    }
}

/** Outcome of parsing the `target` argument of `network_scan`. */
internal sealed interface ScanTargetResult {
    data class Ok(val hosts: List<String>) : ScanTargetResult
    data class Err(val message: String) : ScanTargetResult
}

/** Outcome of parsing the `ports` argument of `network_scan`. */
internal sealed interface PortSpecResult {
    data class Ok(val ports: List<Int>) : PortSpecResult
    data class Err(val message: String) : PortSpecResult
}

/**
 * The local ranges `network_scan` may touch. Each entry is `(network, prefix)` in IPv4 host order.
 * Link-local (169.254/16) is included on purpose: on a direct L2 segment it is how devices without
 * DHCP still show up, and packets never leave the LAN. Public/multicast/reserved are absent.
 */
internal val LOCAL_IPV4_RANGES: List<Pair<Long, Int>> = listOf(
    0x0A000000L to 8, // 10.0.0.0/8
    0xAC100000L to 12, // 172.16.0.0/12
    0xC0A80000L to 16, // 192.168.0.0/16
    0x7F000000L to 8, // 127.0.0.0/8 (loopback)
    0xA9FE0000L to 16, // 169.254.0.0/16 (link-local)
)

internal fun parseIpv4(text: String): Long? {
    val parts = text.split('.')
    if (parts.size != 4) return null
    var value = 0L
    for (part in parts) {
        if (part.isEmpty() || part.length > 3 || part.any { it !in '0'..'9' }) return null
        val n = part.toIntOrNull() ?: return null
        if (n !in 0..255) return null
        value = (value shl 8) or n.toLong()
    }
    return value
}

internal fun ipToLong(ip: String): Long = parseIpv4(ip) ?: Long.MAX_VALUE

private fun prefixMask(prefix: Int): Long = if (prefix == 0) 0L else (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL

internal fun isLocalIpv4(value: Long): Boolean = LOCAL_IPV4_RANGES.any { (network, prefix) ->
    (value and prefixMask(prefix)) == (network and prefixMask(prefix))
}

private fun formatIpv4(value: Long): String = "${(value ushr 24) and 0xFF}.${(value ushr 16) and 0xFF}.${(value ushr 8) and 0xFF}.${value and 0xFF}"

/**
 * Parses a scan target: a private IPv4 host, a private IPv4 CIDR, or `localhost`.
 *
 * A CIDR whose block is not wholly inside one allowed local range is refused as a whole — a
 * `192.168.0.0/15` would otherwise silently reach public addresses.
 */
internal fun parseScanTarget(spec: String, maxHosts: Int): ScanTargetResult {
    val target = spec.trim()
    if (target.isEmpty()) return ScanTargetResult.Err("Target is empty.")
    if (target.equals("localhost", ignoreCase = true)) {
        return ScanTargetResult.Ok(listOf("127.0.0.1"))
    }
    if (target.contains(':')) {
        return ScanTargetResult.Err(
            "IPv6 targets are not supported by network_scan: use an IPv4 address or a private IPv4 CIDR.",
        )
    }
    if ('/' !in target) {
        val ip = parseIpv4(target)
            ?: return ScanTargetResult.Err(
                "Target '$spec' is not an IPv4 address, CIDR or 'localhost'. Hostnames are not resolved by network_scan.",
            )
        if (!isLocalIpv4(ip)) {
            return ScanTargetResult.Err(
                "Target $target is not in a local/private range. network_scan only accepts 10/8, " +
                    "172.16/12, 192.168/16, 127/8 and 169.254/16; public addresses are refused before connecting.",
            )
        }
        return ScanTargetResult.Ok(listOf(formatIpv4(ip)))
    }

    val addressPart = target.substringBefore('/')
    val prefixPart = target.substringAfter('/')
    val ip = parseIpv4(addressPart) ?: return ScanTargetResult.Err("Invalid address in CIDR '$spec'.")
    if (prefixPart.isEmpty() || prefixPart.any { it !in '0'..'9' }) {
        return ScanTargetResult.Err("Invalid prefix length in CIDR '$spec'.")
    }
    val prefix = prefixPart.toIntOrNull() ?: return ScanTargetResult.Err("Invalid prefix length in CIDR '$spec'.")
    if (prefix !in 0..32) return ScanTargetResult.Err("CIDR prefix must be between 0 and 32 (got $prefix).")
    val mask = prefixMask(prefix)
    val network = ip and mask
    val allowed = LOCAL_IPV4_RANGES.any { (allowedNetwork, allowedPrefix) ->
        prefix >= allowedPrefix && (network and prefixMask(allowedPrefix)) == (allowedNetwork and prefixMask(allowedPrefix))
    }
    if (!allowed) {
        return ScanTargetResult.Err(
            "Range $target is not inside a local/private network. Allowed: 10/8, 172.16/12, 192.168/16, " +
                "127/8 and 169.254/16. Public/internet ranges are refused before any connection.",
        )
    }
    val broadcast = network or (mask.inv() and 0xFFFFFFFFL)
    val first = if (prefix <= 30) network + 1 else network
    val last = if (prefix <= 30) broadcast - 1 else broadcast
    val count = last - first + 1
    if (count <= 0) return ScanTargetResult.Err("Range $target contains no hosts.")
    if (count > maxHosts) {
        return ScanTargetResult.Err(
            "Range $target has $count hosts, above max_hosts=$maxHosts. Narrow the CIDR or raise max_hosts (up to ${NetworkScanTool.HARD_MAX_HOSTS}).",
        )
    }
    val hosts = (first..last).map { formatIpv4(it) }
    return ScanTargetResult.Ok(hosts)
}

/** Parses `22,80,443,8000-8010` into a sorted, de-duplicated port list capped at [NetworkScanTool.MAX_PORTS]. */
internal fun parsePortSpec(spec: String): PortSpecResult {
    val tokens = spec.split(',', ' ', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }
    if (tokens.isEmpty()) return PortSpecResult.Err("Port list is empty.")
    val ports = sortedSetOf<Int>()
    for (token in tokens) {
        val range = if ('-' in token) {
            val start = token.substringBefore('-').trim().toIntOrNull()
            val end = token.substringAfter('-').trim().toIntOrNull()
            if (start == null || end == null) return PortSpecResult.Err("Invalid port range '$token'.")
            if (start > end) return PortSpecResult.Err("Port range '$token' starts after it ends.")
            start..end
        } else {
            val single = token.toIntOrNull() ?: return PortSpecResult.Err("Invalid port '$token'.")
            single..single
        }
        for (port in range) {
            if (port !in 1..65_535) return PortSpecResult.Err("Port $port is out of range 1..65535.")
            ports.add(port)
            if (ports.size > NetworkScanTool.MAX_PORTS) {
                return PortSpecResult.Err("Too many ports: limit is ${NetworkScanTool.MAX_PORTS} per scan.")
            }
        }
    }
    return PortSpecResult.Ok(ports.toList())
}
