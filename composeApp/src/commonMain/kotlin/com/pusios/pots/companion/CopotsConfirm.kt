package com.pusios.pots.companion

import com.pusios.pots.mcp.McpConfirmRequest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The MCP confirmation as the cube sees it.
 *
 * In the app a confirmation is [McpConfirmRequest] on `McpGate.pending`: the tool
 * name, a one-line summary and an id; the settings card renders the summary with
 * two buttons, «Разрешить» and «Запретить», and `respondMcpConfirmation(id,
 * allowed)` completes the gate — but only while that id is still the pending
 * one, so a late, foreign or repeated answer changes nothing.
 *
 * On the cube the same question rides the stock HerPots prompt screen: the
 * `prompt` message puts a question with two answers on the display, and the
 * cube answers `prompt.reply`. The bridge passes both through verbatim, so the
 * only new thing here is the wording, the size limit and the id bookkeeping.
 */
internal object CopotsConfirmFrames {

    /**
     * The cube's TEXT assembly buffer is 512 bytes (CoPots `Framer::kTextCap`),
     * and a longer payload is dropped whole. The frame is kept under this, so
     * the summary travels with room for the id and the field names.
     */
    const val MAX_FRAME_BYTES = 480

    /**
     * The gate's own window: `McpGate.DEFAULT_CONFIRM_TIMEOUT_SECONDS`. The cube
     * hides the question at the same moment the gate gives up, so a button
     * pressed on a question the phone already dropped cannot look accepted.
     */
    const val TTL_SECONDS = 120

    /** `{"type":"prompt",…}` — the question the cube draws with its two buttons. */
    fun request(id: String, tool: String, summary: String): String {
        val title = titleFor(tool)
        var text = summary.trim().ifEmpty { tool }
        var frame = frameOf(id, title, text)
        // Trim on code-point boundaries until the whole frame fits the cube.
        while (frame.encodeToByteArray().size > MAX_FRAME_BYTES && text.isNotEmpty()) {
            text = dropLastCodePoint(text).trimEnd()
            frame = frameOf(id, title, text)
        }
        return frame
    }

    /** `{"type":"prompt.close","id":…}` — the question is gone (answered, expired, cancelled). */
    fun close(id: String): String = buildJsonObject {
        put("type", "prompt.close")
        put("id", id)
    }.toString()

    /**
     * True for a tool whose confirmation the cube must not offer a universal
     * «Разрешить» for: the sign-in it starts opens a browser on the phone and is
     * finished there, so the answer alone would promise more than the cube can
     * do. The cube gets a status line instead (dialog-controls.md).
     */
    fun needsPhone(tool: String): Boolean = tool == "mcp_authorize"

    /** `{"type":"notice",…}` — «Продолжите в Pots», a status line, not a question. */
    fun continueInPots(summary: String): String {
        var text = "Продолжите в Pots: " + summary.trim().ifBlank { "действие ждёт подтверждения" }
        var frame = noticeOf(text)
        while (frame.encodeToByteArray().size > MAX_FRAME_BYTES && text.isNotEmpty()) {
            text = dropLastCodePoint(text).trimEnd()
            frame = noticeOf(text)
        }
        return frame
    }

    private fun noticeOf(text: String): String = buildJsonObject {
        put("type", "notice")
        put("text", text)
        put("ttl_s", 12)
    }.toString()

    private fun frameOf(id: String, title: String, text: String): String = buildJsonObject {
        put("type", "prompt")
        put("id", id)
        put("title", title)
        put("text", text)
        put("ttl_s", TTL_SECONDS)
    }.toString()

    /**
     * The header line. The action, not the tool's internal name: the summary
     * below already carries the server and the URL, and the header is the only
     * line the owner reads before pressing a button.
     */
    fun titleFor(tool: String): String = when (tool) {
        "mcp_add_server" -> "Добавить сервер"
        "mcp_remove_server" -> "Удалить сервер"
        "mcp_set_enabled" -> "MCP-сервер"
        "mcp_authorize" -> "Вход в сервер"
        else -> "Подтверждение"
    }

    /** The cube's answer, or null when the frame is not an answer at all. */
    fun parseReply(json: String): CopotsConfirmReply? {
        val obj = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return null
        if (obj.textOf("type") != "prompt.reply") return null
        val id = obj.textOf("id")
        if (id.isEmpty()) return null
        val allowed = when (obj.textOf("answer").lowercase()) {
            "yes", "allow", "true", "1" -> true
            "no", "deny", "false", "0" -> false
            else -> (obj["allowed"] as? JsonPrimitive)?.booleanOrNull ?: return null
        }
        return CopotsConfirmReply(id, allowed)
    }

    private fun JsonObject.textOf(key: String): String =
        (this[key] as? JsonPrimitive)?.content ?: ""

    /** Drops one whole code point from the end, never half of a surrogate pair. */
    private fun dropLastCodePoint(s: String): String {
        if (s.isEmpty()) return s
        val last = s[s.length - 1]
        val pair = last.isLowSurrogate() && s.length >= 2 && s[s.length - 2].isHighSurrogate()
        return s.dropLast(if (pair) 2 else 1)
    }
}

/** The cube pressed one of the two buttons. */
internal data class CopotsConfirmReply(val id: String, val allowed: Boolean)

/**
 * Carries one confirmation to the cube and back, without ever answering twice.
 *
 * Only a request that appears while the voice turn is running is forwarded: a
 * confirmation raised by something else on the phone (a scheduled task, the
 * settings screen) stays on the phone, where its own card is. The cube's answer
 * is applied through the request id the gate bound to the turn, so a reply for
 * an earlier question — or the same reply arriving twice — finds no pending id
 * and does nothing.
 */
internal class CopotsConfirmRelay {

    private var forwardedId: String? = null
    private var answered = false

    /** The id currently shown on the cube, if any. */
    val shownId: String? get() = forwardedId

    /**
     * A change of `McpGate.pending`. Returns the frame to send to the cube, or
     * null when there is nothing to say.
     */
    fun onPending(request: McpConfirmRequest?, turnOpen: Boolean): String? {
        if (request == null) {
            val id = forwardedId ?: return null
            forwardedId = null
            val wasAnswered = answered
            answered = false
            // The cube already closed its own screen on the answer; a close for a
            // question it answered would be a second, needless frame.
            return if (wasAnswered) null else CopotsConfirmFrames.close(id)
        }
        if (!turnOpen) return null
        if (request.id == forwardedId) return null
        if (CopotsConfirmFrames.needsPhone(request.tool)) {
            // Nothing is forwarded: the cube gets a status line, and an answer
            // for this request cannot arrive from it (nothing is bound).
            forwardedId = null
            answered = false
            return CopotsConfirmFrames.continueInPots(request.summary)
        }
        forwardedId = request.id
        answered = false
        return CopotsConfirmFrames.request(request.id, request.tool, request.summary)
    }

    /**
     * The cube answered. Returns the request id to respond to, or null when the
     * answer is for a question that is no longer pending here (stale, repeated,
     * or from another chat's turn).
     */
    fun onReply(reply: CopotsConfirmReply): String? {
        if (reply.id != forwardedId || answered) return null
        answered = true
        return reply.id
    }

    /** The link dropped or the turn ended: nothing shown on the cube is ours any more. */
    fun reset() {
        forwardedId = null
        answered = false
    }
}
