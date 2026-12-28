package com.pusios.pots.devicecontrol

import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.Date
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

/**
 * Keys, certificates and signatures for device control.
 *
 * Everything is ECDSA P-256 (`secp256r1`): the controller signs provisioning blocks and manifests
 * with it, the controller certificate is the X.509 trust anchor agents check client certificates
 * against, and every agent's server certificate is self-signed and pinned by SHA-256 fingerprint.
 * No key material is ever derived from a password — these keys are per-installation random.
 */
object DeviceCrypto {
    private const val CURVE = "secp256r1"
    private const val SIGNATURE = "SHA256withECDSA"
    private const val CERT_TYPE_X509 = "X.509"
    private const val DIGEST_BUFFER_BYTES = 64 * 1024

    private val random = SecureRandom()

    fun generateKeyPair(): KeyPair = KeyPairGenerator.getInstance("EC")
        .apply { initialize(ECGenParameterSpec(CURVE), random) }
        .generateKeyPair()

    fun randomBytes(byteCount: Int): ByteArray = ByteArray(byteCount).also { random.nextBytes(it) }

    fun randomHex(byteCount: Int = 16): String = toHex(randomBytes(byteCount))

    fun toHex(bytes: ByteArray): String = buildString(bytes.size * 2) {
        for (byte in bytes) {
            val value = byte.toInt() and 0xFF
            append("0123456789abcdef"[value ushr 4])
            append("0123456789abcdef"[value and 0x0F])
        }
    }

