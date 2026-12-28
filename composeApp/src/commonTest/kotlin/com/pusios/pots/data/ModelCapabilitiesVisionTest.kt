package com.pusios.pots.data

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Vision capability of a model id: the provider/catalog declaration wins, the id heuristic is
 * the fallback. DeepSeek V4.1 Flash is multimodal on PlusVibe (`caps.vision=true`) while the
 * older DeepSeek chat ids are text-only — the heuristic must not strip a model the provider
 * said can see images.
 */
class ModelCapabilitiesVisionTest {

    @Test
    fun `deepseek v4_1 flash family is treated as vision when no metadata is known`() {
        assertTrue(modelSupportsImages("deepseek-v4.1-flash"))
        assertTrue(modelSupportsImages("deepseek/deepseek-v4.1-flash-1214"))
        assertTrue(modelSupportsImages("deepseek-v4.1-flash-1017"))
    }

    @Test
    fun `older deepseek chat ids stay text-only without metadata`() {
        assertFalse(modelSupportsImages("deepseek/deepseek-v4-flash-0731"))
        assertFalse(modelSupportsImages("deepseek-chat"))
        assertFalse(modelSupportsImages("deepseek-reasoner"))
        assertFalse(modelSupportsImages("deepseek/deepseek-coder:6.7b"))
    }

    @Test
    fun `deepseek vl family stays vision`() {
        assertTrue(modelSupportsImages("deepseek-vl2"))
        assertTrue(modelSupportsImages("deepseek/deepseek-vl-7b-chat"))
    }

    @Test
    fun `declared vision makes any deepseek id vision-capable`() {
        assertTrue(modelSupportsImages("deepseek-v4.1-flash", declaredVision = true))
        assertTrue(modelSupportsImages("deepseek/deepseek-chat", declaredVision = true))
        assertTrue(modelSupportsImages("deepseek/deepseek-v4-flash-0731", declaredVision = true))
    }

    @Test
    fun `explicit vision=false from the provider wins over the heuristic`() {
        assertFalse(modelSupportsImages("deepseek/deepseek-v4-flash-0731", declaredVision = false))
        assertFalse(modelSupportsImages("deepseek-v4.1-flash", declaredVision = false))
        assertFalse(modelSupportsImages("glm-4.6v", declaredVision = false))
        assertFalse(modelSupportsImages("gpt-4o", declaredVision = false))
    }

    @Test
    fun `text-only glm and vision glm variants keep their fallback behaviour`() {
        assertFalse(modelSupportsImages("glm-4.6"))
        assertFalse(modelSupportsImages("z-ai/glm-4.6"))
        assertFalse(modelSupportsImages("glm-4.5-air"))
        assertTrue(modelSupportsImages("glm-4.6v"))
        assertTrue(modelSupportsImages("z-ai/glm-4v-plus"))
    }

    @Test
    fun `unknown model keeps the permissive default`() {
        assertTrue(modelSupportsImages("some-new-flagship-model"))
        assertTrue(modelSupportsImages("some-new-flagship-model", declaredVision = null))
    }
}
