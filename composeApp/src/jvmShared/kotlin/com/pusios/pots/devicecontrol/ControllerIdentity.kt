package com.pusios.pots.devicecontrol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.KeyPair
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.Base64

/**
 * The identity of one Pots installation as a device controller: a random installation id, an
 * ECDSA key pair, and the self-signed controller certificate agents trust.
 *
 * The private key never leaves this object's storage: provisioning blocks and installer manifests
 * carry only the public key and the certificate, and client certificates for mTLS are signed here.
 */
class ControllerIdentity(
    val installationId: String,
    val keyPair: KeyPair,
    val controllerCertificate: X509Certificate,
) {
    /** `cid` — the irreversible tag agents echo in mDNS TXT and every MCP result. */
    val controllerId: String = DeviceCrypto.sha256Hex(keyPair.public.encoded)

    val publicKeyBase64: String = DeviceCrypto.encodePublicKey(keyPair.public)

    /** The client certificate presented on mTLS connections; issued once per identity. */
    val clientCertificate: X509Certificate by lazy {
        DeviceCrypto.issueControllerClientCertificate(keyPair, controllerId, controllerCertificate)
    }

    /** Profile for the TLS client side: leaf certificate plus the CA the agent trusts. */
    fun clientKeyStore(): KeyStore = KeyStore.getInstance(KEYSTORE_TYPE).apply {
        load(null, null)
        setKeyEntry(
            KEY_ALIAS,
            keyPair.private,
            KEY_PASSWORD,
            arrayOf(clientCertificate, controllerCertificate),
        )
    }

    /** Signs a fresh provisioning block valid for [ttlSeconds] from [nowSeconds]. */
    fun issueProvisioning(
        nowSeconds: Long,
        ttlSeconds: Long = DeviceControlProtocol.PROVISIONING_TTL_SECONDS,
        nonce: String = DeviceCrypto.randomHex(16),
    ): DeviceProvisioning {
        val unsigned =
            DeviceProvisioning(
                installationId = installationId,
                controllerId = controllerId,
                controllerPublicKey = publicKeyBase64,
                controllerCertificate = DeviceCrypto.encodeCertificate(controllerCertificate),
                issuedAt = nowSeconds,
                expiresAt = nowSeconds + ttlSeconds,
                nonce = nonce,
            )
        val signature = DeviceCrypto.sign(keyPair.private, unsigned.signingInput().encodeToByteArray())
        return unsigned.copy(signature = Base64.getEncoder().encodeToString(signature))
    }

    /** Signs an installer manifest so the artifact hash cannot be swapped in transit. */
    fun signManifest(manifest: DeviceArtifactManifest): DeviceArtifactManifest {
        val signature = DeviceCrypto.sign(keyPair.private, manifest.signingInput().encodeToByteArray())
        return manifest.copy(signature = Base64.getEncoder().encodeToString(signature))
    }

    companion object {
        const val KEYSTORE_TYPE = "PKCS12"
        const val KEY_ALIAS = "controller"
        val KEY_PASSWORD = CharArray(0)

        fun create(): ControllerIdentity {
            val keyPair = DeviceCrypto.generateKeyPair()
            val controllerId = DeviceCrypto.sha256Hex(keyPair.public.encoded)
            val certificate = DeviceCrypto.selfSignedControllerCa(keyPair, controllerId)
            return ControllerIdentity(DeviceCrypto.randomHex(16), keyPair, certificate)
        }
    }
}

@Serializable
internal data class StoredControllerIdentity(
    @SerialName("installation_id") val installationId: String,
    @SerialName("private_key") val privateKey: String,
    val certificate: String,
)

/** Durable storage of the controller identity: JSON on disk, mode 0600, never exported. */
class ControllerIdentityStore(private val file: File) {
    fun loadOrCreate(): ControllerIdentity {
        if (!file.isFile) {
            val identity = ControllerIdentity.create()
            save(identity)
            return identity
        }
        val stored = DeviceControlJson.json.decodeFromString(StoredControllerIdentity.serializer(), file.readText())
        val certificate = DeviceCrypto.decodeCertificate(stored.certificate)
        return ControllerIdentity(
            installationId = stored.installationId,
            keyPair = KeyPair(certificate.publicKey, DeviceCrypto.decodePrivateKey(stored.privateKey)),
            controllerCertificate = certificate,
        )
    }

    fun save(identity: ControllerIdentity) {
        file.parentFile?.mkdirs()
        val stored =
            StoredControllerIdentity(
                installationId = identity.installationId,
                privateKey = DeviceCrypto.encodePrivateKey(identity.keyPair.private),
                certificate = DeviceCrypto.encodeCertificate(identity.controllerCertificate),
            )
        file.writeText(DeviceControlJson.json.encodeToString(StoredControllerIdentity.serializer(), stored))
        restrictPermissions(file)
    }

    private fun restrictPermissions(target: File) = restrictOwnerOnly(target)
}

/** Owner-only file mode (0600) for private key material; Windows gets best-effort ACLs. */
internal fun restrictOwnerOnly(target: File) {
    try {
        Files.setPosixFilePermissions(target.toPath(), PosixFilePermissions.fromString("rw-------"))
    } catch (_: UnsupportedOperationException) {
        // Windows: the file lives in the user profile directory; ACL tightening is a packaging task.
        target.setReadable(false, false)
        target.setReadable(true, true)
        target.setWritable(false, false)
        target.setWritable(true, true)
    }
}
