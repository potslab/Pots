// The validator: the only thing that decides whether what the model said is a
// fact of the session. It runs in code, never in the model, and every rule here
// exists because a model that is asked to structure a transcript will otherwise
// invent a date, drop a source and hand the user a calendar event nobody said.

package com.pusios.pots.pinsession

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** The bounds the validator enforces on one analysis. */
data class PinValidationLimits(
    val maxEvents: Int = 20,
    val maxTasks: Int = 30,
    val maxNotes: Int = 20,
    val summaryMaxChars: Int = 600,
    /** A date before the session by more than this is a mistake, not a plan. */
    val pastWindowMs: Long = 24L * 60 * 60 * 1000,
    /** Two years ahead is the edge of «a real plan» and the edge of a typo. */
    val futureWindowMs: Long = 2L * 365 * 24 * 60 * 60 * 1000,
    val maxEventDurationMs: Long = 24L * 60 * 60 * 1000,
    val maxTitleChars: Int = 200,
    val maxBodyChars: Int = 4_000,
    val maxTags: Int = 10,
    val maxTagChars: Int = 40,
)

/** What came out of a piece of model output. */
sealed interface PinParseOutcome {

    /** [rejected] names what was thrown away and why — shown in the card's debug line. */
    data class Parsed(val result: PinSessionResult, val rejected: List<String>) : PinParseOutcome

    /** Nothing usable: the window is counted as unparsed and the rest of the analysis continues. */
    data class Failed(val reason: String) : PinParseOutcome
}

/**
 * Turns model output into a [PinSessionResult] the card can trust.
 *
 * The rules, in the order they are applied to every item:
 *
 * 1. a blank title drops the item — there is nothing to show and nothing to create;
 * 2. an event without a parseable absolute start is not an event: it becomes an
 *    `unresolved` line instead, because a date the model guessed is worse than a
 *    missing one;
 * 3. a date outside `[session − 1 day; session + 2 years]` is dropped;
 * 4. an end before the start, or more than a day after it, is dropped (the event
 *    keeps its start);
 * 5. an item whose `sourceSegments` is empty or points at a fragment that does
 *    not exist is dropped — this is the defence against invention;
 * 6. duplicates (same normalized title and same day) are merged, keeping the
 *    higher confidence and the union of the sources;
 * 7. the per-kind caps keep the most confident items;
 * 8. the summary is trimmed to the last sentence that fits.
 */
@OptIn(ExperimentalTime::class)
object PinSessionValidator {

