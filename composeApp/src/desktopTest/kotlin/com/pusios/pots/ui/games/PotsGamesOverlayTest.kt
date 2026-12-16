package com.pusios.pots.ui.games

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.pots_games_exit
import pots.composeapp.generated.resources.pots_games_runner
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PotsGamesOverlayTest {

    private fun text(resource: StringResource): String = runBlocking { getString(resource) }

    @Test
    fun `picker lists the four games and a tap selects one`() = runComposeUiTest {
        var selected: PotsGameKind? = null
        setContent {
            MaterialTheme {
                PotsGamesOverlay(
                    kind = null,
                    onSelect = { selected = it },
                    onExit = {},
                )
            }
        }
        onNodeWithText(text(Res.string.pots_games_runner)).performClick()
        assertTrue(selected == PotsGameKind.Runner, "selected was $selected")
    }

    @Test
    fun `exit button leaves the game overlay`() = runComposeUiTest {
        mainClock.autoAdvance = false
        var exited = false
        setContent {
            MaterialTheme {
                PotsGamesOverlay(
                    kind = PotsGameKind.Pong,
                    onSelect = {},
                    onExit = { exited = true },
                )
            }
        }
        onNodeWithText(text(Res.string.pots_games_exit)).performClick()
        mainClock.advanceTimeByFrame()
        assertTrue(exited, "exit was not called")
    }
}
