package com.pusios.pots.ui.chat.composables

import kotlin.test.Test
import kotlin.test.assertEquals

class SlidingTranscriptTest {

    @Test
    fun shortTranscriptStartsAtTheFirstLine() {
        assertEquals(0, transcriptWindowStart(0))
        assertEquals(0, transcriptWindowStart(1))
        assertEquals(0, transcriptWindowStart(6))
    }

    @Test
    fun longTranscriptKeepsExactlyTheLastSixLines() {
        assertEquals(1, transcriptWindowStart(7))
        assertEquals(14, transcriptWindowStart(20))
    }

    @Test
    fun windowSizeIsConfigurable() {
        assertEquals(3, transcriptWindowStart(5, window = 2))
        assertEquals(0, transcriptWindowStart(2, window = 6))
    }
}
