package com.pusios.pots.mcp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class McpProtocolTest {

    @Test
    fun `plain ASCII names pass through Mcp-Name unchanged`() {
        assertEquals("get_weather", McpProtocol.encodeHeaderValue("get_weather"))
        assertEquals("admin.tools-list_2", McpProtocol.encodeHeaderValue("admin.tools-list_2"))
    }

    @Test
    fun `non-ASCII, padded and sentinel-looking values are base64 wrapped`() {
        assertEquals("=?base64?SGVsbG8sIOS4lueVjA==?=", McpProtocol.encodeHeaderValue("Hello, 世界"))
        assertEquals("=?base64?IHBhZGRlZCA=?=", McpProtocol.encodeHeaderValue(" padded "))
        assertEquals("=?base64?bGluZTEKbGluZTI=?=", McpProtocol.encodeHeaderValue("line1\nline2"))
        val sentinel = "=?base64?literal?="
        assertTrue(McpProtocol.encodeHeaderValue(sentinel).startsWith("=?base64?P"), "a literal sentinel is encoded too")
    }

    @Test
    fun `the newest modern version wins and legacy-only lists have no modern choice`() {
        assertEquals("2026-07-28", McpProtocol.chooseModernVersion(listOf("2025-03-26", "2026-07-28")))
        assertEquals("2026-09-01", McpProtocol.chooseModernVersion(listOf("2026-07-28", "2026-09-01", "2025-11-25")))
        assertNull(McpProtocol.chooseModernVersion(listOf("2025-06-18", "2025-11-25")))
        assertNull(McpProtocol.chooseModernVersion(emptyList()))
    }

    @Test
    fun `modern headers mirror the method and name and keep the token last`() {
        val headers =
            mcpRequestHeaders(
                sessionId = null,
                staticHeaders = mapOf("X-Env" to "prod"),
                token = "t",
                protocolVersion = "2026-07-28",
                method = "tools/call",
                name = "device_info",
            )

        assertEquals("2026-07-28", headers.first { it.first == "MCP-Protocol-Version" }.second)
        assertEquals("tools/call", headers.first { it.first == "Mcp-Method" }.second)
        assertEquals("device_info", headers.first { it.first == "Mcp-Name" }.second)
        assertTrue(headers.none { it.first == "Mcp-Session-Id" }, "stateless requests carry no session id")
        assertEquals("Authorization" to "Bearer t", headers.last())
    }
}
