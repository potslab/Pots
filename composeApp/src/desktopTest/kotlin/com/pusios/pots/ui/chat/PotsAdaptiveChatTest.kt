package com.pusios.pots.ui.chat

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
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.pusios.pots.data.AgentProfile
import com.pusios.pots.data.Service
import com.pusios.pots.ui.potsik.PotsikStage
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.onboarding_provider_default
import pots.composeapp.generated.resources.pots_platform_dictation
import pots.composeapp.generated.resources.pots_platform_games
import pots.composeapp.generated.resources.pots_platform_handsfree
import pots.composeapp.generated.resources.pots_platform_note
import pots.composeapp.generated.resources.pots_platform_pots
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The onboarding picker at 320, 600 and 1200 dp with font scale 1.0 and 1.5,
 * rendered through the real chat screen:
 *
 *  - the «Default» badge of the PlusVibeAPI card stays on one line (D1);
 *  - the character never covers the composer field or the platform chips (D2);
 *  - the chips keep their 48 dp touch target and scroll when the policy says so.
 */
@OptIn(ExperimentalTestApi::class)
class PotsAdaptiveChatTest {

    private fun text(resource: StringResource): String = runBlocking { getString(resource) }

    private data class Case(val widthDp: Int, val fontScale: Float)

    private val cases = listOf(
        Case(320, 1f),
        Case(600, 1f),
        Case(1200, 1f),
        Case(320, 1.5f),
        Case(600, 1.5f),
        Case(1200, 1.5f),
    )

    private val chipLabels = listOf(
        Res.string.pots_platform_pots,
        Res.string.pots_platform_dictation,
        Res.string.pots_platform_handsfree,
        Res.string.pots_platform_note,
        Res.string.pots_platform_games,
    )

    private fun onboardingState() = OnboardingState(phase = OnboardingPhase.Active, step = 1)

    private fun onboardingUiState() = ChatUiState(
        actions = noopChatActions(),
        history = persistentListOf(),
        agentProfiles = persistentListOf(AgentProfile(id = "default", name = "Потсик")),
        activeAgentProfileId = "default",
        onboarding = onboardingState(),
    )

    @Test
    fun `badge stays on one line and the character keeps off the composer at every size`() = runComposeUiTest {
        var widthDp by mutableStateOf(320)
        var fontScale by mutableStateOf(1f)
        var heightDp by mutableStateOf(640)
        val stage = PotsikStage()
        val state = onboardingUiState()

        setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = 1f, fontScale = fontScale),
                LocalInspectionMode provides true,
            ) {
                MaterialTheme {
                    Box(Modifier.requiredSize(widthDp.dp, heightDp.dp)) {
                        ChatScreenContent(uiState = state, potsikStage = stage)
                    }
                }
            }
        }

        for (case in cases) {
            runOnIdle {
                widthDp = case.widthDp
                heightDp = if (case.widthDp == 320) 640 else 800
                fontScale = case.fontScale
            }
            waitForIdle()
            val where = "${case.widthDp}dp/${case.fontScale}"

            // D1: the badge text is a single line (a wrapped one-letter column is tall and thin).
            val badge = onNodeWithText(text(Res.string.onboarding_provider_default), useUnmergedTree = true)
                .fetchSemanticsNode()
            val badgeHeight = badge.size.height.toFloat()
            val badgeWidth = badge.size.width.toFloat()
            assertTrue(
                badgeHeight <= 24f * case.fontScale + 12f,
                "badge at $where is ${badgeWidth.toInt()}x${badgeHeight.toInt()}px: not a single line",
            )
            assertTrue(
                badgeWidth > badgeHeight,
                "badge at $where is ${badgeWidth.toInt()}x${badgeHeight.toInt()}px: wrapped",
            )

            // D1: the provider name stays readable on one line too.
            val name = onNodeWithText(Service.PlusVibe.displayName, useUnmergedTree = true).fetchSemanticsNode()
            assertTrue(
                name.size.height.toFloat() <= 28f * case.fontScale + 12f,
                "provider name at $where is ${name.size.width}x${name.size.height}px: wrapped",
            )

            // D2: the character's box is fully on screen and out of the composer field.
            val area = stage.area.value
            val origin = stage.areaOrigin.value
            val placement = stage.placement.value
            val characterPx = 132f * placement.scale
            assertTrue(area.width > 0 && area.height > 0, "stage has no area at $where")
            assertTrue(
                placement.scale > 0f,
                "character is hidden at $where",
            )
            val character = Rect(
                left = origin.x + placement.x * area.width - characterPx / 2f,
                top = origin.y + placement.y * area.height - characterPx,
                right = origin.x + placement.x * area.width + characterPx / 2f,
                bottom = origin.y + placement.y * area.height,
            )
            assertTrue(
                character.left >= -0.5f && character.right <= origin.x + area.width + 0.5f,
                "character $character escapes the screen horizontally at $where (area=$area, origin=$origin)",
            )

            val field = onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot
            assertTrue(
                !character.intersects(field),
                "character $character covers the composer field $field at $where",
            )

            // D2: no chip is covered either; each keeps its 48 dp touch target.
            var potsChipBounds = Rect.Zero
            for (label in chipLabels) {
                val nodes = onAllNodesWithText(text(label)).fetchSemanticsNodes()
                assertTrue(nodes.isNotEmpty(), "chip ${text(label)} missing at $where")
                val node = nodes.first()
                if (label == Res.string.pots_platform_pots) potsChipBounds = node.boundsInRoot
                assertTrue(
                    node.size.height >= 48,
                    "chip ${text(label)} at $where is ${node.size}px high, below the 48 dp target",
                )
                assertTrue(
                    node.config.contains(SemanticsActions.OnClick),
                    "chip ${text(label)} at $where is not clickable",
                )
                assertTrue(
                    !character.intersects(node.boundsInRoot),
                    "character $character covers chip ${text(label)} ${node.boundsInRoot} at $where",
                )
            }

            // The platform row scrolls exactly when the layout policy says it must.
            val policy = potsLayoutPolicy(case.widthDp, case.fontScale, imeVisible = false)
            val scrollables = onAllNodes(
                SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange),
            ).fetchSemanticsNodes().filter { it.size.width > 0 && it.size.height > 0 }
            if (policy.platformScrollable) {
                assertTrue(
                    scrollables.any { it.boundsInRoot.contains(potsChipBounds.center) },
                    "expected the chip row to scroll at $where, scrollables=${scrollables.map { it.boundsInRoot }}",
                )
            } else {
                assertTrue(
                    scrollables.none { it.boundsInRoot.contains(potsChipBounds.center) },
                    "expected a static chip row at $where, scrollables=${scrollables.map { it.boundsInRoot }}",
                )
            }

            // The chips are all present and reachable.
            onNodeWithText(text(Res.string.pots_platform_dictation)).assertIsDisplayed()
            assertTrue(
                abs(stage.placement.value.x) <= 1f,
                "placement x out of range at $where: ${stage.placement.value}",
            )
        }
    }
}

private fun Rect.intersects(other: Rect): Boolean = left < other.right && right > other.left && top < other.bottom && bottom > other.top

/** Every action does nothing: the test renders and measures only. */
private fun noopChatActions() = ChatActions(
    ask = {},
    toggleSpeechOutput = {},
    retry = {},
    clearHistory = {},
    setIsSpeaking = { _, _ -> },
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
    onboardingSelectModel = { _ -> },
    onboardingSkip = {},
    onboardingResume = {},
    onboardingChooseLocal = {},
    onboardingDismiss = {},
)
