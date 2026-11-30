package com.pusios.pots.companion

import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * TEXT frames that carry free text: a notification, the chat list, the transcript window.
 *
 * Every TEXT frame has one hard ceiling. The cube assembles a frame in a 512-byte buffer
 * (`Framer::kTextCap`, wire-contract §3) and does not truncate what does not fit — it drops
 * the frame whole and resyncs. Nothing on the wire says so: the phone's write succeeds, and
 * the cube simply never hears the message. A chat list of eight Cyrillic titles, or a dozen
 * transcript lines at sixty characters, was exactly such a frame: the lists never reached the
 * device, and nothing anywhere reported it. So the fitting is done here, before anything is
 * sent. Plain strings and byte counts, no Android, so the budget is testable.
 */
internal object CopotsTextFrames {

    /** Same budget as every other TEXT frame: the cube's assembly buffer is 512 bytes. */
    const val MAX_FRAME_BYTES = CopotsApprovalFrames.MAX_FRAME_BYTES

    /** A notify frame with the text it managed to carry: shown on the cube, spoken in full. */
    internal data class NotifyFrame(val frame: String, val shown: String)

    /**
     * `{"type":"notify",…}`. [text] is trimmed on code-point boundaries until the whole
     * frame fits; [title] only names the sender on the cube's status line, so it is kept
     * short on its own. What did not fit is still worth hearing, so the caller gets the
     * trimmed text back to speak the whole report. [cue] is the sound the cube plays first,
     * a [CopotsCues] name; it rides inside the same budget.
     */
    fun notify(chat: String, title: String, text: String, cue: String = CopotsCues.MESSAGE): NotifyFrame {
        val sender = oneLine(title).take(MAX_TITLE_CHARS)
        val shown = textThatFits(MAX_FRAME_BYTES, text) { frameOf(chat, sender, it, cue).encodeToByteArray().size }
        return NotifyFrame(frameOf(chat, sender, shown, cue), shown)
    }

    private fun frameOf(chat: String, sender: String, text: String, cue: String): String = buildJsonObject {
        put("type", "notify")
        put("chat", chat)
        put("title", sender)
        put("text", text)
        put("cue", cue)
    }.toString()

    /** Enough for «Новое сообщение от …» on the status line, not enough to roll it. */
    const val MAX_TITLE_CHARS = 32

    private fun oneLine(s: String): String =
        s.replace(Regex("[\\r\\n\\t]+"), " ").replace(Regex("  +"), " ").trim()
}

/** One chat of the cube's list. [id] is the phone's conversation id, never sent. */
internal data class CopotsSessionRow(
    val id: String,
    val title: String,
    val messages: Int,
    val active: Boolean,
    val heartbeat: Boolean,
)

/** One line of the transcript window: the owner's ([user]) or the agent's. */
internal data class CopotsHistoryLine(val user: Boolean, val text: String)

/**
 * The cube's chat list and transcript window: lists in one TEXT frame, fitted to it.
 */
internal object CopotsListFrames {

    const val MAX_FRAME_BYTES = CopotsTextFrames.MAX_FRAME_BYTES

    /** The cube keeps eight rows (`App::kPotSessionsMax`). */
    const val MAX_SESSIONS = 8

    /** A longer transcript is cut here, newest kept, before it is fitted. */
    const val MAX_HISTORY = 12

    /**
     * One transcript line on the glass. Longer lines are clipped: the window shows the last
     * few exchanges at a glance, and four lines that fit say more than one that used the
     * whole frame.
     */
    const val MAX_LINE_CHARS = 40

