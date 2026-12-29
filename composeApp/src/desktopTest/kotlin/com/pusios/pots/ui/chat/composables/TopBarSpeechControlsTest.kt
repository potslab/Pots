package com.pusios.pots.ui.chat.composables

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.pusios.pots.camera.CameraLens
import com.pusios.pots.camera.HandsFreeCameraState
import com.pusios.pots.companion.CompanionStatus
import com.pusios.pots.handsfree.HandsFreeStatus
import com.pusios.pots.ui.chat.ChatActions
import com.pusios.pots.ui.tts.PotsTextToSpeech
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.chat_history_content_description
import pots.composeapp.generated.resources.hands_free_camera_content_description
import pots.composeapp.generated.resources.hands_free_camera_viewfinder_content_description
import pots.composeapp.generated.resources.handsfree_content_description
import pots.composeapp.generated.resources.new_chat_content_description
import pots.composeapp.generated.resources.pots_read_aloud_control_content_description
import pots.composeapp.generated.resources.pots_stop_speech_content_description
import pots.composeapp.generated.resources.sandbox_content_description
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The local voice of the phone on the top bar: a state-carrying read-aloud toggle
 * that shares one slot with the stop shown while the phone speaks. Both are local —
 * a stop never flips the setting and never leaves the local route — and on a narrow
 * phone the bar keeps the chat actions whole instead of squeezing them.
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

    /**
     * Records every callback the toolbar can fire. The companion stop lives in
     * androidMain (CoPhoneTts/CoPhoneDialog) and commonMain has no handle to it, so
     * the invariant "stopping the phone never stops the cube" is asserted here as
     * "the local control calls nothing but the local voice and its own state flag".
     */
    private class Spies {
        val calls = mutableListOf<String>()
        val speakingCalls = mutableListOf<Boolean>()

        fun actions() = ChatActions(
            ask = {},
            toggleSpeechOutput = { calls += "toggleSpeechOutput" },
            retry = {},
            clearHistory = {},
            setIsSpeaking = { speaking, _ ->
                calls += "setIsSpeaking"
                speakingCalls += speaking
            },
            addFile = {},
            removeFile = {},
            startNewChat = { calls += "startNewChat" },
            regenerate = {},
            cancel = {},
            respondBackendApproval = { _, _ -> },
            respondAdbConfirm = { _, _ -> },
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
            setSpeechOutputEnabled = { calls += "setSpeechOutputEnabled" },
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
    }

    private fun labels(): Map<String, String> = runBlocking {
        mapOf(
            "history" to getString(Res.string.chat_history_content_description),
            "newchat" to getString(Res.string.new_chat_content_description),
            "sandbox" to getString(Res.string.sandbox_content_description),
            "toggle" to getString(Res.string.pots_read_aloud_control_content_description),
            "stop" to getString(Res.string.pots_stop_speech_content_description),
            "handsfree" to getString(Res.string.handsfree_content_description),
        )
    }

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
                    actions = spies.actions(),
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

        onNodeWithContentDescription(toggleLabel).assertIsOff().assertHasClickAction().performClick()
        runOnIdle { assertEquals(listOf("toggleSpeechOutput"), spies.calls) }

        runOnIdle { enabled = true }
        onNodeWithContentDescription(toggleLabel).assertIsOn()
        // Turning it off also silences whatever is playing right now, so the local
        // speaking flag is cleared before the setting flips.
        onNodeWithContentDescription(toggleLabel).performClick()
        runOnIdle {
            assertEquals(listOf("toggleSpeechOutput", "setIsSpeaking", "toggleSpeechOutput"), spies.calls)
            assertEquals(listOf(false), spies.speakingCalls)
        }
    }

    @Test
    fun `while speaking the slot stops the local voice and touches nothing else`() = runComposeUiTest {
        val toggleLabel = runBlocking { getString(Res.string.pots_read_aloud_control_content_description) }
        val stopLabel = runBlocking { getString(Res.string.pots_stop_speech_content_description) }
        val voice = RecordingVoice()
        val spies = Spies()
        var speaking by mutableStateOf(false)

        setContent {
            MaterialTheme {
                TopBar(
                    textToSpeech = voice,
                    isSpeechOutputEnabled = true,
                    isSpeaking = speaking,
                    actions = spies.actions(),
                    isChatHistoryEmpty = true,
                    hasSavedConversations = true,
                    onNavigateToSettings = {},
                    isSandboxAvailable = false,
                    isSandboxOpen = false,
                    isShellExecuting = false,
                    onToggleSandbox = {},
                    onShowHistory = {},
                    onToggleCompanion = {},
                )
            }
        }

        // At rest the slot is the toggle.
        onNodeWithContentDescription(toggleLabel).assertExists()
        onNodeWithContentDescription(stopLabel).assertDoesNotExist()

        runOnIdle { speaking = true }
        onNodeWithContentDescription(stopLabel).assertExists().performClick()

        runOnIdle {
            assertEquals(1, voice.stopCalls, "stop must reach the local engine")
            assertEquals(listOf(false), spies.speakingCalls, "the local speaking flag is cleared")
            assertEquals(listOf("setIsSpeaking"), spies.calls, "the stop calls nothing but the local state: no setting flip, no companion route")
        }

        runOnIdle { speaking = false }
        onNodeWithContentDescription(stopLabel).assertDoesNotExist()
        onNodeWithContentDescription(toggleLabel).assertExists().assertIsOn()
    }

    /** The camera is a chat control: it stays on the bar in Idle, not only while Hands-Free runs. */
    @Test
    fun `camera button stays on the bar in the plain chat and in hands-free`() = runComposeUiTest {
        val cameraLabel = runBlocking { getString(Res.string.hands_free_camera_content_description) }
        var handsFree by mutableStateOf(HandsFreeStatus.Idle)
        var toggles = 0

        setContent {
            MaterialTheme {
                TopBar(
                    textToSpeech = null,
                    isSpeechOutputEnabled = false,
                    isSpeaking = false,
                    actions = Spies().actions(),
                    isChatHistoryEmpty = true,
                    hasSavedConversations = false,
                    onNavigateToSettings = {},
                    isSandboxAvailable = false,
                    isSandboxOpen = false,
                    isShellExecuting = false,
                    onToggleSandbox = {},
                    onShowHistory = {},
                    handsFreeStatus = handsFree,
                    onToggleHandsFree = {},
                    cameraState = HandsFreeCameraState(supported = true, enabled = false),
                    onToggleCamera = { toggles++ },
                    onSelectCameraLens = {},
                )
            }
        }

        onNodeWithContentDescription(cameraLabel).assertExists().performClick()
        runOnIdle {
            assertEquals(1, toggles)
            handsFree = HandsFreeStatus.Listening
        }
        onNodeWithContentDescription(cameraLabel).assertExists()
    }

    /** A platform without a camera backend gets no dead button. */
    @Test
    fun `camera button is hidden when the platform has no camera`() = runComposeUiTest {
        val cameraLabel = runBlocking { getString(Res.string.hands_free_camera_content_description) }

        setContent {
            MaterialTheme {
                TopBar(
                    textToSpeech = null,
                    isSpeechOutputEnabled = false,
                    isSpeaking = false,
                    actions = Spies().actions(),
                    isChatHistoryEmpty = true,
                    hasSavedConversations = false,
                    onNavigateToSettings = {},
                    isSandboxAvailable = false,
                    isSandboxOpen = false,
                    isShellExecuting = false,
                    onToggleSandbox = {},
                    onShowHistory = {},
                    handsFreeStatus = HandsFreeStatus.Idle,
                    onToggleHandsFree = {},
                    cameraState = HandsFreeCameraState(supported = false, enabled = false),
                    onToggleCamera = {},
                    onSelectCameraLens = {},
                )
            }
        }

        onNodeWithContentDescription(cameraLabel).assertDoesNotExist()
    }

    /**
     * The viewfinder hangs under the camera button as a Popup layer: turning the camera on must
     * never grow the bar or move the button, and switching it off must take the frame away.
     */
    @Test
    fun `camera viewfinder shows under the button without changing the bar`() = runComposeUiTest {
        val cameraLabel = runBlocking { getString(Res.string.hands_free_camera_content_description) }
        val viewfinderLabel = runBlocking { getString(Res.string.hands_free_camera_viewfinder_content_description) }
        var camera by mutableStateOf(
            HandsFreeCameraState(supported = true, enabled = false, availableLenses = listOf(CameraLens.Back)),
        )

        setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 1f)) {
                MaterialTheme {
                    Box(Modifier.requiredSize(360.dp, 56.dp).testTag("bar-host")) {
                        TopBar(
                            textToSpeech = null,
                            isSpeechOutputEnabled = false,
                            isSpeaking = false,
                            actions = Spies().actions(),
                            isChatHistoryEmpty = true,
                            hasSavedConversations = false,
                            onNavigateToSettings = {},
                            isSandboxAvailable = false,
                            isSandboxOpen = false,
                            isShellExecuting = false,
                            onToggleSandbox = {},
                            onShowHistory = {},
                            cameraState = camera,
                            onToggleCamera = {},
                            onSelectCameraLens = {},
                            cameraPreview = { modifier -> Box(modifier.testTag("fake-camera-preview")) },
                        )
                    }
                }
            }
        }
        waitForIdle()

        onNodeWithContentDescription(viewfinderLabel, useUnmergedTree = true).assertDoesNotExist()
        val barOff = onNodeWithTag("bar-host").fetchSemanticsNode().boundsInRoot
        val buttonOff = onNodeWithContentDescription(cameraLabel).fetchSemanticsNode().boundsInRoot

        runOnIdle { camera = camera.copy(enabled = true) }
        waitForIdle()

        onNodeWithContentDescription(viewfinderLabel, useUnmergedTree = true).assertExists()
        onNodeWithTag("fake-camera-preview", useUnmergedTree = true).assertExists()
        assertEquals(barOff, onNodeWithTag("bar-host").fetchSemanticsNode().boundsInRoot, "the bar keeps its bounds")
        assertEquals(
            buttonOff,
            onNodeWithContentDescription(cameraLabel).fetchSemanticsNode().boundsInRoot,
            "the camera button keeps its place in the bar",
        )

        runOnIdle { camera = camera.copy(enabled = false) }
        waitForIdle()
        onNodeWithContentDescription(viewfinderLabel, useUnmergedTree = true).assertDoesNotExist()
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteractionsProvider.toolsButton() = onNode(
        hasContentDescription("Tools") or hasContentDescription("Инструменты"),
    )

    private fun SemanticsNode.assertWholeBar(label: String, widthPx: Float) {
        val bounds = touchBoundsInRoot
        assertTrue(
            bounds.left >= -0.5f && bounds.right <= widthPx + 0.5f,
            "$label is clipped: $bounds in a ${widthPx}dp bar",
        )
    }

    private fun overlapX(a: Rect, b: Rect): Float = max(0f, min(a.right, b.right) - max(a.left, b.left))

    private fun assertNoOverlap(rects: Map<String, Rect>) {
        val names = rects.keys.toList()
        for (i in names.indices) {
            for (j in i + 1 until names.size) {
                val a = rects[names[i]]!!
                val b = rects[names[j]]!!
                assertEquals(0f, overlapX(a, b), "${names[i]} and ${names[j]} overlap")
            }
        }
    }

    /**
     * The bar with the full Android set: a paired companion, hands-free and the
     * phone talking at the same time. 360 dp is the narrowest common phone width —
     * everything, sandbox included, must keep its whole touch target there.
     */
    @Test
    fun `at 360dp the full toolbar keeps every action whole`() = runComposeUiTest {
        val descs = labels()
        val voice = RecordingVoice()
        val widthDp = 360

        setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 1f)) {
                MaterialTheme {
                    Box(Modifier.requiredSize(widthDp.dp, 56.dp)) {
                        TopBar(
                            textToSpeech = voice,
                            isSpeechOutputEnabled = true,
                            isSpeaking = true,
                            actions = Spies().actions(),
                            isChatHistoryEmpty = false,
                            hasSavedConversations = true,
                            onNavigateToSettings = {},
                            isSandboxAvailable = true,
                            isSandboxOpen = false,
                            isShellExecuting = false,
                            onToggleSandbox = {},
                            onShowHistory = {},
                            handsFreeStatus = HandsFreeStatus.Idle,
                            onToggleHandsFree = {},
                            companionStatus = CompanionStatus.Available,
                            onToggleCompanion = {},
                        )
                    }
                }
            }
        }
        waitForIdle()

        val nodes = mapOf(
            "history" to descs.getValue("history"),
            "newchat" to descs.getValue("newchat"),
            "sandbox" to descs.getValue("sandbox"),
            "stop" to descs.getValue("stop"),
            "handsfree" to descs.getValue("handsfree"),
        )
        val rects = nodes.mapValues { (label, desc) ->
            val node = onNodeWithContentDescription(desc, useUnmergedTree = true).fetchSemanticsNode()
            node.assertWholeBar(label, widthDp.toFloat())
            node.touchBoundsInRoot
        }
        assertNoOverlap(rects)
    }

    /**
     * 320 dp: the narrow phone that 3.23 already had to adapt to. The chat actions
     * keep whole touch targets; the sandbox action moves into the Tools menu instead
     * of being clipped to nothing, and the local voice stays in the bar.
     */
    @Test
    fun `at 320dp the chat actions stay whole and sandbox moves into the tools menu`() = runComposeUiTest {
        val descs = labels()
        val voice = RecordingVoice()
        val spies = Spies()
        val widthDp = 320
        var sandboxToggles = 0

        setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 1f)) {
                MaterialTheme {
                    Box(Modifier.requiredSize(widthDp.dp, 56.dp)) {
                        TopBar(
                            textToSpeech = voice,
                            isSpeechOutputEnabled = true,
                            isSpeaking = true,
                            actions = spies.actions(),
                            isChatHistoryEmpty = false,
                            hasSavedConversations = true,
                            onNavigateToSettings = {},
                            isSandboxAvailable = true,
                            isSandboxOpen = false,
                            isShellExecuting = false,
                            onToggleSandbox = { sandboxToggles += 1 },
                            onShowHistory = {},
                            handsFreeStatus = HandsFreeStatus.Idle,
                            onToggleHandsFree = {},
                            companionStatus = CompanionStatus.Available,
                            onToggleCompanion = {},
                        )
                    }
                }
            }
        }
        waitForIdle()

        // No sandbox button in the bar any more: it would be clipped to nothing.
        onNodeWithContentDescription(descs.getValue("sandbox"), useUnmergedTree = true).assertDoesNotExist()

        val inBar = mapOf(
            "history" to descs.getValue("history"),
            "newchat" to descs.getValue("newchat"),
            "stop" to descs.getValue("stop"),
            "handsfree" to descs.getValue("handsfree"),
        )
        val rects = inBar.mapValues { (label, desc) ->
            val node = onNodeWithContentDescription(desc, useUnmergedTree = true).fetchSemanticsNode()
            node.assertWholeBar(label, widthDp.toFloat())
            node.touchBoundsInRoot
        }
        assertNoOverlap(rects)

        // ...but it is still one tap away, with a working action.
        toolsButton().performClick()
        onNode(hasText("Sandbox") or hasText("Песочница")).assertExists()
        onNode(hasText("Sandbox") or hasText("Песочница")).performClick()
        runOnIdle { assertEquals(1, sandboxToggles, "the menu entry toggles the sandbox") }
    }
}
