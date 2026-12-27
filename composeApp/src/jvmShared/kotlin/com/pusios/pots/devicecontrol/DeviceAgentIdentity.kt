package com.pusios.pots.devicecontrol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.File
import java.net.InetAddress
import java.security.KeyPair
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.Base64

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
     * Any incoming block other than the already-accepted one is verified in full (signature,
     * controller anchor, TTL), even when an identity is already stored: an expired or forged link
     * must fail loudly instead of reporting success and silently keeping the old controller.
     *
     * - First run: a fresh device key is generated and stored with the accepted block.
     * - Same controller again (re-opened link, restart with the stored block): the stored identity
     *   is kept — same `did`, same key, same pinned `fp` — and only the anchor is re-checked, not
     *   the 30-minute enrolment TTL (re-checking it used to stop a healthy agent 30 minutes after
     *   install and lose its pin on every restart).
     * - Another controller (lost phone, Pots reinstalled): the device re-enrols with a new identity
     *   bound to the new provisioning block, replacing the old one, as the identity spec requires.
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
        // Reloading the very block that was already accepted (agent restart): the enrolment TTL
        // does not apply again, the anchor still has to hold.
        if (stored != null && stored.provisioning == provisioning) return reload(stored)
        // Anything else is a new block — first enrolment, a re-opened link, or a link from another
        // controller — and is verified in full (signature, controller anchor, TTL) before it may
        // change anything on the device.
        DeviceProvisioningVerifier.verify(provisioning, nowSeconds)
        if (stored != null && stored.provisioning.controllerId == provisioning.controllerId) {
            return reload(stored)
        }
        val fresh = provision(provisioning, os, name, privilege, nowSeconds, identityFactory())
        store.save(fresh.identity, fresh.announcement, fresh.provisioning)
        return fresh
    }

    private fun reload(stored: EnrolledAgent): Provisioned {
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
 * The enrolment fields a *running* agent is bound to: its TLS key pair (`did`/`fp`) and the
 * controller whose certificate it trusts (`provisioning`). A re-enrolment that changes any of
 * them cannot be served by the already-started socket server — the listening certificate, the
 * pinned trust anchor and the mDNS announcement all belong to the old identity.
 */
data class AgentServingKey(
    val deviceId: String,
    val fingerprint: String,
    val provisioning: DeviceProvisioning,
)

val EnrolledAgent.servingKey: AgentServingKey
    get() = AgentServingKey(identity.deviceId, identity.fingerprint, provisioning)

val DeviceAgentProvisioning.Provisioned.servingKey: AgentServingKey
    get() = AgentServingKey(identity.deviceId, identity.fingerprint, provisioning)

/**
 * Decides whether the agent service must tear down what it serves for [served] and build it
 * again for [stored] (the enrolment currently on disk). `null` [stored] means "nothing to
 * serve" (the caller stops the service); the first start for an identity is a restart by
 * definition, and a repeat start with the same identity keeps the running server.
 */
fun agentServingNeedsRestart(
    served: AgentServingKey?,
    stored: AgentServingKey?,
): Boolean {
    if (stored == null) return false
    if (served == null) return true
    return served != stored
}

/**
 * Seals the agent's private key before it reaches persistent storage.
 *
 * Desktop uses the 0600 file mode; Android has no POSIX modes for app data and instead wraps the
 * key with an Android Keystore AES key, passed in as this codec. A sealed value carries the
 * prefix [SEALED_PREFIX] so a store written before the codec existed still loads.
 */
interface DeviceSecretBox {
    fun seal(plaintext: String): String

    fun open(sealed: String): String

    companion object {
        const val SEALED_PREFIX = "sealed:v1:"
    }
}

/**
 * Durable storage of an enrolled agent's identity and accepted provisioning block, mode 0600.
 * Losing this file is losing the device identity: the controller's pin would no longer match and
 * the device would have to be re-provisioned from the phone.
 */
class AgentIdentityStore(
    private val file: File,
    private val secretBox: DeviceSecretBox? = null,
) {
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
                keyPair = KeyPair(certificate.publicKey, DeviceCrypto.decodePrivateKey(unsealPrivateKey(stored.privateKey))),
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
                privateKey = sealPrivateKey(DeviceCrypto.encodePrivateKey(identity.keyPair.private)),
                certificate = DeviceCrypto.encodeCertificate(identity.serverCertificate),
                provisioning = provisioning,
                os = announcement.os,
                name = announcement.name,
                privilege = announcement.privilege,
            )
        file.writeText(DeviceControlJson.json.encodeToString(StoredAgent.serializer(), stored))
        restrictOwnerOnly(file)
    }

    private fun sealPrivateKey(base64Key: String): String = secretBox?.let { box -> DeviceSecretBox.SEALED_PREFIX + box.seal(base64Key) } ?: base64Key

    private fun unsealPrivateKey(stored: String): String {
        if (!stored.startsWith(DeviceSecretBox.SEALED_PREFIX)) return stored
        val box = secretBox ?: throw IllegalStateException("agent identity is sealed but no secret box is configured")
        return box.open(stored.removePrefix(DeviceSecretBox.SEALED_PREFIX))
    }
}

/** Base64 helpers the sealed-codec implementations share. */
object DeviceSecretEncoding {
    fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    fun unb64(text: String): ByteArray = Base64.getDecoder().decode(text)
}
