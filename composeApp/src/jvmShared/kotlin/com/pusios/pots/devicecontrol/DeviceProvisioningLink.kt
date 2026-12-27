package com.pusios.pots.devicecontrol

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * The provisioning hand-off formats a Pots Device Agent accepts on Android (deep link from a QR
 * code or an intent), on desktop (a `provisioning.json` file) and in tests.
 *
 * A link carries the signed [DeviceProvisioning] block base64url-encoded. The block itself holds
 * only public material (controller key, certificate, nonce, expiry, signature) — the controller's
 * private key never leaves the phone, so a copied link still only works with the Pots
 * installation that issued it.
 */
@OptIn(ExperimentalEncodingApi::class)
object DeviceProvisioningLink {
    const val SCHEME = "potsdevice"
    const val HOST = "provision"

    /** Parses either the raw JSON block or a `potsdevice://provision?data=<base64url>` link. */
    fun parse(input: String): DeviceProvisioning {
        val text = input.trim()
        if (text.isEmpty()) throw ProvisioningRejected("provisioning input is empty")
        val json =
            if (text.startsWith("{")) {
                text
            } else if (text.startsWith("$SCHEME:")) {
                val payload = payloadOf(text) ?: throw ProvisioningRejected("provisioning link carries no data payload")
                try {
                    Base64.UrlSafe.decode(payload).decodeToString()
                } catch (e: Exception) {
                    throw ProvisioningRejected("provisioning link payload is not valid base64url: ${e.message}")
                }
            } else {
                throw ProvisioningRejected("unrecognized provisioning input: expected JSON or a $SCHEME://$HOST link")
            }
        return try {
            DeviceControlJson.json.decodeFromString(DeviceProvisioning.serializer(), json)
        } catch (e: Exception) {
            throw ProvisioningRejected("provisioning block is not valid JSON: ${e.message}")
        }
    }

    /** Encodes the signed block as the link a QR code or an intent carries. */
    fun encode(provisioning: DeviceProvisioning): String {
        val json = DeviceControlJson.json.encodeToString(DeviceProvisioning.serializer(), provisioning)
        val payload = Base64.UrlSafe.encode(json.encodeToByteArray())
        return "$SCHEME://$HOST?data=$payload"
    }

    private fun payloadOf(link: String): String? {
        val afterScheme = link.removePrefix("$SCHEME:")
        // Accept both `potsdevice://provision?...` and the shorter `potsdevice:provision?...`.
        val normalized = afterScheme.removePrefix("//")
        if (!normalized.startsWith("$HOST")) return null
        val queryStart = normalized.indexOf('?')
        if (queryStart < 0) return null
        val query = normalized.substring(queryStart + 1)
        val data = query.split('&').firstOrNull { it.startsWith("data=") } ?: return null
        return data.removePrefix("data=").let(::percentDecode)
    }

    private fun percentDecode(text: String): String {
        if ('%' !in text) return text
        val bytes = ByteArrayBuilder()
        var index = 0
        while (index < text.length) {
            val ch = text[index]
            if (ch == '%' && index + 2 < text.length) {
                val value = text.substring(index + 1, index + 3).toIntOrNull(16)
                if (value != null) {
                    bytes.add(value.toByte())
                    index += 3
                    continue
                }
            }
            bytes.add(ch.code.toByte())
            index += 1
        }
        return bytes.toByteArray().decodeToString()
    }

    private class ByteArrayBuilder {
        private val list = ArrayList<Byte>()

        fun add(byte: Byte) {
            list += byte
        }

        fun toByteArray(): ByteArray = list.toByteArray()
    }
}
