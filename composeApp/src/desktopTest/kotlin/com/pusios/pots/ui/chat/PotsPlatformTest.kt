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
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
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
import pots.composeapp.generated.resources.pots_platform_handsfree
import pots.composeapp.generated.resources.pots_platform_note
import pots.composeapp.generated.resources.pots_platform_pots
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PotsPlatformTest {

    private fun text(resource: StringResource): String = runBlocking { getString(resource) }

    @Test
    fun `platform exposes the modes callbacks`() = runComposeUiTest {
        var dictation = 0
        var handsFree = 0
        var note = 0
        setContent {
            MaterialTheme {
                PotsPlatform(
                    look = PotsikLook(),
                    activeMode = PotsVoiceMode.Off,
                    onTogglePots = {},
                    onSelectDictation = { dictation++ },
                    onSelectHandsFree = { handsFree++ },
                    onSelectNote = { note++ },
                )
            }
        }
        onNodeWithContentDescription(text(Res.string.pots_platform_dictation)).performClick()
        onNodeWithContentDescription(text(Res.string.pots_platform_handsfree)).performClick()
        onNodeWithContentDescription(text(Res.string.pots_platform_note)).performClick()
        assertEquals(1, dictation)
        assertEquals(1, handsFree)
        assertEquals(1, note)
    }

    /**
     * The strip is icon-only and must never scroll: at every acceptance width,
     * with both a normal and a large font scale, all four glyph buttons sit
     * wholly inside the parent and keep the 48 dp touch target.
     */
    @Test
    fun `all four icon buttons fit wholly on screen at 320 600 and 1200 dp`() = runComposeUiTest {
        var widthDp by mutableStateOf(320)
        var fontScale by mutableStateOf(1f)
        setContent {
            val density = Density(density = 1f, fontScale = fontScale)
            CompositionLocalProvider(LocalDensity provides density) {
                MaterialTheme {
                    Box(Modifier.requiredSize(widthDp.dp, 400.dp)) {
                        BoxWithConstraints {
                            val policy = potsLayoutPolicy(maxWidth.value.roundToInt(), fontScale, imeVisible = false)
                            if (!policy.platformCollapsed) {
                                PotsPlatform(
                                    look = PotsikLook(isVisible = true),
                                    activeMode = PotsVoiceMode.HandsFree,
                                    onTogglePots = {},
                                    onSelectDictation = {},
                                    onSelectHandsFree = {},
                                    onSelectNote = {},
                                    minTouchTargetDp = policy.minTouchTargetDp,
                                )
                            }
                        }
                    }
                }
            }
        }

        val labels = listOf(
            Res.string.pots_platform_pots,
            Res.string.pots_platform_dictation,
            Res.string.pots_platform_handsfree,
            Res.string.pots_platform_note,
        )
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
            }
            waitForIdle()
            val root = onRoot().fetchSemanticsNode()
            for (label in labels) {
                val node = onNodeWithContentDescription(text(label)).fetchSemanticsNode()
                val bounds = node.boundsInRoot
                assertTrue(
                    bounds.left >= -0.5f && bounds.right <= root.size.width + 0.5f,
                    "${text(label)} at ${width}dp/$scale is $bounds, outside 0..${root.size.width}",
                )
                assertTrue(
                    bounds.top >= -0.5f && bounds.bottom <= root.size.height + 0.5f,
                    "${text(label)} at ${width}dp/$scale is $bounds, outside 0..${root.size.height}",
                )
                assertTrue(
                    node.size.height >= 48f,
                    "${text(label)} at ${width}dp/$scale is ${node.size.height}px high, below 48 dp",
                )
            }
            val scrollables = onAllNodes(
                SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange),
            ).fetchSemanticsNodes()
            assertTrue(scrollables.isEmpty(), "the icon strip must not scroll at ${width}dp/$scale")
        }
    }
}
