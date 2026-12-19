package com.pusios.pots.handsfree

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Страховка «забыл выключить»: maxSessionMs профиля проверяется одним предикатом
 * во всех движках, которые читают профиль (Sherpa, Vosk Android, Desktop Vosk).
 */
class RecognitionProfileCapTest {

    @Test
    fun sessionCapIsReachedExactlyAtTheProfileBound() {
        val profile = RecognitionProfile(maxSessionMs = 1_000)
        assertFalse(sessionCapReached(profile, 999L * 32, 32))
        assertTrue(sessionCapReached(profile, 1_000L * 32, 32))
    }

    @Test
    fun zeroMaxSessionDisablesTheCap() {
        val profile = RecognitionProfile(maxSessionMs = 0)
        assertFalse(sessionCapReached(profile, 10L * 60_000 * 32, 32))
    }

    @Test
    fun manualDictationKeepsTwoHourForgotToStopGuard() {
        assertEquals(2 * 60 * 60 * 1_000L, RecognitionProfile.ManualDictation.maxSessionMs)
        assertEquals(0L, RecognitionProfile.ManualDictation.endOfSpeechSilenceMs)
        assertEquals(0L, RecognitionProfile.ManualDictation.initialSilenceMs)
    }

    @Test
    fun onlyManualDictationAsksForFifteenSecondSegments() {
        assertEquals(15_000L, RecognitionProfile.ManualDictation.segmentMs)
        assertEquals(0L, RecognitionProfile.Dialogue.segmentMs, "диалог живёт на дефолте движка")
        assertEquals(0L, RecognitionProfile.ContinuousSession.segmentMs, "HandsFree не меняем")
    }
}
