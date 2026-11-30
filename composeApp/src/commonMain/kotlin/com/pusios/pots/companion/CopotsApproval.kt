package com.pusios.pots.companion

import com.pusios.pots.data.BackendApprovalRequest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A remote backend's tool approval as the cube sees it.
 *
 * When the chat runs on Hermes, a turn can stop mid-flight on a command the
 * engine may not run without the owner's word: the run goes to
 * `waiting_for_approval` and stays there — the answer never comes, the turn
 * never ends, and on the cube that is an answer that breaks off. On the phone
 * the chat screen shows `BackendApprovalDialog`; on the cube the same question
 * rides the stock HerPots prompt screen, exactly like an MCP confirmation.
 *
 * The cube has two buttons, the engine offers up to four tokens (`once`,
 * `session`, `always`, `deny`). «Да» therefore means the narrowest allow the
 * engine offered — `once` when it is there — never a wider grant than the owner
 * would have given on the phone. «Нет» means `deny`, and if the engine did not
 * offer one, the cube is not asked at all: a button that cannot be honoured is
 * worse than a line saying where to finish the job.
 */
internal object CopotsApprovalFrames {

    /** Same budget as the MCP question: the cube's TEXT assembly buffer is 512 bytes. */
    const val MAX_FRAME_BYTES = 480

    /** The run waits for the owner; the cube hides the question on the same beat. */
    const val TTL_SECONDS = 120

    const val ALLOW_ONCE = "once"
    const val DENY = "deny"

    /** The narrowest allow the engine offered, or null when it offered none. */
    fun allowChoice(choices: List<String>): String? =
        choices.firstOrNull { it == ALLOW_ONCE }
            ?: choices.firstOrNull { it.isNotBlank() && it != DENY }

    /** The refusal the engine offered, or null when it did not offer one. */
    fun denyChoice(choices: List<String>): String? = choices.firstOrNull { it == DENY }

    /** `{"type":"prompt",…}` — the question the cube draws with its two buttons. */
    fun request(id: String, command: String, description: String): String {
        val head = oneLine(command)
        val tail = oneLine(description)
        var text = when {
            head.isEmpty() -> tail
            tail.isEmpty() || tail == head -> head
            else -> head + "\n" + tail
        }
        if (text.isEmpty()) text = "Действие ждёт подтверждения"
        var frame = frameOf(id, text)
        // Trim on code-point boundaries until the whole frame fits the cube.
        while (frame.encodeToByteArray().size > MAX_FRAME_BYTES && text.isNotEmpty()) {
            text = dropLastCodePoint(text).trimEnd()
            frame = frameOf(id, text)
        }
        return frame
    }

    private fun frameOf(id: String, text: String): String = buildJsonObject {
        put("type", "prompt")
        put("id", id)
        put("title", "Подтвердить действие")
        put("text", text)
        put("ttl_s", TTL_SECONDS)
    }.toString()

    /** The cube answers on the same frame the MCP question uses. */
    fun parseReply(json: String): CopotsConfirmReply? = CopotsConfirmFrames.parseReply(json)

    private fun oneLine(s: String): String = s.replace(Regex("[\\r\\n\\t]+"), " ").replace(Regex("  +"), " ").trim()

    private fun dropLastCodePoint(s: String): String {
        if (s.isEmpty()) return s
        val last = s[s.length - 1]
        val pair = last.isLowSurrogate() && s.length >= 2 && s[s.length - 2].isHighSurrogate()
        return s.dropLast(if (pair) 2 else 1)
    }

    /** Only here so the id round-trip is asserted in one place. */
    internal fun idOf(json: String): String? {
        val obj = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(json) as? JsonObject }
            .getOrNull() ?: return null
        return (obj["id"] as? JsonPrimitive)?.content
    }
}

/** The choice the cube's button became, in the engine's own vocabulary. */
internal data class CopotsApprovalAnswer(val id: String, val choice: String)

/**
 * Carries one backend approval to the cube and back, without ever answering
 * twice.
 *
 * Only an approval raised while the voice turn is running is forwarded: one
 * raised by a turn started on the phone belongs to the phone's dialog. The
 * answer is applied through the request id the run bound, so a late, repeated
 * or foreign answer finds no pending id and changes nothing.
 */
internal class CopotsApprovalRelay {

    private var shownId: String? = null
    private var choices: List<String> = emptyList()
    private var answered = false

    /** The id currently shown on the cube, if any. */
    val shown: String? get() = shownId

    /** A change of the backend's pending approval. Returns the frame, or null. */
    fun onPending(request: BackendApprovalRequest?, turnOpen: Boolean): String? {
        if (request == null) {
            val id = shownId ?: return null
            val wasAnswered = answered
            shownId = null
            choices = emptyList()
            answered = false
            // The cube closed its own screen on the answer; a close for a
            // question it answered would be a second, needless frame.
            return if (wasAnswered) null else CopotsConfirmFrames.close(id)
        }
        if (!turnOpen) return null
        if (request.requestId == shownId) return null
        val allow = CopotsApprovalFrames.allowChoice(request.choices)
        if (allow == null || CopotsApprovalFrames.denyChoice(request.choices) == null) {
            // Nothing the cube's two buttons could honestly send: keep the
            // question on the phone and say so on the cube.
            shownId = null
            choices = emptyList()
            answered = false
            return CopotsConfirmFrames.continueInPots(request.command)
        }
        shownId = request.requestId
        choices = request.choices
        answered = false
        return CopotsApprovalFrames.request(request.requestId, request.command, request.description)
    }

    /** The cube answered: the engine token to send, or null for a stale answer. */
    fun onReply(reply: CopotsConfirmReply): CopotsApprovalAnswer? {
        if (reply.id != shownId || answered) return null
        val choice = if (reply.allowed) {
            CopotsApprovalFrames.allowChoice(choices)
        } else {
            CopotsApprovalFrames.denyChoice(choices)
        } ?: return null
        answered = true
        return CopotsApprovalAnswer(reply.id, choice)
    }

    /** The link dropped or the turn ended: nothing shown on the cube is ours any more. */
    fun reset() {
        shownId = null
        choices = emptyList()
        answered = false
    }
}
