package com.pusios.pots.data

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

class ConversationIdElement(val conversationId: String) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ConversationIdElement>
}

/**
 * Marks a run that has no chat UI in the foreground (heartbeat, scheduled task). Tools that
 * need the user on screen — the vault request form — refuse immediately instead of hanging
 * out the full timeout waiting for an answer nobody can give.
 */
class HeadlessRunElement : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<HeadlessRunElement>
}

/**
 * Restricts which tools may run in this coroutine. A sub-agent run carries the exact set its
 * prompt handed to the model, so a hallucinated call to a forbidden tool (spawn_subagent, a
 * UI-interactive tool) is refused even if the global tool list contains it.
 */
class ToolAllowlistElement(val names: Set<String>) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ToolAllowlistElement>
}

suspend fun currentConversationIdOrNull(): String? = coroutineContext[ConversationIdElement]?.conversationId

suspend fun currentIsHeadlessRun(): Boolean = coroutineContext[HeadlessRunElement] != null

/**
 * True when this coroutine is an ordinary working agent rather than the chat's main agent.
 *
 * Two kinds of runs qualify: a crowd sub-agent (it carries its own [ToolAllowlistElement]) and a
 * run with no user in the dialogue — a [HeadlessRunElement] run (heartbeat, scheduled task,
 * silent helper). While «Толпа» is on only the visible main chat agent becomes an orchestrator:
 * these runs keep the ordinary tools and the ordinary prompt. The single definition is shared by
 * the prompt/tool selection and by [ToolExecutor]'s audience check, so the three cannot drift.
 */
suspend fun currentIsOrdinaryAudience(): Boolean = coroutineContext[ToolAllowlistElement] != null || coroutineContext[HeadlessRunElement] != null
