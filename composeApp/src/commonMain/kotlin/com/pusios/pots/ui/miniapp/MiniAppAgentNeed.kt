package com.pusios.pots.ui.miniapp

import androidx.compose.runtime.Immutable
import com.pusios.pots.data.miniapp.MiniApp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** One reason a saved app cannot work without the model. */
@Immutable
data class MiniAppAgentNeed(
    /** Screen that needs the agent, or null when the need is app-wide. */
    val screen: String?,
    val reason: String,
)

/**
 * What a saved app cannot do offline.
 *
 * The runner is honest about this instead of firing a request behind the
 * user's back: agent callbacks in the saved screens, automations and a declared
 * `llm` capability are reported here, and the runner shows "needs the agent"
 * with a button into the editor.
 */
fun agentNeeds(app: MiniApp): List<MiniAppAgentNeed> = buildList {
    if (app.capabilities.any { it.equals("llm", ignoreCase = true) }) {
        add(MiniAppAgentNeed(screen = null, reason = "capability: llm"))
    }
    app.automations.forEach { automation ->
        add(MiniAppAgentNeed(screen = null, reason = "automation: ${automation.title}"))
    }
    app.screens.forEach { screen ->
        callbackEvent(screen.potsUiJson)?.let { event ->
            add(MiniAppAgentNeed(screen = screen.title.ifBlank { screen.id }, reason = "callback: $event"))
        }
    }
}

/**
 * The event of the first agent callback in a pots-ui tree, or null when every
 * action runs locally. The inference mirrors what the renderer does with an
 * action that has no explicit `type`.
 */
private fun callbackEvent(json: String): String? {
    val root = runCatching { Json.parseToJsonElement(json) }.getOrNull() ?: return null
    return findCallback(root)
}

private fun findCallback(element: JsonElement): String? = when (element) {
    is JsonObject -> {
        val direct = listOf("action", "recordAction").firstNotNullOfOrNull { key ->
            element[key]?.takeUnless { it is JsonNull }?.let(::callbackOf)
        }
        direct ?: element
            .filterKeys { it != "action" && it != "recordAction" }
            .values
            .firstNotNullOfOrNull(::findCallback)
    }

    is JsonArray -> element.firstNotNullOfOrNull(::findCallback)

    else -> null
}

private fun callbackOf(element: JsonElement): String? {
    val action = element as? JsonObject ?: return "unknown"
    val type = (action["type"] as? JsonPrimitive)?.content
    val inferred = type ?: when {
        "event" in action -> "callback"
        "targetId" in action -> "toggle"
        "url" in action -> "open_url"
        "collection" in action && ("data" in action || "collectFrom" in action) -> "store_put"
        "collection" in action && "recordId" in action -> "store_delete"
        "screenId" in action -> "navigate"
        else -> "callback"
    }
    if (inferred != "callback") return null
    return (action["event"] as? JsonPrimitive)?.content ?: "unknown"
}
