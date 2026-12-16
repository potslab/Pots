package com.pusios.pots.ui.potsik

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PotsikVisibilityTest {
    @Test
    fun profilePortraitSurvivesEveryChatPreference() {
        for (visible in listOf(false, true)) {
            for (games in listOf(false, true)) {
                val look = PotsikLook(isVisible = visible, gamesEnabled = games, outfit = PotsikOutfit.SPACE)
                val restored = Json.decodeFromString(PotsikLook.serializer(), Json.encodeToString(PotsikLook.serializer(), look))
                assertEquals(visible && games, restored.showChatGames)
                assertEquals(look.copy(isVisible = true), restored.portrait())
                assertEquals(look, restored)
            }
        }
        assertTrue(Json.decodeFromString(PotsikLook.serializer(), "{}").gamesEnabled)
    }
}
