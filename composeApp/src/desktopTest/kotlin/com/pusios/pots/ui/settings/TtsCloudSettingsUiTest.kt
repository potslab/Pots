package com.pusios.pots.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.pusios.pots.data.TtsEngine
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.settings_tts_cloud_load_models
import pots.composeapp.generated.resources.settings_tts_cloud_load_voices
import pots.composeapp.generated.resources.settings_tts_cloud_loading_models
import pots.composeapp.generated.resources.settings_tts_cloud_models_empty
import pots.composeapp.generated.resources.settings_tts_cloud_models_error
import pots.composeapp.generated.resources.settings_tts_cloud_not_configured
import pots.composeapp.generated.resources.settings_tts_cloud_providers_empty
import pots.composeapp.generated.resources.settings_tts_cloud_rate_pitch_unavailable
import pots.composeapp.generated.resources.settings_tts_cloud_test
import pots.composeapp.generated.resources.settings_tts_cloud_test_failed
import pots.composeapp.generated.resources.settings_tts_cloud_testing
import pots.composeapp.generated.resources.settings_tts_cloud_voices_empty
import pots.composeapp.generated.resources.settings_tts_cloud_voices_error
import pots.composeapp.generated.resources.settings_tts_engine_cloud
import pots.composeapp.generated.resources.settings_tts_rate
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Cloud TTS section of the speech settings: the Cloud engine card is live,
 * providers come from the capability list, catalogs load only from the
 * buttons, and the cloud voice hides the platform rate/pitch sliders.
 */
@OptIn(ExperimentalTestApi::class)
class TtsCloudSettingsUiTest {

    private val plusVibe = CloudTtsProviderOption(instanceId = "plusvibe", title = "Alpha TTS")
    private val gptunnel = CloudTtsProviderOption(instanceId = "gptunnel", title = "Beta TTS")

    private fun state(
        engine: TtsEngine = TtsEngine.Cloud,
        providers: List<CloudTtsProviderOption> = emptyList(),
        providerId: String = "",
        models: List<String> = emptyList(),
        model: String = "",
        voices: List<String> = emptyList(),
        voice: String = "",
        modelsLoaded: Boolean = false,
        modelsError: Boolean = false,
        isLoadingModels: Boolean = false,
        voicesLoaded: Boolean = false,
        voicesError: Boolean = false,
        isTesting: Boolean = false,
        testError: Boolean = false,
    ) = SettingsUiState(
        ttsEngine = engine,
        ttsCloudProviders = providers.toImmutableList(),
        ttsCloudProviderId = providerId,
        ttsCloudModels = models.toImmutableList(),
        ttsCloudModel = model,
        ttsCloudVoices = voices.toImmutableList(),
        ttsCloudVoice = voice,
        ttsCloudModelsLoaded = modelsLoaded,
        ttsCloudModelsError = modelsError,
        isLoadingCloudTtsModels = isLoadingModels,
        ttsCloudVoicesLoaded = voicesLoaded,
        ttsCloudVoicesError = voicesError,
        isLoadingCloudTtsVoices = false,
        isTestingCloudVoice = isTesting,
        cloudTtsTestError = testError,
    )

    @Test
    fun cloudEngineCardCanBeSelected() = runComposeUiTest {
        val cloudLabel = runBlocking { getString(Res.string.settings_tts_engine_cloud) }
        var chosen: TtsEngine? = null

        setContent {
            MaterialTheme {
                TtsSection(
                    uiState = state(engine = TtsEngine.Native),
                    actions = SettingsActions.NoOp.copy(onChangeTtsEngine = { chosen = it }),
                )
            }
        }
        waitForIdle()

        onNodeWithText(cloudLabel).performClick()
        waitForIdle()

        assertEquals(TtsEngine.Cloud, chosen)
    }

    @Test
    fun emptyProviderListShowsTheHintAndNoLoadButton() = runComposeUiTest {
        val hint = runBlocking { getString(Res.string.settings_tts_cloud_providers_empty) }
        val load = runBlocking { getString(Res.string.settings_tts_cloud_load_models) }

        setContent {
            MaterialTheme {
                TtsSection(state(providers = emptyList()), SettingsActions.NoOp)
            }
        }
        waitForIdle()

        onNodeWithText(hint).assertExists()
        onNodeWithText(load).assertDoesNotExist()
    }

