// The identity model of device control: provisioning blocks are signed by the controller key,
// expire, and cannot be crafted by another Pots installation; the controller identity survives a
// round trip through its 0600 store.

package com.pusios.pots.devicecontrol

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class DeviceProvisioningTest {

    private val now = 1_800_000_000L

    @Test
    fun `a fresh provisioning block verifies against the controller key it names`() {
        val controller = ControllerIdentity.create()
        val provisioning = controller.issueProvisioning(nowSeconds = now)

        val publicKey = DeviceProvisioningVerifier.verify(provisioning, now)

        assertEquals(controller.controllerId, provisioning.controllerId)
        assertEquals(DeviceCrypto.sha256Hex(publicKey.encoded), provisioning.controllerId)
        assertEquals(true, provisioning.expiresAt > now)
    }

    @Test
    fun `another installation's controller id is detected and rejected`() {
        val controller = ControllerIdentity.create()
        val foreign = ControllerIdentity.create()
        val provisioning = controller.issueProvisioning(nowSeconds = now)

        val tampered = provisioning.copy(controllerId = foreign.controllerId)
        val failure = assertFailsWith<ProvisioningRejected> { DeviceProvisioningVerifier.verify(tampered, now) }
        assertTrue(failure.message!!.contains("does not match the controller key"), failure.message)
    }

    @Test
    fun `any change after signing breaks the signature`() {
        val controller = ControllerIdentity.create()
        val provisioning = controller.issueProvisioning(nowSeconds = now)

        val tampered = provisioning.copy(expiresAt = provisioning.expiresAt + 86_400)
        val failure = assertFailsWith<ProvisioningRejected> { DeviceProvisioningVerifier.verify(tampered, now) }
        assertTrue(failure.message!!.contains("signature does not verify"), failure.message)
    }

    @Test
    fun `an expired provisioning block is rejected`() {
        val controller = ControllerIdentity.create()
        val provisioning = controller.issueProvisioning(nowSeconds = now, ttlSeconds = 60)

        val failure = assertFailsWith<ProvisioningRejected> { DeviceProvisioningVerifier.verify(provisioning, now + 61) }
        assertTrue(failure.message!!.contains("expired"), failure.message)
        DeviceProvisioningVerifier.verify(provisioning, now + 59)
    }

    @Test
    fun `a provisioning block issued in the future is rejected`() {
        val controller = ControllerIdentity.create()
        val provisioning = controller.issueProvisioning(nowSeconds = now + 3_600)

        val failure = assertFailsWith<ProvisioningRejected> { DeviceProvisioningVerifier.verify(provisioning, now) }
        assertTrue(failure.message!!.contains("future"), failure.message)
    }

    @Test
    fun `a certificate that is not the controller's key is rejected`() {
        val controller = ControllerIdentity.create()
        val foreign = ControllerIdentity.create()
        val provisioning =
            controller.issueProvisioning(nowSeconds = now).copy(
                controllerCertificate = DeviceCrypto.encodeCertificate(foreign.controllerCertificate),
            )

        val failure = assertFailsWith<ProvisioningRejected> { DeviceProvisioningVerifier.verify(provisioning, now) }
        assertTrue(failure.message!!.contains("certificate does not belong"), failure.message)
    }

    @Test
    fun `two installations get different controller ids and keys`() {
        val a = ControllerIdentity.create()
        val b = ControllerIdentity.create()
        assertNotEquals(a.controllerId, b.controllerId)
        assertNotEquals(a.installationId, b.installationId)
        assertNotEquals(a.publicKeyBase64, b.publicKeyBase64)
    }

    @Test
    fun `the controller identity is stored once with owner-only permissions and reloads intact`() {
        val directory = Files.createTempDirectory("pots-controller-identity").toFile()
        try {
            val file = File(directory, "controller-identity.json")
            val store = ControllerIdentityStore(file)

            val first = store.loadOrCreate()
            val second = store.loadOrCreate()

            assertEquals(first.controllerId, second.controllerId)
            assertEquals(first.installationId, second.installationId)
            assertTrue(file.isFile)
            try {
                assertEquals(
                    "rw-------",
                    PosixFilePermissions.toString(Files.getPosixFilePermissions(file.toPath())),
                    "the private key file must not be group/world readable",
                )
            } catch (_: UnsupportedOperationException) {
                // Non-POSIX file system: the Windows ACL branch is exercised at packaging time.
            }
            // The reloaded identity can still issue provisioning blocks that verify.
            val provisioning = second.issueProvisioning(nowSeconds = now)
            DeviceProvisioningVerifier.verify(provisioning, now)
            assertEquals(first.controllerId, provisioning.controllerId)
        } finally {
            directory.deleteRecursively()
        }
    }
}
