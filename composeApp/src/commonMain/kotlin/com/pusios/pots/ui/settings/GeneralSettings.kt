package com.pusios.pots.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.unit.dp
import com.pusios.pots.LocalAppLanguageCode
import com.pusios.pots.data.AppLanguage
import com.pusios.pots.data.ThemeMode
import com.pusios.pots.data.TtsEngine
import com.pusios.pots.ui.PotsOutlinedTextField
import com.pusios.pots.ui.background.AnimatedBackground
import com.pusios.pots.ui.components.PotsSlider
import com.pusios.pots.ui.handCursor
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.vectorResource
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.ic_arrow_drop_down
import pots.composeapp.generated.resources.settings_animated_background
import pots.composeapp.generated.resources.settings_animated_background_description
import pots.composeapp.generated.resources.settings_camera_local_analysis
import pots.composeapp.generated.resources.settings_camera_local_analysis_description
import pots.composeapp.generated.resources.settings_daemon_mode
import pots.composeapp.generated.resources.settings_daemon_mode_description
import pots.composeapp.generated.resources.settings_dynamic_ui
import pots.composeapp.generated.resources.settings_dynamic_ui_description
import pots.composeapp.generated.resources.settings_language
import pots.composeapp.generated.resources.settings_language_en
import pots.composeapp.generated.resources.settings_language_ru
import pots.composeapp.generated.resources.settings_language_system
import pots.composeapp.generated.resources.settings_theme
import pots.composeapp.generated.resources.settings_theme_dark
import pots.composeapp.generated.resources.settings_theme_description
import pots.composeapp.generated.resources.settings_theme_light
import pots.composeapp.generated.resources.settings_theme_oled
import pots.composeapp.generated.resources.settings_theme_system
import pots.composeapp.generated.resources.settings_tts
import pots.composeapp.generated.resources.settings_tts_cloud_rate_pitch_unavailable
import pots.composeapp.generated.resources.settings_tts_description
import pots.composeapp.generated.resources.settings_tts_engine
import pots.composeapp.generated.resources.settings_tts_engine_cloud
import pots.composeapp.generated.resources.settings_tts_engine_cloud_description
import pots.composeapp.generated.resources.settings_tts_engine_native
import pots.composeapp.generated.resources.settings_tts_engine_native_description
import pots.composeapp.generated.resources.settings_tts_engine_piper
import pots.composeapp.generated.resources.settings_tts_engine_piper_description
import pots.composeapp.generated.resources.settings_tts_piper_status_bundled
import pots.composeapp.generated.resources.settings_tts_piper_test
import pots.composeapp.generated.resources.settings_tts_piper_testing
import pots.composeapp.generated.resources.settings_tts_piper_voice
import pots.composeapp.generated.resources.settings_tts_piper_voice_irina
import pots.composeapp.generated.resources.settings_tts_pitch
import pots.composeapp.generated.resources.settings_tts_rate
import pots.composeapp.generated.resources.settings_tts_system_voice
import pots.composeapp.generated.resources.settings_tts_system_voice_auto
import pots.composeapp.generated.resources.settings_tts_voices_unavailable
import pots.composeapp.generated.resources.settings_ui_scale
import kotlin.math.roundToInt

