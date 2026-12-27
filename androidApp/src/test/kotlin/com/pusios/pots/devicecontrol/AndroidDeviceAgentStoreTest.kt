// Android agent identity storage: the private key is sealed with a codec before it reaches the
// file (on a device an Android Keystore AES-GCM key), enrolment keeps did/fp across restarts after
// the provisioning TTL, and an unsealed/foreign-sealed file fails loudly instead of half-loading.

package com.pusios.pots.devicecontrol

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AndroidDeviceAgentStoreTest {
    private val now = 1_800_000_000L
    private val controller = ControllerIdentity.create()
    private val dir: File = Files.createTempDirectory("pots-android-agent").toFile()

    @AfterTest
    fun tearDown() {
        dir.deleteRecursively()
    }

    /** Stand-in for the Android Keystore box: reversible, wrong-key-open fails, output not plaintext. */
    private class FakeBox(private val key: Byte = 0x5A) : DeviceSecretBox {
        override fun seal(plaintext: String): String {
            val bytes = plaintext.encodeToByteArray().map { (it.toInt() xor key.toInt()).toByte() }.toByteArray()
            return DeviceSecretEncoding.b64(bytes)
        }

        override fun open(sealed: String): String {
            val bytes = DeviceSecretEncoding.unb64(sealed).map { (it.toInt() xor key.toInt()).toByte() }.toByteArray()
            val text = bytes.decodeToString()
            // A wrong-key unwrap produces mojibake; the PKCS8 base64 alphabet check catches it.
            if (!text.matches(Regex("[A-Za-z0-9+/=]+"))) throw IllegalArgumentException("wrong sealing key")
            return text
        }
    }

    @Test
    fun `the stored private key is sealed and reloads to the same identity`() {
        val file = File(dir, "agent-identity.json")
        val box = FakeBox()
        val store = AgentIdentityStore(file, box)
        val enrolled =
            DeviceAgentProvisioning.enroll(
                store = store,
                provisioning = controller.issueProvisioning(nowSeconds = now, ttlSeconds = 60),
                os = DeviceOs.Android,
                name = "Pixel 9",
                privilege = PrivilegeLevel.User,
                nowSeconds = now,
            )

        val text = file.readText()
        assertTrue(text.contains(DeviceSecretBox.SEALED_PREFIX), "the private key must carry the sealed prefix")
        val rawPrivateKey = DeviceCrypto.encodePrivateKey(enrolled.identity.keyPair.private)
        assertFalse(text.contains(rawPrivateKey), "the raw private key must never appear in the stored file")
        assertFalse(text.contains("device-agent"), "no unrelated path leaks into the stored identity")

        val reloaded = assertNotNull(store.load())
        assertEquals(enrolled.identity.deviceId, reloaded.identity.deviceId)
        assertEquals(enrolled.identity.fingerprint, reloaded.identity.fingerprint)
        assertEquals(controller.controllerId, reloaded.provisioning.controllerId)
        assertEquals("Pixel 9", reloaded.name)
        assertEquals("android", reloaded.os)
    }

    @Test
    fun `a sealed identity cannot be loaded without a box or with the wrong key`() {
        val file = File(dir, "agent-identity.json")
        AgentIdentityStore(file, FakeBox(0x5A)).let { store ->
            DeviceAgentProvisioning.enroll(
                store = store,
                provisioning = controller.issueProvisioning(nowSeconds = now, ttlSeconds = 60),
                os = DeviceOs.Android,
                name = "Pixel 9",
                privilege = PrivilegeLevel.User,
                nowSeconds = now,
            )
        }
        assertFailsWith<IllegalStateException> { AgentIdentityStore(file, null).load() }
        assertFailsWith<Exception> { AgentIdentityStore(file, FakeBox(0x33)).load() }
    }

    @Test
    fun `an expired provisioning block is refused on first enrolment and enrols nothing`() {
        val file = File(dir, "agent-identity.json")
        val store = AgentIdentityStore(file, FakeBox())
        val expired = controller.issueProvisioning(nowSeconds = now - 3_600, ttlSeconds = 60)
        assertFailsWith<ProvisioningRejected> {
            DeviceAgentProvisioning.enroll(
                store = store,
                provisioning = expired,
                os = DeviceOs.Android,
                name = "Pixel 9",
                privilege = PrivilegeLevel.User,
                nowSeconds = now,
            )
        }
        assertFalse(file.isFile, "a rejected provisioning must not create an identity file")
        assertNull(store.load())
    }

    @Test
    fun `a restart after the provisioning ttl keeps the same did and fingerprint`() {
        val file = File(dir, "agent-identity.json")
        val store = AgentIdentityStore(file, FakeBox())
        val first =
            DeviceAgentProvisioning.enroll(
                store = store,
                provisioning = controller.issueProvisioning(nowSeconds = now, ttlSeconds = 60),
                os = DeviceOs.Android,
                name = "Pixel 9",
                privilege = PrivilegeLevel.User,
                nowSeconds = now,
            )
        val afterTtl = now + 30 * 24 * 3600L
        val restarted =
            DeviceAgentProvisioning.enroll(
                store = store,
                provisioning = controller.issueProvisioning(nowSeconds = afterTtl, ttlSeconds = 60),
                os = DeviceOs.Android,
                name = "Pixel 9",
                privilege = PrivilegeLevel.User,
                nowSeconds = afterTtl,
            )
        assertEquals(first.identity.deviceId, restarted.identity.deviceId)
        assertEquals(first.identity.fingerprint, restarted.identity.fingerprint)
        assertEquals(controller.controllerId, restarted.provisioning.controllerId)
    }

    private fun enrolFirst(store: AgentIdentityStore) = DeviceAgentProvisioning.enroll(
        store = store,
        provisioning = controller.issueProvisioning(nowSeconds = now, ttlSeconds = 60),
        os = DeviceOs.Android,
        name = "Pixel 9",
        privilege = PrivilegeLevel.User,
        nowSeconds = now,
    )

    @Test
    fun `an expired provisioning from another controller leaves the enrolled identity untouched`() {
        val store = AgentIdentityStore(File(dir, "agent-identity.json"), FakeBox())
        val first = enrolFirst(store)
        val other = ControllerIdentity.create()
        val expired = other.issueProvisioning(nowSeconds = now - 3_600, ttlSeconds = 60)
        assertFailsWith<ProvisioningRejected> {
            DeviceAgentProvisioning.enroll(
                store = store,
                provisioning = expired,
                os = DeviceOs.Android,
                name = "Pixel 9",
                privilege = PrivilegeLevel.User,
                nowSeconds = now,
            )
        }
        val reloaded = assertNotNull(store.load())
        assertEquals(first.identity.deviceId, reloaded.identity.deviceId)
        assertEquals(first.identity.fingerprint, reloaded.identity.fingerprint)
        assertEquals(controller.controllerId, reloaded.provisioning.controllerId)
    }

    @Test
    fun `an expired new provisioning from the same controller is refused and keeps the identity`() {
        val store = AgentIdentityStore(File(dir, "agent-identity.json"), FakeBox())
        val first = enrolFirst(store)
        val staleLink = controller.issueProvisioning(nowSeconds = now - 3_600, ttlSeconds = 60)
        assertFailsWith<ProvisioningRejected> {
            DeviceAgentProvisioning.enroll(
                store = store,
                provisioning = staleLink,
                os = DeviceOs.Android,
                name = "Pixel 9",
                privilege = PrivilegeLevel.User,
                nowSeconds = now,
            )
        }
        val reloaded = assertNotNull(store.load())
        assertEquals(first.identity.deviceId, reloaded.identity.deviceId)
        assertEquals(first.identity.fingerprint, reloaded.identity.fingerprint)
        assertEquals(controller.controllerId, reloaded.provisioning.controllerId)
    }

    @Test
    fun `a forged provisioning from another controller is refused and changes nothing`() {
        val store = AgentIdentityStore(File(dir, "agent-identity.json"), FakeBox())
        val first = enrolFirst(store)
        val other = ControllerIdentity.create()
        val forged = other.issueProvisioning(nowSeconds = now, ttlSeconds = 60).copy(nonce = "other-nonce")
        assertFailsWith<ProvisioningRejected> {
            DeviceAgentProvisioning.enroll(
                store = store,
                provisioning = forged,
                os = DeviceOs.Android,
                name = "Pixel 9",
                privilege = PrivilegeLevel.User,
                nowSeconds = now,
            )
        }
        val reloaded = assertNotNull(store.load())
        assertEquals(first.identity.deviceId, reloaded.identity.deviceId)
        assertEquals(first.identity.fingerprint, reloaded.identity.fingerprint)
        assertEquals(controller.controllerId, reloaded.provisioning.controllerId)
    }

    @Test
    fun `a valid provisioning from a new controller re-enrols the device with a fresh identity`() {
        val store = AgentIdentityStore(File(dir, "agent-identity.json"), FakeBox())
        val first = enrolFirst(store)
        val other = ControllerIdentity.create()
        val reenrolled =
            DeviceAgentProvisioning.enroll(
                store = store,
                provisioning = other.issueProvisioning(nowSeconds = now + 10, ttlSeconds = 60),
                os = DeviceOs.Android,
                name = "Pixel 9",
                privilege = PrivilegeLevel.User,
                nowSeconds = now + 10,
            )
        assertNotEquals(first.identity.deviceId, reenrolled.identity.deviceId)
        assertNotEquals(first.identity.fingerprint, reenrolled.identity.fingerprint)
        assertEquals(other.controllerId, reenrolled.provisioning.controllerId)
        val reloaded = assertNotNull(store.load())
        assertEquals(other.controllerId, reloaded.provisioning.controllerId)
        assertEquals(reenrolled.identity.deviceId, reloaded.identity.deviceId)
        assertEquals(reenrolled.identity.fingerprint, reloaded.identity.fingerprint)
    }

    @Test
    fun `a repeated provisioning from the same controller keeps the identity`() {
        val store = AgentIdentityStore(File(dir, "agent-identity.json"), FakeBox())
        val first = enrolFirst(store)
        val again =
            DeviceAgentProvisioning.enroll(
                store = store,
                provisioning = controller.issueProvisioning(nowSeconds = now + 10, ttlSeconds = 60),
                os = DeviceOs.Android,
                name = "Pixel 9",
                privilege = PrivilegeLevel.User,
                nowSeconds = now + 10,
            )
        assertEquals(first.identity.deviceId, again.identity.deviceId)
        assertEquals(first.identity.fingerprint, again.identity.fingerprint)
        assertEquals(controller.controllerId, again.provisioning.controllerId)
    }

    @Test
    fun `the service keeps serving after a repeated provisioning from the same controller`() {
        val store = AgentIdentityStore(File(dir, "agent-identity.json"), FakeBox())
        val served = enrolFirst(store)
        val reloaded = assertNotNull(store.load())
        assertFalse(agentServingNeedsRestart(served.servingKey, reloaded.servingKey))
        val repeated =
            DeviceAgentProvisioning.enroll(
                store = store,
                provisioning = controller.issueProvisioning(nowSeconds = now + 10, ttlSeconds = 60),
                os = DeviceOs.Android,
                name = "Pixel 9",
                privilege = PrivilegeLevel.User,
                nowSeconds = now + 10,
            )
        assertFalse(agentServingNeedsRestart(served.servingKey, assertNotNull(store.load()).servingKey))
        assertFalse(agentServingNeedsRestart(served.servingKey, repeated.servingKey))
    }

    @Test
    fun `the service restarts when another controller re-enrols the device`() {
        val store = AgentIdentityStore(File(dir, "agent-identity.json"), FakeBox())
        val served = enrolFirst(store)
        val other = ControllerIdentity.create()
        val reenrolled =
            DeviceAgentProvisioning.enroll(
                store = store,
                provisioning = other.issueProvisioning(nowSeconds = now + 10, ttlSeconds = 60),
                os = DeviceOs.Android,
                name = "Pixel 9",
                privilege = PrivilegeLevel.User,
                nowSeconds = now + 10,
            )
        assertTrue(agentServingNeedsRestart(served.servingKey, assertNotNull(store.load()).servingKey))
        // The running server's identity, trust anchor and mDNS announcement are all stale now.
        assertNotEquals(served.identity.deviceId, reenrolled.identity.deviceId)
        assertNotEquals(served.identity.fingerprint, reenrolled.identity.fingerprint)
        assertNotEquals(served.provisioning.controllerId, reenrolled.provisioning.controllerId)
        assertNotEquals(served.servingKey, reenrolled.servingKey)
        // Nothing stored means "stop", not "restart"; no served identity yet means "start".
        assertFalse(agentServingNeedsRestart(served.servingKey, null))
        assertTrue(agentServingNeedsRestart(null, reenrolled.servingKey))
    }

    @Test
    fun `a tampered provisioning link is refused before any identity is written`() {
        val file = File(dir, "agent-identity.json")
        val provisioning = controller.issueProvisioning(nowSeconds = now, ttlSeconds = 60)
        val tampered = provisioning.copy(nonce = "other-nonce")
        val link = DeviceProvisioningLink.encode(tampered)
        val parsed = DeviceProvisioningLink.parse(link)
        assertFailsWith<ProvisioningRejected> {
            DeviceAgentProvisioning.enroll(
                store = AgentIdentityStore(file, FakeBox()),
                provisioning = parsed,
                os = DeviceOs.Android,
                name = "Pixel 9",
                privilege = PrivilegeLevel.User,
                nowSeconds = now,
            )
        }
        assertFalse(file.isFile)
    }
}
