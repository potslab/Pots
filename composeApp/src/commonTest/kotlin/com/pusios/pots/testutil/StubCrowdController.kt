package com.pusios.pots.testutil

import com.pusios.pots.crowd.CrowdController
import com.pusios.pots.crowd.CrowdEvent
import com.pusios.pots.crowd.CrowdPriority
import com.pusios.pots.crowd.CrowdResultCard
import com.pusios.pots.crowd.CrowdSettings
import com.pusios.pots.crowd.CrowdSpawnRequest
import com.pusios.pots.crowd.CrowdSpawnResult
import com.pusios.pots.crowd.CrowdTask
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Inert [CrowdController] for tests that only need the mode to be wired (tool sets, prompts,
 * repositories): no queue, no dispatcher, spawn always fails with `crowd_disabled`.
 */
class StubCrowdController(enabled: Boolean = true) : CrowdController {
    private val settingsFlow = MutableStateFlow(CrowdSettings(enabled = enabled))
    private val tasksFlow = MutableStateFlow<List<CrowdTask>>(emptyList())
    private val eventsFlow = MutableSharedFlow<CrowdEvent>(extraBufferCapacity = 4)
    private val enabledFlow = MutableStateFlow(enabled)

    override fun getCrowdSettings(): CrowdSettings = settingsFlow.value

    override fun setCrowdSettings(settings: CrowdSettings) {
        settingsFlow.value = settings
        enabledFlow.value = settings.enabled
    }

    override fun resetCrowdSubPrompt() = Unit

    override val crowdTasks: StateFlow<List<CrowdTask>> = tasksFlow

    override val crowdEnabled: StateFlow<Boolean> = enabledFlow

    override val crowdEvents: SharedFlow<CrowdEvent> = eventsFlow

    override suspend fun spawnCrowdTask(request: CrowdSpawnRequest): CrowdSpawnResult = CrowdSpawnResult.failure("crowd_disabled")

    override fun listCrowdTasks(includeFinished: Boolean): List<CrowdTask> = emptyList()

    override suspend fun cancelCrowdTask(taskId: String): Boolean = false

    override suspend fun setCrowdTaskPriority(taskId: String, priority: CrowdPriority): Boolean = false

    override suspend fun pendingCrowdResults(): List<CrowdResultCard> = emptyList()

    override suspend fun consumeCrowdResult(taskId: String): CrowdResultCard? = null
}
