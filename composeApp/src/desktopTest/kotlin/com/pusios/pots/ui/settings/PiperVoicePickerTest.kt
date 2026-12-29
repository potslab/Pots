package com.pusios.pots.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.pusios.pots.speech.piper.PiperVoiceDownloadState
import com.pusios.pots.speech.piper.PiperVoiceError
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.settings_tts_piper_cancel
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
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The Piper voice list in Settings → Speech output, driven purely by a fake
 * state: no network, no Piper runtime, no Android context.
 */
@OptIn(ExperimentalTestApi::class)
class PiperVoicePickerTest {

    private fun text(resource: StringResource, vararg args: Any): String = runBlocking { getString(resource, *args) }

    private val irina = PiperVoiceOption("ru_RU-irina-medium", "Ирина", "Irina", 60, bundled = true, installed = true)
    private val denis = PiperVoiceOption("ru_RU-denis-medium", "Денис", "Denis", 60, bundled = false, installed = true)
    private val dmitri = PiperVoiceOption("ru_RU-dmitri-medium", "Дмитрий", "Dmitri", 60, bundled = false, installed = false)
    private val natasha = PiperVoiceOption("ru_RU-natasha-medium", "Наташа", "Natasha", 60, bundled = false, installed = false)
    private val ruslan = PiperVoiceOption("ru_RU-ruslan-medium", "Руслан", "Ruslan", 60, bundled = false, installed = false)
    private val options = listOf(irina, denis, dmitri, natasha, ruslan)

