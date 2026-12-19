package com.pusios.pots.ui.chat.composables

import kotlin.test.Test
import kotlin.test.assertEquals

class WaitingTimerTest {

    @Test
    fun underOneMinuteShowsWholeSeconds() {
        assertEquals("0с", waitingLabel(0))
        assertEquals("0с", waitingLabel(999))
        assertEquals("1с", waitingLabel(1_000))
        assertEquals("59с", waitingLabel(59_999))
    }

    @Test
    fun overOneMinuteShowsMinutesAndPaddedSeconds() {
        assertEquals("1:00", waitingLabel(60_000))
        assertEquals("2:05", waitingLabel(125_000))
        assertEquals("60:00", waitingLabel(3_600_000))
    }

    @Test
    fun clockSkewNeverShowsANegativeTimer() {
        assertEquals("0с", waitingLabel(-5_000))
    }
}
