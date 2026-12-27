package com.pusios.pots.speech

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Параметры sherpa-распознавателя, выбранные A/B под GigaAM v4 (sherpa-onnx
 * 2.0.4, NeMo transducer). Тест фиксирует значения: случайное изменение
 * (featureDim 64 → 80, beam → greedy, потоки 2 → 4) ломает совпадение с
 * эталонным экспортом `test-onnx-rnnt.py` / замером на ARM.
 */
class SherpaSttConfigTest {

    @Test
    fun gigaAmV4DefaultsMatchTheExportAndTheAbChosenDecoder() {
        val config = SherpaSttConfig.GigaAmV4
        assertEquals(16_000, config.sampleRateHz)
        assertEquals(64, config.featureDim, "GigaAM v4 — 64 mel-бина, не 80")
        assertEquals(2, config.numThreads, "2 потока: 4 медленнее 2 на ARM")
        assertEquals("nemo_transducer", config.modelType)
        assertEquals("modified_beam_search", config.decodingMethod)
        assertEquals(2, config.maxActivePaths, "beam 2 совпал с эталоном; 4 дал «надежды» вместо «надеждой»")
        assertEquals(0f, config.blankPenalty, "A/B: penalty ±2 не улучшил текст")
        assertEquals(0f, config.dither, "как в эталонном test-onnx-rnnt.py и по умолчанию sherpa")
    }

    @Test
    fun eagerInstanceEqualsDefaultConstruction() {
        assertEquals(SherpaSttConfig(), SherpaSttConfig.GigaAmV4)
    }
}
