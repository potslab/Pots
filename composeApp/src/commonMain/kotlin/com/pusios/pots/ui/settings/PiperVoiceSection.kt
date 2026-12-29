package com.pusios.pots.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.pusios.pots.LocalAppLanguageCode
import com.pusios.pots.speech.piper.PiperVoiceCatalog
import com.pusios.pots.speech.piper.PiperVoiceDownloadState
import com.pusios.pots.speech.piper.PiperVoiceError
import com.pusios.pots.ui.potsOptionCardColors
import com.pusios.pots.ui.potsOptionSecondaryContentColor
import com.pusios.pots.ui.tts.DEFAULT_PIPER_VOICE_ID
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.settings_tts_piper_cancel
import pots.composeapp.generated.resources.settings_tts_piper_connecting
import pots.composeapp.generated.resources.settings_tts_piper_delete
import pots.composeapp.generated.resources.settings_tts_piper_download
import pots.composeapp.generated.resources.settings_tts_piper_downloading
import pots.composeapp.generated.resources.settings_tts_piper_error_checksum
import pots.composeapp.generated.resources.settings_tts_piper_error_network
import pots.composeapp.generated.resources.settings_tts_piper_error_no_space
import pots.composeapp.generated.resources.settings_tts_piper_fallback_notice
import pots.composeapp.generated.resources.settings_tts_piper_retry
import pots.composeapp.generated.resources.settings_tts_piper_status_bundled
import pots.composeapp.generated.resources.settings_tts_piper_status_downloaded
import pots.composeapp.generated.resources.settings_tts_piper_status_not_downloaded
import pots.composeapp.generated.resources.settings_tts_piper_test
import pots.composeapp.generated.resources.settings_tts_piper_testing
import pots.composeapp.generated.resources.settings_tts_piper_voice

/** One Russian Piper voice as the settings card shows it. */
data class PiperVoiceOption(
    val id: String,
    val nameRu: String,
    val nameEn: String,
    /** Approximate download size, MiB. */
    val sizeMb: Int,
    /** Ships inside the app; never downloaded or deleted. */
    val bundled: Boolean,
    val installed: Boolean,
)

/**
 * The selection after a downloaded voice is removed: deleting the active voice
 * must never leave the app pointing at files that are gone, so it falls back
 * to the built-in irina.
 */
fun piperSelectionAfterDelete(selectedVoiceId: String, deletedVoiceId: String): String = when {
    selectedVoiceId == deletedVoiceId -> DEFAULT_PIPER_VOICE_ID
    selectedVoiceId.isEmpty() -> DEFAULT_PIPER_VOICE_ID
    else -> selectedVoiceId
}

/**
 * The Piper section of Settings → Speech output: every Russian voice with its
 * size, install status and the actions that belong to that status.
 *
 * A voice is selectable only once it is installed (bundled or fully
 * downloaded); the voice being downloaded is not selectable until its files
 * are verified. The test button belongs to the voice that will actually speak:
 * when the chosen voice is missing, that is the built-in irina, and the card
 * says so.
 */
