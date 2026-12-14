package com.pusios.pots.handsfree

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Ручной (диктовочный) режим: микрофон открыт, гипотеза обновляется потоково,
 * автоотправки НЕТ. Текст уходит только явным действием пользователя:
 * [sendNow] — отправить сейчас, [stopAndKeep] — остановить и оставить текст
 * в поле (composer), [cancel] — выбросить.
 *
 * Отдельный диктофон без автостопа: [startManual] не ставит таймеров конца
 * речи; сессия движка идёт с [RecognitionProfile.ManualDictation]
 * (endOfSpeechSilenceMs = 0). Остановка — только [stopAndKeep]/[sendNow]/[cancel].
 *
 * Сигнатуры API:
 * - `fun startManual()`
 * - `fun stopAndKeep(): String` — финализирует хвост, возвращает текст, оставляет его в transcript/state
 * - `fun sendNow(text: String? = null)` — отправить только по явному вызову пользователя
 * - `fun cancel()` — захват остановлен, PCM и транскрипт выброшены
 * - `val state: StateFlow<ManualDictationState>`; `val isActive: Boolean`
 * - `val pcmRecorder: PcmChunkRecorder` — тот же захват, что у распознавания
 *   ([SpeechToTextListener.onPcmChunk]), второго микрофона нет
 *
 * Lifecycle PCM: старт — [startManual], чанки копятся только пока активна
 * сессия; [stopAndKeep] закрывает захват движка и оставляет PCM пользователю;
 * [cancel] останавливает движок и выбрасывает PCM; поздние чанки старой
 * сессии отрезаются sessionId.
 */
class ManualDictationController(
    private val scope: CoroutineScope,
    private val speechToText: SpeechToText?,
    /** Куда падают PCM-чанки того же захвата; инъектируется в тестах. */
    val pcmRecorder: PcmChunkRecorder = PcmChunkRecorder(),
) {
    private val _state = MutableStateFlow(ManualDictationState())
    val state: StateFlow<ManualDictationState> = _state.asStateFlow()

    private var sessionId = 0
    private var watchdog: Job? = null
    private var activityCount = 0L

    val isActive: Boolean get() = _state.value.phase != ManualPhase.Idle

    fun startManual() {
        val stt = speechToText ?: run {
            _state.value = ManualDictationState(phase = ManualPhase.Error, error = SpeechToTextError.Unavailable)
            return
        }
        if (!stt.isAvailable) {
            _state.value = ManualDictationState(phase = ManualPhase.Error, error = SpeechToTextError.Unavailable)
            return
        }
        val id = ++sessionId
        pcmRecorder.begin()
        _state.value = ManualDictationState(phase = ManualPhase.Listening)
        runCatching { stt.cancel() }
        startWatchdog(id)
        stt.start(
            object : SpeechToTextListener {
                override fun onPartial(text: String) {
                    if (id != sessionId) return
                    activityCount++
                    _state.value = _state.value.copy(
                        phase = ManualPhase.SpeechDetected,
                        transcript = text,
                        error = null,
                    )
                }

                override fun onResult(text: String) {
                    if (id != sessionId) return
                    // Финал движка в ручном режиме — не автоотправка: текст остаётся
                    // в состоянии/поле до явного sendNow().
                    _state.value = _state.value.copy(transcript = text.trim())
                }

                override fun onError(error: SpeechToTextError) {
                    if (id != sessionId) return
                    watchdog?.cancel()
                    _state.value = if (error == SpeechToTextError.NoMatch) {
                        _state.value.copy(phase = ManualPhase.Listening, level = 0f)
                    } else {
                        _state.value.copy(phase = ManualPhase.Error, error = error, level = 0f)
                    }
                }

                override fun onLevel(level: Float) {
                    if (id != sessionId) return
                    val clamped = level.coerceIn(0f, 1f)
                    if (clamped >= SPEECH_LEVEL_THRESHOLD) activityCount++
                    val current = _state.value
                    if (current.phase == ManualPhase.Listening || current.phase == ManualPhase.SpeechDetected) {
                        _state.value = current.copy(level = clamped)
                    }
                }

                override fun onSpeechStart() {
                    if (id != sessionId) return
                    activityCount++
                    if (_state.value.phase == ManualPhase.Listening) {
                        _state.value = _state.value.copy(phase = ManualPhase.SpeechDetected)
                    }
                }

                override fun onSpeechEnd() = Unit

                override fun onCalibrating() {
                    if (id != sessionId) return
                    _state.value = _state.value.copy(phase = ManualPhase.Calibrating)
                }

                override fun onNoiseFloor(level: Float) {
                    if (id != sessionId) return
                    _state.value = _state.value.copy(noiseFloor = level.coerceIn(0f, 1f))
                }

                override fun onFinalising() {
                    if (id != sessionId) return
                    activityCount++
                }

                override fun onPcmChunk(pcm: ByteArray, length: Int, sessionByteOffset: Long) {
                    if (id != sessionId) return
                    activityCount++
                    pcmRecorder.offer(pcm.copyOf(length), sessionByteOffset)
                }
            },
            RecognitionProfile.ManualDictation,
        )
    }

    /** Останавливает захват, финализирует хвост, оставляет текст и PCM. Автоотправки нет. */
    fun stopAndKeep(): String {
        val text = _state.value.transcript
        sessionId++
        watchdog?.cancel()
        watchdog = null
        pcmRecorder.finish()
        runCatching { speechToText?.stop() }
        _state.value = _state.value.copy(phase = ManualPhase.Idle, level = 0f, error = null)
        return text
    }

    /** Явная отправка пользователем. [text] null — отправить накопленный транскрипт. */
    fun sendNow(text: String? = null): String? {
        val toSend = (text ?: _state.value.transcript).trim()
        if (toSend.isEmpty()) return null
        stopAndKeep()
        return toSend
    }

    fun cancel() {
        sessionId++
        watchdog?.cancel()
        watchdog = null
        pcmRecorder.discard()
        runCatching { speechToText?.cancel() }
        _state.value = ManualDictationState()
    }

    private fun startWatchdog(id: Int) {
        watchdog?.cancel()
        watchdog = scope.launch {
            var seen = activityCount
            var quietMs = 0L
            while (true) {
                delay(WATCHDOG_TICK_MS)
                if (id != sessionId) return@launch
                if (activityCount != seen) {
                    seen = activityCount
                    quietMs = 0
                } else {
                    quietMs += WATCHDOG_TICK_MS
                }
                if (quietMs < WATCHDOG_TIMEOUT_MS) continue
                runCatching { speechToText?.cancel() }
                _state.value = _state.value.copy(
                    phase = ManualPhase.Error,
                    error = SpeechToTextError.Timeout,
                    level = 0f,
                )
                return@launch
            }
        }
    }

    private companion object {
        const val WATCHDOG_TICK_MS = 1_000L
        const val WATCHDOG_TIMEOUT_MS = 15_000L
    }
}

enum class ManualPhase { Idle, Calibrating, Listening, SpeechDetected, Error }

data class ManualDictationState(
    val phase: ManualPhase = ManualPhase.Idle,
    val transcript: String = "",
    val level: Float = 0f,
    val noiseFloor: Float? = null,
    val error: SpeechToTextError? = null,
)
