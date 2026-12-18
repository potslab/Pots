package com.pusios.pots.ui.chat.composables

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.pusios.pots.ui.chat.ChatActions
import com.pusios.pots.ui.tts.PotsTextToSpeech
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.pots_read_aloud_control_content_description
import pots.composeapp.generated.resources.pots_stop_speech_content_description
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The local voice of the phone on the top bar: a state-carrying read-aloud
 * toggle that is visible without opening the tools menu, and a stop control
 * that appears only while the phone is actually speaking. Both are local: a
 * stop never flips the setting and never reaches the companion, whose speech
 * lives on another route.
 */
@OptIn(ExperimentalTestApi::class)
class TopBarSpeechControlsTest {

    private class RecordingVoice : PotsTextToSpeech {
        var stopCalls = 0
        val spoken = mutableListOf<String>()
        override val isAvailable: Boolean = true
        override suspend fun say(text: String, flush: Boolean, interrupt: Boolean) {
            spoken += text
        }

        override fun stop() {
            stopCalls += 1
        }

        override fun close() = Unit
    }

    private class Spies {
        var toggleCalls = 0
        var companionToggleCalls = 0
        val speakingCalls = mutableListOf<Boolean>()
    }

    private fun actions(spies: Spies) = ChatActions(
        ask = {},
        toggleSpeechOutput = { spies.toggleCalls += 1 },
        retry = {},
        clearHistory = {},
        setIsSpeaking = { speaking, _ -> spies.speakingCalls += speaking },
        addFile = {},
        removeFile = {},
        startNewChat = {},
        regenerate = {},
        cancel = {},
        respondBackendApproval = { _, _ -> },
        selectService = {},
        activateAgentProfile = {},
        loadConversation = {},
        deleteConversation = {},
        clearUnreadHeartbeat = {},
        clearSnackbar = {},
        undoDeleteConversation = {},
        submitUiCallback = { _, _ -> },
        resubmit = { _, _, _ -> },
        enterInteractiveMode = {},
        exitInteractiveMode = {},
        goBackInteractiveMode = {},
        sendSmsDraft = {},
        discardSmsDraft = {},
        consumeComposerPrefill = {},
        consumeStartHandsFree = {},
        setPotsikLook = {},
        setSpeechOutputEnabled = {},
        newMiniAppSession = {},
        saveMiniApp = { _, _, _, _ -> },
        editMiniApp = {},
        runMiniAppAutomation = { _, _ -> },
        runMiniAppPrompt = { _, _ -> },
        onboardingAddKey = { _, _ -> },
        onboardingClearKeyState = {},
        onboardingConfirmKey = {},
        onboardingGoToStep = { _, _ -> },
        onboardingSelectModel = {},
        onboardingSkip = {},
        onboardingResume = {},
        onboardingChooseLocal = {},
        onboardingDismiss = {},
    )