@Composable
internal fun GeneralContent(uiState: SettingsUiState, actions: SettingsActions) {
    StaggeredSettingsColumns(
        start = {
            if (uiState.showDaemonToggle) {
                SettingsCard {
                    DaemonModeToggle(
                        isDaemonEnabled = uiState.isDaemonEnabled,
                        onToggleDaemon = actions.onToggleDaemon,
                    )
                }
            }
            if (uiState.assistant !is com.pusios.pots.assistant.AssistantAvailability.NotOnThisPlatform) {
                SettingsCard {
                    AssistantSettingsSection(
                        availability = uiState.assistant,
                        onOpenDefaultApps = actions.onOpenDefaultAppsSettings,
                    )
                }
            }
            SettingsCard {
                DynamicUiToggle(
                    isDynamicUiEnabled = uiState.isDynamicUiEnabled,
                    onToggleDynamicUi = actions.onToggleDynamicUi,
                )
            }
            SettingsCard {
                CameraLocalAnalysisToggle(
                    isCameraLocalAnalysisEnabled = uiState.isCameraLocalAnalysisEnabled,
                    onToggleCameraLocalAnalysis = actions.onToggleCameraLocalAnalysis,
                )
            }
            SettingsCard {
                CrowdSettingsSection(
                    settings = uiState.crowdSettings,
                    profiles = uiState.agentProfiles,
                    baseTuning = uiState.agentTuning,
                    onChange = actions.onChangeCrowdSettings,
                    onResetSubPrompt = actions.onResetCrowdSubPrompt,
                )
            }
            SettingsCard {
                AppLanguagePicker(
                    appLanguage = uiState.appLanguage,
                    onChangeAppLanguage = actions.onChangeAppLanguage,
                )
            }
            SettingsCard {
                TtsSection(uiState, actions)
            }
            SettingsCard {
                SttSection(
                    engine = uiState.sttEngine,
                    voskModel = uiState.sttVoskModel,
                    neuralModel = uiState.sttNeuralModel,
                    onChangeEngine = actions.onChangeSttEngine,
                    onChangeVoskModel = actions.onChangeSttVoskModel,
                    onChangeNeuralModel = actions.onChangeSttNeuralModel,
                )
            }
            SettingsCard {
                ThemeModePicker(
                    themeMode = uiState.themeMode,
                    onChangeThemeMode = actions.onChangeThemeMode,
                )
            }
            SettingsCard {
                AnimatedBackgroundSection(
                    kind = uiState.animatedBackground,
                    onChangeKind = actions.onChangeAnimatedBackground,
                )
            }
        },
        end = {
            if (uiState.showUiScale) {
                SettingsCard {
                    UiScaleSection(
                        uiScale = uiState.uiScale,
                        onChangeUiScale = actions.onChangeUiScale,
                    )
                }
            }
            SettingsCard {
                ExportImportSection(
                    onExportSettings = actions.onExportSettings,
                    onPrepareExport = actions.onPrepareExport,
                    onImportSettings = actions.onImportSettings,
                )
            }
            // Android only (hidden elsewhere): the in-app entry to the agent setup screen.
            DeviceAgentSettingsCard()
        },
    )
}

@Composable
private fun DaemonModeToggle(
    isDaemonEnabled: Boolean,
    onToggleDaemon: (Boolean) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        ToggleableHeadline(
            title = stringResource(Res.string.settings_daemon_mode),
            description = stringResource(Res.string.settings_daemon_mode_description),
            checked = isDaemonEnabled,
            onCheckedChange = onToggleDaemon,
        )
    }
}

@Composable
private fun DynamicUiToggle(
    isDynamicUiEnabled: Boolean,
    onToggleDynamicUi: (Boolean) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        ToggleableHeadline(
            title = stringResource(Res.string.settings_dynamic_ui),
            description = stringResource(Res.string.settings_dynamic_ui_description),
            checked = isDynamicUiEnabled,
            onCheckedChange = onToggleDynamicUi,
        )
    }
}

/**
 * The switch behind `camera_local_analysis_enabled`: whether a text-only cloud chat may show
 * a live-camera frame through a local vision model (only when that model is already loaded).
 */
@Composable
private fun CameraLocalAnalysisToggle(
    isCameraLocalAnalysisEnabled: Boolean,
    onToggleCameraLocalAnalysis: (Boolean) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        ToggleableHeadline(
            title = stringResource(Res.string.settings_camera_local_analysis),
            description = stringResource(Res.string.settings_camera_local_analysis_description),
            checked = isCameraLocalAnalysisEnabled,
            onCheckedChange = onToggleCameraLocalAnalysis,
        )
    }
}

