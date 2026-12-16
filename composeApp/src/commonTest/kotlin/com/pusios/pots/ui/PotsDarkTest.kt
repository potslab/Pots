package com.pusios.pots.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PotsDarkTest {
    @Test
    fun voiceAndTextRemainLegible() {
        with(DarkColorScheme) {
            assertEquals(Color(0xFF62E7D7), secondary)
            for (ink in listOf(primary, secondary, onSurface, onSurfaceVariant, error)) {
                assertTrue((ink.luminance() + .05f) / (surfaceContainerHigh.luminance() + .05f) >= 4.5f)
            }
        }
    }
}
