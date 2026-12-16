package com.pusios.pots.ui.chat

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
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
import kotlin.test.Test
import kotlin.test.assertEquals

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
}
