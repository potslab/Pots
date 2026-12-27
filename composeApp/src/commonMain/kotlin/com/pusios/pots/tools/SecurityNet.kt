package com.pusios.pots.tools

/**
 * Platform network primitives behind the `network_scan` / `network_probe` tools.
 *
 * Everything that needs a real socket lives behind this interface so the tools themselves stay
 * plain suspend functions on commonMain and every rule (range validation, limits, report shape)
 * is testable with a fake probe and zero network access. The default implementation is created
 * by [createNetworkProbe]; JVM (Android + desktop) implements real TCP/DNS/TLS, iOS and wasm
 * return a "not supported on this platform" result.
 */
data class TcpProbe(
    val open: Boolean,
    val error: String? = null,
    val elapsedMs: Long? = null,
)

data class DnsLookup(
    val a: List<String> = emptyList(),
    val aaaa: List<String> = emptyList(),
    val error: String? = null,
)

/**
 * The certificate a server presents on a TLS handshake. [expired] and [daysLeft] describe the
 * presented leaf certificate as facts; the probe reads it directly and does not perform chain or
 * hostname validation (the `network_probe` tool reports SANs so the caller can judge).
 */
data class TlsCertificate(
    val subject: String? = null,
    val issuer: String? = null,
    val sans: List<String> = emptyList(),
    val notBefore: String? = null,
    val notAfter: String? = null,
    val version: String? = null,
    val expired: Boolean? = null,
    val daysLeft: Long? = null,
    val error: String? = null,
)

interface NetworkProbe {
    /** One TCP connect attempt with [timeoutMs] budget; never throws. */
    suspend fun tcp(host: String, port: Int, timeoutMs: Long): TcpProbe

    /** Resolves A (IPv4) and AAAA (IPv6) records for [host]; never throws. */
    suspend fun dns(host: String): DnsLookup

    /** Reads the TLS certificate presented by `host:port` (SNI = [host]); never throws. */
    suspend fun tls(host: String, port: Int, timeoutMs: Long): TlsCertificate
}

/** Platform socket implementation. Android and desktop implement it; other targets stub it. */
expect fun createNetworkProbe(): NetworkProbe

/** Byte size of a local file at [path], or null when unreadable or the platform has no file paths. */
expect fun localFilePathSize(path: String): Long?

/** Reads at most [maxBytes] of the local file at [path], or null when unreadable/unsupported. */
expect fun readLocalFilePath(path: String, maxBytes: Long): ByteArray?
