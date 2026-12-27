package com.pusios.pots.speech

/**
 * Параметры офлайн-распознавателя sherpa-onnx (NeMo transducer) для модели
 * GigaAM v4, выбранные по A/B на `test_wavs/example.wav` и озвученных фразах.
 *
 * Чистые данные без зависимостей от Android/JNI: `SherpaSttModels` на Android
 * перекладывает их в `OfflineRecognizerConfig`, а тест проверяет значения
 * здесь, не собирая нативный рантайм.
 *
 * Что показал A/B (sherpa-onnx 2.0.4, тот же экспорт v4, `example.wav` 11,29 с):
 * * `greedy_search` и `modified_beam_search` дают один и тот же текст; beam с
 *   двумя путями ставит запятую в конце предложения там, где greedy её
 *   теряет, и на обрезанном окне держится не хуже — оставляем beam.
 * * `maxActivePaths = 4` меняет «надеждой» на «надежды» (хуже); `2` совпадает
 *   с эталоном `test-onnx-rnnt.py`.
 * * `blankPenalty` −1…+2 меняет только пунктуацию/отдельные слова, никогда не
 *   улучшая эталон — `0`.
 * * `dither` в sherpa по умолчанию 0; эталонный `test-onnx-rnnt.py` тоже
 *   `dither = 0`, `preemph = 0`, `remove_dc_offset = False` — не трогаем.
 * * 1/2/4 потока дают одинаковый текст; 2 быстрее 1 в ≈1,45× (3,80 с против
 *   2,63 с на `example.wav`) и не хуже 4 на мобильном кластере (замер v3 на
 *   ARM: 4 медленнее 2).
 * * 64 mel-бина, 16 кГц — как в экспорте v4 (`featureDim`).
 */
data class SherpaSttConfig(
    val sampleRateHz: Int = 16_000,
    val featureDim: Int = 64,
    val numThreads: Int = 2,
    val modelType: String = "nemo_transducer",
    val decodingMethod: String = "modified_beam_search",
    val maxActivePaths: Int = 2,
    val blankPenalty: Float = 0f,
    val dither: Float = 0f,
) {
    companion object {
        /** Рабочая конфигурация GigaAM v4 (NeMo RNNT, пунктуация, RU/EN). */
        val GigaAmV4: SherpaSttConfig = SherpaSttConfig()
    }
}
