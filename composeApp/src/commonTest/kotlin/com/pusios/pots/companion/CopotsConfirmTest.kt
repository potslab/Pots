package com.pusios.pots.companion

import com.pusios.pots.mcp.McpConfirmRequest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The confirmation bridge (plan D4, «Подтвердить / отклонить»): the request goes
 * to the cube as the stock `prompt` frame, the answer comes back as
 * `prompt.reply`, and only the request id the gate bound to this turn is ever
 * answered — once.
 */
class CopotsConfirmTest {

    private fun request(id: String, tool: String = "mcp_add_server", summary: String = "Добавить MCP-сервер «s» — https://x") =
        McpConfirmRequest(id, tool, summary)

    @Test
    fun `a request during the voice turn becomes a prompt frame the cube can draw`() {
        val relay = CopotsConfirmRelay()
        val frame = assertNotNull(relay.onPending(request("r1"), turnOpen = true))
        val obj = Json.parseToJsonElement(frame) as JsonObject
        assertEquals("prompt", obj["type"]?.jsonPrimitive?.content)
        assertEquals("r1", obj["id"]?.jsonPrimitive?.content)
        assertEquals("Добавить сервер", obj["title"]?.jsonPrimitive?.content)
        assertEquals("120", obj["ttl_s"]?.jsonPrimitive?.content)
        assertTrue(obj["text"]!!.jsonPrimitive.content.contains("MCP-сервер"))
        assertEquals("r1", relay.shownId)
    }

    @Test
    fun `the frame stays inside the cube's 512-byte TEXT buffer`() {
        val long = "Добавить MCP-сервер «очень длинное имя сервера» — https://example.invalid/" + "a".repeat(400)
        val frame = assertNotNull(CopotsConfirmRelay().onPending(request("r2", summary = long), turnOpen = true))
        assertTrue(frame.encodeToByteArray().size <= CopotsConfirmFrames.MAX_FRAME_BYTES, "frame is ${frame.encodeToByteArray().size} bytes")
        // The truncation kept whole characters: the frame is still valid JSON.
        val obj = Json.parseToJsonElement(frame) as JsonObject
        assertTrue(obj["text"]!!.jsonPrimitive.content.startsWith("Добавить"))
    }

    @Test
    fun `a request outside the voice turn stays on the phone`() {
        val relay = CopotsConfirmRelay()
        assertNull(relay.onPending(request("r3"), turnOpen = false))
        assertNull(relay.shownId)
    }

    @Test
    fun `the same pending request is forwarded once`() {
        val relay = CopotsConfirmRelay()
        assertNotNull(relay.onPending(request("r4"), turnOpen = true))
        assertNull(relay.onPending(request("r4"), turnOpen = true), "a repeated state emission is not a new question")
    }

    @Test
    fun `the cube's yes answers exactly that request`() {
        val relay = CopotsConfirmRelay()
        relay.onPending(request("r5"), turnOpen = true)
        val reply = assertNotNull(CopotsConfirmFrames.parseReply("""{"type":"prompt.reply","id":"r5","answer":"yes"}"""))
        assertTrue(reply.allowed)
        assertEquals("r5", relay.onReply(reply))
    }

    @Test
    fun `the cube's no denies`() {
        val relay = CopotsConfirmRelay()
        relay.onPending(request("r6"), turnOpen = true)
        val reply = assertNotNull(CopotsConfirmFrames.parseReply("""{"type":"prompt.reply","id":"r6","answer":"no"}"""))
        assertFalse(reply.allowed)
        assertEquals("r6", relay.onReply(reply))
    }

    @Test
    fun `a repeated answer changes nothing`() {
        val relay = CopotsConfirmRelay()
        relay.onPending(request("r7"), turnOpen = true)
        val reply = assertNotNull(CopotsConfirmFrames.parseReply("""{"type":"prompt.reply","id":"r7","answer":"yes"}"""))
        assertEquals("r7", relay.onReply(reply))
        assertNull(relay.onReply(reply), "the second press must not answer again")
    }

    @Test
    fun `an answer for another question is ignored`() {
        val relay = CopotsConfirmRelay()
        relay.onPending(request("r8"), turnOpen = true)
        val foreign = assertNotNull(CopotsConfirmFrames.parseReply("""{"type":"prompt.reply","id":"other","answer":"yes"}"""))
        assertNull(relay.onReply(foreign))
    }