    @Test
    fun singleProviderIsShownAndLoadModelsCallsBack() = runComposeUiTest {
        val load = runBlocking { getString(Res.string.settings_tts_cloud_load_models) }
        var loads = 0

        setContent {
            MaterialTheme {
                TtsSection(
                    state(providers = listOf(plusVibe), providerId = "plusvibe"),
                    SettingsActions.NoOp.copy(onLoadCloudTtsModels = { loads += 1 }),
                )
            }
        }
        waitForIdle()

        onNodeWithText(plusVibe.title).assertExists()
        onNodeWithText(load).performClick()
        waitForIdle()

        assertEquals(1, loads)
    }

    @Test
    fun loadingModelsSwapsTheButtonLabelAndDisablesIt() = runComposeUiTest {
        val loading = runBlocking { getString(Res.string.settings_tts_cloud_loading_models) }

        setContent {
            MaterialTheme {
                TtsSection(
                    state(providers = listOf(plusVibe), providerId = "plusvibe", isLoadingModels = true),
                    SettingsActions.NoOp,
                )
            }
        }
        waitForIdle()

        onNodeWithText(loading).assertExists().assertIsNotEnabled()
    }

    @Test
    fun twoProvidersOpenThePickerAndSelectTheOtherOne() = runComposeUiTest {
        var picked: String? = null

        setContent {
            MaterialTheme {
                TtsSection(
                    state(providers = listOf(plusVibe, gptunnel), providerId = "plusvibe"),
                    SettingsActions.NoOp.copy(onChangeTtsCloudProvider = { picked = it }),
                )
            }
        }
        waitForIdle()

        onNodeWithText(plusVibe.title).performClick()
        waitForIdle()
        onNodeWithText(gptunnel.title).performClick()
        waitForIdle()

        assertEquals("gptunnel", picked)
    }

    @Test
    fun loadedEmptyCatalogShowsTheEmptyMessage() = runComposeUiTest {
        val empty = runBlocking { getString(Res.string.settings_tts_cloud_models_empty) }

        setContent {
            MaterialTheme {
                TtsSection(
                    state(providers = listOf(plusVibe), providerId = "plusvibe", modelsLoaded = true),
                    SettingsActions.NoOp,
                )
            }
        }
        waitForIdle()

        onNodeWithText(empty).assertExists()
    }

    @Test
    fun catalogErrorShowsTheErrorText() = runComposeUiTest {
        val error = runBlocking { getString(Res.string.settings_tts_cloud_models_error) }

        setContent {
            MaterialTheme {
                TtsSection(
                    state(providers = listOf(plusVibe), providerId = "plusvibe", modelsError = true),
                    SettingsActions.NoOp,
                )
            }
        }
        waitForIdle()

        onNodeWithText(error).assertExists()
    }

    @Test
    fun modelAndVoicePickersCallBackAndTestVoiceRuns() = runComposeUiTest {
        val loadVoices = runBlocking { getString(Res.string.settings_tts_cloud_load_voices) }
        val test = runBlocking { getString(Res.string.settings_tts_cloud_test) }
        var voiceLoads = 0
        var tests = 0

        setContent {
            MaterialTheme {
                TtsSection(
                    state(
                        providers = listOf(plusVibe),
                        providerId = "plusvibe",
                        models = listOf("gpt-4o-mini-tts"),
                        model = "gpt-4o-mini-tts",
                        voices = listOf("alloy", "nova"),
                        voice = "nova",
                        modelsLoaded = true,
                        voicesLoaded = true,
                    ),
                    SettingsActions.NoOp.copy(
                        onLoadCloudTtsVoices = { voiceLoads += 1 },
                        onTestCloudTtsVoice = { tests += 1 },
                    ),
                )
            }
        }
        waitForIdle()

        onNodeWithText("gpt-4o-mini-tts").assertExists()
        onNodeWithText("nova").assertExists()
        onNodeWithText(loadVoices).performClick()
        onNodeWithText(test).assertIsEnabled().performClick()
        waitForIdle()

        assertEquals(1, voiceLoads)
        assertEquals(1, tests)
        onNodeWithText(runBlocking { getString(Res.string.settings_tts_cloud_not_configured) }).assertDoesNotExist()
    }

    @Test
    fun testVoiceIsDisabledWithoutAChosenVoice() = runComposeUiTest {
        val test = runBlocking { getString(Res.string.settings_tts_cloud_test) }
        val notConfigured = runBlocking { getString(Res.string.settings_tts_cloud_not_configured) }

        setContent {
            MaterialTheme {
                TtsSection(
                    state(
                        providers = listOf(plusVibe),
                        providerId = "plusvibe",
                        models = listOf("gpt-4o-mini-tts"),
                        model = "gpt-4o-mini-tts",
                        modelsLoaded = true,
                    ),
                    SettingsActions.NoOp,
                )
            }
        }
        waitForIdle()

        onNodeWithText(test).assertIsNotEnabled()
        onNodeWithText(notConfigured).assertExists()
    }

