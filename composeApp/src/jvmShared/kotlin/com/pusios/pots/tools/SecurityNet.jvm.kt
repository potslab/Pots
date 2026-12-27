package com.pusios.pots.tools

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.ConnectException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/** Android + desktop implementation of the platform network primitives. */
actual fun createNetworkProbe(): NetworkProbe = JvmNetworkProbe()

private class JvmNetworkProbe : NetworkProbe {

    override suspend fun tcp(host: String, port: Int, timeoutMs: Long): TcpProbe = withContext(Dispatchers.IO) {
        val started = System.nanoTime()
        try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), timeoutMs.coerceIn(50L, 15_000L).toInt())
            }
            TcpProbe(open = true, elapsedMs = (System.nanoTime() - started) / 1_000_000)
        } catch (e: SocketTimeoutException) {
            TcpProbe(open = false, error = "timeout")
        } catch (e: ConnectException) {
            val message = e.message.orEmpty().lowercase()
            val noRoute = "unreachable" in message || "no route" in message
            TcpProbe(open = false, error = if (noRoute) "no_route" else "refused")
        } catch (e: NoRouteToHostException) {
            TcpProbe(open = false, error = "no_route")
        } catch (e: UnknownHostException) {
            TcpProbe(open = false, error = "dns_error")
        } catch (e: Exception) {
            TcpProbe(open = false, error = e::class.simpleName ?: "error")
        }
    }

    override suspend fun dns(host: String): DnsLookup = withContext(Dispatchers.IO) {
        try {
            val addresses = InetAddress.getAllByName(host)
            DnsLookup(
                a = addresses.filterIsInstance<Inet4Address>().map { it.hostAddress },
                aaaa = addresses.filterIsInstance<Inet6Address>().map { it.hostAddress },
            )
        } catch (e: UnknownHostException) {
            DnsLookup(error = "unknown_host")
        } catch (e: Exception) {
            DnsLookup(error = e::class.simpleName ?: "error")
        }
    }

    override suspend fun tls(host: String, port: Int, timeoutMs: Long): TlsCertificate = withContext(Dispatchers.IO) {
        try {
            // Trust-all manager on purpose: this is an inspector reading the certificate a server
            // presents (expiry, SANs, issuer), not an authentication path. No secret is sent.
            val trustAll = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            val context = SSLContext.getInstance("TLS")
            context.init(null, arrayOf(trustAll), null)
            val socket = context.socketFactory.createSocket() as SSLSocket
            socket.use {
                it.soTimeout = timeoutMs.coerceIn(100L, 15_000L).toInt()
                it.connect(InetSocketAddress(host, port), timeoutMs.coerceIn(100L, 15_000L).toInt())
                if (!isIpLiteral(host)) {
                    it.sslParameters = it.sslParameters.apply { serverNames = listOf(SNIHostName(host)) }
                }
                it.startHandshake()
                val session = it.session
                val leaf = session.peerCertificates.firstOrNull() as? X509Certificate
                    ?: return@withContext TlsCertificate(error = "no_certificate")
                val sans = leaf.subjectAlternativeNames?.mapNotNull { entry -> entry.getOrNull(1)?.toString() }
                    ?: emptyList()
                val notBefore = leaf.notBefore.time
                val notAfter = leaf.notAfter.time
                val now = System.currentTimeMillis()
                TlsCertificate(
                    subject = leaf.subjectX500Principal.name,
                    issuer = leaf.issuerX500Principal.name,
                    sans = sans,
                    notBefore = isoUtc(notBefore),
                    notAfter = isoUtc(notAfter),
                    version = leaf.version.toString(),
                    expired = now > notAfter,
                    daysLeft = (notAfter - now) / 86_400_000L,
                )
            }
        } catch (e: SocketTimeoutException) {
            TlsCertificate(error = "timeout")
        } catch (e: Exception) {
            TlsCertificate(error = e.message?.take(160) ?: (e::class.simpleName ?: "error"))
        }
    }

    private fun isIpLiteral(host: String): Boolean = host.contains(':') ||
        host.split('.').let { parts -> parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 } }

    private fun isoUtc(epochMillis: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }
        .format(Date(epochMillis))
}

actual fun localFilePathSize(path: String): Long? = try {
    val file = File(path)
    if (file.isFile) file.length() else null
} catch (_: Exception) {
    null
}

actual fun readLocalFilePath(path: String, maxBytes: Long): ByteArray? = try {
    val file = File(path)
    // Check the length before readBytes(): a 65 MB file must be refused without allocation.
    if (!file.isFile || file.length() > maxBytes) {
        null
    } else {
        val bytes = file.readBytes()
        if (bytes.size <= maxBytes) bytes else null
    }
} catch (_: Exception) {
    null
}
