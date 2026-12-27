package com.pusios.pots.skills

import com.pusios.pots.data.AppSettings
import com.pusios.pots.testutil.FakeSandboxController
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The bundled `media-generation` skill ships with the app, is readable through
 * [SkillManager] and carries the price/quality/tool rules the agent must follow.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MediaGenerationSkillTest {

    @Test
    fun `media generation skill is bundled with the required rules`() = runTest {
        val mgr = SkillManager(FakeSandboxController(), backgroundDispatcher = UnconfinedTestDispatcher())
        mgr.load()
        val skill = mgr.getSkill("media-generation")
        assertNotNull(skill, "media-generation built-in skill missing")
        assertTrue(skill.isBuiltIn)
        val required = listOf(
            "generate_image",
            "generate_video",
            "generate_music",
            "generate_speech",
            "list_media_models",
            "enhance_prompt",
            "quality",
            "high",
            "4K",
            "pro",
            "max_mode",
            "классн",
            "красив",
            "лучш",
            "reference_image",
            "attachment",
            "5 дней",
            "costRub",
            "markdown",
            "Не запускай платные",
        )
        for (term in required) {
            assertTrue(skill.body.contains(term), "media-generation skill must mention '$term'")
        }
        // The skill must agree with RESULTS_EXPIRE_HINT / MediaErrors: 5 days, not 168 h.
        assertTrue(!skill.body.contains("168"), "media-generation skill must not claim 168 h")
    }

    @Test
    fun `media generation skill is always enabled for agent profiles`() {
        val settings = AppSettings(MapSettings())
        assertTrue(settings.isActiveProfileSkillEnabled("media-generation"))
    }
}
