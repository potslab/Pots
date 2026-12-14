package com.pusios.pots.handsfree

import com.pusios.pots.data.SttEngine
import java.io.File

/**
 * Desktop (Linux/Windows/macOS) локальный STT: Vosk выбранный в настройках
 * (`~/.pots/stt/<id>`, ленивая установка), захват — javax.sound.
 * System/Neural на desktop не мапятся на сетевой распознаватель: Neural
 * без локальной sherpa-mодели уходит в Vosk через [routeSttEngine]-логику
 * фабрики ниже (честный локальный маршрут, без сети на распозновании).
 */
actual fun createSpeechToText(engine: SttEngine, voskModelId: String, neuralModelId: String): SpeechToText? =
    DesktopVoskSpeechToText(voskModelId)

actual fun sttRuntimeFacts(neuralModelId: String): SttRuntimeFacts {
    val root = File(System.getProperty("user.home"), ".pots/stt")
    return SttRuntimeFacts(
        neuralModelInstalled = false,
        availableMemoryMb = null,
    )
}
