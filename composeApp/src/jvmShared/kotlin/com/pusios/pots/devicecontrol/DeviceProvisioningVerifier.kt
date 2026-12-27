package com.pusios.pots.devicecontrol

import java.security.PublicKey
import java.util.Base64

/** A provisioning block or installer manifest that must not be trusted. */
class ProvisioningRejected(message: String) : Exception(message)

/**
 * The agent-side gate: a provisioning block is accepted only when it was signed by the controller
 * key it names, names its own key and certificate consistently, and has not expired.
 */
object DeviceProvisioningVerifier {
    /** Allowed clock skew for a provisioning block whose `issued_at` lies slightly ahead of us. */
    private const val FUTURE_SKEW_SECONDS = 300L

    fun verify(
        provisioning: DeviceProvisioning,
        nowSeconds: Long,
    ): PublicKey = verifyCommon(provisioning, nowSeconds, checkTimes = true)

    /**
     * The gate for an installation that was already enrolled: the block's signature, controller
     * key, certificate and nonce must still hold, but its `expires_at` no longer applies — the TTL
     * only governs when an installer may be accepted for the first time. Re-checking it on every
     * agent start killed a working agent 30 minutes after install.
     */
    fun verifyAnchor(provisioning: DeviceProvisioning): PublicKey = verifyCommon(provisioning, 0L, checkTimes = false)

    private fun verifyCommon(
        provisioning: DeviceProvisioning,
        nowSeconds: Long,
        checkTimes: Boolean,
    ): PublicKey {
        if (provisioning.version != DeviceControlProtocol.PROVISIONING_VERSION) {
            throw ProvisioningRejected("unsupported provisioning version ${provisioning.version}")
        }
        if (checkTimes) {
            if (provisioning.expiresAt < nowSeconds) {
                throw ProvisioningRejected("provisioning expired at ${provisioning.expiresAt}")
            }
            if (provisioning.issuedAt > nowSeconds + FUTURE_SKEW_SECONDS) {
                throw ProvisioningRejected("provisioning is issued in the future")
            }
        }
        if (provisioning.nonce.isBlank()) {
            throw ProvisioningRejected("provisioning carries no nonce")
        }
        val publicKey =
            try {
                DeviceCrypto.decodePublicKey(provisioning.controllerPublicKey)
            } catch (e: Exception) {
                throw ProvisioningRejected("controller key is unreadable: ${e.message}")
            }
        if (DeviceCrypto.sha256Hex(publicKey.encoded) != provisioning.controllerId) {
            throw ProvisioningRejected("controller id does not match the controller key")
        }
        val certificate =
            try {
                DeviceCrypto.decodeCertificate(provisioning.controllerCertificate)
            } catch (e: Exception) {
                throw ProvisioningRejected("controller certificate is unreadable: ${e.message}")
            }
        if (!certificate.publicKey.encoded.contentEquals(publicKey.encoded)) {
            throw ProvisioningRejected("controller certificate does not belong to the controller key")
        }
        val signature =
            try {
                Base64.getDecoder().decode(provisioning.signature)
            } catch (e: Exception) {
                throw ProvisioningRejected("signature is not base64")
            }
        if (!DeviceCrypto.verify(publicKey, provisioning.signingInput().encodeToByteArray(), signature)) {
            throw ProvisioningRejected("provisioning signature does not verify")
        }
        return publicKey
    }
}

/** The controller-side gate for a downloaded installer: manifest signature plus artifact hash. */
object DeviceManifestVerifier {
    fun verify(
        manifest: DeviceArtifactManifest,
        artifact: ByteArray,
        nowSeconds: Long,
    ): DeviceProvisioning {
        val publicKey = DeviceProvisioningVerifier.verify(manifest.provisioning, nowSeconds)
        val signature =
            try {
                Base64.getDecoder().decode(manifest.signature)
            } catch (e: Exception) {
                throw ProvisioningRejected("manifest signature is not base64")
            }
        if (!DeviceCrypto.verify(publicKey, manifest.signingInput().encodeToByteArray(), signature)) {
            throw ProvisioningRejected("manifest signature does not verify")
        }
        if (artifact.size.toLong() != manifest.size) {
            throw ProvisioningRejected("artifact size ${artifact.size} does not match the manifest (${manifest.size})")
        }
        if (DeviceCrypto.sha256Hex(artifact) != manifest.sha256) {
            throw ProvisioningRejected("artifact hash does not match the manifest")
        }
        return manifest.provisioning
    }
}
