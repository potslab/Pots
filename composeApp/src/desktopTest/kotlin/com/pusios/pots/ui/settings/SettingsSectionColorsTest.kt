// Colour contract of the new Settings → General sections: text inside a SettingsCard and inside
// the TTS / Piper option cards must be painted with light ink in the dark and OLED themes.
// The assertions read the real rasterised pixels of the text node, so a regression to the
// material default (black) fails here even when the composable leaves the colour implicit.

package com.pusios.pots.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import com.pusios.pots.crowd.CrowdSettings
import com.pusios.pots.data.AgentTuning
import com.pusios.pots.data.TtsEngine
import com.pusios.pots.ui.DarkColorScheme
import com.pusios.pots.ui.LightColorScheme
import com.pusios.pots.ui.potsOptionCardColors
import com.pusios.pots.ui.withBlackBackground
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.settings_crowd_warning
import pots.composeapp.generated.resources.settings_tts_engine_cloud
import pots.composeapp.generated.resources.settings_tts_engine_native
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class SettingsSectionColorsTest {

    /** Luminance of the brightest glyph pixel, 0f = pure black, 1f = pure white. */
    private fun ImageBitmap.brightestPixelLuminance(): Float {
        val pixels = toPixelMap()
        var brightest = 0f
        for (y in 0 until height) {
            for (x in 0 until width) {
                val luminance = pixels[x, y].luminance()
                if (luminance > brightest) brightest = luminance
            }
        }
        return brightest
    }

    /** Luminance of the darkest pixel: the light theme keeps dark ink on its light card. */
    private fun ImageBitmap.darkestPixelLuminance(): Float {
        val pixels = toPixelMap()
        var darkest = 1f
        for (y in 0 until height) {
            for (x in 0 until width) {
                val luminance = pixels[x, y].luminance()
                if (luminance < darkest) darkest = luminance
            }
        }
        return darkest
    }

    private fun text(resource: org.jetbrains.compose.resources.StringResource): String = runBlocking { getString(resource) }

    private fun state(
        engine: TtsEngine = TtsEngine.Native,
        providers: List<CloudTtsProviderOption> = emptyList(),
        providerId: String = "",
    ) = SettingsUiState(
        ttsEngine = engine,
        ttsCloudProviders = providers.toImmutableList(),
        ttsCloudProviderId = providerId,
    )

    @Test
    fun `text inside a settings card is light in the dark theme`() = runComposeUiTest {
        setContent {
            MaterialTheme(colorScheme = DarkColorScheme) {
                Box(Modifier.background(DarkColorScheme.background)) {
                    SettingsCard { Text("probe") }
                }
            }
        }
        waitForIdle()

        val brightest = onNodeWithText("probe").captureToImage().brightestPixelLuminance()
        assertTrue(brightest > 0.7f, "dark SettingsCard text is not light: luminance=$brightest")
    }

    @Test
    fun `text inside a settings card is light in the OLED theme`() = runComposeUiTest {
        val oled = DarkColorScheme.withBlackBackground()
        setContent {
            MaterialTheme(colorScheme = oled) {
                Box(Modifier.background(oled.background)) {
                    SettingsCard { Text("probe") }
                }
            }
        }
        waitForIdle()

        val brightest = onNodeWithText("probe").captureToImage().brightestPixelLuminance()
        assertTrue(brightest > 0.7f, "OLED SettingsCard text is not light: luminance=$brightest")
    }

    @Test
    fun `text inside a settings card stays dark in the light theme`() = runComposeUiTest {
        setContent {
            MaterialTheme(colorScheme = LightColorScheme) {
                Box(Modifier.background(LightColorScheme.background)) {
                    SettingsCard { Text("probe") }
                }
            }
        }
        waitForIdle()

        val darkest = onNodeWithText("probe").captureToImage().darkestPixelLuminance()
        assertTrue(darkest < 0.3f, "light SettingsCard text is not dark: luminance=$darkest")
    }

    @Test
    fun `tts engine labels are light on the selected and unselected cards in the dark theme`() = runComposeUiTest {
        val nativeLabel = text(Res.string.settings_tts_engine_native)
        val cloudLabel = text(Res.string.settings_tts_engine_cloud)

        setContent {
            MaterialTheme(colorScheme = DarkColorScheme) {
                Box(Modifier.background(DarkColorScheme.background)) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        SettingsCard {
                            TtsSection(
                                uiState = state(engine = TtsEngine.Native),
                                actions = SettingsActions.NoOp,
                            )
                        }
                    }
                }
            }
        }
        waitForIdle()

        // The engine cards are clickable, so their semantics merge the label into the card:
        // the unmerged tree addresses the text node itself, whose box holds only glyph pixels.
        val selected = onNodeWithText(nativeLabel, useUnmergedTree = true).captureToImage().brightestPixelLuminance()
        val unselected = onNodeWithText(cloudLabel, useUnmergedTree = true).captureToImage().brightestPixelLuminance()
        assertTrue(selected > 0.7f, "selected TTS engine label is not light: luminance=$selected")
        assertTrue(unselected > 0.7f, "unselected TTS engine label is not light: luminance=$unselected")
    }

    @Test
    fun `piper voice names are light in the dark theme`() = runComposeUiTest {
        val options = listOf(
            PiperVoiceOption("ru_RU-irina-medium", "Ирина", "Irina", 60, bundled = true, installed = true),
            PiperVoiceOption("ru_RU-denis-medium", "Денис", "Denis", 60, bundled = false, installed = true),
            PiperVoiceOption("ru_RU-dmitri-medium", "Дмитрий", "Dmitri", 60, bundled = false, installed = false),
        )

        setContent {
            MaterialTheme(colorScheme = DarkColorScheme) {
                Box(Modifier.background(DarkColorScheme.background)) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        SettingsCard {
                            PiperVoicePicker(
                                selectedVoiceId = options[0].id,
                                options = options,
                                download = null,
                                isTesting = false,
                                onChangeVoice = {},
                                onDownloadVoice = {},
                                onCancelDownload = {},
                                onDeleteVoice = {},
                                onTestVoice = {},
                            )
                        }
                    }
                }
            }
        }
        waitForIdle()

        // LocalAppLanguageCode defaults to English outside App().
        for (name in listOf("Irina", "Denis", "Dmitri")) {
            val brightest = onNodeWithText(name, useUnmergedTree = true).captureToImage().brightestPixelLuminance()
            assertTrue(brightest > 0.25f, "Piper voice name $name is not light: luminance=$brightest")
        }
    }

    @Test
    fun `option card helper hands selected and unselected content colours in the OLED theme`() = runComposeUiTest {
        val oled = DarkColorScheme.withBlackBackground()
        val captured = mutableMapOf<String, Color>()

        setContent {
            MaterialTheme(colorScheme = oled) {
                Column {
                    Card(colors = potsOptionCardColors(selected = true)) {
                        captured["selected"] = LocalContentColor.current
                    }
                    Card(colors = potsOptionCardColors(selected = false)) {
                        captured["unselected"] = LocalContentColor.current
                    }
                    Card(enabled = false, onClick = {}, colors = potsOptionCardColors(selected = false)) {
                        captured["disabled"] = LocalContentColor.current
                    }
                }
            }
        }
        waitForIdle()

        assertEquals(oled.onSecondaryContainer, captured["selected"])
        assertEquals(oled.onSurface, captured["unselected"])
        val disabled = captured.getValue("disabled")
        assertTrue(disabled.luminance() > 0.2f, "disabled option card text is not light: $disabled")
    }

    /** The pixel with the highest luminance in the captured text node. */
    private fun ImageBitmap.brightestPixel(): Color {
        val pixels = toPixelMap()
        var best = pixels[0, 0]
        for (y in 0 until height) {
            for (x in 0 until width) {
                val pixel = pixels[x, y]
                if (pixel.luminance() > best.luminance()) best = pixel
            }
        }
        return best
    }

    /** The pixel with the lowest luminance in the captured text node. */
    private fun ImageBitmap.darkestPixel(): Color {
        val pixels = toPixelMap()
        var best = pixels[0, 0]
        for (y in 0 until height) {
            for (x in 0 until width) {
                val pixel = pixels[x, y]
                if (pixel.luminance() < best.luminance()) best = pixel
            }
        }
        return best
    }

    private fun contrastRatio(a: Color, b: Color): Float {
        val lighter = maxOf(a.luminance(), b.luminance())
        val darker = minOf(a.luminance(), b.luminance())
        return (lighter + 0.05f) / (darker + 0.05f)
    }

    private fun ComposeUiTest.showCollapsedCrowd(scheme: ColorScheme) {
        setContent {
            MaterialTheme(colorScheme = scheme) {
                Box(Modifier.background(scheme.background)) {
                    SettingsCard {
                        CrowdSettingsSection(
                            settings = CrowdSettings(enabled = false),
                            profiles = emptyList(),
                            baseTuning = AgentTuning.Default,
                            onChange = {},
                            onResetSubPrompt = {},
                        )
                    }
                }
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.assertCrowdWarningRedAndReadable(scheme: ColorScheme, dark: Boolean) {
        showCollapsedCrowd(scheme)
        val image = onNodeWithText(text(Res.string.settings_crowd_warning)).captureToImage()
        // The warning is painted with the theme's error ink; in a dark scheme that is the
        // brightest pixel of the node, in a light scheme it is the darkest one.
        val ink = if (dark) image.brightestPixel() else image.darkestPixel()
        val paper = if (dark) image.darkestPixel() else image.brightestPixel()
        assertTrue(ink.red > ink.green && ink.red > ink.blue, "crowd warning is not red: $ink")
        val contrast = contrastRatio(ink, paper)
        assertTrue(contrast >= 4.5f, "crowd warning contrast $contrast is below 4.5 ($ink on $paper)")
    }

    @Test
    fun `crowd experimental warning is red and readable in the dark theme`() = runComposeUiTest {
        assertCrowdWarningRedAndReadable(DarkColorScheme, dark = true)
    }

    @Test
    fun `crowd experimental warning is red and readable in the OLED theme`() = runComposeUiTest {
        assertCrowdWarningRedAndReadable(DarkColorScheme.withBlackBackground(), dark = true)
    }

    @Test
    fun `crowd experimental warning is red and readable in the light theme`() = runComposeUiTest {
        assertCrowdWarningRedAndReadable(LightColorScheme, dark = false)
    }
}