    /**
     * `{"type":"sessions",…}` for the rows that fit, most recent first, with those same
     * rows in the frame's order — the caller's short tokens must be the frame's.
     *
     * Rows are given up from the end, which is the oldest, except that two never fall off:
     * the chat that is open (the cube's pick must keep pointing at it) and the Pulse chat
     * (every unsolicited message answers into it, so a list without it leaves those replies
     * nowhere to go). Each keeps its place in the order.
     */
    fun sessions(rows: List<CopotsSessionRow>): Pair<List<CopotsSessionRow>, String> {
        // Priority is by index, not by row equality: two chats can share a title and a count.
        val keepFirst = rows.indices.filter { rows[it].active || rows[it].heartbeat }
        val rest = rows.indices.filter { it !in keepFirst }
        var kept = (keepFirst + rest).take(MAX_SESSIONS).toMutableList()
        var frame = sessionFrame(rows, kept)
        while (frame.second.encodeToByteArray().size > MAX_FRAME_BYTES) {
            val giveUp = kept.indexOfLast { i -> !rows[i].active && !rows[i].heartbeat }
            // Nothing left that may go: the two rows that must stay are already alone.
            if (giveUp < 0) break
            kept.removeAt(giveUp)
            frame = sessionFrame(rows, kept)
        }
        return frame
    }

    private fun sessionFrame(candidates: List<CopotsSessionRow>, kept: List<Int>): Pair<List<CopotsSessionRow>, String> {
        // Drawn in the list's own order, whatever order they were kept in.
        val ordered = kept.sorted().map { candidates[it] }
        val activeIdx = ordered.indexOfFirst { it.active }
        val frame = buildJsonObject {
            put("type", "sessions")
            put("active", if (activeIdx >= 0) activeIdx.toString() else "")
            putJsonArray("items") {
                ordered.forEachIndexed { i, r ->
                    addJsonObject {
                        put("id", i.toString())
                        put("title", r.title)
                        put("n", r.messages)
                    }
                }
            }
        }.toString()
        return ordered to frame
    }

    /**
     * `{"type":"history",…}`: the newest lines that fit, in order. Unlike the chat list the
     * newest matter here, so lines are given up from the front.
     */
    fun history(lines: List<CopotsHistoryLine>): String {
        var kept = lines.takeLast(MAX_HISTORY).map { it.copy(text = clip(it.text)) }
        var frame = historyFrame(kept)
        while (frame.encodeToByteArray().size > MAX_FRAME_BYTES && kept.size > 1) {
            kept = kept.drop(1)
            frame = historyFrame(kept)
        }
        return frame
    }

    private fun historyFrame(lines: List<CopotsHistoryLine>): String = buildJsonObject {
        put("type", "history")
        putJsonArray("items") {
            for (l in lines) {
                addJsonObject {
                    put("r", if (l.user) 0 else 1)
                    put("t", l.text)
                    put("s", "")
                }
            }
        }
    }.toString()

    /** The first [MAX_LINE_CHARS] characters, never splitting a surrogate pair. */
    private fun clip(text: String): String {
        if (text.length <= MAX_LINE_CHARS) return text
        val cut = text.take(MAX_LINE_CHARS)
        return if (cut.last().isHighSurrogate()) cut.dropLast(1) else cut
    }
}

/**
 * The answer to a frame that is over the cube's limit is the same for every frame built
 * around one free text: trim the text, on code-point boundaries, until the whole frame
 * fits. [frameSize] measures the whole frame built around the text it is given. The cut
 * never splits a surrogate pair, so a character past the BMP cannot turn into a broken
 * one at the edge. The trimmed text is returned: the caller builds the frame from it.
 */
internal fun textThatFits(maxBytes: Int, text: String, frameSize: (String) -> Int): String {
    var fitted = text
    while (frameSize(fitted) > maxBytes && fitted.isNotEmpty()) {
        fitted = dropLastCodePoint(fitted).trimEnd()
    }
    return fitted
}

internal fun dropLastCodePoint(s: String): String {
    if (s.isEmpty()) return s
    val last = s[s.length - 1]
    val pair = last.isLowSurrogate() && s.length >= 2 && s[s.length - 2].isHighSurrogate()
    return s.dropLast(if (pair) 2 else 1)
}
