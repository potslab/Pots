// mDNS/DNS-SD wire format for `_pots-agent._tcp.local`: a PTR query is recognized, a response
// carrying PTR + SRV + TXT + A parses back into a service with the announcement's fields.

package com.pusios.pots.devicecontrol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DeviceMdnsTest {
    private val announcement =
        DeviceAnnouncement(
            cid = "a".repeat(64),
            did = "device-0001",
            fp = "b".repeat(64),
            os = "linux",
            name = "devbox",
            privilege = "user",
            agent = "1.0",
            proto = DeviceControlProtocol.VERSION,
        )

    @Test
    fun `a PTR query for the service type is recognized and a response is not a query`() {
        val query = MdnsCodec.encodeQuery()
        assertTrue(MdnsCodec.isQueryFor(query))
        assertFalse(MdnsCodec.isQueryFor(query, serviceType = "_other._tcp.local"))

        val response = MdnsCodec.encodeResponse(announcement, port = 47100, hostName = "devbox.local", ipv4 = byteArrayOf(192.toByte(), 168.toByte(), 1, 20))
        assertFalse(MdnsCodec.isQueryFor(response))
    }

    @Test
    fun `a response round-trips into a service with the announcement and resolved address`() {
        val response =
            MdnsCodec.encodeResponse(
                announcement = announcement,
                port = 47100,
                hostName = "devbox.local",
                ipv4 = byteArrayOf(192.toByte(), 168.toByte(), 1, 20),
            )

        val services = MdnsCodec.parseServices(response)

        assertEquals(1, services.size)
        val service = services.single()
        assertEquals("192.168.1.20", service.host)
        assertEquals(47100, service.port)
        assertEquals(announcement, service.announcement)
    }

    @Test
    fun `a truncated or foreign packet parses to nothing instead of throwing`() {
        assertTrue(MdnsCodec.parseServices(ByteArray(0)).isEmpty())
        assertTrue(MdnsCodec.parseServices(byteArrayOf(1, 2, 3)).isEmpty())
        val response = MdnsCodec.encodeResponse(announcement, port = 1, hostName = "h.local", ipv4 = byteArrayOf(10, 0, 0, 1))
        assertTrue(MdnsCodec.parseServices(response.copyOf(response.size / 2)).isEmpty())
        assertFalse(MdnsCodec.isQueryFor(ByteArray(2)))
    }
}
