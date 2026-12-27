package com.pusios.pots.devicecontrol

import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsExchange
import com.sun.net.httpserver.HttpsParameters
import com.sun.net.httpserver.HttpsServer
import java.net.InetSocketAddress
import java.security.KeyPair
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.concurrent.Executors
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory

/**
 * The agent's own identity: a device id, a server key pair and a self-signed server certificate
 * whose SHA-256 fingerprint is the pin the controller checks.
 */
class AgentIdentity(
    val deviceId: String,
    val keyPair: KeyPair,
    val serverCertificate: X509Certificate,
) {
    val fingerprint: String = DeviceCrypto.fingerprint(serverCertificate)

    fun keyStore(): KeyStore = KeyStore.getInstance(ControllerIdentity.KEYSTORE_TYPE).apply {
        load(null, null)
        setKeyEntry("agent", keyPair.private, KEY_PASSWORD, arrayOf(serverCertificate))
    }

    companion object {
        val KEY_PASSWORD = CharArray(0)

        fun generate(): AgentIdentity {
            val keyPair = DeviceCrypto.generateKeyPair()
            val deviceId = DeviceCrypto.randomHex(16)
            return AgentIdentity(deviceId, keyPair, DeviceCrypto.selfSignedServerCertificate(keyPair, deviceId))
        }
    }
}

/**
 * The Pots Device Agent's MCP server: HTTPS on the LAN with mutual TLS.
 *
 * The trust anchor is the controller certificate from the provisioning block, so a client
 * certificate from any other Pots installation is rejected during the TLS handshake — before a
 * single byte of MCP reaches [DeviceMcpEndpoint]. TLS 1.3 only, client authentication required.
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

    /** Verifies the provisioning block and starts serving; a rejected block never opens a port. */
    fun start() {
        check(https == null) { "agent server already started" }
        DeviceProvisioningVerifier.verify(provisioning, clock())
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

/** Turns a downloaded installer's provisioning block into a running agent identity. */
object DeviceAgentProvisioning {
    class Provisioned(
        val identity: AgentIdentity,
        val announcement: DeviceAnnouncement,
        val provisioning: DeviceProvisioning,
    )

    fun provision(
        provisioning: DeviceProvisioning,
        os: DeviceOs,
        name: String,
        privilege: PrivilegeLevel,
        nowSeconds: Long,
        identity: AgentIdentity = AgentIdentity.generate(),
    ): Provisioned {
        DeviceProvisioningVerifier.verify(provisioning, nowSeconds)
        val announcement =
            DeviceAnnouncement(
                cid = provisioning.controllerId,
                did = identity.deviceId,
                fp = identity.fingerprint,
                os = os.wire,
                name = name,
                privilege = privilege.wire,
                agent = DEVICE_AGENT_VERSION,
                proto = DeviceControlProtocol.VERSION,
            )
        return Provisioned(identity, announcement, provisioning)
    }
}
