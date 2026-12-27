// Provisioning hand-off formats: a signed block reaches the agent as raw JSON (desktop
// provisioning.json) or as a `potsdevice://provision?data=<base64url>` link (QR code / intent).
// Malformed input must be rejected with a clear error before any enrolment is attempted.

package com.pusios.pots.devicecontrol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DeviceProvisioningLinkTest {
    private val provisioning =
        DeviceProvisioning(
            installationId = "install-1",
            controllerId = "cid-1",
            controllerPublicKey = "pub-1",
            controllerCertificate = "cert-1",
            issuedAt = 1_800_000_000L,
            expiresAt = 1_800_001_800L,
            nonce = "nonce-1",
            signature = "sig-1",
        )

    @Test
    fun `a link encodes the provisioning block and parses back to the same block`() {
        val link = DeviceProvisioningLink.encode(provisioning)
        assertTrue(link.startsWith("potsdevice://provision?data="), link)
        assertEquals(provisioning, DeviceProvisioningLink.parse(link))
    }

    @Test
    fun `raw provisioning json is accepted as well`() {
        val json = DeviceControlJson.json.encodeToString(DeviceProvisioning.serializer(), provisioning)
        assertEquals(provisioning, DeviceProvisioningLink.parse(json))
    }

    @Test
    fun `percent-encoded query payloads are decoded`() {
        val link = DeviceProvisioningLink.encode(provisioning)
        val payload = link.substringAfter("data=")
        // `=` padding in a payload must not break the split; percent-encoding of it decodes too.
        val encoded = link.substringBefore("data=") + "data=" + payload.replace("=", "%3D")
        assertEquals(provisioning, DeviceProvisioningLink.parse(encoded))
    }

    @Test
    fun `malformed inputs are rejected with a provisioning error`() {
        assertFailsWith<ProvisioningRejected> { DeviceProvisioningLink.parse("") }
        assertFailsWith<ProvisioningRejected> { DeviceProvisioningLink.parse("https://example.com/x") }
        assertFailsWith<ProvisioningRejected> { DeviceProvisioningLink.parse("potsdevice://provision") }
        assertFailsWith<ProvisioningRejected> { DeviceProvisioningLink.parse("potsdevice://provision?data=!!!not-base64!!!") }
        assertFailsWith<ProvisioningRejected> { DeviceProvisioningLink.parse("{}") }
    }
}