    @Test
    fun `an answer that arrives after the question was withdrawn is ignored`() {
        val relay = CopotsConfirmRelay()
        relay.onPending(request("r9"), turnOpen = true)
        // The gate timed out or the card was answered on the phone: pending is gone.
        val close = assertNotNull(relay.onPending(null, turnOpen = true))
        assertTrue(close.contains("prompt.close"))
        val late = assertNotNull(CopotsConfirmFrames.parseReply("""{"type":"prompt.reply","id":"r9","answer":"yes"}"""))
        assertNull(relay.onReply(late), "an expired question has nothing to answer")
    }

    @Test
    fun `withdrawing a question the cube already answered sends no close`() {
        val relay = CopotsConfirmRelay()
        relay.onPending(request("r10"), turnOpen = true)
        relay.onReply(assertNotNull(CopotsConfirmFrames.parseReply("""{"type":"prompt.reply","id":"r10","answer":"yes"}""")))
        assertNull(relay.onPending(null, turnOpen = true))
    }

    @Test
    fun `a link drop forgets the shown question`() {
        val relay = CopotsConfirmRelay()
        relay.onPending(request("r11"), turnOpen = true)
        relay.reset()
        assertNull(relay.shownId)
        val late = assertNotNull(CopotsConfirmFrames.parseReply("""{"type":"prompt.reply","id":"r11","answer":"yes"}"""))
        assertNull(relay.onReply(late))
    }

    @Test
    fun `frames that are not answers are refused`() {
        assertNull(CopotsConfirmFrames.parseReply("""{"type":"stt","text":"привет"}"""))
        assertNull(CopotsConfirmFrames.parseReply("""{"type":"prompt.reply","answer":"yes"}"""))
        assertNull(CopotsConfirmFrames.parseReply("""{"type":"prompt.reply","id":"x","answer":"maybe"}"""))
        assertNull(CopotsConfirmFrames.parseReply("not json"))
    }

    @Test
    fun `a boolean allowed field is accepted too`() {
        val reply = assertNotNull(CopotsConfirmFrames.parseReply("""{"type":"prompt.reply","id":"x","allowed":true}"""))
        assertEquals(CopotsConfirmReply("x", true), reply)
    }
    @Test
    fun `an action that must be finished in Pots is a status line, not a question`() {
        val relay = CopotsConfirmRelay()
        val frame = assertNotNull(
            relay.onPending(
                request("r12", tool = "mcp_authorize", summary = "Открыть браузер для входа в «notes»"),
                turnOpen = true,
            ),
        )
        val obj = Json.parseToJsonElement(frame) as JsonObject
        assertEquals("notice", obj["type"]?.jsonPrimitive?.content)
        assertTrue(obj["text"]!!.jsonPrimitive.content.startsWith("Продолжите в Pots"), obj["text"]!!.jsonPrimitive.content)
        assertNull(relay.shownId, "nothing is bound on the cube, so no button there can answer it")
        val late = assertNotNull(
            CopotsConfirmFrames.parseReply("""{"type":"prompt.reply","id":"r12","answer":"yes"}"""),
        )
        assertNull(relay.onReply(late), "the phone's own card is the only place this one is answered")
    }

    @Test
    fun `the continue-in-Pots line stays inside the cube's TEXT buffer`() {
        val long = "Открыть браузер для входа в «" + "очень длинное имя".repeat(40) + "»"
        val frame = assertNotNull(
            CopotsConfirmRelay().onPending(request("r13", tool = "mcp_authorize", summary = long), turnOpen = true),
        )
        assertTrue(
            frame.encodeToByteArray().size <= CopotsConfirmFrames.MAX_FRAME_BYTES,
            "frame is ${frame.encodeToByteArray().size} bytes",
        )
        val obj = Json.parseToJsonElement(frame) as JsonObject
        assertTrue(obj["text"]!!.jsonPrimitive.content.startsWith("Продолжите в Pots"))
    }

    @Test
    fun `an authorisation request that appears outside the turn is not sent at all`() {
        assertNull(CopotsConfirmRelay().onPending(request("r14", tool = "mcp_authorize"), turnOpen = false))
    }
}
