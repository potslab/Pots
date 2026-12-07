package com.pusios.pots.companion

/**
 * Feeds the reply to the speaker while the agent is still writing it.
 *
 * A remote backend (Hermes) streams one answer over a minute and more. Waiting
 * for the whole turn before the first word is spoken leaves the cube silent
 * long enough to look broken, and the silence is what the owner hears as "the
 * answer was cut off". The dialog hands this feeder the reply text as it stands
 * at every chat update and gets back only the sentences that became complete
 * since the previous call, so the synth/pace pipeline can start on the first
 * one and keep going as the rest arrives.
 *
 * A plain state machine — no Android, no coroutines — so the rules are testable:
 *
 *  - a sentence ends on `.`, `!`, `?` or a newline once it is longer than
 *    [MIN_SENTENCE], exactly as the batch splitter does, so streaming and
 *    batch pacing agree;
 *  - a wall of text with no terminator is cut at the last space past
 *    [MAX_PENDING], so an unpunctuated answer is still spoken as it grows;
 *  - a fenced block is never spoken: the cube cannot show code, and a
 *    half-written fence would otherwise be read out and then vanish when the
 *    closing fence arrives. Text after the fence is spoken when it appears.
 *
 * `update` is idempotent for a text that did not grow, and never speaks the same
 * characters twice — a final rewrite of the row that is not an extension of what
 * was already spoken stops the feed instead of repeating the answer.
 */
internal class CopotsSpeechFeed {

    private val pending = StringBuilder()

    /** Characters of the visible text already moved into [pending]. */
    private var seen = 0

    /** The visible text as of the last call: a text that stops extending it was rewritten. */
    private var lastVisible = ""

    private var spokeAnything = false

    /** Sentences that became complete since the last call, in order. */
    fun update(text: String): List<String> {
        val visible = visiblePart(text)
        if (!visible.startsWith(lastVisible)) {
            // The row was rewritten into something that is not an extension of
            // what was already read out. Repeating the answer is worse than a
            // short one: stop feeding.
            if (spokeAnything) return emptyList()
            pending.clear()
            seen = 0
        }
        if (visible.length > seen) {
            pending.append(visible, seen, visible.length)
            seen = visible.length
        }
        lastVisible = visible
        return drain()
    }

    /** Whatever is left once the turn ended, including an unfinished sentence. */
    fun finish(text: String): List<String> {
        val out = update(text).toMutableList()
        val tail = pending.toString().trim()
        pending.clear()
        if (tail.isNotEmpty()) out.addAll(chunk(tail))
        if (out.isNotEmpty()) spokeAnything = true
        return out
    }

    /** True once a sentence has been handed out — the pipeline has audio to play. */
    val started: Boolean get() = spokeAnything

    private fun drain(): List<String> {
        val out = ArrayList<String>()
        while (true) {
            val cut = boundary(pending)
            if (cut <= 0) break
            val sentence = pending.substring(0, cut).trim()
            pending.delete(0, cut)
            if (sentence.isNotEmpty()) out.addAll(chunk(sentence))
        }
        if (out.isNotEmpty()) spokeAnything = true
        return out
    }

    /** Index just past the end of the first complete sentence, or 0 if none yet. */
    private fun boundary(buf: StringBuilder): Int {
        for (i in buf.indices) {
            val ch = buf[i]
            if ((ch == '.' || ch == '!' || ch == '?' || ch == '\n') && i + 1 > MIN_SENTENCE) return i + 1
        }
        // No terminator: do not let an unpunctuated answer sit silent forever.
        if (buf.length > MAX_PENDING) {
            for (i in minOf(buf.length - 1, MAX_PENDING) downTo 1) {
                if (buf[i] == ' ') return i + 1
            }
        }
        return 0
    }

    private fun chunk(text: String): List<String> = text.chunked(MAX_SENTENCE)

    /**
     * Reasoning stripped before it can reach the voice: closed `<think>…</think>`
     * pairs are cut, an unclosed `<think>` hides everything after it (the answer
     * is not final yet), stray close tags are dropped.
     */
    private fun stripThink(text: String): String {
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val open = text.indexOf("<think", i, ignoreCase = true)
            val single = text.indexOf("<thinking", i, ignoreCase = true)
            val start = when {
                open < 0 -> single
                single < 0 -> open
                else -> minOf(open, single)
            }
            if (start < 0) {
                out.append(text, i, text.length)
                break
            }
            out.append(text, i, start)
            val tagEnd = text.indexOf('>', start)
            if (tagEnd < 0) break
            val close = text.indexOf("</think>", tagEnd, ignoreCase = true)
            if (close < 0) break
            i = close + "</think>".length
        }
        return out.toString().replace(Regex("</?think(?:ing)?[^>]*>", RegexOption.IGNORE_CASE), " ")
    }

    /**
     * The text with every fenced block removed. An unclosed fence hides the rest:
     * what follows it is not final yet. Reasoning blocks are cut the same way:
     * `<think>…</think>` never reaches the voice, and an unclosed `<think>`
     * hides everything after it until the close tag arrives.
     */
    private fun visiblePart(text: String): String {
        val t = stripThink(text)
        val fence = t.indexOf(FENCE)
        if (fence < 0) return t
        val out = StringBuilder(t.length)
        var i = 0
        while (i < t.length) {
            val open = t.indexOf(FENCE, i)
            if (open < 0) {
                out.append(t, i, t.length)
                break
            }
            out.append(t, i, open)
            val close = t.indexOf(FENCE, open + FENCE.length)
            if (close < 0) break
            i = close + FENCE.length
        }
        return out.toString()
    }

    internal companion object {
        const val MIN_SENTENCE = 24
        const val MAX_PENDING = 220
        const val MAX_SENTENCE = 400
        const val FENCE = "```"
    }
}
