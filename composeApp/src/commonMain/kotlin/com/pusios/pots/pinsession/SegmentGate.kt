// The junk gate: what the recognizer produced goes through here before it is
// written into a session. The rules are the ones `docs/features/pin-session.md`
// argues for under «The junk filter» — most of the junk a continuous session sees
// is *empty*, so the gate is mostly a text and duration filter, and confidence
// is only a tie-breaker (Vosk quantises it to 1.000).

package com.pusios.pots.pinsession

/** One fragment as the engine reported it, before the gate has judged it. */
data class RawSegment(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val meanConf: Float? = null,
)

/** Why a fragment was not stored. The reason is kept for the debug card and for the tests. */
enum class GateDrop {
    /** Nothing was recognised: silence and noise both land here, and they are the common case. */
    Empty,

    /** Fewer words or characters than a sentence needs. */
    TooShort,

    /** Shorter than a real utterance — a cough, a door, half a word. */
    TooBrief,

    /** Only fillers: «ну», «вот», «это», «как бы». */
    StopWords,

    /** The same phrase again within the dedupe window — echo, a repeat, a re-decode. */
    Duplicate,

    /** Short *and* uncertain: the one case where a low confidence is enough to drop. */
    LowConfidence,
}

/** What the gate decided about one fragment. */
sealed interface GateVerdict {

    /**
     * Store it. [merged] means it replaces the previously kept fragment instead of
     * following it: a sentence the recognizer cut in the middle of is glued back
     * together, so the transcript reads as speech and not as a teleprompter.
     */
    data class Keep(val segment: PinSegment, val merged: Boolean = false) : GateVerdict

    data class Drop(val reason: GateDrop) : GateVerdict
}

/** The thresholds of the gate. Defaults are the ones the report argues for. */
data class SegmentGateRules(
    /** A sentence needs two words… */
    val minWords: Int = 2,
    /** …and enough letters to mean something. */
    val minChars: Int = 8,
    /** Speech shorter than this is a sound, not an utterance. */
    val minSpeechMs: Long = 600,
    /** Confidence below this marks a fragment as shaky; below it *and* short it is dropped. */
    val lowConfidence: Float = 0.55f,
    /** How many words a fragment may have and still be dropped for low confidence. */
    val lowConfidenceMaxWords: Int = 3,
    /** A pause shorter than this does not end a sentence the recognizer split. */
    val mergeGapMs: Long = 1_500,
    /** A glued sentence stops growing here: past it the text is its own fragment again. */
    val maxMergedChars: Int = 400,
    /** How many kept fragments are remembered for the duplicate check… */
    val duplicateHistory: Int = 5,
    /** …and how far back in time that memory reaches. */
    val duplicateWindowMs: Long = 60_000,
    /** A word repeated more often than this in a row is a decoder stutter. */
    val maxWordRepeat: Int = 4,
)

/**
 * Judges the fragments of one continuous session.
 *
 * Stateful on purpose: the duplicate check needs the last few kept fragments and
 * the merge rule needs the last one, and both are facts about the session rather
 * than about the fragment. One gate per session; [reset] starts a fresh one when
 * a stored session is resumed.
 */
class SegmentGate(private val rules: SegmentGateRules = SegmentGateRules()) {

    /** A pause longer than this ends a sentence, so a resumed session leaves one. */
    val mergeGapMs: Long get() = rules.mergeGapMs

    private class Kept(val endMs: Long, val normalized: String)

    private var nextIndex = 0
    private var lastKept: PinSegment? = null
    private val recent = ArrayDeque<Kept>()

    /** Continues the numbering of a resumed session. */
    fun reset(fromIndex: Int = 0) {
        nextIndex = fromIndex
        lastKept = null
        recent.clear()
    }

