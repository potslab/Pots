package com.pusios.pots.handsfree

import com.pusios.pots.data.SttEngine

/**
 * Desktop (Linux/Windows/macOS) локальный STT: Vosk выбранный в настройках
 * (`~/.pots/stt/<id>`, ленивая установка), захват — javax.sound.
 *
 * Маршрут идёт через [routeSttEngine], как на Android, но честно по фактам
 * платформы: sherpa-onnx на desktop не поставляется
 * ([sttRuntimeFacts] возвращает neuralModelInstalled = false), поэтому
 * запрошенный Neural уходит в Vosk с флагом [SttFallback.ModelMissing].
 * System (сетевой/системный распознаватель) на desktop отсутствует —
 * возвращается null, кнопка скрыта, молчаливой подмены на Vosk нет.
 */
actual fun createSpeechToText(engine: SttEngine, voskModelId: String, neuralModelId: String): SpeechToText? = when (routeSttEngine(engine, sttRuntimeFacts(neuralModelId)).engine) {
    SttEngine.Vosk -> DesktopVoskSpeechToText(voskModelId)
    SttEngine.Neural, SttEngine.System -> null
}

/** На desktop нет sherpa-рантайма и его модели: Neural всегда фолбэк на Vosk. */
actual fun sttRuntimeFacts(neuralModelId: String): SttRuntimeFacts = SttRuntimeFacts(
    neuralModelInstalled = false,
    availableMemoryMb = null,
)