    fun fromHex(hex: String): ByteArray {
        require(hex.length % 2 == 0) { "hex string has an odd length" }
        return ByteArray(hex.length / 2) { index ->
            hex.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
    }

    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    fun sha256Hex(data: ByteArray): String = toHex(sha256(data))

    fun sha256Hex(text: String): String = sha256Hex(text.encodeToByteArray())

    /** Size and SHA-256 of a file digest. */
    class FileDigest(
        val size: Long,
        val sha256: String,
    )

    /** Streams [file] through SHA-256 in chunks: a 260 MB APK never has to fit in memory. */
    fun digestFile(file: File): FileDigest {
        val digest = MessageDigest.getInstance("SHA-256")
        var size = 0L
        file.inputStream().use { input ->
            val buffer = ByteArray(DIGEST_BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
                size += read
            }
        }
        return FileDigest(size, toHex(digest.digest()))
    }

    fun sign(
        privateKey: PrivateKey,
        data: ByteArray,
    ): ByteArray = Signature.getInstance(SIGNATURE).run {
        initSign(privateKey)
        update(data)
        sign()
    }

    fun verify(
        publicKey: PublicKey,
        data: ByteArray,
        signature: ByteArray,
    ): Boolean = try {
        Signature.getInstance(SIGNATURE).run {
            initVerify(publicKey)
            update(data)
            verify(signature)
        }
    } catch (_: Exception) {
        false
    }

    fun encodePublicKey(key: PublicKey): String = Base64.getEncoder().encodeToString(key.encoded)

    fun decodePublicKey(base64: String): PublicKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(base64)))

    fun encodePrivateKey(key: PrivateKey): String = Base64.getEncoder().encodeToString(key.encoded)

    fun decodePrivateKey(base64: String): PrivateKey = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64)))

    fun encodeCertificate(certificate: X509Certificate): String = Base64.getEncoder().encodeToString(certificate.encoded)

    fun decodeCertificate(base64: String): X509Certificate = CertificateFactory.getInstance(CERT_TYPE_X509)
        .generateCertificate(Base64.getDecoder().decode(base64).inputStream()) as X509Certificate

    /** SHA-256 of the DER certificate: the pin the controller checks during the TLS handshake. */
    fun fingerprint(certificate: X509Certificate): String = sha256Hex(certificate.encoded)

    /** Self-signed controller certificate: the trust anchor an agent checks client certificates against. */
    fun selfSignedControllerCa(
        keyPair: KeyPair,
        controllerId: String,
    ): X509Certificate = buildCertificate(
        issuer = controllerCommonName(controllerId),
        subject = controllerCommonName(controllerId),
        subjectPublicKey = keyPair.public,
        signerKey = keyPair.private,
    ) { builder ->
        builder.addExtension(Extension.basicConstraints, true, BasicConstraints(true))
        builder.addExtension(
            Extension.keyUsage,
            true,
            KeyUsage(KeyUsage.keyCertSign or KeyUsage.cRLSign or KeyUsage.digitalSignature),
        )
    }

    /** The client certificate a controller presents on every mTLS connection. */
    fun issueControllerClientCertificate(
        keyPair: KeyPair,
        controllerId: String,
        controllerCertificate: X509Certificate,
    ): X509Certificate = buildCertificate(
        issuer = controllerCommonName(controllerId),
        subject = "CN=pots-client-${controllerId.take(32)}",
        subjectPublicKey = keyPair.public,
        signerKey = keyPair.private,
    ) { builder ->
        builder.addExtension(Extension.basicConstraints, true, BasicConstraints(false))
        builder.addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.digitalSignature))
        builder.addExtension(Extension.extendedKeyUsage, true, ExtendedKeyUsage(KeyPurposeId.id_kp_clientAuth))
    }.also { certificate ->
        // The issuer must be the certificate the agent trusts; a fresh self-signed controller
        // certificate has the same subject and key, so the leaf validates against it.
        certificate.verify(controllerCertificate.publicKey)
    }

    /** RFC 5280 caps the common name at 64 characters; a controller id is a 64-char hex hash. */
    private fun controllerCommonName(controllerId: String): String = "CN=pots-controller-${controllerId.take(32)}"

    /** The server certificate an agent pins by fingerprint; self-signed with the device key. */
    fun selfSignedServerCertificate(
        keyPair: KeyPair,
        deviceId: String,
    ): X509Certificate = buildCertificate(
        issuer = "CN=pots-device-$deviceId",
        subject = "CN=pots-device-$deviceId",
        subjectPublicKey = keyPair.public,
        signerKey = keyPair.private,
    ) { builder ->
        builder.addExtension(Extension.basicConstraints, true, BasicConstraints(false))
        builder.addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.digitalSignature or KeyUsage.keyEncipherment))
        builder.addExtension(Extension.extendedKeyUsage, true, ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth))
    }

    private fun buildCertificate(
        issuer: String,
        subject: String,
        subjectPublicKey: PublicKey,
        signerKey: PrivateKey,
        configure: (JcaX509v3CertificateBuilder) -> Unit,
    ): X509Certificate {
        val now = System.currentTimeMillis()
        val builder =
            JcaX509v3CertificateBuilder(
                X500Name(issuer),
                BigInteger(1, randomBytes(16)),
                Date(now - TimeUnit.DAYS.toMillis(1)),
                Date(now + TimeUnit.DAYS.toMillis(3650)),
                X500Name(subject),
                subjectPublicKey,
            )
        configure(builder)
        val signer = JcaContentSignerBuilder(SIGNATURE).build(signerKey)
        return JcaX509CertificateConverter().getCertificate(builder.build(signer))
    }

    /**
     * Builds an SSL context from a key store and a trust manager factory. Used by both ends, so
     * the agent and the controller share one place where TLS is configured.
     */
    fun sslContext(
        keyStore: KeyStore?,
        keyPassword: CharArray,
        trustFactory: () -> javax.net.ssl.TrustManager,
    ): SSLContext {
        val keyManagers =
            keyStore?.let { store ->
                KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
                    init(store, keyPassword)
                }.keyManagers
            }
        return sslContextInstance().apply {
            init(keyManagers, arrayOf(trustFactory()), SecureRandom())
        }
    }

    /** `TLSv1.3` where the platform has it (JVM, Android 10+); older Android falls back to `TLS`. */
    private fun sslContextInstance(): SSLContext = try {
        SSLContext.getInstance("TLSv1.3")
    } catch (_: java.security.NoSuchAlgorithmException) {
        SSLContext.getInstance("TLS")
    }
}