    /**
     * Judges one fragment. A fragment that continues the previous sentence is
     * glued first: the short/brief thresholds ask «is this a sentence on its
     * own?», and a one-word streaming delta inside a sentence is not. The filler
     * filter runs before the glue — a fragment made only of fillers is junk even
     * inside the continuation window. A fragment that starts fresh still has to
     * pass every filter.
     */
    fun offer(raw: RawSegment): GateVerdict {
        val text = collapseRepeats(raw.text, rules.maxWordRepeat).trim()
        if (text.isEmpty()) return GateVerdict.Drop(GateDrop.Empty)

        val words = text.split(WHITESPACE).filter { it.isNotBlank() }
        val normalized = normalizeForCompare(text)
        if (normalized.isNotEmpty() && isDuplicate(normalized, raw.endMs)) {
            return GateVerdict.Drop(GateDrop.Duplicate)
        }

        val shaky = raw.meanConf?.let { it < rules.lowConfidence } == true
        if (shaky && words.size <= rules.lowConfidenceMaxWords) {
            return GateVerdict.Drop(GateDrop.LowConfidence)
        }

        val previous = lastKept
        if (normalized.isNotEmpty() && previous != null && continuesPrevious(previous, raw)) {
            // A filler-only fragment never glues: «ну» after a kept phrase is still junk.
            // (Checked here rather than before TooShort so a fresh «да» stays TooShort.)
            if (isOnlyStopWords(words)) return GateVerdict.Drop(GateDrop.StopWords)
            val merged = previous.copy(
                endMs = raw.endMs,
                text = "${previous.text} ${text.trimEnd('.', ',', ';', ':')}".trim(),
                meanConf = meanOf(previous.meanConf, raw.meanConf),
                lowConfidence = previous.lowConfidence || shaky,
            )
            lastKept = merged
            remember(normalized, raw.endMs)
            return GateVerdict.Keep(merged, merged = true)
        }

        if (words.size < rules.minWords || text.length < rules.minChars) {
            return GateVerdict.Drop(GateDrop.TooShort)
        }
        if (raw.endMs - raw.startMs < rules.minSpeechMs) return GateVerdict.Drop(GateDrop.TooBrief)
        if (isOnlyStopWords(words)) return GateVerdict.Drop(GateDrop.StopWords)

        val segment = PinSegment(
            index = nextIndex++,
            startMs = raw.startMs,
            endMs = raw.endMs,
            text = text,
            meanConf = raw.meanConf,
            lowConfidence = shaky,
        )
        lastKept = segment
        remember(normalized, raw.endMs)
        return GateVerdict.Keep(segment)
    }

    /**
     * True when [raw] finishes the sentence of [previous] rather than starting a
     * new one: the recognizer cut it mid-phrase at its own ~20 s boundary, there
     * was no real pause, the previous text does not end a sentence, and the glue
     * does not grow the fragment past what one window of the analyzer wants.
     */
    private fun continuesPrevious(previous: PinSegment, raw: RawSegment): Boolean {
        if (raw.startMs - previous.endMs >= rules.mergeGapMs) return false
        val tail = previous.text.trimEnd()
        if (tail.isEmpty()) return false
        if (tail.last() in SENTENCE_ENDS) return false
        val next = raw.text.trim()
        if (next.isEmpty()) return false
        // A capitalised first word is how the engine starts a new sentence.
        if (next.first().isUpperCase()) return false
        return previous.text.length + next.length + 1 <= rules.maxMergedChars
    }

    private fun isDuplicate(normalized: String, endMs: Long): Boolean {
        val horizon = endMs - rules.duplicateWindowMs
        recent.removeAll { it.endMs < horizon }
        return recent.any { it.normalized == normalized }
    }

    private fun remember(normalized: String, endMs: Long) {
        recent.addLast(Kept(endMs, normalized))
        while (recent.size > rules.duplicateHistory) recent.removeFirst()
    }

    private fun isOnlyStopWords(words: List<String>): Boolean = words.all { word ->
        normalizeWord(word) in STOP_WORDS
    }

    private companion object {
        val WHITESPACE = Regex("\\s+")
        val NON_WORD = Regex("[^\\p{L}\\p{N} ]+")

        const val SENTENCE_ENDS = ".!?…"

        /**
         * Fillers a continuous session hears all day. The list is deliberately
         * short: a word here is thrown away whenever it is the *whole* fragment —
         * even when it follows a kept fragment inside the merge window — so a
         * false positive costs the user a sentence.
         */
        val STOP_WORDS = setOf(
            "а", "ага", "бы", "вот", "да", "давай", "же", "и", "как", "короче",
            "ли", "м", "мм", "ну", "нет", "ой", "так", "типа", "угу", "э", "эм",
            "это",
        )

        fun normalizeWord(word: String): String = NON_WORD.replace(word.lowercase(), "").trim()

        fun normalizeForCompare(text: String): String = NON_WORD.replace(text.lowercase(), " ").trim().replace(WHITESPACE, " ")

        /** «ну ну ну ну ну» is a stutter, not five words. */
        fun collapseRepeats(text: String, maxRepeat: Int): String {
            val tokens = text.split(WHITESPACE).filter { it.isNotBlank() }
            if (tokens.size < maxRepeat) return text
            val out = mutableListOf<String>()
            var run = 0
            var previous: String? = null
            for (token in tokens) {
                if (previous != null && token.equals(previous, ignoreCase = true)) {
                    run++
                    if (run >= maxRepeat) continue
                } else {
                    run = 1
                }
                out += token
                previous = token
            }
            return out.joinToString(" ")
        }

        fun meanOf(first: Float?, second: Float?): Float? = when {
            first == null -> second
            second == null -> first
            else -> (first + second) / 2f
        }
    }
}
