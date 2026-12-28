@file:OptIn(ExperimentalTime::class, ExperimentalUuidApi::class)

package com.pusios.pots.crowd

import com.pusios.pots.data.AgentProfile
import com.pusios.pots.data.AgentTuning
import com.pusios.pots.getBackgroundDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * The single application-wide queue of «Толпа» sub-agents.
 *
 * - priorities HIGH → NORMAL → LOW, FIFO inside a priority;
 * - at most `maxConcurrent` runs, at most `maxQueue` waiting;
 * - one spawn rate budget per parent conversation (spawns in the last minute);
 * - idempotency by `idempotencyKey` (same key + same parent returns the existing task);
 * - timeout and cooperative cancellation, partial text kept on both;
 * - every state change is persisted before it is published.
 *
 * Compose-free on purpose: the UI observes [tasks] and [events].
 */
class CrowdDispatcher(
    private val store: CrowdTaskStore,
    private val runner: AgentRunner,
    private val settings: () -> CrowdSettings,
    private val scope: CoroutineScope,
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val newId: () -> String = { Uuid.random().toString() },
    private val profilesProvider: () -> List<AgentProfile> = { emptyList() },
    private val activeProfileProvider: () -> AgentProfile? = { null },
    private val modelSnapshotProvider: () -> CrowdModelSnapshot? = { null },
    private val baseTuningProvider: () -> AgentTuning = { AgentTuning.Default },
    private val persistenceDispatcher: CoroutineContext = getBackgroundDispatcher(),
) {
    private val mutex = Mutex()
    private val jobs = mutableMapOf<String, Job>()
    private var started = false

    private val _tasks = MutableStateFlow<List<CrowdTask>>(emptyList())
    val tasks: StateFlow<List<CrowdTask>> = _tasks.asStateFlow()

    private val _enabled = MutableStateFlow(settings().enabled)

    /**
     * The mode switch as the queue sees it. Separate from [tasks] on purpose: switching the mode
     * with an idle queue changes no task, yet it is still a fact the chat must hear ([onSettingsChanged]).
     */
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _events = MutableSharedFlow<CrowdEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<CrowdEvent> = _events.asSharedFlow()

    /** Loads the persisted queue, migrates/cleans/recoveres it. Idempotent. */
    suspend fun start() {
        mutex.withLock {
            ensureStartedLocked()
        }
        if (settings().enabled) dispatch()
    }

    /** Enqueues a task; returns the receipt without waiting for the run. */
    suspend fun spawn(request: CrowdSpawnRequest): CrowdSpawnResult {
        val result = mutex.withLock {
            ensureStartedLocked()
            val current = settings()
            if (!current.enabled) return@withLock CrowdSpawnResult.failure("crowd_disabled")

            val title = request.title.trim().take(MAX_TITLE_CHARS)
            if (title.isBlank()) return@withLock CrowdSpawnResult.failure("missing_title")
            val brief = request.task.trim()
            if (brief.isBlank()) return@withLock CrowdSpawnResult.failure("missing_task")
            if (brief.length > MAX_BRIEF_CHARS) return@withLock CrowdSpawnResult.failure("task_too_long")
            val context = request.context?.trim()?.takeIf { it.isNotEmpty() }
            if (context != null && context.length > CrowdSettings.MAX_CONTEXT_CHARS) {
                return@withLock CrowdSpawnResult.failure("context_too_long")
            }
            val key = request.idempotencyKey?.trim()?.takeIf { it.isNotEmpty() }
            if (key != null && key.length > MAX_IDEMPOTENCY_KEY_CHARS) return@withLock CrowdSpawnResult.failure("idempotency_key_too_long")

            val tasks = _tasks.value
            if (key != null) {
                val existing = tasks.firstOrNull { it.idempotencyKey == key && it.parentConversationId == request.parentConversationId }
                if (existing != null) {
                    return@withLock CrowdSpawnResult(
                        success = true,
                        taskId = existing.id,
                        status = existing.status,
                        queuePosition = queuePositionOf(existing, tasks),
                        deduplicated = true,
                    )
                }
            }

            if (tasks.count { it.status == CrowdTaskStatus.QUEUED } >= current.maxQueue) {
                return@withLock CrowdSpawnResult.failure("queue_full")
            }
            val now = clock()
            val recentSpawns = tasks.count {
                it.parentConversationId == request.parentConversationId && it.createdAt > now - SPAWN_RATE_WINDOW_MS
            }
            if (recentSpawns >= SPAWN_RATE_LIMIT_PER_MINUTE) {
                return@withLock CrowdSpawnResult.failure("rate_limited")
            }

            val profile = resolveProfile(request.profileId, current)
            if (profile.error != null) return@withLock CrowdSpawnResult.failure(profile.error)

            val task = CrowdTask(
                id = newId(),
                parentConversationId = request.parentConversationId,
                rootUserMessageId = request.rootUserMessageId,
                title = title,
                brief = brief,
                context = context,
                profileId = profile.profile?.id ?: request.profileId,
                profileSnapshot = profile.profile?.let { CrowdProfileSnapshot.from(it, modelSnapshotProvider()) },
                priority = request.priority,
                status = CrowdTaskStatus.QUEUED,
                createdAt = now,
                queuedAt = now,
                idempotencyKey = key,
                depth = 1,
                timeoutSeconds = clampTimeout(request.timeoutSeconds, current),
            )
            val updated = tasks + task
            commit(updated)
            _events.tryEmit(CrowdEvent.Queued(task))
            CrowdSpawnResult(
                success = true,
                taskId = task.id,
                status = task.status,
                queuePosition = queuePositionOf(task, updated),
            )
        }
        if (result.success) requestDispatch()
        return result
    }

    suspend fun cancel(taskId: String): Boolean {
        var jobToCancel: Job? = null
        var cancelledQueued = false
        val found = mutex.withLock {
            ensureStartedLocked()
            val task = _tasks.value.firstOrNull { it.id == taskId } ?: return@withLock false
            if (task.status.isTerminal) return@withLock false
            when (task.status) {
                CrowdTaskStatus.QUEUED -> {
                    val updated = task.copy(
                        status = CrowdTaskStatus.CANCELLED,
                        finishedAt = clock(),
                        cancelRequested = true,
                        error = CANCELED_BEFORE_START,
                    )
                    commit(_tasks.value.map { if (it.id == taskId) updated else it })
                    _events.tryEmit(CrowdEvent.Finished(updated))
                    cancelledQueued = true
                }

                CrowdTaskStatus.RUNNING -> {
                    // Cooperative: the runner's coroutine is cancelled; finalize happens when
                    // the run unwinds (CancellationException → CANCELLED, partial kept).
                    commit(_tasks.value.map { if (it.id == taskId) task.copy(cancelRequested = true) else it })
                    jobToCancel = jobs[taskId]
                }

                else -> Unit
            }
            true
        }
        jobToCancel?.cancel(CancellationException(CANCEL_REQUESTED))
        if (cancelledQueued) requestDispatch()
        return found
    }

    suspend fun setPriority(taskId: String, priority: CrowdPriority): Boolean = mutex.withLock {
        ensureStartedLocked()
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return@withLock false
        if (task.status.isTerminal) return@withLock false
        if (task.priority == priority) return@withLock true
        commit(_tasks.value.map { if (it.id == taskId) task.copy(priority = priority) else it })
        true
    }

    /** Reacts to a settings change; disabling is the kill switch for queue and runs. */
    suspend fun onSettingsChanged() {
        val current = settings()
        // Published before the queue is touched: an idle queue has nothing to commit below, and
        // the switch is still a fact of its own (kill switch on an idle queue, enable with nothing
        // queued). The chat reacts to this flow, not to a task update.
        _enabled.value = current.enabled
        var jobsToCancel: List<Job> = emptyList()
        mutex.withLock {
            ensureStartedLocked()
            if (!current.enabled) {
                val old = _tasks.value
                var changed = false
                val now = clock()
                val updated = old.map { task ->
                    when (task.status) {
                        CrowdTaskStatus.QUEUED -> {
                            changed = true
                            task.copy(
                                status = CrowdTaskStatus.CANCELLED,
                                finishedAt = now,
                                cancelRequested = true,
                                error = DISABLED_BY_SWITCH,
                            ).also { _events.tryEmit(CrowdEvent.Finished(it)) }
                        }

                        CrowdTaskStatus.RUNNING -> {
                            if (task.cancelRequested) {
                                task
                            } else {
                                changed = true
                                task.copy(cancelRequested = true)
                            }
                        }

                        else -> task
                    }
                }
                if (changed) commit(updated)
                jobsToCancel = updated.filter { it.status == CrowdTaskStatus.RUNNING }.mapNotNull { jobs[it.id] }
            }
        }
        jobsToCancel.forEach { it.cancel(CancellationException(DISABLED_BY_SWITCH)) }
        if (current.enabled) dispatch()
    }

    fun list(includeFinished: Boolean): List<CrowdTask> {
        val all = _tasks.value
        val active = all.filterNot { it.status.isTerminal }.sortedWith(queueOrder)
        if (!includeFinished) return active
        val finished = all.filter { it.status.isTerminal }.sortedByDescending { it.finishedAt ?: it.createdAt }
        return active + finished
    }

    suspend fun pendingResults(): List<CrowdResultCard> = mutex.withLock {
        ensureStartedLocked()
        _tasks.value
            .filter { it.status.isTerminal && !it.resultDelivered }
            .sortedBy { it.finishedAt ?: it.createdAt }
            .map { CrowdResultCard.from(it) }
    }

    /** Hands the result card over exactly once: a repeated call (or restart) returns null. */
    suspend fun consumeResult(taskId: String): CrowdResultCard? = mutex.withLock {
        ensureStartedLocked()
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return@withLock null
        if (!task.status.isTerminal || task.resultDelivered) return@withLock null
        val updated = task.copy(resultDelivered = true)
        commit(_tasks.value.map { if (it.id == taskId) updated else it })
        CrowdResultCard.from(task)
    }

    private suspend fun ensureStartedLocked() {
        if (started) return
        started = true
        val loaded = withContext(persistenceDispatcher) { store.load() }
        _tasks.value = loaded
    }

    private suspend fun commit(tasks: List<CrowdTask>) {
        withContext(persistenceDispatcher) { store.save(tasks) }
        _tasks.value = tasks
    }

    private data class ResolvedProfile(val profile: AgentProfile? = null, val error: String? = null)

    private fun resolveProfile(profileId: String?, current: CrowdSettings): ResolvedProfile = when {
        profileId != null -> {
            if (!current.useProfiles) {
                ResolvedProfile(error = "profiles_disabled")
            } else {
                val found = profilesProvider().firstOrNull { it.id == profileId }
                if (found == null) ResolvedProfile(error = "unknown_profile") else ResolvedProfile(profile = found)
            }
        }

        else -> ResolvedProfile(profile = activeProfileProvider())
    }

    private fun clampTimeout(requested: Int?, current: CrowdSettings): Int = (requested ?: current.timeoutSeconds).coerceIn(CrowdSettings.MIN_TIMEOUT_SECONDS, current.timeoutSeconds)

    private fun queuePositionOf(task: CrowdTask, tasks: List<CrowdTask>): Int? {
        if (task.status != CrowdTaskStatus.QUEUED) return null
        val queued = tasks.filter { it.status == CrowdTaskStatus.QUEUED }.sortedWith(queueOrder)
        val index = queued.indexOfFirst { it.id == task.id }
        return if (index >= 0) index + 1 else null
    }

    private fun requestDispatch() {
        scope.launch { dispatch() }
    }

    private suspend fun dispatch() {
        val toStart = mutableListOf<Pair<CrowdTask, Job>>()
        mutex.withLock {
            ensureStartedLocked()
            val current = settings()
            if (!current.enabled) return
            while (true) {
                val tasks = _tasks.value
                val running = tasks.count { it.status == CrowdTaskStatus.RUNNING }
                if (running >= current.maxConcurrent) break
                val next = tasks.filter { it.status == CrowdTaskStatus.QUEUED }.sortedWith(queueOrder).firstOrNull() ?: break
                val startedTask = next.copy(status = CrowdTaskStatus.RUNNING, startedAt = clock())
                commit(tasks.map { if (it.id == next.id) startedTask else it })
                // Register the job in the same critical section as the RUNNING transition: a
                // cancel() waiting on this mutex right after must find the job and reach the run.
                val job = scope.launch(start = CoroutineStart.LAZY) { runTask(startedTask) }
                jobs[next.id] = job
                // Safety net: a job cancelled before its body ever runs (or one that dies without
                // finalizing) must not leave the task RUNNING forever.
                job.invokeOnCompletion { cause ->
                    val task = _tasks.value.firstOrNull { it.id == startedTask.id }
                    if (task != null && !task.status.isTerminal) scope.launch { finalizeLostRun(startedTask.id, cause) }
                }
                _events.tryEmit(CrowdEvent.Started(startedTask))
                toStart += startedTask to job
            }
        }
        toStart.forEach { (_, job) -> job.start() }
    }

    /** Finalizes a task whose job ended without reaching [finalize] (cancelled before start, crash). */
    private suspend fun finalizeLostRun(taskId: String, cause: Throwable?) {
        var finished: CrowdTask? = null
        withContext(NonCancellable) {
            mutex.withLock {
                val task = _tasks.value.firstOrNull { it.id == taskId } ?: return@withLock
                if (task.status.isTerminal) return@withLock
                val cancelled = task.cancelRequested || cause is CancellationException
                val updated = task.copy(
                    status = if (cancelled) CrowdTaskStatus.CANCELLED else CrowdTaskStatus.FAILED,
                    finishedAt = clock(),
                    error = if (cancelled) {
                        cause?.message?.takeIf { it.isNotBlank() && it != CANCEL_REQUESTED } ?: CANCEL_REQUESTED
                    } else {
                        cause?.message?.takeIf { it.isNotBlank() } ?: LOST_RUN_ERROR
                    },
                    resultDelivered = false,
                )
                jobs.remove(taskId)
                commit(_tasks.value.map { if (it.id == taskId) updated else it })
                finished = updated
                _events.tryEmit(CrowdEvent.Finished(updated))
            }
            // Waking the queue must not die with the cancelled coroutine: a run cancelled via
            // job.cancel() would otherwise take its CancellationException into dispatch() and
            // leave every queued task waiting for an unrelated event.
            if (finished != null) dispatch()
        }
    }

    private suspend fun runTask(task: CrowdTask) {
        val current = settings()
        val baseTuning = baseTuningProvider()
        val timeoutSeconds = (task.timeoutSeconds ?: current.timeoutSeconds)
            .coerceIn(CrowdSettings.MIN_TIMEOUT_SECONDS, CrowdSettings.MAX_TIMEOUT_SECONDS_HARD)
        val request = AgentRunRequest(
            taskId = task.id,
            title = task.title,
            brief = task.brief,
            context = task.context,
            profileSnapshot = task.profileSnapshot,
            tuning = current.tuning.resolve(baseTuning),
            timeoutSeconds = timeoutSeconds,
        )
        var progress = AgentRunProgress(text = task.resultFull.orEmpty(), iterations = task.iterations, toolCalls = task.toolCalls, tokensIn = task.tokensIn, tokensOut = task.tokensOut)
        try {
            val result = withTimeout(timeoutSeconds * 1_000L) {
                runner.run(request) { update ->
                    progress = update
                    scope.launch { recordProgress(task.id, update) }
                }
            }
            finalize(task.id, CrowdTaskStatus.COMPLETED, result, null, progress)
        } catch (_: TimeoutCancellationException) {
            finalize(task.id, CrowdTaskStatus.TIMED_OUT, null, "Таймаут: задача превысила $timeoutSeconds с", progress)
        } catch (e: CancellationException) {
            finalize(task.id, CrowdTaskStatus.CANCELLED, null, e.message?.takeIf { it.isNotBlank() } ?: CANCEL_REQUESTED, progress)
        } catch (e: Throwable) {
            val message = e.message?.takeIf { it.isNotBlank() } ?: e::class.simpleName ?: "Unknown error"
            finalize(task.id, CrowdTaskStatus.FAILED, null, message, progress)
        }
    }

    private suspend fun recordProgress(taskId: String, progress: AgentRunProgress) {
        mutex.withLock {
            val task = _tasks.value.firstOrNull { it.id == taskId } ?: return
            if (task.status != CrowdTaskStatus.RUNNING) return
            val text = progress.text.trim()
            if (text.isEmpty()) return
            val updated = task.copy(
                resultFull = text.take(MAX_RESULT_FULL_CHARS),
                resultSummary = summarize(text),
                iterations = maxOf(task.iterations, progress.iterations),
                toolCalls = maxOf(task.toolCalls, progress.toolCalls),
                tokensIn = maxOf(task.tokensIn, progress.tokensIn),
                tokensOut = maxOf(task.tokensOut, progress.tokensOut),
            )
            if (updated == task) return
            commit(_tasks.value.map { if (it.id == taskId) updated else it })
            _events.tryEmit(CrowdEvent.Progress(updated))
        }
    }

    private suspend fun finalize(
        taskId: String,
        status: CrowdTaskStatus,
        result: AgentRunResult?,
        error: String?,
        progress: AgentRunProgress,
    ) {
        var finished: CrowdTask? = null
        withContext(NonCancellable) {
            mutex.withLock {
                jobs.remove(taskId)
                val task = _tasks.value.firstOrNull { it.id == taskId } ?: return@withLock
                if (task.status.isTerminal) return@withLock
                val now = clock()
                // A cancel() accepted while the task was RUNNING wins over a run that happened to
                // finish first: the queue promised the caller the task would be cancelled.
                val cancelled = task.cancelRequested
                val finalStatus = if (cancelled) CrowdTaskStatus.CANCELLED else status
                val text = result?.content?.takeIf { it.isNotBlank() } ?: progress.text.takeIf { it.isNotBlank() } ?: task.resultFull
                val updated = task.copy(
                    status = finalStatus,
                    finishedAt = now,
                    resultFull = text?.take(MAX_RESULT_FULL_CHARS),
                    resultSummary = summarize(text) ?: task.resultSummary,
                    error = error ?: if (cancelled) CANCEL_REQUESTED else task.error,
                    tokensIn = result?.tokensIn?.takeIf { it > 0 } ?: progress.tokensIn.takeIf { it > 0 } ?: task.tokensIn,
                    tokensOut = result?.tokensOut?.takeIf { it > 0 } ?: progress.tokensOut.takeIf { it > 0 } ?: task.tokensOut,
                    iterations = maxOf(task.iterations, result?.iterations ?: 0, progress.iterations),
                    toolCalls = maxOf(task.toolCalls, result?.toolCalls ?: 0, progress.toolCalls),
                    resultDelivered = false,
                )
                commit(_tasks.value.map { if (it.id == taskId) updated else it })
                finished = updated
                _events.tryEmit(CrowdEvent.Finished(updated))
            }
            // Inside NonCancellable on purpose: on the cancellation path this coroutine is
            // already cancelled, and dispatch() → commit() would throw on entering withContext,
            // leaving the freed slot unused and the queue asleep.
            if (finished != null) dispatch()
        }
    }

    private fun summarize(text: String?): String? = text?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_SUMMARY_CHARS)

    companion object {
        const val SPAWN_RATE_LIMIT_PER_MINUTE = 10
        const val SPAWN_RATE_WINDOW_MS = 60_000L
        const val MAX_TITLE_CHARS = 120
        const val MAX_BRIEF_CHARS = 20_000
        const val MAX_IDEMPOTENCY_KEY_CHARS = 200
        const val MAX_RESULT_FULL_CHARS = 64_000
        const val MAX_SUMMARY_CHARS = 600

        internal const val CANCEL_REQUESTED = "Отменено"
        internal const val CANCELED_BEFORE_START = "Отменено до запуска"
        internal const val DISABLED_BY_SWITCH = "Режим «Толпа» выключен"
        internal const val LOST_RUN_ERROR = "Задача прервана без результата"

        // No id tiebreaker: with equal timestamps the list order (insertion order) is the FIFO.
        private val queueOrder = compareBy<CrowdTask> { it.priority.order }
            .thenBy { it.queuedAt }
            .thenBy { it.createdAt }
    }
}
