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
import pots.composeapp.generated.resources.onboarding_button_next
import pots.composeapp.generated.resources.onboarding_provider_default
import pots.composeapp.generated.resources.pots_platform_dictation
import pots.composeapp.generated.resources.pots_platform_games
import pots.composeapp.generated.resources.pots_platform_handsfree
import pots.composeapp.generated.resources.pots_platform_note
import pots.composeapp.generated.resources.pots_platform_pots
import java.util.Locale
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The onboarding picker at 320, 600 and 1200 dp with font scale 1.0 and 1.5,
 * plus the PIXEL_9A phone the default screenshots are taken on (404 x 906 dp,
 * font 1.0), rendered through the real chat screen:
 *
 *  - the «Default» badge of the PlusVibeAPI card stays on one line (D1);
 *  - Потсик's box covers no control at all: not the composer field, not the
 *    platform chips, not «Далее», not a provider card, not its referral link
 *    and not a radio button (D2) — and he is still on the screen;
 *  - the chips keep their 48 dp touch target and scroll when the policy says so.
 */
@OptIn(ExperimentalTestApi::class)
class PotsAdaptiveChatTest {

    private fun text(resource: StringResource): String = runBlocking { getString(resource) }

    private data class Case(val widthDp: Int, val heightDp: Int, val fontScale: Float) {
        val label: String get() = "${widthDp}x${heightDp}dp/$fontScale"
    }

    private val cases = listOf(
        Case(320, 640, 1f),
        Case(600, 800, 1f),
        Case(1200, 720, 1f),
        Case(320, 640, 1.5f),
        Case(600, 800, 1.5f),
        Case(1200, 720, 1.5f),
        // PIXEL_9A: the phone the project's default screenshots are taken on.
        // «Далее» is on screen here, so it is the case a character parked on the
        // card would cover the primary action in.
        Case(404, 906, 1f),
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
    fun `badge stays on one line and the character covers no control at every size`() = runComposeUiTest {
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
                heightDp = case.heightDp
                fontScale = case.fontScale
            }
            waitForIdle()
            val where = case.label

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

            // D2: the character is on the screen, whole and drawn at a real size.
            val character = characterBox(stage, where)
            assertTrue(
                stage.placement.value.scale > 0f,
                "character is hidden at $where",
            )
            assertTrue(character.width > 40f, "character at $where is only ${character.width}px wide")
            assertTrue(
                character.left >= -0.5f && character.right <= widthDp + 0.5f,
                "character $character escapes the screen horizontally at $where",
            )
            assertTrue(
                character.top >= -0.5f && character.bottom <= heightDp + 0.5f,
                "character $character escapes the screen vertically at $where",
            )

            // D2: no control on the screen is under the character's box. The box
            // is what the overlay's pointerInput grabs, so anything it covers
            // stops answering taps — this is the machine check for the
            // regression where he sat on «Далее» and the provider cards.
            val controls = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick))
                .fetchSemanticsNodes()
                .filter { it.size.width > 0 && it.size.height > 0 }
            assertTrue(controls.size >= 8, "only ${controls.size} controls found at $where")
            for (control in controls) {
                // boundsInRoot is what is on screen: the wizard card clips its
                // scrolled content, so a control half under the fold reports
                // only the visible part.
                val bounds = control.boundsInRoot
                assertTrue(
                    !character.intersects(bounds),
                    "character $character covers ${control.describe()} $bounds at $where",
                )
            }

            // The composer field is not a clickable node — check it by itself.
            val field = onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot
            assertTrue(
                !character.intersects(field),
                "character $character covers the composer field $field at $where",
            )

            // D2: the default phone keeps its primary action, whole and clear.
            if (case.widthDp == 404) {
                val next = onNodeWithText(text(Res.string.onboarding_button_next)).fetchSemanticsNode()
                assertTrue(
                    next.size.height >= 20,
                    "«Далее» at $where is ${next.size}px: it is cut off by the character's strip",
                )
                assertTrue(
                    next.boundsInRoot.top >= 0 && next.boundsInRoot.bottom <= heightDp,
                    "«Далее» at $where is ${next.boundsInRoot}: off the screen",
                )
            }

            // The chips keep their 48 dp touch target, are reachable and scroll
            // exactly when the layout policy says they must.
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

    /**
     * The Russian badge is a longer, lower-case phrase than «Default», and the
     * card has to keep it on one line as well (the string lives in
     * `values-ru/strings.xml`).
     */
    @Test
    fun `the Russian badge stays on one line at 320dp and font 1_5`() = runComposeUiTest {
        val original = Locale.getDefault()
        val stage = PotsikStage()
        try {
            Locale.setDefault(Locale("ru", "RU"))
            val russian = text(Res.string.onboarding_provider_default)
            assertEquals("по умолчанию", russian, "the Russian resource did not load")

            setContent {
                CompositionLocalProvider(
                    LocalDensity provides Density(density = 1f, fontScale = 1.5f),
                    LocalInspectionMode provides true,
                ) {
                    MaterialTheme {
                        Box(Modifier.requiredSize(320.dp, 640.dp)) {
                            ChatScreenContent(uiState = onboardingUiState(), potsikStage = stage)
                        }
                    }
                }
            }
            waitForIdle()

            val badge = onNodeWithText(russian, useUnmergedTree = true).fetchSemanticsNode()
            assertTrue(
                badge.size.height <= 24f * 1.5f + 12f,
                "the Russian badge is ${badge.size}: not a single line",
            )
            assertTrue(badge.size.width > badge.size.height, "the Russian badge is ${badge.size}: wrapped")
            val character = characterBox(stage, "320dp/1.5 ru")
            val next = onAllNodesWithText(russian).fetchSemanticsNodes()
            assertTrue(next.isNotEmpty())
            assertTrue(
                character.left >= -0.5f && character.right <= 320.5f,
                "the character escapes the screen with the Russian badge: $character",
            )
        } finally {
            Locale.setDefault(original)
        }
    }

    /**
     * The character's touch box, in the root coordinates the semantics bounds
     * use: where he is placed, how big he is drawn, and where the overlay's box
     * starts.
     */
    private fun characterBox(stage: PotsikStage, where: String): Rect {
        val area = stage.area.value
        val origin = stage.areaOrigin.value
        val placement = stage.placement.value
        assertTrue(area.width > 0 && area.height > 0, "stage has no area at $where")
        val sizePx = 132f * placement.scale
        return Rect(
            left = origin.x + placement.x * area.width - sizePx / 2f,
            top = origin.y + placement.y * area.height - sizePx,
            right = origin.x + placement.x * area.width + sizePx / 2f,
            bottom = origin.y + placement.y * area.height,
        )
    }
}

private fun Rect.intersects(other: Rect): Boolean = left < other.right && right > other.left && top < other.bottom && bottom > other.top

/** What to call a control in a failure message: its reference or its text. */
private fun androidx.compose.ui.semantics.SemanticsNode.describe(): String {
    val description = if (config.contains(SemanticsProperties.ContentDescription)) {
        config[SemanticsProperties.ContentDescription].joinToString("/")
    } else {
        null
    }
    val label = if (config.contains(SemanticsProperties.Text)) {
        config[SemanticsProperties.Text].joinToString("/")
    } else {
        null
    }
    return (label ?: description ?: "control")
}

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