    fun parse(
        json: String,
        session: PinSession,
        nowMs: Long,
        limits: PinValidationLimits = PinValidationLimits(),
    ): PinParseOutcome {
        val obj = jsonObjectOf(json) ?: return PinParseOutcome.Failed("ответ модели не JSON")
        val schema = obj.text("schema")
        if (schema != null && schema != PIN_SESSION_SCHEMA) {
            return PinParseOutcome.Failed("чужая схема: $schema")
        }
        val rejected = mutableListOf<String>()
        val events = obj.items("events").mapNotNull { element ->
            readEvent(element, session, nowMs, limits, rejected)
        }
        val tasks = obj.items("tasks").mapNotNull { element ->
            readTask(element, session, limits, rejected)
        }
        val notes = obj.items("notes").mapNotNull { element ->
            readNote(element, session, limits, rejected)
        }
        val summary = obj.text("summary").orEmpty()
        val unresolved = obj.items("unresolved").mapNotNull { element ->
            (element as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.trim()?.takeIf { it.isNotEmpty() }
        }
        val sanitized = sanitize(
            PinSessionResult(
                summary = summary,
                events = events,
                tasks = tasks,
                notes = notes,
                unresolved = unresolved,
            ),
            session,
            limits,
        )
        return PinParseOutcome.Parsed(sanitized, rejected)
    }

    /**
     * Applies the rules to an already-structured result — the reduce step's output,
     * and the local merge that stands in for it when the model cannot be reached.
     */
    fun sanitize(
        result: PinSessionResult,
        session: PinSession,
        limits: PinValidationLimits = PinValidationLimits(),
    ): PinSessionResult {
        val events = dedupeEvents(result.events)
            .sortedByDescending { it.confidence }
            .take(limits.maxEvents)
            .sortedBy { startOf(it.startIso) ?: Long.MAX_VALUE }
        val tasks = dedupeTasks(result.tasks)
            .sortedByDescending { it.confidence }
            .take(limits.maxTasks)
        val notes = dedupeNotes(result.notes)
            .sortedByDescending { it.confidence }
            .take(limits.maxNotes)
        return PinSessionResult(
            summary = trimSummary(result.summary, limits.summaryMaxChars),
            events = events.mapIndexed { index, event -> event.copy(id = "event:$index") },
            tasks = tasks.mapIndexed { index, task -> task.copy(id = "task:$index") },
            notes = notes.mapIndexed { index, note -> note.copy(id = "note:$index") },
            unresolved = result.unresolved.map { it.take(limits.maxTitleChars) }.distinct().take(20),
        )
    }

    /**
     * The deterministic merge of several windows: the fallback when the reduce
     * request fails, and the input of the reduce request itself.
     */
    fun merge(
        parts: List<PinSessionResult>,
        session: PinSession,
        limits: PinValidationLimits = PinValidationLimits(),
    ): PinSessionResult = sanitize(
        PinSessionResult(
            summary = parts.mapNotNull { it.summary.trim().takeIf(String::isNotEmpty) }
                .joinToString(" ")
                .take(limits.summaryMaxChars * 2),
            events = parts.flatMap { it.events },
            tasks = parts.flatMap { it.tasks },
            notes = parts.flatMap { it.notes },
            unresolved = parts.flatMap { it.unresolved },
        ),
        session,
        limits,
    )

    // ---- reading one item ----------------------------------------------------

    private fun readEvent(
        element: JsonElement,
        session: PinSession,
        nowMs: Long,
        limits: PinValidationLimits,
        rejected: MutableList<String>,
    ): PinEvent? {
        val obj = element as? JsonObject ?: return null
        val title = obj.text("title")?.take(limits.maxTitleChars)
        if (title.isNullOrBlank()) {
            rejected += "событие без названия"
            return null
        }
        val startIso = obj.text("start") ?: obj.text("startIso")
        val startMs = startIso?.let(::startOf)
        if (startIso == null || startMs == null) {
            rejected += "«$title»: нет абсолютной даты"
            return null
        }
        if (startMs < session.startedAtMs - limits.pastWindowMs ||
            startMs > nowMs + limits.futureWindowMs
        ) {
            rejected += "«$title»: дата вне окна сессии"
            return null
        }
        val sources = obj.intList("sourceSegments")
        if (!sourcesValid(sources, session)) {
            rejected += "«$title»: нет источника в расшифровке"
            return null
        }
        val endIso = obj.text("end") ?: obj.text("endIso")
        val endMs = endIso?.let(::startOf)
        val safeEnd = if (endMs != null && endMs > startMs && endMs - startMs <= limits.maxEventDurationMs) {
            endIso
        } else {
            null
        }
        return PinEvent(
            id = "",
            title = title,
            startIso = startIso,
            endIso = safeEnd,
            allDay = obj.bool("allDay") ?: false,
            location = obj.text("location")?.take(limits.maxTitleChars),
            notes = obj.text("notes")?.take(limits.maxBodyChars),
            confidence = obj.number("confidence") ?: 0f,
            sourceSegments = sources.distinct().sorted(),
        )
    }

    private fun readTask(
        element: JsonElement,
        session: PinSession,
        limits: PinValidationLimits,
        rejected: MutableList<String>,
    ): PinTask? {
        val obj = element as? JsonObject ?: return null
        val title = obj.text("title")?.take(limits.maxTitleChars)
        if (title.isNullOrBlank()) {
            rejected += "задача без названия"
            return null
        }
        val sources = obj.intList("sourceSegments")
        if (!sourcesValid(sources, session)) {
            rejected += "«$title»: нет источника в расшифровке"
            return null
        }
        // A due date the model made up is worse than no due date: unparseable means
        // «no date», not «drop the task» — the task itself was still said.
        val dueIso = (obj.text("due") ?: obj.text("dueIso"))?.takeIf { startOf(it) != null }
        val priority = obj.text("priority")?.lowercase()?.takeIf { it in PRIORITIES } ?: "normal"
        return PinTask(
            id = "",
            title = title,
            dueIso = dueIso,
            priority = priority,
            notes = obj.text("notes")?.take(limits.maxBodyChars),
            confidence = obj.number("confidence") ?: 0f,
            sourceSegments = sources.distinct().sorted(),
        )
    }

    private fun readNote(
        element: JsonElement,
        session: PinSession,
        limits: PinValidationLimits,
        rejected: MutableList<String>,
    ): PinNote? {
        val obj = element as? JsonObject ?: return null
        val title = obj.text("title")?.take(limits.maxTitleChars)
        val body = obj.text("body")?.take(limits.maxBodyChars)
        if (title.isNullOrBlank() || body.isNullOrBlank()) {
            rejected += "заметка без названия или текста"
            return null
        }
        val sources = obj.intList("sourceSegments")
        if (!sourcesValid(sources, session)) {
            rejected += "«$title»: нет источника в расшифровке"
            return null
        }
        val tags = obj.items("tags").mapNotNull { tag ->
            (tag as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
                ?.trim()
                ?.take(limits.maxTagChars)
                ?.takeIf { it.isNotEmpty() }
        }
        return PinNote(
            id = "",
            title = title,
            body = body,
            tags = tags.distinct().take(limits.maxTags),
            confidence = obj.number("confidence") ?: 0f,
            sourceSegments = sources.distinct().sorted(),
        )
    }

    /** An item is traceable only when every source it names exists in this session. */
    private fun sourcesValid(sources: List<Int>, session: PinSession): Boolean {
        if (sources.isEmpty()) return false
        val size = session.segments.size
        return sources.all { it in 0 until size }
    }

    // ---- duplicates ----------------------------------------------------------

    private fun dedupeEvents(events: List<PinEvent>): List<PinEvent> = mergeDuplicates(
        events,
        keyOf = { normalizeTitle(it.title) to dayOf(it.startIso) },
        merge = { first, second ->
            first.copy(
                confidence = maxOf(first.confidence, second.confidence),
                sourceSegments = (first.sourceSegments + second.sourceSegments).distinct().sorted(),
                endIso = first.endIso ?: second.endIso,
            )
        },
    )

    private fun dedupeTasks(tasks: List<PinTask>): List<PinTask> = mergeDuplicates(
        tasks,
        keyOf = { normalizeTitle(it.title) to dayOf(it.dueIso) },
        merge = { first, second ->
            first.copy(
                confidence = maxOf(first.confidence, second.confidence),
                sourceSegments = (first.sourceSegments + second.sourceSegments).distinct().sorted(),
                dueIso = first.dueIso ?: second.dueIso,
            )
        },
    )

    private fun dedupeNotes(notes: List<PinNote>): List<PinNote> = mergeDuplicates(
        notes,
        keyOf = { normalizeTitle(it.title) to Long.MIN_VALUE },
        merge = { first, second ->
            first.copy(
                confidence = maxOf(first.confidence, second.confidence),
                sourceSegments = (first.sourceSegments + second.sourceSegments).distinct().sorted(),
            )
        },
    )

    private fun <T> mergeDuplicates(
        items: List<T>,
        keyOf: (T) -> Pair<String, Long>,
        merge: (T, T) -> T,
    ): List<T> {
        val order = mutableListOf<Pair<String, Long>>()
        val byKey = mutableMapOf<Pair<String, Long>, T>()
        for (item in items) {
            val key = keyOf(item)
            val existing = byKey[key]
            if (existing == null) {
                order += key
                byKey[key] = item
            } else {
                byKey[key] = merge(existing, item)
            }
        }
        return order.map(byKey::getValue)
    }

    private fun trimSummary(summary: String, maxChars: Int): String {
        val text = summary.trim()
        if (text.length <= maxChars) return text
        val cut = text.take(maxChars)
        val boundary = cut.lastIndexOfAny(charArrayOf('.', '!', '?', '…', '\n'))
        return if (boundary > maxChars / 2) cut.take(boundary + 1).trim() else "${cut.trimEnd()}…"
    }

    // ---- JSON helpers --------------------------------------------------------

    private fun jsonObjectOf(raw: String): JsonObject? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching { Json.parseToJsonElement(raw.substring(start, end + 1)).jsonObject }.getOrNull()
    }

    private fun JsonObject.text(key: String): String? {
        val value = this[key] as? JsonPrimitive ?: return null
        if (value is JsonNull) return null
        return value.content.trim().takeIf { it.isNotEmpty() }
    }

    private fun JsonObject.number(key: String): Float? {
        val value = this[key] as? JsonPrimitive ?: return null
        if (value is JsonNull) return null
        return value.content.toFloatOrNull()?.takeIf { it.isFinite() }
    }

    private fun JsonObject.bool(key: String): Boolean? {
        val value = this[key] as? JsonPrimitive ?: return null
        if (value is JsonNull) return null
        return when (value.content.lowercase()) {
            "true", "1", "yes" -> true
            "false", "0", "no" -> false
            else -> null
        }
    }

    private fun JsonObject.items(key: String): List<JsonElement> =
        (this[key] as? JsonArray)?.toList().orEmpty()

    private fun JsonObject.intList(key: String): List<Int> = items(key).mapNotNull { element ->
        val primitive = element as? JsonPrimitive ?: return@mapNotNull null
        if (primitive is JsonNull) return@mapNotNull null
        primitive.content.toIntOrNull()
    }

    private fun startOf(iso: String): Long? = try {
        Instant.parse(iso).toEpochMilliseconds()
    } catch (_: Exception) {
        null
    }

    private fun dayOf(iso: String?): Long {
        val ms = iso?.let(::startOf) ?: return Long.MIN_VALUE
        return ms.floorDiv(DAY_MS)
    }

    private fun normalizeTitle(title: String): String =
        NON_WORD.replace(title.lowercase(), " ").trim().replace(WHITESPACE, " ")

    private const val DAY_MS = 24L * 60 * 60 * 1000

    private val WHITESPACE = Regex("\\s+")

    private val NON_WORD = Regex("[^\\p{L}\\p{N} ]+")

    private val PRIORITIES = setOf("low", "normal", "high")
}
