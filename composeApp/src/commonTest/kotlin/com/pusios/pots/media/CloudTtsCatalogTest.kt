package com.pusios.pots.media

import com.pusios.pots.data.AppSettings
import com.pusios.pots.data.Service
import com.pusios.pots.data.ServiceInstance
import com.pusios.pots.data.setConfiguredServiceInstances
import com.pusios.pots.data.setInstanceApiKey
import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Cloud TTS catalog rules: which provider models can speak with a selectable
 * voice, how the voice key/values are picked and what goes into `opts`.
 */
class CloudTtsCatalogTest {

    private fun voiceParam(
        key: String,
        vararg values: String,
        type: String = "select",
        default: String? = null,
    ) = MediaParamDef(
        key = key,
        label = key,
        type = type,
        defaultValue = default,
        options = values.map { MediaCapValue(it) },
    )

    private fun ttsModel(
        id: String,
        vararg params: MediaParamDef,
        kind: MediaKind = MediaKind.Audio,
        task: String? = "tts",
        generationAvailable: Boolean = true,
    ) = MediaModel(
        id = id,
        kind = kind,
        params = params.toList(),
        task = task,
        generationAvailable = generationAvailable,
    )

    @Test
    fun keepsOnlyAudioTtsModelsWithSelectableVoices() {
        val catalog = listOf(
            ttsModel("gpt-4o-mini-tts", voiceParam("voice", "alloy", "nova"), voiceParam("response_format", "mp3", "wav")),
            // Cloning models take a free-text voice id — nothing to pick from.
            ttsModel("voice-clone-tts", voiceParam("voice_id", type = "text")),
            // A dialogue model without any voice options is unusable here.
            ttsModel("dialogue-tts", voiceParam("voice")),
            ttsModel("music", voiceParam("voice", "a"), task = "music"),
            ttsModel("video", voiceParam("voice", "a"), kind = MediaKind.Video),
            ttsModel("disabled", voiceParam("voice", "a"), generationAvailable = false),
            ttsModel("no-voice-param", MediaParamDef("language", "lang", options = listOf(MediaCapValue("ru")))),
        )

        assertEquals(listOf("gpt-4o-mini-tts"), cloudTtsModels(catalog).map { it.id })
    }

    @Test
    fun voiceKeyPrefersVoiceAndFallsBackToAVoiceNamedKey() {
        val gemini = ttsModel("gemini-tts", voiceParam("gemini_voice", "Puck", "Charon"), voiceParam("language", "ru"))
        assertEquals("gemini_voice", gemini.cloudTtsVoiceParameter()?.key)
        assertEquals(listOf("Puck", "Charon"), gemini.cloudTtsVoiceOptions())

        // The aggregated `tts` model lists several voice families; `voice` wins,
        // the others are not mixed in.
        val aggregated = ttsModel(
            "tts",
            voiceParam("gemini_voice", "Puck"),
            voiceParam("minimax_voice", "M1"),
            voiceParam("voice", "ru-male-1", "ru-female-1"),
        )
        assertEquals("voice", aggregated.cloudTtsVoiceParameter()?.key)
        assertEquals(listOf("ru-male-1", "ru-female-1"), aggregated.cloudTtsVoiceOptions())
    }

    @Test
    fun resolveVoiceKeepsSavedElseDefaultElseFirst() {
        val model = ttsModel("m", voiceParam("voice", "Alpha", "Beta", "Gamma", default = "Beta"))
        assertEquals("Gamma", resolveCloudTtsVoice(model, "Gamma"))
        assertEquals("Beta", resolveCloudTtsVoice(model, "Missing"))

        val noDefault = ttsModel("m2", voiceParam("voice", "Alpha", "Beta"))
        assertEquals("Alpha", resolveCloudTtsVoice(noDefault, "Gone"))

        val noVoices = ttsModel("none", MediaParamDef("language", "l", options = listOf(MediaCapValue("ru"))))
        assertNull(resolveCloudTtsVoice(noVoices, "x"))
    }

    @Test
    fun resolveModelKeepsSavedWhenListedElseDefaultElseFirst() {
        val models = listOf(
            ttsModel("qwen3-tts", voiceParam("voice", "a")),
            ttsModel(DEFAULT_CLOUD_TTS_MODEL, voiceParam("voice", "b")),
        )
        assertEquals("qwen3-tts", resolveCloudTtsModel(models, "qwen3-tts"), "the saved model wins over the default")
        assertEquals(DEFAULT_CLOUD_TTS_MODEL, resolveCloudTtsModel(models, ""), "no saved model picks the default, not the first offer")
        assertEquals(DEFAULT_CLOUD_TTS_MODEL, resolveCloudTtsModel(models, "gone"))

        val withoutDefault = listOf(ttsModel("first", voiceParam("voice", "a")), ttsModel("second", voiceParam("voice", "b")))
        assertEquals("first", resolveCloudTtsModel(withoutDefault, "gone"), "default absent from the catalog falls back to the first offer")
        assertEquals("second", resolveCloudTtsModel(withoutDefault, "second"))

        assertNull(resolveCloudTtsModel(emptyList(), "saved"))
        assertNull(resolveCloudTtsModel(emptyList(), ""))
    }

    @Test
    fun defaultCloudTtsModelIsTheCheapestOpenAiTtsModel() {
        assertEquals("gpt-4o-mini-tts", DEFAULT_CLOUD_TTS_MODEL)
    }

