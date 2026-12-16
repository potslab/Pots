package com.pusios.pots.handsfree

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull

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
 *
 * Таймера «тишина = конец» здесь нет вообще: ручной режим не автостопит ни по
 * громкости, ни по активности, ни по времени — остановка только явная
 * ([stopAndKeep]/[sendNow]/[cancel]). [scope] оставлен в сигнатуре для
 * совместимости, корутин контроллер не запускает.
 */
class ManualDictationController(
    @Suppress("UNUSED_PARAMETER") scope: CoroutineScope,
    private val speechToText: SpeechToText?,
    /** Куда падают PCM-чанки того же захвата; инъектируется в тестах. */
    val pcmRecorder: PcmChunkRecorder = PcmChunkRecorder(),
) {
    private val _state = MutableStateFlow(ManualDictationState())
    val state: StateFlow<ManualDictationState> = _state.asStateFlow()

    private var sessionId = 0
    private var finalWaiter: CompletableDeferred<String>? = null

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
        finalWaiter = null
        pcmRecorder.begin()
        _state.value = ManualDictationState(phase = ManualPhase.Listening)
        runCatching { stt.cancel() }
        stt.start(
            object : SpeechToTextListener {
                override fun onPartial(text: String) {
                    if (id != sessionId) return
                    // Хвост уже закрытой сессии не должен воскрешать состояние.
                    if (_state.value.phase == ManualPhase.Idle) return
                    _state.value = _state.value.copy(
                        phase = ManualPhase.SpeechDetected,
                        transcript = text,
                        error = null,
                    )
                }

                override fun onResult(text: String) {
                    if (id != sessionId) return
                    // Финал движка в ручном режиме — не автоотправка: текст остаётся
                    // в состоянии/поле до явного sendNow(). Он же завершает
                    // stopAndKeepAndAwait(), если тот ждёт этот async-хвост.
                    val finalText = text.trim()
                    _state.value = _state.value.copy(transcript = finalText)
                    finalWaiter?.let { waiter ->
                        if (!waiter.isCompleted) waiter.complete(finalText)
                    }
                    finalWaiter = null
                }

                override fun onError(error: SpeechToTextError) {
                    if (id != sessionId) return
                    // После явного stopAndKeep()/cancel() ошибка закрытой сессии
                    // не должна возвращать состояние в Error; ожидающий финала
                    // получает то, что уже успело распознаться.
                    if (_state.value.phase == ManualPhase.Idle) {
                        finalWaiter?.let { waiter ->
                            if (!waiter.isCompleted) waiter.complete(_state.value.transcript.trim())
                        }
                        finalWaiter = null
                        return
                    }
                    _state.value = if (error == SpeechToTextError.NoMatch) {
                        _state.value.copy(phase = ManualPhase.Listening, level = 0f)
                    } else {
                        _state.value.copy(phase = ManualPhase.Error, error = error, level = 0f)
                    }
                }

                override fun onLevel(level: Float) {
                    if (id != sessionId) return
                    val clamped = level.coerceIn(0f, 1f)
                    val current = _state.value
                    if (current.phase == ManualPhase.Listening || current.phase == ManualPhase.SpeechDetected) {
                        _state.value = current.copy(level = clamped)
                    }
                }

                override fun onSpeechStart() {
                    if (id != sessionId) return
                    if (_state.value.phase == ManualPhase.Listening) {
                        _state.value = _state.value.copy(phase = ManualPhase.SpeechDetected)
                    }
                }

                override fun onSpeechEnd() = Unit

                override fun onCalibrating() {
                    if (id != sessionId) return
                    if (_state.value.phase == ManualPhase.Idle) return
                    _state.value = _state.value.copy(phase = ManualPhase.Calibrating)
                }

                override fun onNoiseFloor(level: Float) {
                    if (id != sessionId) return
                    if (_state.value.phase == ManualPhase.Idle) return
                    _state.value = _state.value.copy(noiseFloor = level.coerceIn(0f, 1f))
                }

                override fun onFinalising() {
                    if (id != sessionId) return
                }

                override fun onPcmChunk(pcm: ByteArray, length: Int, sessionByteOffset: Long) {
                    if (id != sessionId) return
                    pcmRecorder.offer(pcm.copyOf(length), sessionByteOffset)
                }
            },
            RecognitionProfile.ManualDictation,
        )
    }

    /**
     * Останавливает захват, финализирует хвост, оставляет текст и PCM. Автоотправки нет.
     *
     * Движок останавливается через [SpeechToText.stop] (не cancel): он успевает
     * отдать финальный результат, и слушатель этой же сессии (sessionId не
     * сдвигается) кладёт его в transcript. Возвращаемое значение — текст на
     * момент stop(): синхронный движок отдаёт в нём финал сразу, асинхронный
     * (Android Handler.post / потоковый Vosk) обновит `state.transcript` позже.
     * Если вызывающему нужен гарантированный финальный текст движка — используй
     * suspend [stopAndKeepAndAwait], который дождётся onResult (или вернёт
     * накопленное по таймауту).
     */
    fun stopAndKeep(): String {
        pcmRecorder.finish()
        runCatching { speechToText?.stop() }
        val text = _state.value.transcript.trim()
        _state.value = _state.value.copy(phase = ManualPhase.Idle, level = 0f, error = null)
        return text
    }

    /**
     * [stopAndKeep] + ожидание асинхронного финала движка до [timeoutMs].
     * Возвращает final onResult, либо накопленный transcript по таймауту/ошибке.
     * Поздний финал после таймаута всё равно попадёт в [state] этой сессии.
     */
    suspend fun stopAndKeepAndAwait(timeoutMs: Long = STOP_FINAL_TIMEOUT_MS): String {
        val waiter = CompletableDeferred<String>()
        finalWaiter = waiter
        stopAndKeep()
        val awaited = withTimeoutOrNull(timeoutMs) { waiter.await() }
        if (finalWaiter === waiter) finalWaiter = null
        return awaited ?: _state.value.transcript.trim()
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
        finalWaiter?.cancel()
        finalWaiter = null
        pcmRecorder.discard()
        runCatching { speechToText?.cancel() }
        _state.value = ManualDictationState()
    }

    private companion object {
        const val STOP_FINAL_TIMEOUT_MS = 3_000L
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