@Composable
private fun AppLanguagePicker(
    appLanguage: AppLanguage,
    onChangeAppLanguage: (AppLanguage) -> Unit,
) {
    val options = listOf(
        AppLanguage.System to stringResource(Res.string.settings_language_system),
        AppLanguage.Russian to stringResource(Res.string.settings_language_ru),
        AppLanguage.English to stringResource(Res.string.settings_language_en),
    )
    val selectedLabel = options.first { it.first == appLanguage }.second
    var expanded by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(Res.string.settings_language),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Box(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            PotsOutlinedTextField(
                modifier = Modifier.fillMaxWidth(),
                value = selectedLabel,
                onValueChange = {},
                readOnly = true,
                trailingIcon = {
                    Icon(
                        modifier = Modifier.handCursor(),
                        imageVector = vectorResource(Res.drawable.ic_arrow_drop_down),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onBackground,
                    )
                },
            )
            Box(
                modifier = Modifier.matchParentSize().handCursor().clickable { expanded = true },
            )
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                shape = RoundedCornerShape(16.dp),
            ) {
                options.forEach { (lang, label) ->
                    val isSelected = lang == appLanguage
                    DropdownMenuItem(
                        text = { Text(text = label, style = MaterialTheme.typography.bodyMedium) },
                        onClick = {
                            expanded = false
                            onChangeAppLanguage(lang)
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun TtsSection(uiState: SettingsUiState, actions: SettingsActions) {
    val engine = uiState.ttsEngine
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = stringResource(Res.string.settings_tts),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = stringResource(Res.string.settings_tts_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = stringResource(Res.string.settings_tts_engine),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )
        val engineOptions = listOf(
            Triple(TtsEngine.Native, stringResource(Res.string.settings_tts_engine_native), stringResource(Res.string.settings_tts_engine_native_description)),
            Triple(TtsEngine.Piper, stringResource(Res.string.settings_tts_engine_piper), stringResource(Res.string.settings_tts_engine_piper_description)),
            Triple(TtsEngine.Cloud, stringResource(Res.string.settings_tts_engine_cloud), stringResource(Res.string.settings_tts_engine_cloud_description)),
        )
        engineOptions.forEach { (option, label, description) ->
            Card(
                onClick = { actions.onChangeTtsEngine(option) },
                colors = CardDefaults.cardColors(
                    containerColor = if (engine == option) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    androidx.compose.material3.RadioButton(
                        selected = engine == option,
                        onClick = null,
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = label, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            text = description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        when (engine) {
            TtsEngine.Native -> NativeVoicePicker(
                selectedVoice = uiState.ttsSystemVoice,
                onChangeVoice = actions.onChangeTtsSystemVoice,
            )

            TtsEngine.Piper -> {
                Text(
                    text = stringResource(Res.string.settings_tts_piper_voice),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(Res.string.settings_tts_piper_voice_irina),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            text = stringResource(Res.string.settings_tts_piper_status_bundled),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = actions.onTestPiperVoice, enabled = !uiState.isTestingPiperVoice) {
                        Text(
                            stringResource(
                                if (uiState.isTestingPiperVoice) {
                                    Res.string.settings_tts_piper_testing
                                } else {
                                    Res.string.settings_tts_piper_test
                                },
                            ),
                        )
                    }
                }
            }

            TtsEngine.Cloud -> CloudTtsSection(
                providers = uiState.ttsCloudProviders,
                providerId = uiState.ttsCloudProviderId,
                models = uiState.ttsCloudModels,
                model = uiState.ttsCloudModel,
                voices = uiState.ttsCloudVoices,
                voice = uiState.ttsCloudVoice,
                modelsLoaded = uiState.ttsCloudModelsLoaded,
                modelsError = uiState.ttsCloudModelsError,
                isLoadingModels = uiState.isLoadingCloudTtsModels,
                voicesLoaded = uiState.ttsCloudVoicesLoaded,
                voicesError = uiState.ttsCloudVoicesError,
                isLoadingVoices = uiState.isLoadingCloudTtsVoices,
                isTesting = uiState.isTestingCloudVoice,
                testError = uiState.cloudTtsTestError,
                onSelectProvider = actions.onChangeTtsCloudProvider,
                onLoadModels = actions.onLoadCloudTtsModels,
                onSelectModel = actions.onChangeTtsCloudModel,
                onLoadVoices = actions.onLoadCloudTtsVoices,
                onSelectVoice = actions.onChangeTtsCloudVoice,
                onTestVoice = actions.onTestCloudTtsVoice,
            )
        }

        // Rate and pitch are platform TTS knobs; a cloud voice speaks as the
        // provider renders it, so the sliders are hidden rather than lying.
        if (engine == TtsEngine.Cloud) {
            Text(
                text = stringResource(Res.string.settings_tts_cloud_rate_pitch_unavailable),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            RatePitchSlider(
                label = stringResource(Res.string.settings_tts_rate),
                value = uiState.ttsRate,
                onChange = actions.onChangeTtsRate,
            )
            RatePitchSlider(
                label = stringResource(Res.string.settings_tts_pitch),
                value = uiState.ttsPitch,
                onChange = actions.onChangeTtsPitch,
            )
        }
    }
}

@Composable
internal expect fun NativeVoicePicker(
    selectedVoice: String,
    onChangeVoice: (String) -> Unit,
)

@Composable
private fun RatePitchSlider(
    label: String,
    value: Float,
    onChange: (Float) -> Unit,
) {
    var sliderValue by remember(value) { mutableStateOf(value) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = "${(sliderValue * 100).roundToInt()}%",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )
    }
    PotsSlider(
        value = sliderValue,
        onValueChange = { sliderValue = it },
        onValueChangeFinished = { onChange(sliderValue) },
        valueRange = 0.5f..2.0f,
        steps = 14,
    )
}

@Composable
private fun ThemeModePicker(
    themeMode: ThemeMode,
    onChangeThemeMode: (ThemeMode) -> Unit,
) {
    val options = listOf(
        ThemeMode.System to stringResource(Res.string.settings_theme_system),
        ThemeMode.Light to stringResource(Res.string.settings_theme_light),
        ThemeMode.Dark to stringResource(Res.string.settings_theme_dark),
        ThemeMode.OledBlack to stringResource(Res.string.settings_theme_oled),
    )
    val selectedLabel = options.first { it.first == themeMode }.second
    var expanded by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(Res.string.settings_theme),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = stringResource(Res.string.settings_theme_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
        )
        Box(modifier = Modifier.fillMaxWidth()) {
            PotsOutlinedTextField(
                modifier = Modifier.fillMaxWidth(),
                value = selectedLabel,
                onValueChange = {},
                readOnly = true,
                trailingIcon = {
                    Icon(
                        modifier = Modifier.handCursor(),
                        imageVector = vectorResource(Res.drawable.ic_arrow_drop_down),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onBackground,
                    )
                },
            )
            // Transparent overlay to capture clicks reliably on all platforms
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .handCursor()
                    .clickable { expanded = true },
            )
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                shape = RoundedCornerShape(16.dp),
            ) {
                options.forEach { (mode, label) ->
                    val isSelected = mode == themeMode
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )
                        },
                        onClick = {
                            expanded = false
                            onChangeThemeMode(mode)
                        },
                        modifier = Modifier
                            .handCursor()
                            .then(
                                if (isSelected) {
                                    Modifier
                                        .padding(horizontal = 4.dp)
                                        .background(
                                            color = MaterialTheme.colorScheme.primaryContainer,
                                            shape = RoundedCornerShape(12.dp),
                                        )
                                } else {
                                    Modifier
                                },
                            ),
                    )
                }
            }
        }
    }
}

@Composable
private fun UiScaleSection(
    uiScale: Float,
    onChangeUiScale: (Float) -> Unit,
) {
    var sliderValue by remember(uiScale) { mutableStateOf(uiScale) }
    val steps = 14 // 16 snap points from 50% to 200% in 10% increments (14 intermediate)

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(Res.string.settings_ui_scale),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = "${(sliderValue * 100).roundToInt()}%",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
        PotsSlider(
            value = sliderValue,
            onValueChange = { sliderValue = it },
            onValueChangeFinished = { onChangeUiScale(sliderValue) },
            valueRange = 0.5f..2.0f,
            steps = steps,
        )
    }
}

