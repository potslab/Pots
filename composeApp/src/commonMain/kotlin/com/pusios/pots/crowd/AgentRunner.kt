package com.pusios.pots.crowd

import androidx.compose.runtime.Immutable
import com.pusios.pots.data.AgentTuning

/**
 * Everything a single isolated sub-agent run needs. Built by the dispatcher from the persisted
 * [CrowdTask] snapshot; carries no chat history of the main conversation on purpose.
 */
@Immutable
data class AgentRunRequest(
    val taskId: String,
    val title: String,
    val brief: String,
    val context: String? = null,
    val profileSnapshot: CrowdProfileSnapshot? = null,
    val tuning: AgentTuning = AgentTuning.Default,
    val timeoutSeconds: Int = CrowdSettings.DEFAULT_TIMEOUT_SECONDS,
)

/** Progress a run reports while it is still going, so a timeout/cancel can keep a partial result. */
@Immutable
data class AgentRunProgress(
    val text: String,
    val iterations: Int = 0,
    val toolCalls: Int = 0,
    val tokensIn: Int = 0,
    val tokensOut: Int = 0,
)

/** Outcome of one isolated run. Errors are thrown as exceptions, not encoded here. */
@Immutable
data class AgentRunResult(
    val content: String,
    val tokensIn: Int = 0,
    val tokensOut: Int = 0,
    val iterations: Int = 0,
    val toolCalls: Int = 0,
)

/**
 * Runs one agent task with its own history, profile, limits and sandbox context. The real
 * implementation lives in `RemoteDataRepository`; tests substitute a scripted fake.
 */
interface AgentRunner {
    suspend fun run(request: AgentRunRequest, onProgress: (AgentRunProgress) -> Unit = {}): AgentRunResult
}
