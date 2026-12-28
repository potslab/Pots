package com.pusios.pots.media

import com.pusios.pots.data.AppSettings
import com.pusios.pots.data.Service
import com.pusios.pots.data.ServiceInstance
import com.pusios.pots.data.setConfiguredServiceInstances
import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Cloud TTS chooses a provider by the `supportsTts` capability, never by a
 * hard-coded service id.
 */
class TtsServiceResolutionTest {

    @Test
    fun providersWithTtsModelsAdvertiseTheCapability() {
        assertTrue(mediaProviderFor(Service.PlusVibe)?.supportsTts == true)
        assertTrue(mediaProviderFor(Service.PlusVibeReserve)?.supportsTts == true)
        assertTrue(mediaProviderFor(Service.Gptunnel)?.supportsTts == true)
    }

    @Test
    fun imageAndVideoOnlyProvidersStayOutOfTts() {
        assertFalse(mediaProviderFor(Service.Polza)?.supportsTts == true)
        assertFalse(mediaProviderFor(Service.AiTunnel)?.supportsTts == true)
        assertFalse(mediaProviderFor(Service.LlmRouter)?.supportsTts == true)
    }

    @Test
    fun ttsChoicesKeepOnlyCapableConfiguredInstances() {
        val instances = listOf(
            ServiceInstance("polza", Service.Polza.id),
            ServiceInstance("plusvibe", Service.PlusVibe.id),
            ServiceInstance("openai", Service.OpenAICompatible.id),
            ServiceInstance("gptunnel", Service.Gptunnel.id),
        )
        val choices = ttsServiceChoices(instances) { "key-$it" }
        assertEquals(listOf("plusvibe", "gptunnel"), choices.map { it.instanceId })
        assertEquals(listOf(Service.PlusVibe, Service.Gptunnel), choices.map { it.service })
        assertEquals("key-plusvibe", choices.first().apiKey)
    }

    @Test
    fun pickTtsServiceHonoursSavedWhileValidElseFirst() {
        val instances = listOf(
            ServiceInstance("plusvibe", Service.PlusVibe.id),
            ServiceInstance("gptunnel", Service.Gptunnel.id),
        )
        val choices = ttsServiceChoices(instances) { "" }
        assertEquals("gptunnel", pickTtsService(choices, "gptunnel")?.instanceId)
        assertEquals("plusvibe", pickTtsService(choices, "removed")?.instanceId)
        assertEquals("plusvibe", pickTtsService(choices, "")?.instanceId)
        assertNull(pickTtsService(emptyList(), "plusvibe"))
    }

    @Test
    fun activeTtsServiceFallsBackWhenSavedInstanceIsGone() {
        val appSettings = AppSettings(MapSettings())
        appSettings.setConfiguredServiceInstances(
            listOf(ServiceInstance("plusvibe", Service.PlusVibe.id), ServiceInstance("gptunnel", Service.Gptunnel.id)),
        )
        appSettings.setTtsCloudServiceInstanceId("deleted")
        assertEquals("plusvibe", activeTtsService(appSettings)?.instanceId)

        appSettings.setTtsCloudServiceInstanceId("gptunnel")
        assertEquals("gptunnel", activeTtsService(appSettings)?.instanceId)
    }
}
