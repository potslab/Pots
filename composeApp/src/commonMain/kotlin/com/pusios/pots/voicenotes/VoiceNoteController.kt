package com.pusios.pots.voicenotes

import androidx.compose.runtime.Stable
import com.pusios.pots.handsfree.ManualDictationController
import com.pusios.pots.handsfree.ManualDictationState
import com.pusios.pots.handsfree.ManualPhase
import com.pusios.pots.handsfree.PcmChunkRecorder
import com.pusios.pots.handsfree.SpeechToText
import com.pusios.pots.handsfree.SpeechToTextError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Одно событие голосовой заметки для snackbar/UI; забирается через [clearNotice]. */
sealed interface VoiceNoteNotice {
    /** Новая заметка создана; [isDraft] — осталась локальным черновиком. */
    data class Saved(val noteId: String, val isDraft: Boolean) : VoiceNoteNotice

    /** Запись не сохранилась целиком; [draftKept] — черновик на диске цел. */
    data class Failed(val draftKept: Boolean, val reason: String) : VoiceNoteNotice

    /** Текст существующей заметки обновлён. */
    data class Updated(val noteId: String, val isDraft: Boolean) : VoiceNoteNotice

    data class Deleted(val noteId: String) : VoiceNoteNotice

    /** Явный перевод завершён; [translated] = false — модель отказала, оригинал цел. */
    data class Translated(val noteId: String, val translated: Boolean, val isDraft: Boolean) : VoiceNoteNotice

    /** Ручной повтор синхронизации с vault прошёл. */
    data class Synced(val noteId: String, val isDraft: Boolean) : VoiceNoteNotice

    /** Операция над заметкой не удалась; локальная копия/оригинал сохранены. */
    data class OperationFailed(val noteId: String?, val reason: String) : VoiceNoteNotice
}

/** Состояние диктофона и списка заметок для экрана чата. */
data class VoiceNoteUiState(
    val active: Boolean = false,
    val finishing: Boolean = false,
    val phase: ManualPhase = ManualPhase.Idle,
    val level: Float = 0f,
    val transcript: String = "",
    val startedAt: TimeMark? = null,
    val speechError: SpeechToTextError? = null,
    val notes: List<VoiceNote> = emptyList(),
    val busyNoteId: String? = null,
    val error: String? = null,
    val notice: VoiceNoteNotice? = null,
)

/**
 * Диктофон голосовых заметок: одна ручная сессия [ManualDictationController]
 * (микрофон и потоковый STT того же захвата), потоковая запись WAV через
 * [PcmChunkRecorder.chunkSink] в [VoiceNoteRecorder], сохранение пары
 * Markdown+WAV через [VoiceNoteStore] с автосинком в Obsidian vault, когда
 * он настроен, и черновик при любом сбое.
 *
 * Перевод не запускается сам: единственная точка — [translate] по явному
 * действию пользователя; оригинал текста остаётся в заметке.
 */