    @Test
    fun `lists all five voices with their install status`() = runComposeUiTest {
        val bundled = text(Res.string.settings_tts_piper_status_bundled)
        val downloaded = text(Res.string.settings_tts_piper_status_downloaded)
        val notDownloaded = text(Res.string.settings_tts_piper_status_not_downloaded, 60)
        val download = text(Res.string.settings_tts_piper_download)
        val delete = text(Res.string.settings_tts_piper_delete)

        setContent {
            MaterialTheme {
                PiperVoicePicker(
                    selectedVoiceId = irina.id,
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

        for (name in listOf("Irina", "Denis", "Dmitri", "Natasha", "Ruslan")) {
            onNodeWithText(name).assertExists()
        }
        onAllNodesWithText(bundled).assertCountEquals(1)
        onAllNodesWithText(downloaded).assertCountEquals(1)
        onAllNodesWithText(notDownloaded).assertCountEquals(3)
        // Download buttons only on the three voices that are not installed.
        onAllNodesWithText(download).assertCountEquals(3)
        // Delete exists only for the downloaded denis — not for the bundled irina.
        onAllNodesWithText(delete).assertCountEquals(1)
        onNodeWithTag("piper-voice-${irina.id}").assertIsSelected()
        onNodeWithTag("piper-voice-${denis.id}").assertIsNotSelected()
    }

    @Test
    fun `an installed voice can be picked, a missing one cannot`() = runComposeUiTest {
        val selected = mutableListOf<String>()

        setContent {
            MaterialTheme {
                PiperVoicePicker(
                    selectedVoiceId = irina.id,
                    options = options,
                    download = null,
                    isTesting = false,
                    onChangeVoice = { selected += it },
                    onDownloadVoice = {},
                    onCancelDownload = {},
                    onDeleteVoice = {},
                    onTestVoice = {},
                )
            }
        }

        onNodeWithText("Denis").performClick()
        onNodeWithText("Ruslan").performClick()
        onNodeWithTag("piper-voice-${ruslan.id}").assertIsNotEnabled()

        assertEquals(listOf(denis.id), selected)
    }

    @Test
    fun `deleting a downloaded voice calls back and deleting the active one switches to irina`() = runComposeUiTest {
        val deleted = mutableListOf<String>()

        setContent {
            MaterialTheme {
                PiperVoicePicker(
                    selectedVoiceId = denis.id,
                    options = options,
                    download = null,
                    isTesting = false,
                    onChangeVoice = {},
                    onDownloadVoice = {},
                    onCancelDownload = {},
                    onDeleteVoice = { deleted += it },
                    onTestVoice = {},
                )
            }
        }

        onNodeWithText(text(Res.string.settings_tts_piper_delete)).performClick()

        assertEquals(listOf(denis.id), deleted)
        assertEquals(irina.id, piperSelectionAfterDelete(denis.id, denis.id))
        assertEquals(denis.id, piperSelectionAfterDelete(denis.id, ruslan.id))
        assertEquals(irina.id, piperSelectionAfterDelete("", ""))
    }

    @Test
    fun `a download in flight shows progress and a cancel button instead of download`() = runComposeUiTest {
        var cancelled = 0
        val downloads = mutableListOf<String>()

        setContent {
            MaterialTheme {
                PiperVoicePicker(
                    selectedVoiceId = irina.id,
                    options = options,
                    download = PiperVoiceDownloadState(dmitri.id, progress = 42),
                    isTesting = false,
                    onChangeVoice = {},
                    onDownloadVoice = { downloads += it },
                    onCancelDownload = { cancelled++ },
                    onDeleteVoice = {},
                    onTestVoice = {},
                )
            }
        }

        onNodeWithText(text(Res.string.settings_tts_piper_downloading, 42)).assertExists()
        onNodeWithText(text(Res.string.settings_tts_piper_cancel)).assertExists().performClick()
        onNodeWithText("Dmitri").performClick()

        assertEquals(1, cancelled)
        assertEquals(emptyList(), downloads)
        // The voice being downloaded is not selectable yet: two installed remain.
        onAllNodesWithText(text(Res.string.settings_tts_piper_download)).assertCountEquals(2)
    }

    @Test
    fun `a failed download shows the reason and a retry button`() = runComposeUiTest {
        val downloads = mutableListOf<String>()
        val retry = text(Res.string.settings_tts_piper_retry)

        setContent {
            MaterialTheme {
                PiperVoicePicker(
                    selectedVoiceId = irina.id,
                    options = options,
                    download = PiperVoiceDownloadState(natasha.id, progress = -1, error = PiperVoiceError.Network),
                    isTesting = false,
                    onChangeVoice = {},
                    onDownloadVoice = { downloads += it },
                    onCancelDownload = {},
                    onDeleteVoice = {},
                    onTestVoice = {},
                )
            }
        }

        onNodeWithText(text(Res.string.settings_tts_piper_error_network)).assertExists()
        onAllNodesWithText(retry).assertCountEquals(1)
        onNodeWithText(retry).performClick()

        assertEquals(listOf(natasha.id), downloads)
    }

    @Test
    fun `out of space has its own message`() = runComposeUiTest {
        setContent {
            MaterialTheme {
                PiperVoicePicker(
                    selectedVoiceId = irina.id,
                    options = options,
                    download = PiperVoiceDownloadState(natasha.id, progress = -1, error = PiperVoiceError.NoSpace),
                    isTesting = false,
                    onChangeVoice = {},
                    onDownloadVoice = {},
                    onCancelDownload = {},
                    onDeleteVoice = {},
                    onTestVoice = {},
                )
            }
        }

        onNodeWithText(text(Res.string.settings_tts_piper_error_no_space)).assertExists()
    }

    @Test
    fun `a corrupted download has its own message instead of the network one`() = runComposeUiTest {
        setContent {
            MaterialTheme {
                PiperVoicePicker(
                    selectedVoiceId = irina.id,
                    options = options,
                    download = PiperVoiceDownloadState(natasha.id, progress = -1, error = PiperVoiceError.Checksum),
                    isTesting = false,
                    onChangeVoice = {},
                    onDownloadVoice = {},
                    onCancelDownload = {},
                    onDeleteVoice = {},
                    onTestVoice = {},
                )
            }
        }

        onNodeWithText(text(Res.string.settings_tts_piper_error_checksum)).assertExists()
        onAllNodesWithText(text(Res.string.settings_tts_piper_error_network)).assertCountEquals(0)
    }

    @Test
    fun `clicking download asks for that exact voice`() = runComposeUiTest {
        val downloads = mutableListOf<String>()

        setContent {
            MaterialTheme {
                PiperVoicePicker(
                    selectedVoiceId = irina.id,
                    options = options,
                    download = null,
                    isTesting = false,
                    onChangeVoice = {},
                    onDownloadVoice = { downloads += it },
                    onCancelDownload = {},
                    onDeleteVoice = {},
                    onTestVoice = {},
                )
            }
        }

        // Buttons follow option order: dmitri, natasha, ruslan.
        onAllNodesWithText(text(Res.string.settings_tts_piper_download))[0].performClick()
        onAllNodesWithText(text(Res.string.settings_tts_piper_download))[2].performClick()

        assertEquals(listOf(dmitri.id, ruslan.id), downloads)
    }

    @Test
    fun `the test button tests the active installed voice and reports speaking`() = runComposeUiTest {
        var tested = 0

        setContent {
            MaterialTheme {
                PiperVoicePicker(
                    selectedVoiceId = denis.id,
                    options = options,
                    download = null,
                    isTesting = false,
                    onChangeVoice = {},
                    onDownloadVoice = {},
                    onCancelDownload = {},
                    onDeleteVoice = {},
                    onTestVoice = { tested++ },
                )
            }
        }

        onAllNodesWithText(text(Res.string.settings_tts_piper_test)).assertCountEquals(1)
        onNodeWithText(text(Res.string.settings_tts_piper_test)).assertIsEnabled().performClick()
        assertEquals(1, tested)
    }

    @Test
    fun `while speaking the test button says so and is disabled`() = runComposeUiTest {
        setContent {
            MaterialTheme {
                PiperVoicePicker(
                    selectedVoiceId = denis.id,
                    options = options,
                    download = null,
                    isTesting = true,
                    onChangeVoice = {},
                    onDownloadVoice = {},
                    onCancelDownload = {},
                    onDeleteVoice = {},
                    onTestVoice = {},
                )
            }
        }

        onNodeWithText(text(Res.string.settings_tts_piper_testing)).assertExists().assertIsNotEnabled()
        onAllNodesWithText(text(Res.string.settings_tts_piper_test)).assertCountEquals(0)
    }

    @Test
    fun `a selected voice that is not installed falls back to irina with a notice`() = runComposeUiTest {
        setContent {
            MaterialTheme {
                PiperVoicePicker(
                    selectedVoiceId = natasha.id,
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

        onNodeWithText(text(Res.string.settings_tts_piper_fallback_notice)).assertExists()
        // The test button tests what actually speaks: the built-in irina.
        onAllNodesWithText(text(Res.string.settings_tts_piper_test)).assertCountEquals(1)
        onNodeWithTag("piper-voice-${irina.id}").assertIsSelected()
    }
}
