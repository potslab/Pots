package com.pusios.pots.devicecontrol

import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsExchange
import com.sun.net.httpserver.HttpsParameters
import com.sun.net.httpserver.HttpsServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.KeyStore
import java.util.concurrent.Executors
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory

/**
 * The Pots Device Agent's MCP server: HTTPS on the LAN with mutual TLS.
 *
 * The trust anchor is the controller certificate from the provisioning block, so a client
 * certificate from any other Pots installation is rejected during the TLS handshake — before a
 * single byte of MCP reaches [DeviceMcpEndpoint]. TLS 1.3 only, client authentication required.
 *
 * Desktop uses the JDK's `com.sun.net.httpserver.HttpsServer`; Android has no such class and runs
 * [DeviceAgentSocketServer] around the same endpoint instead.
 */
class DeviceAgentServer(
    private val identity: AgentIdentity,
    private val provisioning: DeviceProvisioning,
    private val announcement: DeviceAnnouncement,
    private val tools: DeviceToolRegistry,
    private val audit: DeviceAuditLog = DeviceAuditLog(),
    private val host: String = "127.0.0.1",
    private val port: Int = DeviceControlProtocol.DEFAULT_PORT,
    private val clock: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    private var https: HttpsServer? = null
    private val endpoint = DeviceMcpEndpoint(announcement, tools, audit, clock)

    val boundPort: Int get() = https?.address?.port ?: port

    val url: String get() = "https://$host:$boundPort${DeviceControlProtocol.MCP_PATH}"

    /** Verifies the provisioning anchor and starts serving; a rejected block never opens a port. */
    fun start() {
        check(https == null) { "agent server already started" }
        // Anchor only: the provisioning TTL governs installer acceptance at enrolment, not every
        // later start. Re-checking `expires_at` here stopped a healthy agent 30 minutes after
        // install.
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
        val sslContext: SSLContext =
            DeviceCrypto.sslContext(identity.keyStore(), AgentIdentity.KEY_PASSWORD) { trustManagers.first() }

        val server = HttpsServer.create(InetSocketAddress(host, port), 0)
        server.httpsConfigurator =
            object : HttpsConfigurator(sslContext) {
                override fun configure(params: HttpsParameters) {
                    val sslParameters = sslContext.defaultSSLParameters
                    sslParameters.needClientAuth = true
                    sslParameters.protocols = arrayOf("TLSv1.3")
                    params.setSSLParameters(sslParameters)
                }
            }
        server.createContext(DeviceControlProtocol.MCP_PATH) { exchange -> handle(exchange as HttpsExchange) }
        server.executor = Executors.newFixedThreadPool(4)
        server.start()
        https = server
    }

    fun stop() {
        https?.stop(0)
        https = null
    }

    private fun handle(exchange: HttpsExchange) {
        try {
            val remote = exchange.remoteAddress?.address
            if (remote != null && !DeviceLanGuard.isLanOrLoopback(remote)) {
                // 3.26 is LAN-only: a request from a public address is refused before any MCP
                // work, even if the port were somehow reachable.
                exchange.sendResponseHeaders(403, -1)
                return
            }
            val body =
                exchange.requestBody.use { stream ->
                    stream.readNBytes(DeviceControlProtocol.MAX_REQUEST_BYTES + 1).decodeToString()
                }
            val headers =
                exchange.requestHeaders.entries.associate { (key, values) ->
                    key.lowercase() to values.joinToString(", ")
                }
            val clientFingerprint =
                try {
                    exchange.sslSession.peerCertificates.firstOrNull()?.let { cert ->
                        DeviceCrypto.sha256Hex(cert.encoded)
                    }
                } catch (_: Exception) {
                    null
                }
            val request = DeviceHttpRequest(exchange.requestMethod, headers, body, clientFingerprint)
            val response = endpoint.handle(request)
            val bytes = response.body.encodeToByteArray()
            response.headers.forEach { (key, value) -> exchange.responseHeaders.add(key, value) }
            if (response.status == 405) exchange.responseHeaders.add("Allow", "POST")
            exchange.sendResponseHeaders(response.status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            if (bytes.isNotEmpty()) exchange.responseBody.use { it.write(bytes) }
        } catch (e: Exception) {
            val message = (e.message ?: "internal error").encodeToByteArray()
            try {
                exchange.sendResponseHeaders(500, message.size.toLong())
                exchange.responseBody.use { it.write(message) }
            } catch (_: Exception) {
                // Headers already sent: nothing left to say.
            }
        } finally {
            exchange.close()
        }
    }

    companion object {
        private val AGENT_KEY_PASSWORD = CharArray(0)
    }
}
