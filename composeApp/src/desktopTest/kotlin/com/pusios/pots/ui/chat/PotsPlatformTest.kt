package com.pusios.pots.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.pusios.pots.ui.chat.composables.PotsPlatform
import com.pusios.pots.ui.potsik.PotsikLook
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.pots_platform_dictation
import pots.composeapp.generated.resources.pots_platform_games
import pots.composeapp.generated.resources.pots_platform_handsfree
import pots.composeapp.generated.resources.pots_platform_note
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PotsPlatformTest {

    private fun text(resource: StringResource): String = runBlocking { getString(resource) }

    @Test
    fun `platform exposes the modes and games callbacks`() = runComposeUiTest {
        var dictation = 0
        var handsFree = 0
        var note = 0
        var games = 0
        setContent {
            MaterialTheme {
                PotsPlatform(
                    look = PotsikLook(),
                    activeMode = PotsVoiceMode.Off,
                    onTogglePots = {},
                    onSelectDictation = { dictation++ },
                    onSelectHandsFree = { handsFree++ },
                    onSelectNote = { note++ },
                    onOpenGames = { games++ },
                )
            }
        }
        onNodeWithText(text(Res.string.pots_platform_dictation)).performClick()
        onNodeWithText(text(Res.string.pots_platform_handsfree)).performClick()
        onNodeWithText(text(Res.string.pots_platform_note)).performClick()
        onNodeWithText(text(Res.string.pots_platform_games)).performClick()
        assertEquals(1, dictation)
        assertEquals(1, handsFree)
        assertEquals(1, note)
        assertEquals(1, games)
    }

    @Test
    fun `games chip is disabled while the character or games are off`() = runComposeUiTest {
        setContent {
            MaterialTheme {
                PotsPlatform(
                    look = PotsikLook(isVisible = true, gamesEnabled = false),
                    activeMode = PotsVoiceMode.Off,
                    onTogglePots = {},
                    onSelectDictation = {},
                    onSelectHandsFree = {},
                    onSelectNote = {},
                    onOpenGames = {},
                )
            }
        }
        onNodeWithText(text(Res.string.pots_platform_games)).assertIsNotEnabled()
        onNodeWithText(text(Res.string.pots_platform_dictation)).assertIsEnabled()
    }

    /**
     * The actual layout branches at the acceptance widths: the chip row scrolls
     * only when compact or large-font, chips keep the 48 dp touch target, and an
     * open keyboard removes the row entirely. Rendered through the same policy
     * the chat screen uses.
     */
    @Test
    fun `platform layout at 320 600 and 1200 dp with large font`() = runComposeUiTest {
        var widthDp by mutableStateOf(320)
        var fontScale by mutableStateOf(1f)
        var imeVisible by mutableStateOf(false)
        setContent {
            val density = Density(density = 1f, fontScale = fontScale)
            CompositionLocalProvider(LocalDensity provides density) {
                MaterialTheme {
                    Box(Modifier.requiredSize(widthDp.dp, 400.dp)) {
                        BoxWithConstraints {
                            val policy = potsLayoutPolicy(maxWidth.value.roundToInt(), fontScale, imeVisible)
                            if (!policy.platformCollapsed) {
                                PotsPlatform(
                                    look = PotsikLook(),
                                    activeMode = PotsVoiceMode.Off,
                                    onTogglePots = {},
                                    onSelectDictation = {},
                                    onSelectHandsFree = {},
                                    onSelectNote = {},
                                    onOpenGames = {},
                                    scrollable = policy.platformScrollable,
                                    minTouchTargetDp = policy.minTouchTargetDp,
                                )
                            }
                        }
                    }
                }
            }
        }

        val cases = listOf(
            320 to 1f,
            600 to 1f,
            1200 to 1f,
            320 to 1.5f,
            600 to 1.5f,
            1200 to 1.5f,
        )
        for ((width, scale) in cases) {
            runOnIdle {
                widthDp = width
                fontScale = scale
                imeVisible = false
            }
            waitForIdle()
            val policy = potsLayoutPolicy(width, scale, imeVisible = false)

            for (label in listOf(
                Res.string.pots_platform_dictation,
                Res.string.pots_platform_handsfree,
                Res.string.pots_platform_note,
                Res.string.pots_platform_games,
            )) {
                val node = onNodeWithText(text(label)).fetchSemanticsNode()
                assertTrue(node.size.height >= 48f, "chip ${text(label)} at ${width}dp/$scale is ${node.size.height}px high")
            }

            val scrollNodes = onAllNodes(
                SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange),
            ).fetchSemanticsNodes()
            if (policy.platformScrollable) {
                assertTrue(scrollNodes.isNotEmpty(), "expected a scrollable row at ${width}dp/$scale")
            } else {
                assertTrue(scrollNodes.isEmpty(), "expected a non-scrolling row at ${width}dp/$scale")
            }
            if (width == 320 && scale == 1f) {
                val range = scrollNodes.single().config[SemanticsProperties.HorizontalScrollAxisRange]
                assertTrue(range.maxValue() > 0f, "compact row must actually overflow, maxValue=${range.maxValue()}")
            }
        }

        runOnIdle { imeVisible = true }
        waitForIdle()
        onNodeWithText(text(Res.string.pots_platform_dictation)).assertDoesNotExist()
    }
}
