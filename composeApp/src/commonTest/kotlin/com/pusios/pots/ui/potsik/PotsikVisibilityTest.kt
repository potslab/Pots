package com.pusios.pots.ui.potsik

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class PotsikVisibilityTest {
    @Test
    fun profilePortraitSurvivesEveryChatPreference() {
        for (visible in listOf(false, true)) {
            val look = PotsikLook(isVisible = visible, outfit = PotsikOutfit.SPACE)
            val restored = Json.decodeFromString(PotsikLook.serializer(), Json.encodeToString(PotsikLook.serializer(), look))
            assertEquals(look.copy(isVisible = true), restored.portrait())
            assertEquals(look, restored)
        }
    }
}
