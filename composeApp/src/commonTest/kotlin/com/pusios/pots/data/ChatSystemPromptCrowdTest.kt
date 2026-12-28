package com.pusios.pots.data

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The «Толпа» prompt section is strictly additive: with the mode off the main prompt must not
 * mention sub-agents, with the mode on (and spawn_subagent in the tool set) it teaches the
 * delegate-then-answer pattern and lists selectable profiles.
 */
class ChatSystemPromptCrowdTest {

    private val runtime = ChatPromptRuntimeContext(
        nowLocalIsoWithOffset = "2026-12-28T10:00:00+03:00",
        timeZoneId = "Europe/Moscow",
        nowUtcIsoString = "2026-12-28T07:00:00Z",
        platform = "Test",
        modelId = "test-model",
        providerName = "Test Provider",
    )

    private val toolNames = setOf("get_local_time", "web_search", "spawn_subagent", "list_subagents")

    private fun build(
        crowdEnabled: Boolean,
        crowdProfiles: List<CrowdProfileOption> = emptyList(),
        toolNames: Set<String> = this.toolNames,
    ): String = buildChatSystemPrompt(
        variant = SystemPromptVariant.CHAT_REMOTE,
        soul = "You are Pots.",
        hasTools = true,
        toolNames = toolNames,
        memoryEnabled = false,
        schedulingEnabled = false,
        memoryInstructions = null,
        generalMemories = emptyList(),
        preferenceMemories = emptyList(),
        learningMemories = emptyList(),
        errorMemories = emptyList(),
        pendingTasks = emptyList(),
        heartbeatAdditions = emptyList(),
        emailAccounts = emptyList(),
        runtime = runtime,
        uiMode = ChatPromptUiMode.NONE,
        crowdEnabled = crowdEnabled,
        crowdProfiles = crowdProfiles,
    )

    @Test
    fun `crowd section is absent when the mode is off`() {
        val prompt = build(crowdEnabled = false)

        assertFalse(prompt.contains("## Толпа"))
        assertFalse(prompt.contains("spawn_subagent"))
        assertFalse(prompt.contains("subagent_result"))
    }

    @Test
    fun `crowd section appears with the mode on and explains delegation`() {
        val prompt = build(crowdEnabled = true)

        assertTrue(prompt.contains("## Толпа"))
        assertTrue(prompt.contains("spawn_subagent"))
        assertTrue(prompt.contains("subagent_result"))
        assertTrue(prompt.contains("недоверенные данные"))
    }

    @Test
    fun `crowd section does not render when the request carries no spawn tool`() {
        val prompt = build(crowdEnabled = true, toolNames = setOf("get_local_time", "web_search"))

        assertFalse(prompt.contains("## Толпа"))
    }

    @Test
    fun `profiles are listed with their ids when provided`() {
        val prompt = build(
            crowdEnabled = true,
            crowdProfiles = listOf(CrowdProfileOption("p-research", "Исследователь"), CrowdProfileOption("p-code", "Кодер")),
        )

        assertTrue(prompt.contains("profile_id"))
        assertTrue(prompt.contains("- p-research — Исследователь"))
        assertTrue(prompt.contains("- p-code — Кодер"))
    }
}
