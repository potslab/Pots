package com.pusios.pots.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pusios.pots.ui.handCursor
import org.jetbrains.compose.resources.stringResource
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.settings_tts_cloud_clear_search
import pots.composeapp.generated.resources.settings_tts_cloud_load_models
import pots.composeapp.generated.resources.settings_tts_cloud_load_voices
import pots.composeapp.generated.resources.settings_tts_cloud_loading_models
import pots.composeapp.generated.resources.settings_tts_cloud_loading_voices
import pots.composeapp.generated.resources.settings_tts_cloud_model
import pots.composeapp.generated.resources.settings_tts_cloud_models_empty
import pots.composeapp.generated.resources.settings_tts_cloud_models_error
import pots.composeapp.generated.resources.settings_tts_cloud_not_configured
import pots.composeapp.generated.resources.settings_tts_cloud_nothing_found
import pots.composeapp.generated.resources.settings_tts_cloud_provider
import pots.composeapp.generated.resources.settings_tts_cloud_providers_empty
import pots.composeapp.generated.resources.settings_tts_cloud_search
import pots.composeapp.generated.resources.settings_tts_cloud_search_hint
import pots.composeapp.generated.resources.settings_tts_cloud_test
import pots.composeapp.generated.resources.settings_tts_cloud_test_failed
import pots.composeapp.generated.resources.settings_tts_cloud_testing
import pots.composeapp.generated.resources.settings_tts_cloud_voice
import pots.composeapp.generated.resources.settings_tts_cloud_voices_empty
import pots.composeapp.generated.resources.settings_tts_cloud_voices_error

/**
 * Cloud TTS settings: the provider comes from the configured services that
 * report the TTS capability, models and voices are fetched by explicit button
 * presses (plus a paid «test the voice» button). Nothing here knows service
 * ids — only the [CloudTtsProviderOption] list the ViewModel built.
 */
@Composable
internal fun CloudTtsSection(
    providers: List<CloudTtsProviderOption>,
    providerId: String,
    models: List<String>,
    model: String,
    voices: List<String>,
    voice: String,
    modelsLoaded: Boolean,
    modelsError: Boolean,
    isLoadingModels: Boolean,
    voicesLoaded: Boolean,
    voicesError: Boolean,
    isLoadingVoices: Boolean,
    isTesting: Boolean,
    testError: Boolean,
    onSelectProvider: (String) -> Unit,
    onLoadModels: () -> Unit,
    onSelectModel: (String) -> Unit,
    onLoadVoices: () -> Unit,
    onSelectVoice: (String) -> Unit,
    onTestVoice: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (providers.isEmpty()) {
            Text(
                text = stringResource(Res.string.settings_tts_cloud_providers_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@Column
        }

        val selectedProvider = providers.firstOrNull { it.instanceId == providerId } ?: providers.first()
        Text(
            text = stringResource(Res.string.settings_tts_cloud_provider),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )
        if (providers.size == 1) {
            Text(
                text = selectedProvider.title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
        } else {
            SettingsDropdown(
                placeholder = stringResource(Res.string.settings_tts_cloud_provider),
                selectedLabel = selectedProvider.title,
                selectedTrailing = "",
                searchPlaceholder = stringResource(Res.string.settings_tts_cloud_search),
                emptyTitle = stringResource(Res.string.settings_tts_cloud_nothing_found),
                emptyHint = { query -> stringResource(Res.string.settings_tts_cloud_search_hint, query) },
                clearSearchLabel = stringResource(Res.string.settings_tts_cloud_clear_search),
                items = providers,
                itemKey = { it.instanceId },
                itemLabel = { it.title },
                selectedKey = selectedProvider.instanceId,
                onSelect = { onSelectProvider(it.instanceId) },
            )
        }

        TextButton(
            onClick = onLoadModels,
            enabled = !isLoadingModels,
            modifier = Modifier.heightIn(min = 48.dp).handCursor(),
        ) {
            Text(
                stringResource(
                    if (isLoadingModels) Res.string.settings_tts_cloud_loading_models else Res.string.settings_tts_cloud_load_models,
                ),
            )
        }
        if (modelsError) {
            CloudStatusText(stringResource(Res.string.settings_tts_cloud_models_error), isError = true)
        } else if (modelsLoaded && models.isEmpty()) {
            CloudStatusText(stringResource(Res.string.settings_tts_cloud_models_empty))
        }
        if (models.isNotEmpty()) {
            Text(
                text = stringResource(Res.string.settings_tts_cloud_model),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
            SettingsDropdown(
                placeholder = stringResource(Res.string.settings_tts_cloud_model),
                selectedLabel = model.takeIf { it.isNotBlank() },
                selectedTrailing = "",
                searchPlaceholder = stringResource(Res.string.settings_tts_cloud_search),
                emptyTitle = stringResource(Res.string.settings_tts_cloud_nothing_found),
                emptyHint = { query -> stringResource(Res.string.settings_tts_cloud_search_hint, query) },
                clearSearchLabel = stringResource(Res.string.settings_tts_cloud_clear_search),
                items = models,
                itemKey = { it },
                itemLabel = { it },
                selectedKey = model,
                onSelect = onSelectModel,
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = onLoadVoices,
                    enabled = !isLoadingVoices && !isLoadingModels,
                    modifier = Modifier.heightIn(min = 48.dp).handCursor(),
                ) {
                    Text(
                        stringResource(
                            if (isLoadingVoices) Res.string.settings_tts_cloud_loading_voices else Res.string.settings_tts_cloud_load_voices,
                        ),
                    )
                }
            }
            if (voicesError) {
                CloudStatusText(stringResource(Res.string.settings_tts_cloud_voices_error), isError = true)
            } else if (voicesLoaded && voices.isEmpty()) {
                CloudStatusText(stringResource(Res.string.settings_tts_cloud_voices_empty))
            }
            if (voices.isNotEmpty()) {
                Text(
                    text = stringResource(Res.string.settings_tts_cloud_voice),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                SettingsDropdown(
                    placeholder = stringResource(Res.string.settings_tts_cloud_voice),
                    selectedLabel = voice.takeIf { it.isNotBlank() },
                    selectedTrailing = "",
                    searchPlaceholder = stringResource(Res.string.settings_tts_cloud_search),
                    emptyTitle = stringResource(Res.string.settings_tts_cloud_nothing_found),
                    emptyHint = { query -> stringResource(Res.string.settings_tts_cloud_search_hint, query) },
                    clearSearchLabel = stringResource(Res.string.settings_tts_cloud_clear_search),
                    items = voices,
                    itemKey = { it },
                    itemLabel = { it },
                    selectedKey = voice,
                    onSelect = onSelectVoice,
                )
            }
            TextButton(
                onClick = onTestVoice,
                enabled = !isTesting && model.isNotBlank() && voice.isNotBlank(),
                modifier = Modifier.heightIn(min = 48.dp).handCursor(),
            ) {
                Text(
                    stringResource(
                        if (isTesting) Res.string.settings_tts_cloud_testing else Res.string.settings_tts_cloud_test,
                    ),
                )
            }
            if (testError) {
                CloudStatusText(stringResource(Res.string.settings_tts_cloud_test_failed), isError = true)
            }
        }

        if (model.isBlank() || voice.isBlank()) {
            CloudStatusText(stringResource(Res.string.settings_tts_cloud_not_configured))
        }
    }
}

@Composable
private fun CloudStatusText(text: String, isError: Boolean = false) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
