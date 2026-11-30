package com.pusios.pots.companion

import com.pusios.pots.data.BackendApprovalRequest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A remote backend's approval (Hermes `approval.request`) on the cube's prompt
 * screen: the run is held until the owner answers, so a turn whose approval the
 * cube never shows ends without a reply — which is exactly what "the voice chat
 * breaks off at the answer" looks like.
 */
class CopotsApprovalTest {

    private fun approval(
        id: String = "run-1",
        command: String = "rm -rf /tmp/build",
        description: String = "Удаляет каталог сборки",
        choices: List<String> = listOf("once", "session", "always", "deny"),
    ) = BackendApprovalRequest(id, command, description, choices)

    @Test
    fun `an approval during the voice turn becomes a prompt frame the cube can draw`() {
        val relay = CopotsApprovalRelay()
        val frame = assertNotNull(relay.onPending(approval(), turnOpen = true))
        val obj = Json.parseToJsonElement(frame) as JsonObject
        assertEquals("prompt", obj["type"]?.jsonPrimitive?.content)
        assertEquals("run-1", obj["id"]?.jsonPrimitive?.content)
        val text = obj["text"]?.jsonPrimitive?.content ?: ""
        assertTrue(text.contains("rm -rf /tmp/build"), "the command is what the owner reads")
        assertTrue(text.contains("Удаляет каталог сборки"), "and what it would do")
        assertTrue(frame.encodeToByteArray().size <= CopotsApprovalFrames.MAX_FRAME_BYTES)
    }

    @Test
    fun `an approval raised outside the voice turn stays on the phone`() {
        val relay = CopotsApprovalRelay()
        assertNull(relay.onPending(approval(), turnOpen = false))
    }

    @Test
    fun `yes is the narrowest allow the engine offered, never a wider grant`() {
        val relay = CopotsApprovalRelay()
        assertNotNull(relay.onPending(approval(), turnOpen = true))
        val answer = assertNotNull(relay.onReply(CopotsConfirmReply("run-1", allowed = true)))
        assertEquals("once", answer.choice)
    }

    @Test
    fun `an engine that offers no once still gets a usable allow`() {
        val relay = CopotsApprovalRelay()
        assertNotNull(relay.onPending(approval(choices = listOf("approve", "deny")), turnOpen = true))
        assertEquals("approve", assertNotNull(relay.onReply(CopotsConfirmReply("run-1", true))).choice)
    }

    @Test
    fun `no is deny`() {
        val relay = CopotsApprovalRelay()
        assertNotNull(relay.onPending(approval(), turnOpen = true))
        assertEquals("deny", assertNotNull(relay.onReply(CopotsConfirmReply("run-1", false))).choice)
    }

    @Test
    fun `the same approval is answered once`() {
        val relay = CopotsApprovalRelay()
        assertNotNull(relay.onPending(approval(), turnOpen = true))
        assertNotNull(relay.onReply(CopotsConfirmReply("run-1", true)))
        assertNull(relay.onReply(CopotsConfirmReply("run-1", true)))
    }

    @Test
    fun `an answer for another request changes nothing`() {
        val relay = CopotsApprovalRelay()
        assertNotNull(relay.onPending(approval(), turnOpen = true))
        assertNull(relay.onReply(CopotsConfirmReply("run-2", true)))
    }

    @Test
    fun `an engine with no deny token is not asked on the cube`() {
        val relay = CopotsApprovalRelay()
        val frame = assertNotNull(relay.onPending(approval(choices = listOf("once")), turnOpen = true))
        val obj = Json.parseToJsonElement(frame) as JsonObject
        assertEquals("notice", obj["type"]?.jsonPrimitive?.content)
        assertNull(relay.shown)
    }

    @Test
    fun `the question closes on the cube when the run no longer waits`() {
        val relay = CopotsApprovalRelay()
        assertNotNull(relay.onPending(approval(), turnOpen = true))
        val close = assertNotNull(relay.onPending(null, turnOpen = true))
        assertEquals("prompt.close", (Json.parseToJsonElement(close) as JsonObject)["type"]?.jsonPrimitive?.content)
    }

    @Test
    fun `an answered question is not closed twice`() {
        val relay = CopotsApprovalRelay()
        assertNotNull(relay.onPending(approval(), turnOpen = true))
        assertNotNull(relay.onReply(CopotsConfirmReply("run-1", true)))
        assertNull(relay.onPending(null, turnOpen = true))
    }

    @Test
    fun `a long command is trimmed to the cube's frame budget`() {
        val relay = CopotsApprovalRelay()
        val long = "curl -X POST https://example.invalid/api " + "и ещё немного текста ".repeat(40)
        val frame = assertNotNull(relay.onPending(approval(command = long), turnOpen = true))
        assertTrue(frame.encodeToByteArray().size <= CopotsApprovalFrames.MAX_FRAME_BYTES)
        assertEquals("run-1", CopotsApprovalFrames.idOf(frame))
    }
}