    @Test
    fun testingAndFailureLabelsReflectTheState() = runComposeUiTest {
        val testing = runBlocking { getString(Res.string.settings_tts_cloud_testing) }
        val failed = runBlocking { getString(Res.string.settings_tts_cloud_test_failed) }

        setContent {
            MaterialTheme {
                TtsSection(
                    state(
                        providers = listOf(plusVibe),
                        providerId = "plusvibe",
                        models = listOf("gpt-4o-mini-tts"),
                        model = "gpt-4o-mini-tts",
                        voices = listOf("nova"),
                        voice = "nova",
                        modelsLoaded = true,
                        voicesLoaded = true,
                        isTesting = true,
                        testError = true,
                    ),
                    SettingsActions.NoOp,
                )
            }
        }
        waitForIdle()

        onNodeWithText(testing).assertExists().assertIsNotEnabled()
        onNodeWithText(failed).assertExists()
    }

    @Test
    fun emptyVoiceListAfterLoadingShowsTheEmptyMessage() = runComposeUiTest {
        val empty = runBlocking { getString(Res.string.settings_tts_cloud_voices_empty) }

        setContent {
            MaterialTheme {
                TtsSection(
                    state(
                        providers = listOf(plusVibe),
                        providerId = "plusvibe",
                        models = listOf("gpt-4o-mini-tts"),
                        model = "gpt-4o-mini-tts",
                        modelsLoaded = true,
                        voicesLoaded = true,
                    ),
                    SettingsActions.NoOp,
                )
            }
        }
        waitForIdle()

        onNodeWithText(empty).assertExists()
    }

    @Test
    fun voicesErrorShowsTheErrorText() = runComposeUiTest {
        val error = runBlocking { getString(Res.string.settings_tts_cloud_voices_error) }

        setContent {
            MaterialTheme {
                TtsSection(
                    state(
                        providers = listOf(plusVibe),
                        providerId = "plusvibe",
                        models = listOf("gpt-4o-mini-tts"),
                        model = "gpt-4o-mini-tts",
                        modelsLoaded = true,
                        voicesError = true,
                    ),
                    SettingsActions.NoOp,
                )
            }
        }
        waitForIdle()

        onNodeWithText(error).assertExists()
    }

    @Test
    fun cloudVoiceHidesRateAndPitchSlidersAndExplainsWhy() = runComposeUiTest {
        val unavailable = runBlocking { getString(Res.string.settings_tts_cloud_rate_pitch_unavailable) }
        val rate = runBlocking { getString(Res.string.settings_tts_rate) }

        setContent {
            MaterialTheme {
                TtsSection(
                    state(providers = listOf(plusVibe), providerId = "plusvibe"),
                    SettingsActions.NoOp,
                )
            }
        }
        waitForIdle()

        onNodeWithText(unavailable).assertExists()
        onNodeWithText(rate).assertDoesNotExist()
    }

    @Test
    fun cloudActionButtonsMeetThe48DpTouchTarget() = runComposeUiTest {
        val loadModels = runBlocking { getString(Res.string.settings_tts_cloud_load_models) }
        val loadVoices = runBlocking { getString(Res.string.settings_tts_cloud_load_voices) }
        val test = runBlocking { getString(Res.string.settings_tts_cloud_test) }

        setContent {
            MaterialTheme {
                TtsSection(
                    state(
                        providers = listOf(plusVibe),
                        providerId = "plusvibe",
                        models = listOf("gpt-4o-mini-tts"),
                        model = "gpt-4o-mini-tts",
                        voices = listOf("nova"),
                        voice = "nova",
                        modelsLoaded = true,
                        voicesLoaded = true,
                    ),
                    SettingsActions.NoOp,
                )
            }
        }
        waitForIdle()

        onNodeWithText(loadModels).assertHeightIsAtLeast(48.dp)
        onNodeWithText(loadVoices).assertHeightIsAtLeast(48.dp)
        onNodeWithText(test).assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun piperKeepsRateAndPitchSliders() = runComposeUiTest {
        val rate = runBlocking { getString(Res.string.settings_tts_rate) }
        val unavailable = runBlocking { getString(Res.string.settings_tts_cloud_rate_pitch_unavailable) }

        setContent {
            MaterialTheme {
                TtsSection(state(engine = TtsEngine.Piper), SettingsActions.NoOp)
            }
        }
        waitForIdle()

        onNodeWithText(rate).assertExists()
        onNodeWithText(unavailable).assertDoesNotExist()
    }
}