@Stable
class VoiceNoteController(
    private val scope: CoroutineScope,
    speechToText: SpeechToText?,
    private val recorder: VoiceNoteRecorder,
    private val store: VoiceNoteStore,
    private val clock: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
    private val uuid: () -> String = { kotlin.uuid.Uuid.random().toString() },
) {
    private val manual = ManualDictationController(scope, speechToText)

    /** PCM-захват той же ручной сессии; дробление чанков — его забота. */
    val pcmRecorder: PcmChunkRecorder get() = manual.pcmRecorder

    private val _state = MutableStateFlow(VoiceNoteUiState(notes = store.list()))
    val state: StateFlow<VoiceNoteUiState> = _state.asStateFlow()

    private var recSession: VoiceNoteRecorder.Session? = null
    private var collectJob: Job? = null
    private var finishing = false
    private var generation = 0

    /** Старт записи: WAV открывается сразу, чанки идут в него по мере записи. */
    fun start() {
        if (_state.value.active || finishing) return
        val sessionId = ++generation
        val base = voiceNoteBaseName(clock(), uuid().take(4))
        val created = runCatching { recorder.begin(base) }
        val wav = created.getOrNull()
        if (wav == null) {
            val reason = created.exceptionOrNull()?.message ?: "Не удалось создать WAV"
            _state.update {
                it.copy(
                    active = false,
                    finishing = false,
                    phase = ManualPhase.Idle,
                    error = reason,
                    notice = VoiceNoteNotice.Failed(draftKept = false, reason = reason),
                )
            }
            return
        }
        recSession = wav
        finishing = false
        pcmRecorder.chunkSink = { bytes ->
            // Запись в WAV не должна ронять поток распознавания: сбой диска
            // проявится на finish/сохранении, текст останется в черновике.
            runCatching { recorder.writePcm(wav, pcm16ToShorts(bytes)) }
        }
        _state.update {
            it.copy(
                active = true,
                finishing = false,
                phase = ManualPhase.Listening,
                level = 0f,
                transcript = "",
                startedAt = TimeSource.Monotonic.markNow(),
                speechError = null,
                error = null,
            )
        }
        manual.startManual()
        collectJob?.cancel()
        collectJob = scope.launch {
            manual.state.collect { manualState ->
                if (sessionId == generation) onManualState(manualState)
            }
        }
    }

    /** Остановка пользователем (кнопка или переключение режима): сохранить заметку. */
    fun stop() {
        if (!_state.value.active || finishing) return
        requestFinish(error = null)
    }

    /** Отмена записи: PCM и недописанный WAV выбрасываются, заметка не создаётся. */
    fun cancel() {
        generation++
        collectJob?.cancel()
        collectJob = null
        pcmRecorder.chunkSink = null
        if (!finishing) runCatching { manual.cancel() }
        recSession?.let { session -> runCatching { recorder.abort(session) } }
        recSession = null
        finishing = false
        _state.update {
            it.copy(
                active = false,
                finishing = false,
                phase = ManualPhase.Idle,
                level = 0f,
                transcript = "",
                startedAt = null,
                speechError = null,
            )
        }
    }

    fun clearNotice() {
        _state.update { it.copy(notice = null) }
    }

    fun refreshNotes() {
        _state.update { it.copy(notes = store.list()) }
    }

    fun playbackBytes(id: String): ByteArray? = store.playbackBytes(id)

    // --- CRUD и перевод: только явные действия пользователя -----------------

    fun saveTextEdit(id: String, text: String) {
        scope.launch {
            _state.update { it.copy(busyNoteId = id, error = null) }
            val result = runCatching { store.updateText(id, text) }
            val note = result.getOrNull()
            _state.update { current ->
                current.copy(
                    notes = store.list(),
                    busyNoteId = null,
                    error = result.exceptionOrNull()?.message ?: current.error,
                    notice = if (note != null) {
                        VoiceNoteNotice.Updated(note.id, note.isDraft)
                    } else {
                        VoiceNoteNotice.OperationFailed(id, result.exceptionOrNull()?.message.orEmpty())
                    },
                )
            }
        }
    }

    fun deleteNote(id: String) {
        scope.launch {
            _state.update { it.copy(busyNoteId = id, error = null) }
            val result = runCatching { store.delete(id) }
            val deleted = result.getOrNull() == true
            _state.update { current ->
                current.copy(
                    notes = store.list(),
                    busyNoteId = null,
                    error = result.exceptionOrNull()?.message ?: current.error,
                    notice = if (deleted) {
                        VoiceNoteNotice.Deleted(id)
                    } else {
                        VoiceNoteNotice.OperationFailed(id, result.exceptionOrNull()?.message ?: "Заметка не найдена")
                    },
                )
            }
        }
    }

    /**
     * Перевод текста заметки — только по явному вызову. Провайдер/модель
     * выбирает пользователь; без выбора берётся цель из настроек чата.
     */
    fun translate(
        id: String,
        language: String,
        instanceId: String? = null,
        modelId: String? = null,
    ) {
        scope.launch {
            _state.update { it.copy(busyNoteId = id, error = null) }
            val before = store.get(id)
            val result = if (language.isBlank() || before == null) {
                Result.success(before)
            } else {
                runCatching {
                    store.translate(
                        id,
                        VoiceNoteTranslation(
                            language = language,
                            instanceId = instanceId,
                            modelId = modelId,
                        ),
                    )
                }
            }
            val note = result.getOrNull()
            val translated = note != null && !language.isBlank() && note.translatedText != null
            _state.update { current ->
                current.copy(
                    notes = store.list(),
                    busyNoteId = null,
                    error = result.exceptionOrNull()?.message ?: current.error,
                    notice = when {
                        result.isFailure -> VoiceNoteNotice.OperationFailed(id, result.exceptionOrNull()?.message.orEmpty())
                        before == null -> VoiceNoteNotice.OperationFailed(id, "Заметка не найдена")
                        else -> VoiceNoteNotice.Translated(id, translated, note?.isDraft ?: true)
                    },
                )
            }
        }
    }

    /** Ручной повтор синхронизации черновика с vault. */
    fun syncNote(id: String) {
        scope.launch {
            _state.update { it.copy(busyNoteId = id, error = null) }
            val result = runCatching { store.syncToVault(id) }
            val note = result.getOrNull()
            _state.update { current ->
                current.copy(
                    notes = store.list(),
                    busyNoteId = null,
                    error = result.exceptionOrNull()?.message ?: current.error,
                    notice = when {
                        result.isFailure -> VoiceNoteNotice.OperationFailed(id, result.exceptionOrNull()?.message.orEmpty())
                        note == null -> VoiceNoteNotice.OperationFailed(id, "Заметка не найдена")
                        note.isDraft -> VoiceNoteNotice.OperationFailed(id, "Obsidian vault не настроен")
                        else -> VoiceNoteNotice.Synced(note.id, note.isDraft)
                    },
                )
            }
        }
    }

    // --- Сессия записи -------------------------------------------------------

    private fun onManualState(manualState: ManualDictationState) {
        if (!_state.value.active || finishing) return
        val detected = detectStopSuffix(manualState.transcript)
        val shown = if (detected.stopped) detected.text else manualState.transcript
        _state.update {
            it.copy(
                phase = manualState.phase,
                level = manualState.level,
                transcript = shown,
                speechError = manualState.error,
            )
        }
        if (detected.stopped && manualState.transcript.isNotBlank()) {
            requestFinish(error = null)
            return
        }
        if (manualState.phase == ManualPhase.Error) {
            requestFinish(error = manualState.error ?: SpeechToTextError.Failed)
        }
    }

    private fun requestFinish(error: SpeechToTextError?) {
        if (finishing) return
        finishing = true
        val expected = generation
        _state.update { it.copy(finishing = true) }
        // UNDISPATCHED: stopAndKeep() синхронно закрывает микрофон и PCM до
        // возврата в UI, затем корутина ждёт асинхронный финал движка.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            finishSession(expected, error)
        }
    }

    private suspend fun finishSession(expectedGeneration: Int, error: SpeechToTextError?) {
        val rawText = if (error != null) {
            // Ошибка движка: финального ответа не ждём, забираем что успело
            // распознаться и закрываем захват.
            runCatching { manual.stopAndKeep() }.getOrDefault("")
        } else {
            runCatching { manual.stopAndKeepAndAwait() }
                .getOrElse { _state.value.transcript }
        }
        if (expectedGeneration != generation) return
        pcmRecorder.chunkSink = null
        collectJob?.cancel()
        collectJob = null

        val text = detectStopSuffix(rawText).text
        val wav = recSession
        recSession = null
        val finishResult = runCatching { wav?.let { recorder.finish(it) } }
        val finished = finishResult.getOrNull()
        val hasAudio = finished != null && finished.sampleCount > 0
        if (finished != null && !hasAudio) {
            // Движок не отдал PCM (например, системный распознаватель): пустой
            // WAV не оставляем на диске — заметка сохраняется текстом.
            wav?.let { runCatching { recorder.abort(it) } }
        }
        val audioName = if (hasAudio) finished?.fileName else null
        val finishError = finishResult.exceptionOrNull()

        val reason: String? = when {
            error != null -> "Распознавание: ${error.name}"
            finishError != null -> finishError.message ?: "Не удалось закрыть WAV"
            else -> null
        }

        if (text.isBlank() && audioName == null) {
            // Нечего сохранять: пустая сессия не создаёт пустую заметку.
            generation++
            finishing = false
            _state.update {
                it.copy(
                    active = false,
                    finishing = false,
                    phase = ManualPhase.Idle,
                    level = 0f,
                    startedAt = null,
                    error = reason,
                    notice = VoiceNoteNotice.Failed(draftKept = false, reason = reason ?: "Пустая запись"),
                )
            }
            return
        }

        val saved = runCatching {
            store.create(VoiceNoteDraft(text = text, audioFileName = audioName))
        }
        generation++
        finishing = false
        val note = saved.getOrNull()
        if (note != null) {
            val notice = if (reason != null) {
                VoiceNoteNotice.Failed(draftKept = true, reason = reason)
            } else {
                VoiceNoteNotice.Saved(note.id, note.isDraft)
            }
            _state.update {
                it.copy(
                    active = false,
                    finishing = false,
                    phase = ManualPhase.Idle,
                    level = 0f,
                    transcript = text,
                    startedAt = null,
                    speechError = null,
                    notes = store.list(),
                    error = reason,
                    notice = notice,
                )
            }
            return
        }
        // Черновик на диске мог остаться целым (например, упал только vault):
        // ищем его в восстановленном индексе и сообщаем об ошибке без потери текста.
        val failure = saved.exceptionOrNull()
        val failureReason = failure?.message ?: reason ?: "Не удалось сохранить заметку"
        val kept = store.list().any {
            it.isDraft && it.text == text.trim() && it.audioFileName == audioName
        }
        _state.update {
            it.copy(
                active = false,
                finishing = false,
                phase = ManualPhase.Idle,
                level = 0f,
                transcript = text,
                startedAt = null,
                speechError = null,
                notes = store.list(),
                error = failureReason,
                notice = VoiceNoteNotice.Failed(draftKept = kept, reason = failureReason),
            )
        }
    }

    private fun pcm16ToShorts(bytes: ByteArray): ShortArray {
        val samples = bytes.size / 2
        val out = ShortArray(samples)
        for (i in 0 until samples) {
            val lo = bytes[i * 2].toInt() and 0xFF
            val hi = bytes[i * 2 + 1].toInt()
            out[i] = ((hi shl 8) or lo).toShort()
        }
        return out
    }
}
