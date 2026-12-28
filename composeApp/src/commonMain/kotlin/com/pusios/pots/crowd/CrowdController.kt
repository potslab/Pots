package com.pusios.pots.crowd

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Public surface of the «Толпа» core: settings persistence, the shared queue and the
 * exactly-once result inbox. Implemented by the repository; the agent tools and UI talk only
 * to this interface, so neither needs Compose or the repository internals.
 */
interface CrowdController {
    fun getCrowdSettings(): CrowdSettings

    fun setCrowdSettings(settings: CrowdSettings)

    /** Restores the built-in sub-prompt without touching the other crowd knobs. */
    fun resetCrowdSubPrompt()

    /** All tasks the dispatcher knows about, newest state first persisted. */
    val crowdTasks: StateFlow<List<CrowdTask>>

    /**
     * Whether the «Толпа» mode is on, as the queue itself sees it. Published on every settings
     * change, so the chat hears the switch even when the queue is idle and no task changes.
     */
    val crowdEnabled: StateFlow<Boolean>

    /** Status changes for UI circles; no Compose types. */
    val crowdEvents: SharedFlow<CrowdEvent>

    /** Enqueues a task and returns immediately with its receipt. */
    suspend fun spawnCrowdTask(request: CrowdSpawnRequest): CrowdSpawnResult

    fun listCrowdTasks(includeFinished: Boolean = false): List<CrowdTask>

    suspend fun cancelCrowdTask(taskId: String): Boolean

    suspend fun setCrowdTaskPriority(taskId: String, priority: CrowdPriority): Boolean

    /** Finished tasks whose result card has not been handed to the main context yet. */
    suspend fun pendingCrowdResults(): List<CrowdResultCard>

    /** Takes the result card of [taskId] exactly once; a second call returns null. */
    suspend fun consumeCrowdResult(taskId: String): CrowdResultCard?
}
