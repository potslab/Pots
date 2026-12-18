package com.pusios.pots.ui.chat.composables

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.runComposeUiTest
import com.pusios.pots.ui.potsik.LocalPotsikStage
import com.pusios.pots.ui.potsik.PotsikStage
import com.pusios.pots.ui.tts.PotsTextToSpeech
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.bot_message_speech_content_description
import kotlin.test.Test

/**
 * The phone's speech button inside an answer row follows the row's origin: a reply
 * the companion voiced has no local playback to start or stop, so the button is
 * hidden there rather than competing with the cube.
 */
@OptIn(ExperimentalTestApi::class)
class BotMessageSpeechControlTest {

    private class SilentVoice : PotsTextToSpeech {
        override val isAvailable: Boolean = true
        override suspend fun say(text: String, flush: Boolean, interrupt: Boolean) = Unit
        override fun stop() = Unit
        override fun close() = Unit
    }

    private val speechLabel: String = runBlocking { getString(Res.string.bot_message_speech_content_description) }

    @Test
    fun `a local answer row offers the phone speech button`() = runComposeUiTest {
        setContent {
            CompositionLocalProvider(LocalPotsikStage provides PotsikStage()) {
                MaterialTheme {
                    BotMessage(
                        message = "Ответ",
                        textToSpeech = SilentVoice(),
                        isSpeaking = false,
                        setIsSpeaking = {},
                        showLocalSpeech = true,
                    )
                }
            }
        }

        onNodeWithContentDescription(speechLabel, useUnmergedTree = true).assertExists()
    }

    @Test
    fun `a companion answer row offers no phone speech button`() = runComposeUiTest {
        setContent {
            CompositionLocalProvider(LocalPotsikStage provides PotsikStage()) {
                MaterialTheme {
                    BotMessage(
                        message = "Ответ куба",
                        textToSpeech = SilentVoice(),
                        isSpeaking = false,
                        setIsSpeaking = {},
                        showLocalSpeech = false,
                    )
                }
            }
        }

        onNodeWithContentDescription(speechLabel, useUnmergedTree = true).assertDoesNotExist()
    }
}
