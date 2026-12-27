package com.pusios.pots.devicecontrol

import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsExchange
import com.sun.net.httpserver.HttpsParameters
import com.sun.net.httpserver.HttpsServer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.File
import java.net.InetAddress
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

/**
 * LAN-only surface for 3.26: the agent may bind to loopback or a private address and only serves
 * clients that arrive from one. The future relay uses outbound connections from the device, so
 * nothing here needs to change when the public path arrives.
 */
object DeviceLanGuard {
    fun isLanOrLoopback(address: InetAddress): Boolean {
        if (address.isLoopbackAddress || address.isSiteLocalAddress || address.isLinkLocalAddress) return true
        val bytes = address.address
        if (bytes.size == 16) {
            val first = bytes[0].toInt() and 0xFF
            if (first and 0xFE == 0xFC) return true // fc00::/7 unique local addresses
        }
        if (bytes.size == 4) {
            val first = bytes[0].toInt() and 0xFF
            val second = bytes[1].toInt() and 0xFF
            if (first == 100 && second in 64..127) return true // 100.64.0.0/10 carrier-grade NAT used as LAN
        }
        return false
    }

    fun isBindableHost(address: InetAddress): Boolean = address.isAnyLocalAddress || isLanOrLoopback(address)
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

    /**
     * Enrols the agent once, then keeps its identity across restarts.
     *
     * First run: the provisioning block is verified in full (signature, controller anchor, TTL) and
     * a fresh device key is generated and stored together with the accepted block. Later runs:
     * the stored identity is reloaded — same `did`, same key, same pinned `fp` — and only the
     * anchor (signature/key/certificate) is re-checked, not the 30-minute enrolment TTL.
     */
    fun enroll(
        store: AgentIdentityStore,
        provisioning: DeviceProvisioning,
        os: DeviceOs,
        name: String,
        privilege: PrivilegeLevel,
        nowSeconds: Long,
        identityFactory: () -> AgentIdentity = AgentIdentity::generate,
    ): Provisioned {
        val stored = store.load()
        if (stored != null) {
            DeviceProvisioningVerifier.verifyAnchor(stored.provisioning)
            val announcement =
                DeviceAnnouncement(
                    cid = stored.provisioning.controllerId,
                    did = stored.identity.deviceId,
                    fp = stored.identity.fingerprint,
                    os = stored.os,
                    name = stored.name,
                    privilege = stored.privilege,
                    agent = DEVICE_AGENT_VERSION,
                    proto = DeviceControlProtocol.VERSION,
                )
            return Provisioned(stored.identity, announcement, stored.provisioning)
        }
        val fresh = provision(provisioning, os, name, privilege, nowSeconds, identityFactory())
        store.save(fresh.identity, fresh.announcement, fresh.provisioning)
        return fresh
    }
}

/** What an enrolled agent keeps between restarts: its key, its certificate and its trust anchor. */
class EnrolledAgent(
    val identity: AgentIdentity,
    val announcement: DeviceAnnouncement,
    val provisioning: DeviceProvisioning,
) {
    val os: String get() = announcement.os

    val name: String get() = announcement.name

    val privilege: String get() = announcement.privilege
}

/**
 * Durable storage of an enrolled agent's identity and accepted provisioning block, mode 0600.
 * Losing this file is losing the device identity: the controller's pin would no longer match and
 * the device would have to be re-provisioned from the phone.
 */
class AgentIdentityStore(private val file: File) {
    @Serializable
    private data class StoredAgent(
        @SerialName("device_id") val deviceId: String,
        @SerialName("private_key") val privateKey: String,
        val certificate: String,
        val provisioning: DeviceProvisioning,
        val os: String,
        val name: String,
        val privilege: String,
    )

    fun exists(): Boolean = file.isFile

    fun load(): EnrolledAgent? {
        if (!file.isFile) return null
        val stored = DeviceControlJson.json.decodeFromString(StoredAgent.serializer(), file.readText())
        val certificate = DeviceCrypto.decodeCertificate(stored.certificate)
        val identity =
            AgentIdentity(
                deviceId = stored.deviceId,
                keyPair = KeyPair(certificate.publicKey, DeviceCrypto.decodePrivateKey(stored.privateKey)),
                serverCertificate = certificate,
            )
        val announcement =
            DeviceAnnouncement(
                cid = stored.provisioning.controllerId,
                did = identity.deviceId,
                fp = identity.fingerprint,
                os = stored.os,
                name = stored.name,
                privilege = stored.privilege,
                agent = DEVICE_AGENT_VERSION,
                proto = DeviceControlProtocol.VERSION,
            )
        return EnrolledAgent(identity, announcement, stored.provisioning)
    }

    fun save(
        identity: AgentIdentity,
        announcement: DeviceAnnouncement,
        provisioning: DeviceProvisioning,
    ) {
        file.parentFile?.mkdirs()
        val stored =
            StoredAgent(
                deviceId = identity.deviceId,
                privateKey = DeviceCrypto.encodePrivateKey(identity.keyPair.private),
                certificate = DeviceCrypto.encodeCertificate(identity.serverCertificate),
                provisioning = provisioning,
                os = announcement.os,
                name = announcement.name,
                privilege = announcement.privilege,
            )
        file.writeText(DeviceControlJson.json.encodeToString(StoredAgent.serializer(), stored))
        restrictOwnerOnly(file)
    }
}
