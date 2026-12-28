package com.pusios.pots.crowd

import com.pusios.pots.data.AgentPersonaPresets
import com.pusios.pots.data.DEFAULT_SYSADMIN_SECTION
import com.pusios.pots.skills.BuiltInSkills
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SubagentPromptBuilderTest {

    @Test
    fun `prompt carries the profile soul the sub prompt and the limits`() {
        val prompt = SubagentPromptBuilder.build(soul = "Ты — исследователь.", subPrompt = "Ищи факты и ссылки.")

        assertTrue(prompt.startsWith("Ты — исследователь."))
        assertTrue(prompt.contains("## Роль суб-агента"))
        assertTrue(prompt.contains("Ищи факты и ссылки."))
        assertTrue(prompt.contains("## Ограничения"))
        assertTrue(prompt.contains("Не создавай других суб-агентов"))
        assertTrue(prompt.contains("пользовательского интерфейса"))
        assertTrue(prompt.contains("верни вопрос и варианты основному агенту"))
    }

    @Test
    fun `blank soul and blank sub prompt fall back to defaults`() {
        val prompt = SubagentPromptBuilder.build(soul = "  ", subPrompt = "")

        assertTrue(prompt.isNotBlank())
        assertTrue(prompt.contains(SubagentPromptBuilder.DEFAULT_SUBAGENT_SOUL))
        assertTrue(prompt.contains(CrowdSettings.DEFAULT_SUB_PROMPT))
    }

    @Test
    fun `skill body is appended only when present`() {
        val withSkill = SubagentPromptBuilder.build(soul = "S", subPrompt = "P", skillBody = "Шаги скилла")
        val withoutSkill = SubagentPromptBuilder.build(soul = "S", subPrompt = "P")

        assertTrue(withSkill.contains("Шаги скилла"))
        assertFalse(withoutSkill.contains("Шаги скилла"))
        assertEquals(withoutSkill, SubagentPromptBuilder.build(soul = "S", subPrompt = "P", skillBody = "   "))
    }

    @Test
    fun `sysadmin persona carries its section unless the sysadmin skill is already active`() {
        val persona = SubagentPromptBuilder.build(soul = "S", subPrompt = "P", personaId = AgentPersonaPresets.SYSADMIN)
        val withSkill = SubagentPromptBuilder.build(
            soul = "S",
            subPrompt = "P",
            skillBody = "тело скилла",
            personaId = AgentPersonaPresets.SYSADMIN,
            activeSkillId = BuiltInSkills.SYSADMIN,
        )
        val assistant = SubagentPromptBuilder.build(soul = "S", subPrompt = "P", personaId = AgentPersonaPresets.ASSISTANT)

        assertTrue(persona.contains(DEFAULT_SYSADMIN_SECTION))
        assertTrue(withSkill.contains("тело скилла"))
        assertFalse(withSkill.contains(DEFAULT_SYSADMIN_SECTION))
        assertFalse(assistant.contains(DEFAULT_SYSADMIN_SECTION))
    }
}
