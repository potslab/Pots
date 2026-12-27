package com.pusios.pots.devicecontrol

import com.pusios.pots.mcp.McpHttpResponse
import com.pusios.pots.mcp.McpTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.URL
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.X509TrustManager

/** A TLS-level refusal: wrong pin, rejected client certificate, or no connection at all. */
class DeviceTlsException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * The controller's trust decision for a device: the leaf certificate's SHA-256 fingerprint must
 * equal the expected pin. With [expectedFingerprint] `null` the manager accepts the certificate
 * and reports the fingerprint through [onSeen] — that is discovery mode, where the pin is taken
 * from the mDNS TXT record and compared afterwards.
 */
class PinnedCertificateTrustManager(
    private val expectedFingerprint: String?,
    private val onSeen: (String) -> Unit = {},
) : X509TrustManager {
    override fun checkServerTrusted(
        chain: Array<out X509Certificate>?,
        authType: String?,
    ) {
        val leaf = chain?.firstOrNull() ?: throw CertificateException("server presented no certificate")
        leaf.checkValidity()
        val fingerprint = DeviceCrypto.fingerprint(leaf)
        onSeen(fingerprint)
        if (expectedFingerprint != null && fingerprint != expectedFingerprint) {
            throw CertificateException("server certificate fingerprint $fingerprint does not match pin $expectedFingerprint")
        }
    }

    override fun checkClientTrusted(
        chain: Array<out X509Certificate>?,
        authType: String?,
    ): Unit = throw CertificateException("this trust manager only checks servers")

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

/**
 * Streamable HTTP transport for LAN agents: TLS 1.3 with the controller's client certificate and
 * the device certificate pinned by fingerprint. The pin replaces hostname checking — a LAN agent
 * has no public name and its self-signed certificate only proves what the pin says.
 *
 * [seenFingerprint] is the fingerprint the server actually presented, which discovery compares
 * against the announced one; a mismatch fails the handshake before any request body is sent.
 */
class PinnedMtlsTransport(
    private val controller: ControllerIdentity,
    private val expectedFingerprint: String?,
    private val timeoutMillis: Int = 10_000,
) : McpTransport {

    var seenFingerprint: String? = null
        private set

    private val sslContext: SSLContext by lazy {
        DeviceCrypto.sslContext(controller.clientKeyStore(), ControllerIdentity.KEY_PASSWORD) {
            PinnedCertificateTrustManager(expectedFingerprint) { seenFingerprint = it }
        }
    }

    override suspend fun post(
        url: String,
        headers: List<Pair<String, String>>,
        body: String,
    ): McpHttpResponse = withContext(Dispatchers.IO) {
        val connection =
            try {
                URL(url).openConnection() as HttpsURLConnection
            } catch (e: IOException) {
                throw DeviceTlsException("cannot open $url: ${e.message}", e)
            }
        try {
            connection.sslSocketFactory = sslContext.socketFactory
            // The certificate identity is the pin; the host is an IP literal from mDNS or a scan.
            connection.hostnameVerifier = HostnameVerifier { _, _ -> true }
            connection.connectTimeout = timeoutMillis
            connection.readTimeout = timeoutMillis
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Connection", "close")
            headers.forEach { (key, value) -> connection.setRequestProperty(key, value) }
            val bytes = body.encodeToByteArray()
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val responseBody = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val responseHeaders =
                connection.headerFields.entries
                    .filter { it.key != null }
                    .associate { entry -> entry.key.lowercase() to entry.value.joinToString(", ") }
            McpHttpResponse(status, responseHeaders, responseBody)
        } catch (e: SSLException) {
            throw DeviceTlsException("TLS handshake refused: ${e.message}", e)
        } catch (e: IOException) {
            throw DeviceTlsException("connection to $url failed: ${e.message}", e)
        } finally {
            connection.disconnect()
        }
    }

    override fun close() = Unit
}
