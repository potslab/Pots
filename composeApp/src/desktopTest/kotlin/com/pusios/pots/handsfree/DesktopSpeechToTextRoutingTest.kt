package com.pusios.pots.handsfree

import com.pusios.pots.data.SttEngine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Desktop-маршрут фабрики STT без запуска моделей и микрофона: Vosk — реальный
 * локальный захват, Neural без sherpa-рантайма на desktop честно фолбэчит в
 * Vosk с флагом ModelMissing, System (системный распознаватель) отсутствует и
 * не подменяется молча на Vosk.
 */
class DesktopSpeechToTextRoutingTest {

    @Test
    fun systemEngineIsAbsentOnDesktop() {
        assertNull(createSpeechToText(SttEngine.System, "vosk-ru", NEURAL_MODEL))
    }

    @Test
    fun voskEngineUsesDesktopLocalCapture() {
        assertTrue(createSpeechToText(SttEngine.Vosk, "vosk-ru", NEURAL_MODEL) is DesktopVoskSpeechToText)
    }

    @Test
    fun neuralFallsBackToVoskWithExplicitFallback() {
        val facts = sttRuntimeFacts(NEURAL_MODEL)
        assertFalse(facts.neuralModelInstalled, "на desktop нет sherpa-рантайма/модели — не притворяемся")
        val route = routeSttEngine(SttEngine.Neural, facts)
        assertEquals(SttEngine.Vosk, route.engine)
        assertEquals(SttFallback.ModelMissing, route.fallback, "фолбэк объявлен, а не молчаливый")
        assertTrue(createSpeechToText(SttEngine.Neural, "vosk-ru", NEURAL_MODEL) is DesktopVoskSpeechToText)
    }

    private companion object {
        const val NEURAL_MODEL = "gigaam-v4-rnnt-punct-int8"
    }
}