    @Test
    fun optsCarryVoiceVerbatimAndRequestMp3WhenOffered() {
        val model = ttsModel(
            "m",
            voiceParam("qwen3_voice", "Cherry", "Ethan"),
            MediaParamDef("response_format", "Format", options = listOf(MediaCapValue("wav"), MediaCapValue("mp3"))),
        )
        assertEquals(
            mapOf("qwen3_voice" to "Cherry", "response_format" to "mp3"),
            buildCloudTtsOpts(model, "qwen3_voice", "Cherry"),
        )

        val wavOnly = ttsModel(
            "m2",
            voiceParam("voice", "Alloy"),
            MediaParamDef("response_format", "Format", options = listOf(MediaCapValue("wav"))),
        )
        assertEquals(mapOf("voice" to "Alloy"), buildCloudTtsOpts(wavOnly, "voice", "Alloy"))

        val noFormat = ttsModel("m3", voiceParam("voice", "Nova"))
        assertEquals(mapOf("voice" to "Nova"), buildCloudTtsOpts(noFormat, "voice", "Nova"))
    }

    private fun settingsWith(vararg services: Pair<Service, String>): AppSettings {
        val appSettings = AppSettings(MapSettings())
        appSettings.setConfiguredServiceInstances(services.map { (service, instanceId) -> ServiceInstance(instanceId, service.id) })
        services.forEach { (service, instanceId) -> appSettings.setInstanceApiKey(instanceId, "key-$instanceId") }
        return appSettings
    }

    @Test
    fun onlyTtsCapableInstancesResolveAsCloudTarget() {
        val settings = settingsWith(
            Service.Polza to "polza",
            Service.PlusVibe to "plusvibe",
            Service.Gptunnel to "gptunnel",
        )
        settings.setTtsCloudModel("gpt-4o-mini-tts")
        settings.setTtsCloudVoice("alloy")

        val auto = settings.cloudTtsSettings()
        assertNotNull(auto)
        assertEquals("plusvibe", auto.instanceId)
        assertEquals(Service.PlusVibe, auto.service)
        assertEquals("key-plusvibe", auto.apiKey)

        settings.setTtsCloudServiceInstanceId("gptunnel")
        assertEquals(Service.Gptunnel, settings.cloudTtsSettings()?.service)

        // The saved instance was removed — fall back to the first configured TTS service.
        settings.setTtsCloudServiceInstanceId("vanished")
        assertEquals("plusvibe", settings.cloudTtsSettings()?.instanceId)
    }

    @Test
    fun noTtsServiceOrIncompleteSelectionIsNotATarget() {
        val none = settingsWith(Service.Polza to "polza")
        none.setTtsCloudModel("gpt-4o-mini-tts")
        none.setTtsCloudVoice("alloy")
        assertNull(none.cloudTtsSettings())

        val settings = settingsWith(Service.PlusVibe to "plusvibe")
        assertNull(settings.cloudTtsSettings(), "no model/voice chosen yet")
        settings.setTtsCloudModel("gpt-4o-mini-tts")
        assertNull(settings.cloudTtsSettings(), "no voice chosen yet")
        settings.setTtsCloudVoice("alloy")
        assertTrue(settings.cloudTtsSettings() != null)
    }

    @Test
    fun resolveSettingsReportsFallbackByCapability() {
        val instances = listOf(
            ServiceInstance("polza", Service.Polza.id),
            ServiceInstance("gptunnel", Service.Gptunnel.id),
            ServiceInstance("plusvibe", Service.PlusVibe.id),
        )
        val resolved = resolveCloudTtsSettings(
            instances = instances,
            apiKeyFor = { "key-$it" },
            instanceId = "",
            model = "kokoro-tts",
            voice = "af_bella",
        )
        assertEquals("gptunnel", resolved?.instanceId)
        assertEquals(Service.Gptunnel, resolved?.service)
    }

    @Test
    fun configuredServicesRevisionAdvancesOnlyWhenTheServiceListChanges() {
        val settings = AppSettings(MapSettings())
        val initial = settings.configuredServicesRevisionFlow.value

        settings.setConfiguredServiceInstances(listOf(ServiceInstance("plusvibe", Service.PlusVibe.id)))
        val afterFirstWrite = settings.configuredServicesRevisionFlow.value
        assertTrue(afterFirstWrite > initial, "adding a service bumps the revision")

        // Unrelated settings writes (model/voice, TTS keys) are not service-list changes.
        settings.setTtsCloudServiceInstanceId("plusvibe")
        settings.setTtsCloudModel("gpt-4o-mini-tts")
        settings.setTtsCloudVoice("alloy")
        assertEquals(afterFirstWrite, settings.configuredServicesRevisionFlow.value)

        settings.setConfiguredServiceInstances(emptyList())
        assertTrue(settings.configuredServicesRevisionFlow.value > afterFirstWrite, "removing a service bumps the revision")
    }

    @Test
    fun cloudSettingsPersistAcrossAppSettingsInstances() {
        val storage = MapSettings()
        val first = AppSettings(storage)
        first.setTtsCloudServiceInstanceId("gptunnel")
        first.setTtsCloudModel("gpt-4o-mini-tts")
        first.setTtsCloudVoice("alloy")

        val second = AppSettings(storage)
        assertEquals("gptunnel", second.getTtsCloudServiceInstanceId())
        assertEquals("gpt-4o-mini-tts", second.getTtsCloudModel())
        assertEquals("alloy", second.getTtsCloudVoice())
        assertEquals("gptunnel", second.ttsCloudServiceInstanceIdFlow.value)
        assertEquals("gpt-4o-mini-tts", second.ttsCloudModelFlow.value)
        assertEquals("alloy", second.ttsCloudVoiceFlow.value)
    }
}
