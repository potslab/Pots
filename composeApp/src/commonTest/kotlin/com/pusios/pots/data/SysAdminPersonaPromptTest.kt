package com.pusios.pots.data

import com.pusios.pots.skills.BuiltInSkills
import com.pusios.pots.skills.SkillManifest
import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The «Сисадмин» character: preset metadata (RU/EN), the soul text, the profile skill gating and
 * the compact rules the prompt builder injects for that persona.
 */
class SysAdminPersonaPromptTest {

    private val runtime = ChatPromptRuntimeContext(
        nowLocalIsoWithOffset = "2026-12-27T12:00:00+03:00",
        timeZoneId = "Europe/Moscow",
        nowUtcIsoString = "2026-12-27T09:00:00Z",
        platform = "Test",
        modelId = "test-model",
        providerName = "Test Provider",
    )

    private fun prompt(
        personaId: String? = null,
        toolNames: Set<String> = setOf("get_local_time"),
        activeSkill: SkillManifest? = null,
        variant: SystemPromptVariant = SystemPromptVariant.CHAT_REMOTE,
    ): String = buildChatSystemPrompt(
        variant = variant,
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
        activeSkill = activeSkill,
        personaId = personaId,
    )

    @Test
    fun `sysadmin preset is registered with localized name description and soul`() {
        assertTrue(AgentPersonaPresets.SYSADMIN in AgentPersonaPresets.all)
        val ru = AgentPersonaPresets.presetName(AgentPersonaPresets.SYSADMIN, "ru")
        val en = AgentPersonaPresets.presetName(AgentPersonaPresets.SYSADMIN, "en")
        assertEquals("Сисадмин", ru)
        assertEquals("SysAdmin", en)
        assertTrue(AgentPersonaPresets.presetDescription(AgentPersonaPresets.SYSADMIN, "ru").isNotBlank())
        assertTrue(AgentPersonaPresets.presetDescription(AgentPersonaPresets.SYSADMIN, "en").isNotBlank())
        val soul = AgentPersonaPresets.soulText(AgentPersonaPresets.SYSADMIN)
        assertTrue(soul.length in 300..900, "soul length ${soul.length} outside the compact 300..900 budget")
        val lower = soul.lowercase()
        assertTrue("scope" in lower && "roe" in lower, "soul must scope pentest/red team")
        assertTrue("virustotal" in lower, "soul must mention VirusTotal checks")
        assertTrue("не выдумывай" in lower, "soul must forbid invented tool results")
        assertTrue("бэкап" in lower, "soul must require backup before changes")
    }

    @Test
    fun `persona selection persists and is restored`() {
        val raw = MapSettings()
        val settings = AppSettings(raw)
        settings.setSoulPresetId(AgentPersonaPresets.SYSADMIN)
        assertEquals(AgentPersonaPresets.SYSADMIN, settings.getSoulPresetId())
        val reloaded = AppSettings(raw)
        assertEquals(AgentPersonaPresets.SYSADMIN, reloaded.getSoulPresetId())
    }

    @Test
    fun `built-in sysadmin skills are enabled for every profile and added to a configured selection`() {
        val settings = AppSettings(MapSettings())
        // Even a profile with an explicit (empty) skill selection keeps built-in skills available.
        settings.setActiveProfileSkillIds(emptySet())
        for (id in BuiltInSkills.SYSADMIN_SKILL_IDS) {
            assertTrue(settings.isActiveProfileSkillEnabled(id), "$id must be available out of the box")
        }
        // Switching the profile persona to sysadmin adds the profile skills to that selection.
        assertTrue(BuiltInSkills.ANDROID_TV_DEBLOAT in BuiltInSkills.SYSADMIN_SKILL_IDS)
        settings.setSoulPresetId(AgentPersonaPresets.SYSADMIN)
        val profile = settings.getActiveAgentProfile()
        assertTrue(profile.enabledSkillIds.containsAll(BuiltInSkills.SYSADMIN_SKILL_IDS), "profile skills not merged: ${profile.enabledSkillIds}")
        assertTrue(BuiltInSkills.ANDROID_TV_DEBLOAT in profile.enabledSkillIds, "android-tv-debloat must reach the sysadmin profile")
        // Other personas never get sysadmin text in the prompt.
        settings.setSoulPresetId(AgentPersonaPresets.CODER)
        assertEquals(AgentPersonaPresets.CODER, settings.getSoulPresetId())
    }

    @Test
    fun `prompt carries compact sysadmin rules only for the sysadmin persona`() {
        val sysadmin = prompt(personaId = AgentPersonaPresets.SYSADMIN)
        assertTrue("## Сисадмин" in sysadmin)
        assertTrue("scope/ROE" in sysadmin)
        assertTrue("confirm_upload=true" in sysadmin)
        assertTrue("android-tv-debloat" in sysadmin, "compact sysadmin rules must point at the Android TV skill")

        val coder = prompt(personaId = AgentPersonaPresets.CODER)
        assertFalse("## Сисадмин" in coder)
        val none = prompt(personaId = null)
        assertFalse("## Сисадмин" in none)
    }

    @Test
    fun `full sysadmin skill via slash command replaces the compact copy`() {
        val skill = SkillManifest(
            id = BuiltInSkills.SYSADMIN,
            displayName = "Sysadmin",
            description = "desc",
            body = "FULL SYSADMIN SKILL BODY",
            isBuiltIn = true,
        )
        val withSlash = prompt(personaId = AgentPersonaPresets.SYSADMIN, activeSkill = skill)
        assertTrue("## Active skill: Sysadmin" in withSlash)
        assertTrue("FULL SYSADMIN SKILL BODY" in withSlash)
        assertFalse("## Сисадмин" in withSlash, "compact copy must not duplicate an active /sysadmin skill")

        // A different active skill keeps the compact persona rules.
        val other = skill.copy(id = "net-admin", displayName = "Net admin", body = "NET BODY")
        val withOther = prompt(personaId = AgentPersonaPresets.SYSADMIN, activeSkill = other)
        assertTrue("## Сисадмин" in withOther)
        assertTrue("NET BODY" in withOther)
    }

    @Test
    fun `security tools section renders only when a security tool is present`() {
        val withTools = prompt(toolNames = setOf("get_local_time", "network_scan"))
        assertTrue("## Network & Security Tools" in withTools)
        assertTrue("file_reputation" in withTools)

        val without = prompt(toolNames = setOf("get_local_time", "web_search"))
        assertFalse("## Network & Security Tools" in without)
    }
}
