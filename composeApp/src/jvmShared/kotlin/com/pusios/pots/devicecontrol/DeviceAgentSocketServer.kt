package com.pusios.pots.devicecontrol

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyStore
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory

/**
 * The agent's mTLS MCP server over a raw `SSLServerSocket`.
 *
 * Android has no `com.sun.net.httpserver.HttpsServer`, so the Android agent runs this class around
 * the same [DeviceMcpEndpoint] the desktop server uses. The trust anchor is the controller
 * certificate from the provisioning block: a client certificate from any other Pots installation
 * is refused during the TLS handshake, before a single byte of MCP reaches the endpoint. TLS 1.3
 * only, client authentication required, `Connection: close` one request per connection.
 */
class DeviceAgentSocketServer(
    private val identity: AgentIdentity,
    private val provisioning: DeviceProvisioning,
    private val announcement: DeviceAnnouncement,
    private val tools: DeviceToolRegistry,
    private val audit: DeviceAuditLog = DeviceAuditLog(),
    private val host: String = "127.0.0.1",
    private val port: Int = DeviceControlProtocol.DEFAULT_PORT,
    private val clock: () -> Long = { System.currentTimeMillis() / 1000 },
    private val socketTimeoutMillis: Int = 10_000,
) {
    private val endpoint = DeviceMcpEndpoint(announcement, tools, audit, clock)
    private var serverSocket: SSLServerSocket? = null
    private var acceptor: Thread? = null
    private var workers: ExecutorService? = null

    @Volatile
    private var running = false

    val boundPort: Int get() = serverSocket?.localPort ?: port

    val url: String get() = "https://$host:$boundPort${DeviceControlProtocol.MCP_PATH}"

    /** Verifies the provisioning anchor and starts serving; a rejected block never opens a port. */
    fun start() {
        check(serverSocket == null) { "agent server already started" }
        DeviceProvisioningVerifier.verifyAnchor(provisioning)
        require(DeviceLanGuard.isBindableHost(InetAddress.getByName(host))) {
            "the agent must listen on a LAN or loopback address, not '$host'"
        }
        val controllerCertificate = DeviceCrypto.decodeCertificate(provisioning.controllerCertificate)
        val trustStore =
            KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null, null)
                setCertificateEntry("controller", controllerCertificate)
            }
        val trustManagers =
            TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
                .apply { init(trustStore) }
                .trustManagers
        val sslContext = DeviceCrypto.sslContext(identity.keyStore(), AgentIdentity.KEY_PASSWORD) { trustManagers.first() }
        val socket = sslContext.serverSocketFactory.createServerSocket() as SSLServerSocket
        socket.reuseAddress = true
        socket.needClientAuth = true
        socket.enabledProtocols = arrayOf("TLSv1.3")
        socket.bind(InetSocketAddress(host, port))
        serverSocket = socket
        running = true
        workers = Executors.newFixedThreadPool(DeviceControlProtocol.MAX_CONCURRENT_CALLS + 1)
        acceptor =
            Thread({ acceptLoop(socket) }, "pots-agent-accept").apply {
                isDaemon = true
                start()
            }
    }

    fun stop() {
        running = false
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptor?.join(1_000)
        acceptor = null
        workers?.shutdownNow()
        workers = null
    }

    private fun acceptLoop(server: SSLServerSocket) {
        while (running) {
            val client =
                try {
                    server.accept() as SSLSocket
                } catch (_: Exception) {
                    if (!running) break
                    continue
                }
            try {
                workers?.execute { serve(client) }
            } catch (_: Exception) {
                runCatching { client.close() }
            }
        }
    }

    private fun serve(socket: SSLSocket) {
        socket.use { client ->
            try {
                client.soTimeout = socketTimeoutMillis
                val remote = client.inetAddress
                if (remote != null && !DeviceLanGuard.isLanOrLoopback(remote)) {
                    writeResponse(client, DeviceHttpResponse(403, body = "LAN clients only"))
                    return
                }
                client.startHandshake()
                val request = readRequest(client) ?: return
                if (request.method == "") return
                if (request.path != DeviceControlProtocol.MCP_PATH) {
                    writeResponse(client, DeviceHttpResponse(404, body = "not found"))
                    return
                }
                val fingerprint =
                    try {
                        client.session.peerCertificates.firstOrNull()?.let { certificate ->
                            DeviceCrypto.sha256Hex(certificate.encoded)
                        }
                    } catch (_: Exception) {
                        null
                    }
                val response =
                    endpoint.handle(
                        DeviceHttpRequest(
                            method = request.method,
                            headers = request.headers,
                            body = request.body,
                            clientFingerprint = fingerprint,
                        ),
                    )
                writeResponse(client, response)
            } catch (_: Exception) {
                // Handshake refused (foreign client certificate, protocol mismatch) or the peer hung
                // up: nothing to send and nothing to log in the audit trail.
            }
        }
    }

    private class ParsedRequest(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val body: String,
    )

    private fun readRequest(socket: SSLSocket): ParsedRequest? {
        val input = BufferedInputStream(socket.inputStream)
        val requestLine = readLine(input, MAX_HEADER_BYTES) ?: return null
        val parts = requestLine.split(' ')
        if (parts.size < 2) return null
        val target = parts[1]
        val path = target.substringBefore('?')
        val headers = LinkedHashMap<String, String>()
        var headerBytes = requestLine.length
        while (true) {
            val line = readLine(input, MAX_HEADER_BYTES) ?: break
            if (line.isEmpty()) break
            headerBytes += line.length
            if (headerBytes > MAX_HEADER_BYTES) return null
            val colon = line.indexOf(':')
            if (colon > 0) {
                val key = line.substring(0, colon).trim().lowercase()
                val value = line.substring(colon + 1).trim()
                headers[key] = headers[key]?.let { "$it, $value" } ?: value
            }
        }
        val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
        val readLimit = minOf(contentLength.coerceAtLeast(0), DeviceControlProtocol.MAX_REQUEST_BYTES + 1)
        val bodyBytes = ByteArrayOutputStream(minOf(readLimit, 8192)).apply { readBody(input, this, readLimit) }
        return ParsedRequest(parts[0].uppercase(), path, headers, bodyBytes.toByteArray().decodeToString())
    }

    private fun readBody(
        input: InputStream,
        out: ByteArrayOutputStream,
        limit: Int,
    ) {
        val buffer = ByteArray(8192)
        var remaining = limit
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size, remaining))
            if (read < 0) break
            out.write(buffer, 0, read)
            remaining -= read
        }
    }

    private fun readLine(
        input: InputStream,
        limit: Int,
    ): String? {
        val out = ByteArrayOutputStream()
        while (true) {
            val next = input.read()
            if (next < 0) return if (out.size() == 0) null else out.toByteArray().decodeToString()
            if (next == '\n'.code) return out.toByteArray().decodeToString().trimEnd('\r')
            if (out.size() >= limit) return null
            out.write(next)
        }
    }

    private fun writeResponse(socket: Socket, response: DeviceHttpResponse) {
        val bytes = response.body.encodeToByteArray()
        val out = socket.getOutputStream()
        val head = StringBuilder()
        head.append("HTTP/1.1 ").append(response.status).append(' ').append(reason(response.status)).append("\r\n")
        response.headers.forEach { (key, value) -> head.append(key).append(": ").append(value).append("\r\n") }
        if (response.status == 405) head.append("Allow: POST\r\n")
        head.append("Content-Length: ").append(bytes.size).append("\r\n")
        head.append("Connection: close\r\n\r\n")
        out.write(head.toString().encodeToByteArray())
        if (bytes.isNotEmpty()) out.write(bytes)
        out.flush()
    }

    private fun reason(status: Int): String = when (status) {
        200 -> "OK"
        202 -> "Accepted"
        400 -> "Bad Request"
        403 -> "Forbidden"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        413 -> "Payload Too Large"
        429 -> "Too Many Requests"
        500 -> "Internal Server Error"
        else -> "Status"
    }

    companion object {
        private const val MAX_HEADER_BYTES = 16_384
    }
}