    @Test
    fun `the read-aloud toggle sits on the toolbar and carries its on-off state`() = runComposeUiTest {
        val toggleLabel = runBlocking { getString(Res.string.pots_read_aloud_control_content_description) }
        val voice = RecordingVoice()
        val spies = Spies()
        var enabled by mutableStateOf(false)

        setContent {
            MaterialTheme {
                TopBar(
                    textToSpeech = voice,
                    isSpeechOutputEnabled = enabled,
                    isSpeaking = false,
                    actions = actions(spies),
                    isChatHistoryEmpty = true,
                    hasSavedConversations = true,
                    onNavigateToSettings = {},
                    isSandboxAvailable = false,
                    isSandboxOpen = false,
                    isShellExecuting = false,
                    onToggleSandbox = {},
                    onShowHistory = {},
                )
            }
        }

        // Visible without opening the tools menu.
        onNodeWithContentDescription(toggleLabel).assertIsOff().performClick()
        runOnIdle { assertEquals(1, spies.toggleCalls) }

        runOnIdle { enabled = true }
        onNodeWithContentDescription(toggleLabel).assertIsOn()
        onNodeWithContentDescription(toggleLabel).performClick()
        runOnIdle { assertEquals(2, spies.toggleCalls) }
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteractionsProvider.toolsButton() = onNode(
        hasContentDescription("Tools") or hasContentDescription("Инструменты"),
    )

    @Test
    fun `stop appears only while the phone speaks and stops only the local voice`() = runComposeUiTest {
        val stopLabel = runBlocking { getString(Res.string.pots_stop_speech_content_description) }
        val voice = RecordingVoice()
        val spies = Spies()
        var speaking by mutableStateOf(false)
        var enabled by mutableStateOf(true)

        setContent {
            MaterialTheme {
                TopBar(
                    textToSpeech = voice,
                    isSpeechOutputEnabled = enabled,
                    isSpeaking = speaking,
                    actions = actions(spies),
                    isChatHistoryEmpty = true,
                    hasSavedConversations = true,
                    onNavigateToSettings = {},
                    isSandboxAvailable = false,
                    isSandboxOpen = false,
                    isShellExecuting = false,
                    onToggleSandbox = {},
                    onShowHistory = {},
                    onToggleCompanion = { spies.companionToggleCalls += 1 },
                )
            }
        }

        onNodeWithContentDescription(stopLabel).assertDoesNotExist()

        runOnIdle { speaking = true }
        onNodeWithContentDescription(stopLabel).assertExists().performClick()

        runOnIdle {
            assertEquals(1, voice.stopCalls, "stop must reach the local engine")
            assertEquals(listOf(false), spies.speakingCalls, "the local speaking flag is cleared")
            assertEquals(0, spies.toggleCalls, "stopping is not a setting change")
            assertEquals(0, spies.companionToggleCalls, "the companion route stays untouched")
        }

        runOnIdle { speaking = false }
        onNodeWithContentDescription(stopLabel).assertDoesNotExist()
        // The rest of the toolbar is still there and reachable.
        toolsButton().assertExists()
    }

    @Test
    fun `the speech controls do not overlap the other toolbar actions on a phone width`() = runComposeUiTest {
        val toggleLabel = runBlocking { getString(Res.string.pots_read_aloud_control_content_description) }
        val stopLabel = runBlocking { getString(Res.string.pots_stop_speech_content_description) }
        val voice = RecordingVoice()

        setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 1f)) {
                MaterialTheme {
                    Box(Modifier.requiredSize(404.dp, 56.dp)) {
                        TopBar(
                            textToSpeech = voice,
                            isSpeechOutputEnabled = true,
                            isSpeaking = true,
                            actions = actions(Spies()),
                            isChatHistoryEmpty = false,
                            hasSavedConversations = true,
                            onNavigateToSettings = {},
                            isSandboxAvailable = true,
                            isSandboxOpen = false,
                            isShellExecuting = false,
                            onToggleSandbox = {},
                            onShowHistory = {},
                        )
                    }
                }
            }
        }

        val toggle = onNodeWithContentDescription(toggleLabel).fetchSemanticsNode().boundsInRoot
        val stop = onNodeWithContentDescription(stopLabel).fetchSemanticsNode().boundsInRoot
        val tools = toolsButton().fetchSemanticsNode().boundsInRoot

        fun overlapX(a: androidx.compose.ui.geometry.Rect, b: androidx.compose.ui.geometry.Rect): Float = max(0f, min(a.right, b.right) - max(a.left, b.left))

        assertEquals(0f, overlapX(toggle, stop), "read-aloud and stop overlap")
        assertEquals(0f, overlapX(toggle, tools), "read-aloud and the tools button overlap")
        assertEquals(0f, overlapX(stop, tools), "stop and the tools button overlap")
        assertTrue(toggle.width > 0f && stop.width > 0f, "controls must have a real touch target")
    }
}
