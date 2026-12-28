package com.pusios.pots.crowd

import com.pusios.pots.data.AgentTuning
import com.pusios.pots.network.tools.Tool

/** Counters one agent run accumulates for its task record. */
internal class AgentRunStats {
    var iterations: Int = 0

    var toolCalls: Int = 0

    var lastText: String = ""
}

/**
 * Per-run overrides handed to the shared provider/tool-loop path. The main chat passes the
 * default instance (everything global); a sub-agent run pins its own prompt, tools, limits and
 * progress hook so nothing leaks into or reads from the visible conversation.
 */
internal data class AgentRunOptions(
    val tuning: AgentTuning? = null,
    /** System prompt for the on-device engine; null keeps the global CHAT_LOCAL prompt. */
    val localSystemPrompt: String? = null,
    /** Fixed tool list for a remote request; null keeps the global lazy-delivery plan. */
    val toolsProvider: (suspend () -> List<Tool>)? = null,
    /** Fixed tool list for the on-device engine; null keeps the user's local selection. */
    val localToolsProvider: (() -> List<Tool>)? = null,
    /** Keep the 2 s tool-row display delay of the visible chat (off for background runs). */
    val showToolFeedback: Boolean = true,
    /** Tell the paired cube which tool is running (off for background runs). */
    val sendCompanionToolCalls: Boolean = true,
    val onProgress: ((AgentRunProgress) -> Unit)? = null,
    val stats: AgentRunStats = AgentRunStats(),
) {
    companion object {
        val Default = AgentRunOptions()
    }
}