@Composable
fun PiperVoicePicker(
    selectedVoiceId: String,
    options: List<PiperVoiceOption>,
    download: PiperVoiceDownloadState?,
    isTesting: Boolean,
    onChangeVoice: (String) -> Unit,
    onDownloadVoice: (String) -> Unit,
    onCancelDownload: () -> Unit,
    onDeleteVoice: (String) -> Unit,
    onTestVoice: () -> Unit,
) {
    val effectiveId = remember(selectedVoiceId, options) {
        PiperVoiceCatalog.effectiveVoiceId(selectedVoiceId) { id ->
            options.any { it.id == id && it.installed }
        }
    }
    val selectedOption = options.firstOrNull { it.id == selectedVoiceId }
    val showFallbackNotice = effectiveId != null && selectedOption != null && !selectedOption.installed

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(Res.string.settings_tts_piper_voice),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )
        if (showFallbackNotice) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.WarningAmber,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(Res.string.settings_tts_piper_fallback_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        options.forEach { option ->
            val isSelected = option.id == effectiveId
            val isDownloadingThis = download != null && download.voiceId == option.id && download.error == null
            val failedThis = download != null && download.voiceId == option.id && download.error != null
            val canSelect = option.installed && !isDownloadingThis
            Card(
                onClick = { if (canSelect) onChangeVoice(option.id) },
                enabled = canSelect,
                colors = potsOptionCardColors(isSelected),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("piper-voice-${option.id}")
                    .semantics { selected = isSelected },
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = isSelected,
                            onClick = null,
                            enabled = canSelect,
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (LocalAppLanguageCode.current == "ru") option.nameRu else option.nameEn,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            val error = download?.error
                            val statusLine = when {
                                failedThis && error == PiperVoiceError.NoSpace -> stringResource(Res.string.settings_tts_piper_error_no_space)

                                failedThis && error == PiperVoiceError.Checksum -> stringResource(Res.string.settings_tts_piper_error_checksum)

                                failedThis -> stringResource(Res.string.settings_tts_piper_error_network)

                                isDownloadingThis && download != null && download.progress in 0..100 ->
                                    stringResource(Res.string.settings_tts_piper_downloading, download.progress)

                                isDownloadingThis -> stringResource(Res.string.settings_tts_piper_connecting)

                                option.bundled -> stringResource(Res.string.settings_tts_piper_status_bundled)

                                option.installed -> stringResource(Res.string.settings_tts_piper_status_downloaded)

                                else -> stringResource(Res.string.settings_tts_piper_status_not_downloaded, option.sizeMb)
                            }
                            Text(
                                text = statusLine,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (failedThis) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    potsOptionSecondaryContentColor(isSelected)
                                },
                            )
                        }
                    }
                    if (isDownloadingThis && download != null && download.progress in 0..100) {
                        LinearProgressIndicator(
                            progress = { download.progress / 100f },
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).height(6.dp),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        when {
                            isDownloadingThis -> Button(
                                onClick = onCancelDownload,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(Res.string.settings_tts_piper_cancel))
                            }

                            failedThis -> Button(
                                onClick = { onDownloadVoice(option.id) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(Res.string.settings_tts_piper_retry))
                            }

                            !option.installed -> Button(
                                onClick = { onDownloadVoice(option.id) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(Res.string.settings_tts_piper_download))
                            }

                            option.id == effectiveId -> Button(
                                onClick = onTestVoice,
                                enabled = !isTesting,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(
                                    stringResource(
                                        if (isTesting) Res.string.settings_tts_piper_testing else Res.string.settings_tts_piper_test,
                                    ),
                                )
                            }

                            else -> Unit
                        }
                        if (option.installed && !option.bundled && !isDownloadingThis) {
                            TextButton(
                                onClick = { onDeleteVoice(option.id) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(Res.string.settings_tts_piper_delete))
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * The live Piper card: polls the on-disk voice state (like the STT model card)
 * so a download started by a tap keeps moving without a view-model round trip.
 */
@Composable
fun PiperVoiceSection(
    selectedVoiceId: String,
    isTestingPiperVoice: Boolean,
    onChangeVoice: (String) -> Unit,
    onTestVoice: () -> Unit,
) {
    var refreshTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(700)
            refreshTick++
        }
    }
    val options = remember(refreshTick) { piperVoiceOptions() }
    if (options.isEmpty()) return
    val download = remember(refreshTick) { piperVoiceDownloadState() }
    PiperVoicePicker(
        selectedVoiceId = selectedVoiceId,
        options = options,
        download = download,
        isTesting = isTestingPiperVoice,
        onChangeVoice = onChangeVoice,
        onDownloadVoice = { id -> downloadPiperVoice(id) },
        onCancelDownload = { cancelPiperVoiceDownload() },
        onDeleteVoice = { id ->
            val next = piperSelectionAfterDelete(selectedVoiceId, id)
            if (next != selectedVoiceId) onChangeVoice(next)
            deletePiperVoice(id)
        },
        onTestVoice = onTestVoice,
    )
}

/** All Russian Piper voices with their on-disk state; empty off Android. */
expect fun piperVoiceOptions(): List<PiperVoiceOption>

/** The running or failed voice download, or null when idle. */
expect fun piperVoiceDownloadState(): PiperVoiceDownloadState?

/** Starts downloading a voice on a background thread; only an explicit tap calls this. */
expect fun downloadPiperVoice(voiceId: String)

/** Stops the running download and removes its partial files. */
expect fun cancelPiperVoiceDownload()

/** Removes a downloaded voice from disk (bundled voices are refused). */
expect fun deletePiperVoice(voiceId: String)
