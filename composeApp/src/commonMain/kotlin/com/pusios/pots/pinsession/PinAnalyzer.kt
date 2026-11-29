// The two-pass analysis: map over windows of the transcript, reduce the
// candidates, validate the answer in code. The model is an injected function, so
// the whole flow — including the broken-window and failed-reduce paths — runs in
// a unit test without a provider, a network or a device.

package com.pusios.pots.pinsession

import kotlinx.serialization.json.Json

/** One call to the user's selected model: system prompt in, raw answer out. */
fun interface PinModel {
    /** Returns null when the request could not be made at all (no network, no engine). */
    suspend fun complete(system: String, user: String): String?
}

/** The bounds of one analysis run. */
data class PinAnalysisRules(
    /** Fragments per map request: ~20 s each, so this is 8–10 minutes of speech. */
    val maxSegmentsPerWindow: Int = 30,
    /** …and the same bound in characters, whichever is hit first. */
    val maxCharsPerWindow: Int = 6_000,
    val validation: PinValidationLimits = PinValidationLimits(),
)

/**
 * What one analysis produced.
 *
 * [windowsTotal] and [windowsAnalysed] are what the card says («разобрано 9 из
 * 12 фрагментов»): a partial result is shown, never hidden, and the transcript is
 * always there to fall back on.
 */
data class PinAnalysisOutcome(
    val result: PinSessionResult?,
    val windowsAnalysed: Int,
    val windowsTotal: Int,
    val rejected: List<String> = emptyList(),
    val failure: String? = null,
) {
    val isPartial: Boolean get() = windowsAnalysed < windowsTotal
}

/**
 * Structures a recorded session.
 *
 * Two passes, because one request per session is one point of failure: a long
 * transcript may not fit a local model at all, a single parse error would lose
 * the whole result, and a dropped connection would lose the session's evening.
 * The map pass is cheap and parallel-safe by construction; the reduce pass is
 * given only the candidates, never the transcript again.
 *
 * A single-window session skips the reduce pass: there is nothing to merge, and
 * the extra request would only add a way to fail.
 */
class PinAnalyzer(
    private val model: PinModel,
    private val rules: PinAnalysisRules = PinAnalysisRules(),
) {

    suspend fun analyse(
        session: PinSession,
        nowMs: Long,
        sessionStartIso: String,
    ): PinAnalysisOutcome {
        val windows = windowsOf(session.segments)
        if (windows.isEmpty()) {
            return PinAnalysisOutcome(
                result = null,
                windowsAnalysed = 0,
                windowsTotal = 0,
                failure = "в сессии нет распознанных фрагментов",
            )
        }
        val system = pinMapSystemPrompt(sessionStartIso)
        val parts = mutableListOf<PinSessionResult>()
        val rejected = mutableListOf<String>()
        var analysed = 0
        for (window in windows) {
            val answer = model.complete(system, pinMapUserPrompt(session, window.first, window.last))
                ?: continue
            when (val parsed = PinSessionValidator.parse(answer, session, nowMs, rules.validation)) {
                is PinParseOutcome.Parsed -> {
                    parts += parsed.result
                    rejected += parsed.rejected
                    analysed++
                }

                is PinParseOutcome.Failed -> rejected += "фрагменты ${window.first}–${window.last}: ${parsed.reason}"
            }
        }
        if (parts.isEmpty()) {
            return PinAnalysisOutcome(
                result = null,
                windowsAnalysed = 0,
                windowsTotal = windows.size,
                rejected = rejected,
                failure = "разбор не удался ни в одном фрагменте",
            )
        }
        val merged = PinSessionValidator.merge(parts, session, rules.validation)
        if (windows.size == 1) {
            return PinAnalysisOutcome(merged, analysed, windows.size, rejected)
        }
        // The reduce pass is the only place where the summary can become one text
        // and duplicates across windows can be recognised as duplicates. When it
        // fails, the deterministic merge is already a valid result — it is shown
        // with the partial mark, and nothing the user said is lost.
        val reduced = model.complete(
            pinReduceSystemPrompt(),
            pinReduceUserPrompt(Json.encodeToString(PinSessionResult.serializer(), merged)),
        )
        val final = reduced?.let { PinSessionValidator.parse(it, session, nowMs, rules.validation) }
        return when (final) {
            is PinParseOutcome.Parsed -> PinAnalysisOutcome(
                result = final.result,
                windowsAnalysed = analysed,
                windowsTotal = windows.size,
                rejected = rejected + final.rejected,
            )

            else -> PinAnalysisOutcome(
                result = merged,
                windowsAnalysed = analysed,
                windowsTotal = windows.size,
                rejected = rejected + "сведение не удалось, кандидаты объединены локально",
            )
        }
    }

    /**
     * Splits the transcript into windows the model can hold at once. Fragments are
     * never cut: a window is a range of whole segments, so every `sourceSegments`
     * index the model sees points at a real fragment.
     */
    private fun windowsOf(segments: List<PinSegment>): List<IntRange> {
        if (segments.isEmpty()) return emptyList()
        val windows = mutableListOf<IntRange>()
        var start = 0
        var chars = 0
        var count = 0
        for ((position, segment) in segments.withIndex()) {
            val nextChars = chars + segment.text.length
            if (count > 0 && (count >= rules.maxSegmentsPerWindow || nextChars > rules.maxCharsPerWindow)) {
                windows += start..(position - 1)
                start = position
                chars = 0
                count = 0
            }
            chars += segment.text.length
            count++
        }
        windows += start..(segments.lastIndex)
        return windows
    }
}