/**
 * The animated background: a switch for whether there is one, and a picker for
 * which of the firmware's backgrounds it is. Switching it on picks the first
 * one; switching it off remembers nothing, so it comes back on the next time.
 */
@Composable
private fun AnimatedBackgroundSection(
    kind: AnimatedBackground,
    onChangeKind: (AnimatedBackground) -> Unit,
) {
    val enabled = kind != AnimatedBackground.NONE
    val language = LocalAppLanguageCode.current
    var expanded by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxWidth()) {
        ToggleableHeadline(
            title = stringResource(Res.string.settings_animated_background),
            description = stringResource(Res.string.settings_animated_background_description),
            checked = enabled,
            onCheckedChange = { on ->
                onChangeKind(if (on) AnimatedBackground.DIGITAL_RAIN else AnimatedBackground.NONE)
            },
        )
        if (enabled) {
            Box(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { expanded = true }
                        .handCursor()
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = kind.name(language),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = vectorResource(Res.drawable.ic_arrow_drop_down),
                        contentDescription = null,
                    )
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    AnimatedBackground.entries.filter { it != AnimatedBackground.NONE }.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(option.name(language)) },
                            onClick = {
                                onChangeKind(option)
                                expanded = false
                            },
                        )
                    }
                }
            }
        }
    }
}
