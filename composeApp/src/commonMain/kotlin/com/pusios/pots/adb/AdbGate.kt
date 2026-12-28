// Owner confirmation for the ADB tools that change a device: any non-read-only shell command,
// every install, every uninstall. The master toggle is AppSettings' `adb_tools`; this gate is the
// per-action half of the same policy, modelled on VaultGate.
// Headless runs (heartbeat, scheduled task) have no chat surface to confirm in and are refused
// immediately.

package com.pusios.pots.adb

import com.pusios.pots.data.HeadlessRunElement
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.coroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** What the confirmation dialog shows: which tool, and a one-line summary of the action. */
data class AdbConfirmRequest(
    val id: String,
    val tool: String,
    val summary: String,
)

/** The confirmation half of the gate, as the tools see it — a test confirms without a dialog. */
fun interface AdbConfirmation {
    /** True when the owner allowed the action; false when they declined, timed out or ran headless. */
    suspend fun confirm(tool: String, summary: String): Boolean
}

@OptIn(ExperimentalUuidApi::class)
class AdbGate(val confirmTimeout: Duration = DEFAULT_CONFIRM_TIMEOUT_SECONDS.seconds) : AdbConfirmation {

    private val _pending = MutableStateFlow<AdbConfirmRequest?>(null)

    /** The confirmation to render, or null. Collect in the chat UI. */
    val pending: StateFlow<AdbConfirmRequest?> = _pending.asStateFlow()

    private var deferred: CompletableDeferred<Boolean>? = null

    override suspend fun confirm(tool: String, summary: String): Boolean {
        if (coroutineContext[HeadlessRunElement] != null) {
            PotsAdbLog.step("gate", "confirm headless: $tool")
            return false
        }
        val request = AdbConfirmRequest(Uuid.random().toString(), tool, summary.take(SUMMARY_LIMIT))
        val waiting = CompletableDeferred<Boolean>()
        // Wait before publishing: once the request is visible the dialog can answer immediately, and
        // an answer that finds `deferred == null` would be dropped and read as a timeout.
        deferred = waiting
        try {
            _pending.value = request
            // Masks again here: callers already mask their summaries, and the gate is the last place
            // every gated action passes through before a line lands in the persistent log.
            PotsAdbLog.step("gate", "confirm requested: $tool — ${maskAdbSecrets(request.summary)}")
            val allowed = withTimeoutOrNull(confirmTimeout) { waiting.await() }
            when {
                allowed == null -> PotsAdbLog.step("gate", "confirm timeout: $tool")
                allowed -> PotsAdbLog.step("gate", "confirm allowed: $tool")
                else -> PotsAdbLog.step("gate", "confirm denied: $tool")
            }
            return allowed ?: false
        } finally {
            if (_pending.value?.id == request.id) _pending.value = null
            deferred = null
        }
    }

    /** Called from the confirmation dialog. */
    fun respond(requestId: String, allowed: Boolean) {
        if (_pending.value?.id == requestId) deferred?.complete(allowed)
    }

    companion object {
        /**
         * How long the owner has to answer a confirmation. A tool that may wait here must set a
         * [com.pusios.pots.network.tools.Tool.timeout] longer than this window plus its own backend
         * deadline: [ToolExecutor][com.pusios.pots.data.ToolExecutor] wraps the call in
         * `withTimeout(tool.timeout)`, and a shorter budget would kill the call while the owner is
         * still deciding. `AdbToolsTest.gatedToolBudgetsOutliveTheConfirmationWindow` holds the two
         * numbers together.
         */
        const val DEFAULT_CONFIRM_TIMEOUT_SECONDS = 120L
        private const val SUMMARY_LIMIT = 200
    }
}
