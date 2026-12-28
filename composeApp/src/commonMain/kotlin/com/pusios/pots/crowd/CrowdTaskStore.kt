@file:OptIn(ExperimentalTime::class)

package com.pusios.pots.crowd

import com.pusios.pots.data.AppSettings
import com.pusios.pots.data.getCrowdTasksJson
import com.pusios.pots.data.setCrowdTasksJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/**
 * Disk layer of [CrowdTaskStore]. Raw text in, raw text out: the store owns versioning and
 * recovery, an implementation only has to make [saveRaw] atomic.
 */
interface CrowdTaskPersistence {
    fun loadRaw(): String?

    fun saveRaw(raw: String)
}

expect fun createCrowdTaskPersistence(appSettings: AppSettings): CrowdTaskPersistence

/** Settings-key fallback for platforms without a filesystem (iOS, web). */
class SettingsCrowdTaskPersistence(private val appSettings: AppSettings) : CrowdTaskPersistence {
    override fun loadRaw(): String? = appSettings.getCrowdTasksJson().takeIf { it.isNotBlank() }

    override fun saveRaw(raw: String) {
        appSettings.setCrowdTasksJson(raw)
    }
}

@Serializable
internal data class CrowdTaskEnvelope(
    val version: Int = CrowdTaskCodec.CURRENT_VERSION,
    val tasks: List<CrowdTask> = emptyList(),
)

/**
 * Versioned JSON codec of the task list.
 *
 * - current shape: `{"version":1,"tasks":[...]}`;
 * - a bare JSON array (the v0 shape, written before the envelope existed) is still read and
 *   marked for rewrite;
 * - a single unreadable task is dropped instead of losing the whole queue.
 */
internal object CrowdTaskCodec {
    const val CURRENT_VERSION = 1

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    data class Decoded(val tasks: List<CrowdTask>, val needsRewrite: Boolean)

    fun decode(raw: String?): Decoded {
        if (raw.isNullOrBlank()) return Decoded(emptyList(), needsRewrite = false)
        val element = try {
            json.parseToJsonElement(raw)
        } catch (_: Exception) {
            return Decoded(emptyList(), needsRewrite = true)
        }
        return when (element) {
            is JsonArray -> Decoded(decodeTasks(element), needsRewrite = true)

            is JsonObject -> {
                val version = element["version"]?.let { runCatching { it.jsonPrimitive.content.toInt() }.getOrNull() } ?: 0
                val array = element["tasks"] as? JsonArray ?: JsonArray(emptyList())
                val tasks = decodeTasks(array)
                Decoded(tasks, needsRewrite = version != CURRENT_VERSION || tasks.size != array.size)
            }

            else -> Decoded(emptyList(), needsRewrite = true)
        }
    }

    fun encode(tasks: List<CrowdTask>): String = json.encodeToString(CrowdTaskEnvelope.serializer(), CrowdTaskEnvelope(CURRENT_VERSION, tasks))

    private fun decodeTasks(array: JsonArray): List<CrowdTask> = array.mapNotNull { element ->
        runCatching { json.decodeFromString(CrowdTask.serializer(), element.toString()) }.getOrNull()
    }
}

/** Retention and restart-recovery rules, kept pure so they are testable without files or time. */
internal object CrowdTaskMaintenance {
    /** Finished tasks are kept this long for history/details, then dropped. */
    const val RETENTION_MS: Long = 7L * 24 * 60 * 60 * 1000

    fun retainRecent(tasks: List<CrowdTask>, now: Long): List<CrowdTask> = tasks.filterNot { task ->
        task.status.isTerminal && (task.finishedAt ?: task.createdAt) < now - RETENTION_MS
    }

    /**
     * A task that was RUNNING when the process died cannot be resumed — its coroutine is gone.
     * It becomes INTERRUPTED (or CANCELLED when cancellation had been requested) and keeps
     * whatever partial result was persisted. QUEUED tasks stay queued and run after start.
     */
    fun recoverAfterRestart(tasks: List<CrowdTask>, now: Long): List<CrowdTask> = tasks.map { task ->
        if (task.status != CrowdTaskStatus.RUNNING) return@map task
        val status = if (task.cancelRequested) CrowdTaskStatus.CANCELLED else CrowdTaskStatus.INTERRUPTED
        task.copy(
            status = status,
            finishedAt = task.finishedAt ?: now,
            error = task.error ?: if (status == CrowdTaskStatus.CANCELLED) {
                "Отменено до перезапуска приложения"
            } else {
                "Прервано перезапуском приложения; сохранён частичный результат"
            },
            resultSummary = task.resultSummary ?: task.resultFull?.take(CrowdResultCard.MAX_CONTEXT_CHARS),
        )
    }
}

/** Owns the persisted task list: versioned decode, migration write-back, retention, recovery. */
class CrowdTaskStore(
    private val persistence: CrowdTaskPersistence,
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    fun load(): List<CrowdTask> {
        val decoded = CrowdTaskCodec.decode(persistence.loadRaw())
        val now = clock()
        val retained = CrowdTaskMaintenance.retainRecent(decoded.tasks, now)
        val recovered = CrowdTaskMaintenance.recoverAfterRestart(retained, now)
        val changed = decoded.needsRewrite || retained != decoded.tasks || recovered != retained
        if (changed) save(recovered)
        return recovered
    }

    fun save(tasks: List<CrowdTask>) {
        persistence.saveRaw(CrowdTaskCodec.encode(tasks))
    }
}
