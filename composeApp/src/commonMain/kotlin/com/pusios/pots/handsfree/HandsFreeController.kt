package com.pusios.pots.handsfree

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import com.pusios.pots.ui.dynamicui.toSpeakableText
import com.pusios.pots.ui.tts.PotsTextToSpeech
import com.pusios.pots.ui.tts.sayChunked
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import nl.marc_apps.tts.errors.TextToSpeechSynthesisInterruptedError
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** What the hands-free loop is currently doing. */
enum class HandsFreeStatus {
    /** The mode is switched off. */
    Idle,

    /** Waiting for the user to say something. */
    Listening,

    /** The transcript was sent; the agent is working on it. */
    Thinking,

    /** The agent's reply is being spoken. */
    Speaking,

    /** The loop is paused after an error; it can be resumed with the button. */
    Error,

    /**
     * The microphone is closed on purpose and the session is still on screen.
     *
     * Distinct from [Error] because nothing failed — the plate keeps its text and
     * its frozen clock, and the button offers to resume rather than to retry.
     */
    Paused,

    /**
     * Nothing was recognised. Shown for a moment, then the loop listens again
     * on its own: a missed phrase is part of a dialogue, not a failure. A status
     * of its own rather than [Error], because the chat pauses the loop on Error.
     */
    NoMatch,
}

/**
 * The phase the recording indicator shows. Finer-grained than [HandsFreeStatus]:
 * the loop is [HandsFreeStatus.Listening] for the whole session, while the strip
 * has to say whether speech is being heard and whether the engine is finalising.
 */
enum class RecordingPhase {
    /**
     * The engine is measuring the room — about half a second at the start of a
     * session. Speech cannot be told from background before that, so the
     * indicator says what it is doing instead of showing a live wave that means
     * nothing yet.
     */
    Calibrating,

    /** The microphone is open, nothing above the speech threshold yet. */
    Listening,

    /** Audio above the speech threshold is arriving, or a partial transcript is in. */
    SpeechDetected,

    /** The engine decided the utterance ended and is producing the final text. */
    Finalising,

    /**
     * The transcript is final and the loop is handing it over to be sent
     * right away — there is no hold-back window: 3000 ms is the engine's own
     * end-of-speech silence. The composer already shows the phrase.
     */
    Sending,

    /** The session failed; [HandsFreeRecording.error] says why. */
    Error,

    /**
     * The microphone is closed but the session is still on screen.
     *
     * A pause is not the end: the text spoken so far is already in the composer,
     * the plate stays where it is with its clock frozen, and the same button
     * resumes into a new recognition session that appends to that text. Only
     * Stop ends the session and hands the field over to the keyboard.
     */
    Paused,
    ;

    /** True while the microphone is open and the engine is listening to it. */
    val isLive: Boolean
        get() = this == Calibrating || this == Listening || this == SpeechDetected
}

/**
 * One snapshot of the recording indicator.
 *
 * [startedAt] is a monotonic mark rather than a millisecond value: the LED timer
 * counts from it, so it must be immune to wall-clock jumps.
 */
@Immutable
data class HandsFreeRecording(
    val phase: RecordingPhase,
    val level: Float,
    val startedAt: TimeMark,
    val error: SpeechToTextError? = null,
    /**
     * The measured background of the room, `0..1`, or null before the engine
     * has finished measuring it. Drives the wave's scale and the «шумно» hint.
     */
    val noiseFloor: Float? = null,
    /**
     * Time already listened before this stretch of the session, in milliseconds.
     *
     * Pausing and resuming starts a new recognition session, and the LED clock
     * must not fall back to `0:00` when it does: the plate shows how long this
     * dictation has been listened to, not how old the current socket is. The
     * paused time itself is not counted — a frozen clock that jumps forward on
     * resume would claim the microphone was open while it was not.
     */
    val elapsedOffsetMs: Long = 0L,
)

/**
 * The spoken command that sends the phrase without waiting for the engine's
 * end-of-speech: the rest of the recognised text goes out as soon as «Выполняй»
 * is heard, so the user never reaches for the send button.
 */
internal const val SEND_TRIGGER_PHRASE = "выполняй"

/**
 * Takes [SEND_TRIGGER_PHRASE] out of a recognised phrase.
 *
 * Returns null when the trigger is not there. Returns the rest of the phrase
 * with surrounding punctuation stripped — an empty string means the user said
 * only «Выполняй», and there is nothing to send. The match is case-insensitive
 * and whole-word: a word that merely begins like the trigger stays untouched.
 */
internal fun stripSendTrigger(text: String): String? {
    val lower = text.lowercase()
    val index = lower.indexOf(SEND_TRIGGER_PHRASE)
    if (index < 0) return null
    val end = index + SEND_TRIGGER_PHRASE.length
    if (index > 0 && lower[index - 1].isLetterOrDigit()) return null
    if (end < lower.length && lower[end].isLetterOrDigit()) return null
    return text.removeRange(index, end).trim { !it.isLetterOrDigit() }
}

/**
 * Drives the hands-free dialogue: listen → send → wait → speak → listen.
 *
 * The controller owns the *voice* side of the conversation only. Sending the transcript and
 * observing the reply stay with the chat layer, which knows the conversation state.
 *
 * Three design points worth spelling out:
 *
 * * The recognizer and the synthesizer never run at the same time. Running them together
 *   makes the recognizer transcribe the agent's own voice, which would make the agent
 *   interrupt itself. Barge-in is therefore handled by [interrupt], which stops the speech
 *   first and only then opens the microphone.
 * * Every recognition session carries an id. Callbacks of a session that has been superseded
 *   (cancelled because the user interrupted, or because a new session started) are ignored,
 *   so a late "no match" from the old session cannot derail the loop.
 * * The watchdog measures *inactivity*, not phrase length. A healthy session reports partial
 *   results and microphone levels while the user talks, and every such report re-arms it; a
 *   dead service reports nothing and is failed after [LISTEN_TIMEOUT_MS]. A phrase of any
 *   length is recognised in full.
 * * A final transcript is sent the moment the engine hands it over (the 3000 ms
 *   budget is the engine's own end-of-speech silence, not an extra hold), and
 *   exactly once per session: the session is closed before submitting, so a
 *   late second result of the same session is dropped by the session id.
 */
@Stable
class HandsFreeController(
    private val scope: CoroutineScope,
    private val textToSpeech: PotsTextToSpeech?,
    private val speechToText: SpeechToText?,
    private val onSubmit: (String) -> Unit,
    /**
     * Asks for the microphone permission, returning whether it was granted.
     *
     * The default implementation assumes the permission is already there, which is the case
     * on platforms without runtime permissions.
     */
    private val requestMicrophonePermission: suspend () -> Boolean = { true },
) {
    private val _status = MutableStateFlow(HandsFreeStatus.Idle)
    val status: StateFlow<HandsFreeStatus> = _status.asStateFlow()

    private val _transcript = MutableStateFlow("")
    val transcript: StateFlow<String> = _transcript.asStateFlow()

    private val _error = MutableStateFlow<SpeechToTextError?>(null)
    val error: StateFlow<SpeechToTextError?> = _error.asStateFlow()

    private val _recording = MutableStateFlow<HandsFreeRecording?>(null)

    /**
     * What the recording indicator shows, or null when there is no session to
     * show. In [RecordingPhase.Error] it stays non-null on purpose: the reason
     * and the retry have to remain on screen until the user acts.
     */
    val recording: StateFlow<HandsFreeRecording?> = _recording.asStateFlow()

    private var speakJob: Job? = null
    private var listenWatchdog: Job? = null

    /**
     * Отложенное переоткрытие микрофона после «не расслышал» (двухсекундное окно
     * [NO_MATCH_NOTICE_MS]).
     *
     * Живёт, только пока фаза [HandsFreeStatus.NoMatch]: речь, пауза, стоп и
     * любая новая сессия его отменяют. Иначе таймер сработал бы посреди речи
     * ассистента и открыл распознаватель поверх синтезатора — микрофон снова
     * услышал бы собственный голос.
     */
    private var noMatchRetry: Job? = null
    private var spokenMessageId: String? = null
    private var stopAfterReply: Boolean = false
    private var sessionId = 0

    /**
     * The recognizer session is open and the microphone is capturing the user's
     * speech right now.
     *
     * Единственный источник правды о том, что микрофон занят речью: пока он
     * поднят, синтезатор молчит (и наоборот — речь закрывает сессию первой).
     * Флаг держится на всех входах/выходах STT-сессии ниже, поэтому вторая
     * «книга учёта» микрофона не нужна.
     */
    private var capturing: Boolean = false

    /** True while a recognition session is open and capturing the user's speech. */
    val isCapturing: Boolean get() = capturing

    /**
     * Ответ, пришедший во время ручной диктовки: микрофон захватывает речь
     * пользователя, и озвучка его не прерывает. Ответ не теряется — он звучит,
     * когда запись закончилась штатно ([finishListening] / [sendNow]).
     */
    private var deferredReply: String? = null

    /**
     * Возвращать ли микрофон в прослушивание после озвучки. У ручной диктовки
     * своего микрофона после ответа нет: он не должен открываться сам.
     */
    private var speakResumesListening: Boolean = true

    /**
     * Ручной режим: микрофон открыт, автоотправки нет. Финал движка только
     * обновляет transcript; отправка — явный [sendNow]. Признак живёт на
     * контроллере, а не в профиле: профиль ManualDictation может прийти и
     * через отдельный [ManualDictationController].
     */
    private var manualMode: Boolean = false
    val isManualMode: Boolean get() = manualMode

    /**
     * True once this session's engine has reported speech activity of its own
     * ([SpeechToTextListener.onSpeechStart], [SpeechToTextListener.onSpeechEnd],
     * [SpeechToTextListener.onCalibrating]).
     *
     * From then on the engine owns the decision and the controller stops
     * inferring it from the level. The two disagree by construction: the
     * engine's level is relative to the measured room, and the controller's
     * threshold is the absolute one the system recognizer reports.
     */
    private var gateOwned = false

    /**
     * Counter of "the session is alive" reports (partials, speech onsets, loud
     * audio frames). The watchdog compares it across ticks instead of reading a
     * clock, so it works under virtual time in tests.
     */
    private var activityCount = 0L

    /**
     * Text that was in the composer when the current session started.
     *
     * The composer is the source of truth: the indicator writes `draft + transcript`
     * into it, and [submit] sends exactly that, so a message typed before dictating
     * is not replaced by what was said. The composer sets this when a session starts
     * and reads it back for «Отменить и начать заново».
     */
    var dictationDraft: String = ""

    companion object {
        /**
         * How long a recognition session may stay inactive before it counts as
         * hung. A healthy system service reports a result or an error within
         * seconds; a dead one never calls back at all and the loop would sit
         * in Listening forever with a closed microphone (block 8, confirmed
         * by device logs).
         */
        internal const val LISTEN_TIMEOUT_MS = 15_000L

        /** How often the inactivity watchdog looks at [activityCount]. */
        internal const val WATCHDOG_TICK_MS = 1_000L

        /**
         * How long «Не расслышал, повторите» stays up before the microphone
         * reopens by itself (the spec's two seconds).
         */
        internal const val NO_MATCH_NOTICE_MS = 2_000L

        /**
         * DEPRECATED: окно удержания финала перед отправкой снято уточнением
         * archi (HandsFree 3000 мс суммарно — тишина движка, без ещё 2 с).
         * Константа сохранена только чтобы не ломать существующие тесты/ссылки;
         * holdBeforeSend больше её не использует.
         */
        internal const val SUBMIT_WINDOW_MS = 2_000L

        /** Суммарная тишина HandsFree: 3000 мс без речи после слов — одна отправка, без доп. окна. */
        internal const val END_OF_SPEECH_SILENCE_MS = 3_000L
    }

    /**
     * Whether replies are read out loud. The loop follows the chat's speech
     * toggle: with it off the microphone still opens, the agent still answers,
     * and the loop simply goes back to listening without speaking.
     */
    private var speechOutputEnabled: Boolean = true

    /**
     * True when the platform can run the loop at all.
     *
     * A synthesizer is not required: with one the reply is also read out
     * loud, without one the loop still listens and answers and the reply
     * stays on screen (the overlay pill relies on exactly this).
     */
    val isSupported: Boolean get() = speechToText != null

    /** True while the loop is running. */
    val isActive: Boolean get() = _status.value != HandsFreeStatus.Idle

    /** Switches the mode on, or off when it is already running. */
    fun toggle() {
        if (isActive) stop() else start()
    }

    /**
     * Starts the loop by opening the microphone.
     *
     * The microphone permission is requested first — on Android the recognizer is useless
     * without it, and asking at the moment the user opts in is the least surprising moment.
     */
    fun start() = resume()

    /**
     * Отдельная точка входа ручного режима: микрофон + потоковая гипотеза,
     * БЕЗ автоотправки. Финал движка ([SpeechToTextListener.onResult]) только
     * обновляет [transcript]; отправляет только пользователь — [sendNow].
     * Остановка — [finishListening] (текст остаётся в поле) или [stop].
     *
     * Сигнатуры: `fun startManual()`, `fun finishListening()`, `fun sendNow(text: String)`.
     */
    fun startManual() {
        manualMode = true
        stopAfterReply = false
        deferredReply = null
        resume()
    }

    /** Снимает ручной режим (следующий [start] — обычный HandsFree). */
    fun exitManualMode() {
        manualMode = false
    }

    /** Stops the loop, silences the agent and releases the microphone. */
    fun stop() {
        manualMode = false
        // «Stop after this reply» belongs to the session that asked for it: a
        // stopped loop must not carry the flag into the next one.
        stopAfterReply = false
        deferredReply = null
        speakResumesListening = true
        silenceSpeech()
        elapsedCarryMs = 0L
        // The transcript is deliberately kept: the recognised text is already in
        // the composer, and the next session resets the flow anyway.
        _error.value = null
        _recording.value = null
        _status.value = HandsFreeStatus.Idle
        // Закрываем сессию через stop(), не cancel(): движок успевает
        // декодировать удержанный хвост последнего слова, и поздний onResult
        // (Idle) ложится в transcript, не отправляясь.
        finishSession()
    }

    /**
     * Ends the session and keeps what was recognised, without sending it.
     *
     * «Остановить и вставить текст в поле»: the transcript is already in the
     * composer, so the loop only has to let go of the microphone. Nothing is
     * dropped and [onSubmit] is not called. Движок останавливается через stop(),
     * а не cancel(), чтобы удержанный хвост последнего слова успел попасть в
     * transcript. The plate disappears with it — the user is now editing the
     * field, and a recording panel above it would claim the microphone is still
     * open.
     */
    fun finishListening() {
        if (!isActive) return
        manualMode = false
        stopAfterReply = false
        elapsedCarryMs = 0L
        _error.value = null
        _recording.value = null
        _status.value = HandsFreeStatus.Idle
        // Закрытие режима — это и тишина: начавшаяся речь обрывается, а ещё
        // отложенный ответ запустит speakDeferredReply ниже.
        silenceSpeech()
        finishSession()
        // Микрофон свободен — отложенный ответ диктовки звучит теперь.
        speakDeferredReply()
    }

    /**
     * Closes the microphone and keeps the session on screen.
     *
     * The point of a pause is that the room is not what the user wants recorded
     * — someone walked in, a bus went past, the thought is not finished. So the
     * recognizer is released exactly as it is on stop, but the plate stays with
     * its text and a frozen clock, and the same button resumes. What was said so
     * far is untouched: it is already in the composer, and resuming opens a new
     * session that appends to it.
     */
    fun pauseListening() {
        val current = _recording.value ?: return
        if (_status.value == HandsFreeStatus.Paused) return
        // Only a session that is doing something has something to pause: the
        // microphone is open (live) or a final phrase is being handed over (Sending).
        // Finalising and Error have neither.
        if (!current.phase.isLive && current.phase != RecordingPhase.Sending) return
        elapsedCarryMs = current.elapsedOffsetMs + current.startedAt.elapsedNow().inWholeMilliseconds
        // A tap on pause hands the final phrase over as a draft: nothing is sent
        // while the user believes the microphone is closed.
        listenWatchdog?.cancel()
        listenWatchdog = null
        cancelNoMatchRetry()
        sessionId++
        capturing = false
        runCatching { speechToText?.cancel() }
        _error.value = null
        _status.value = HandsFreeStatus.Paused
        // The start mark is kept, not replaced: it is the identity of this
        // dictation for the composer (the field captures its draft when the mark
        // changes), and a pause is not a new dictation.
        _recording.value = current.copy(
            phase = RecordingPhase.Paused,
            level = 0f,
            elapsedOffsetMs = elapsedCarryMs,
        )
    }

    /**
     * Reopens the microphone for a paused session.
     *
     * The transcript is cleared with the new session, so the composer keeps what
     * was already written and the fresh partials are appended to it — the same
     * rule every session follows, which is why a pause never eats a phrase.
     */
    fun resumeListening() {
        if (_status.value != HandsFreeStatus.Paused) return
        if (!isSupported) return
        _error.value = null
        _status.value = HandsFreeStatus.Listening
        listen()
    }

    /**
     * Drops this session's transcript and opens a new session at once.
     *
     * «Отменить и начать заново»: the caller restores the composer to
     * [dictationDraft] first, so only what was said in this session is lost.
     */
    fun restartListening() {
        if (!isSupported) return
        stopSession()
        elapsedCarryMs = 0L
        _error.value = null
        _status.value = HandsFreeStatus.Listening
        listen()
    }

    /**
     * Ends the session and sends [text] immediately.
     *
     * [text] is the whole composer text (draft included), so it is submitted
     * as is — unlike a recognised result, which is appended to [dictationDraft].
     */
    fun sendNow(text: String) {
        if (!isActive) return
        // Новый вопрос перекрывает отложенный ответ прошлого хода.
        deferredReply = null
        stopSession()
        submit(text, appendDraft = false)
    }

    /**
     * Sends the text the composer holds, by the one path that is open right now.
     *
     * While the loop runs, the session has to be closed first: a live session
     * keeps listening, and its own final result would hand the same phrase to
     * the chat a few seconds later, so the user would get the message twice.
     * Ending it here is exactly what «Отправить сейчас» does; with the loop off
     * the chat sends the text itself.
     */
    fun sendComposerText(text: String, ask: (String) -> Unit) {
        if (isActive) sendNow(text) else ask(text)
    }

    /**
     * Asks the loop to stop after the reply currently being spoken finishes.
     *
     * Used when the user says they are done: the last reply is still read out,
     * and then the loop goes idle instead of listening again.
     */
    fun requestStopAfterCurrentReply() {
        stopAfterReply = true
    }

    /**
     * Interrupts the agent mid-sentence and goes back to listening.
     *
     * This is the barge-in: the reply is cut off at the word and the microphone opens, so the
     * user can answer the agent instead of waiting for it to finish.
     */
    fun interrupt() {
        if (!isActive) return
        silenceSpeech()
        _status.value = HandsFreeStatus.Listening
        listen()
    }

    /**
     * Cuts the answer short and opens the microphone.
     *
     * A fresh assistant invocation during speech is a new question, not a
     * request to finish the sentence. Unlike [interrupt] this starts the loop
     * from any state, and unlike [start] it does not go through the permission
     * round-trip — the loop was already running, so the microphone was already
     * granted. Speech stops before the recognizer starts, so the "never both at
     * once" invariant holds; [listen] bumps the session id, so the cancelled
     * answer's callbacks are ignored.
     *
     * [stop] is deliberately not called first: it drops to `Idle`, after which
     * [start] asks for the permission again — an extra round-trip on every
     * invocation.
     */
    fun interruptAndListen() {
        if (!isSupported) return
        silenceSpeech()
        stopSession()
        _error.value = null
        _status.value = HandsFreeStatus.Listening
        listen()
    }

    /** Resumes the loop after an error. */
    fun resume() {
        if (!isSupported) return
        scope.launch {
            if (!requestMicrophonePermission()) {
                _error.value = SpeechToTextError.PermissionDenied
                _status.value = HandsFreeStatus.Error
                return@launch
            }
            _error.value = null
            _status.value = HandsFreeStatus.Listening
            // listen() первой глушит идущую речь: «Повторить» во время ответа
            // не поднимает распознаватель поверх синтезатора.
            listen()
        }
    }

    /**
     * Speaks a new assistant reply and returns to listening.
     *
     * Called for every assistant message that arrives while the loop is running. Messages
     * that were already spoken are skipped, so a re-render (or a tool update that leaves the
     * last assistant message in place) does not make the agent repeat itself.
     */
    fun onAssistantReply(messageId: String, content: String) {
        if (!isActive || messageId == spokenMessageId) return
        // Решение «читать ли ответ» принимается в момент его прихода — одно
        // правило для диалога, ручной диктовки, паузы и ошибки: включённая
        // позже «Озвучка» и пересдача того же id после resumeListening() старый
        // ответ не читают.
        spokenMessageId = messageId
        if (_status.value == HandsFreeStatus.Paused || _status.value == HandsFreeStatus.Error) {
            // Пауза и ошибка — микрофон закрыт намеренно: ни диалог, ни ручная
            // диктовка не начинают речь поверх паузы и не снимают её.
            return
        }
        if (!speechOutputEnabled) {
            // Silent hands-free: the reply is on screen, the loop keeps listening.
            // Ручная диктовка после «Отправить сейчас» тоже в Thinking, но её
            // микрофон закрыт и сессия закончена: без stop() фаза висела бы
            // вечно (живая диктовка сюда не попадает — у неё Listening).
            if (_status.value == HandsFreeStatus.Thinking) {
                val shouldStop = stopAfterReply || manualMode
                stopAfterReply = false
                if (shouldStop) {
                    stop()
                } else {
                    _status.value = HandsFreeStatus.Listening
                    listen()
                }
            }
            return
        }
        if (manualMode) {
            // Ручная диктовка — не разговор: микрофон захватывает речь
            // пользователя, и озвучка поверх записи не начинается. Ответ не
            // теряется: он звучит, когда запись закончилась штатно, либо сразу,
            // если микрофон уже закрыт («Отправить сейчас»).
            if (capturing) {
                deferredReply = content
            } else {
                speakReply(content, resumeListening = false)
            }
            return
        }
        speakReply(content, resumeListening = true)
    }

    /**
     * Говорит [content] и переводит петлю в следующую фазу.
     *
     * Микрофон закрывается до первого сэмпла: пока синтезатор говорит,
     * распознаватель не слушает, иначе голос ассистента распознаётся и уходит
     * в следующий запрос. [resumeListening] = false у ручной диктовки — её
     * микрофон сам не открывается.
     */
    private fun speakReply(content: String, resumeListening: Boolean) {
        // Отложенное «не расслышал → снова слушаю» гасится до речи: иначе через
        // две секунды микрофон открылся бы поверх синтезатора.
        cancelNoMatchRetry()
        closeMicrophoneForSpeech()
        // Прошлая речь обрывается до запуска новой: в динамике один голос.
        silenceSpeech()
        speakResumesListening = resumeListening
        _status.value = HandsFreeStatus.Speaking
        speakJob = scope.launch {
            try {
                textToSpeech?.sayChunked(content.toSpeakableText(), true, true)
            } catch (_: TextToSpeechSynthesisInterruptedError) {
                // Interrupted on purpose — the barge-in path takes over from here.
            } catch (cancelled: CancellationException) {
                // Отменённая речь (новый ответ, стоп, barge-in) — не наша
                // забота: переводить фазу в Listening после неё нельзя, иначе
                // микрофон откроется посреди новой речи или поверх остановки.
                throw cancelled
            } catch (_: Exception) {
                // A speech failure must not break the dialogue loop.
            }
            // Only continue when the agent was not interrupted meanwhile.
            if (_status.value == HandsFreeStatus.Speaking) {
                // Речь закончилась своим ходом: задача больше не идущая, иначе
                // listen() счёл бы её живой речью и отменил.
                speakJob = null
                val shouldStop = stopAfterReply || !speakResumesListening
                stopAfterReply = false
                if (shouldStop) {
                    stop()
                } else {
                    _status.value = HandsFreeStatus.Listening
                    listen()
                }
            }
        }
    }

    /** Закрывает живую STT-сессию перед началом речи и снимает плашку. */
    private fun closeMicrophoneForSpeech() {
        if (capturing) stopSession()
        // Плашка гаснет всегда, даже когда микрофон уже закрыт (фаза NoMatch
        // или Error): её кнопки «Повторить»/«Заново» открывают микрофон, и во
        // время речи их на экране быть не должно.
        _recording.value = null
    }

    /**
     * Тишина: отменяет идущую речь и останавливает синтезатор.
     *
     * Одна точка для всех входов, открывающих микрофон ([listen] зовёт её
     * первой), и для всех стоп-путей: пока синтезатор говорит, распознаватель
     * не поднимается.
     */
    private fun silenceSpeech() {
        speakJob?.cancel()
        speakJob = null
        textToSpeech?.stop()
    }

    /** Отложенный ответ диктовки звучит, как только микрофон отпущен. */
    private fun speakDeferredReply() {
        val pending = deferredReply ?: return
        deferredReply = null
        if (!speechOutputEnabled) return
        speakReply(pending, resumeListening = false)
    }

    /**
     * Follows the chat's speech toggle. Turning it off mid-sentence cuts the
     * speech and reopens the microphone, because the user asked for silence,
     * not for a half-spoken reply.
     */
    fun setSpeechOutputEnabled(enabled: Boolean) {
        if (speechOutputEnabled == enabled) return
        speechOutputEnabled = enabled
        if (!enabled) {
            // Silence is silence: the engine stops even when the status still
            // says Thinking (a reply that began speaking a moment ago), and the
            // chunk loop drops the rest of the answer through stopGeneration.
            deferredReply = null
            silenceSpeech()
            if (_status.value == HandsFreeStatus.Speaking) {
                if (speakResumesListening) {
                    _status.value = HandsFreeStatus.Listening
                    listen()
                } else {
                    // Ручная диктовка: микрофона после ответа нет — сессия закрыта.
                    stop()
                }
            }
        }
    }

    /**
     * Time listened before a pause, waiting to be put back on the clock of the
     * session that resumes. Consumed by [listen] and cleared everywhere else, so
     * it can never leak into an unrelated session.
     */
    private var elapsedCarryMs: Long = 0L

    private fun listen() {
        // Один инвариант для всех входов: распознаватель не поднимается поверх
        // живой речи. «Повторить», «Заново», «Продолжить», бар-ин и новая
        // сессия сначала гасят синтезатор — до первого сэмпла.
        silenceSpeech()
        val recognizer = speechToText ?: return
        // Новая сессия заменяет отложенное после «не расслышал» переоткрытие.
        cancelNoMatchRetry()
        // A new id invalidates the callbacks of the session that is being replaced.
        val id = ++sessionId
        // Whether this session's engine measures the room itself and reports
        // speech starts and ends. Set by the engine's first report, so a
        // session that never gets one keeps the level-based fallback.
        gateOwned = false
        // Best-effort: `cancel()` is asynchronous and does not guarantee the
        // service has stopped by the time `start()` is called. The Android
        // recognizer therefore creates a fresh instance per session instead of
        // relying on this call (see AndroidSpeechToText.start).
        runCatching { recognizer.cancel() }
        // Each session has its own transcript: the previous text is already in
        // the composer, and appending to a stale flow would duplicate it.
        _transcript.value = ""
        _recording.value = HandsFreeRecording(
            phase = RecordingPhase.Listening,
            level = 0f,
            startedAt = TimeSource.Monotonic.markNow(),
            // A resume continues the same dictation, so the clock picks up where
            // the pause froze it instead of restarting at zero.
            elapsedOffsetMs = elapsedCarryMs,
        )
        elapsedCarryMs = 0L
        // Ручной режим живёт до явного stop/finish: watchdog «тишина = сбой»
        // выключен, иначе пауза «думаю, что сказать» убивала бы сессию.
        val isManual = manualMode
        if (!isManual) startListenWatchdog(id)
        val profile = if (isManual) RecognitionProfile.ManualDictation else RecognitionProfile.Dialogue
        capturing = true
        recognizer.start(
            object : SpeechToTextListener {
                override fun onPartial(text: String) {
                    if (id != sessionId) return
                    // Поздний partial закрытой сессии (finishListening/stop без
                    // сдвига id, чтобы принять финальный хвост) не должен
                    // перетирать финал или воскрешать запись.
                    if (_status.value == HandsFreeStatus.Idle) return
                    noteActivity()
                    _transcript.value = text
                    updateRecording { it.copy(phase = RecordingPhase.SpeechDetected) }
                    // «Выполняй» ends the phrase: the rest goes out at once,
                    // without waiting for the engine's end of speech. The
                    // session is replaced first, so the engine's own final
                    // result can no longer race the send. В ручном режиме
                    // автоотправки нет — триггер игнорируется.
                    if (isManual) return
                    val rest = stripSendTrigger(text)
                    if (rest != null && rest.isNotEmpty()) {
                        stopSession()
                        submit(rest, appendDraft = true)
                    }
                }

                override fun onResult(text: String) {
                    if (id != sessionId) return
                    if (isManual || _status.value == HandsFreeStatus.Idle) {
                        // Ручной режим/явно завершённая сессия: финал — только
                        // текст в поле, без автоотправки.
                        _transcript.value = text.trim()
                        return
                    }
                    holdBeforeSend(text)
                }

                override fun onError(error: SpeechToTextError) {
                    if (id != sessionId) return
                    // Хвост закрытой явно сессии не должен возвращать Error.
                    if (_status.value == HandsFreeStatus.Idle) return
                    failSession(error)
                }

                override fun onLevel(level: Float) {
                    if (id != sessionId) return
                    val clamped = level.coerceIn(0f, 1f)
                    // Engines that measure the room decide what speech is and
                    // say so through onSpeechStart/onSpeechEnd; a second guess
                    // from the level would disagree with them (their level is
                    // relative to the room, so the old absolute number sits
                    // below the gate's own onset). The system recognizer has no
                    // such reports, and there the level is the only signal.
                    // A frame this far above the room keeps the watchdog alive
                    // whichever engine is running: the user is talking, and a
                    // long phrase must never be cut.
                    val loud = clamped >= SPEECH_LEVEL_THRESHOLD
                    if (loud) noteActivity()
                    updateRecording { current ->
                        current.copy(
                            level = clamped,
                            phase = if (!gateOwned && loud && current.phase != RecordingPhase.Calibrating) {
                                RecordingPhase.SpeechDetected
                            } else {
                                current.phase
                            },
                        )
                    }
                }

                override fun onSpeechStart() {
                    if (id != sessionId) return
                    gateOwned = true
                    noteActivity()
                    updateRecording { it.copy(phase = RecordingPhase.SpeechDetected) }
                }

                override fun onSpeechEnd() {
                    if (id != sessionId) return
                    gateOwned = true
                    noteActivity()
                    updateRecording {
                        // The phrase is still being recorded; the wave simply
                        // drops back to the room. Only the phase moves.
                        if (it.phase == RecordingPhase.SpeechDetected) {
                            it.copy(phase = RecordingPhase.Listening)
                        } else {
                            it
                        }
                    }
                }

                override fun onCalibrating() {
                    if (id != sessionId) return
                    gateOwned = true
                    updateRecording { it.copy(phase = RecordingPhase.Calibrating, level = 0f) }
                }

                override fun onNoiseFloor(level: Float) {
                    if (id != sessionId) return
                    updateRecording { it.copy(noiseFloor = level.coerceIn(0f, 1f)) }
                }

                override fun onFinalising() {
                    if (id != sessionId) return
                    noteActivity()
                    updateRecording { it.copy(phase = RecordingPhase.Finalising, level = 0f) }
                }
            },
            profile,
        )
    }

    /**
     * Fails a session visibly, keeping what was already recognised.
     *
     * The text is not cleared: it is in the composer, and an error is not a
     * reason to throw away what the user said. «No match» gets its own status
     * so the loop reopens the microphone by itself after the notice; every
     * other reason pauses the loop until the user retries.
     */
    private fun failSession(error: SpeechToTextError) {
        listenWatchdog?.cancel()
        listenWatchdog = null
        capturing = false
        _error.value = error
        updateRecording { it.copy(phase = RecordingPhase.Error, level = 0f, error = error) }
        cancelNoMatchRetry()
        if (error == SpeechToTextError.NoMatch) {
            _status.value = HandsFreeStatus.NoMatch
            val id = sessionId
            noMatchRetry = scope.launch {
                delay(NO_MATCH_NOTICE_MS)
                if (id == sessionId && _status.value == HandsFreeStatus.NoMatch) {
                    noMatchRetry = null
                    _status.value = HandsFreeStatus.Listening
                    listen()
                }
            }
        } else {
            _status.value = HandsFreeStatus.Error
        }
    }

    /** Гасит отложенное после [SpeechToTextError.NoMatch] переоткрытие микрофона. */
    private fun cancelNoMatchRetry() {
        noMatchRetry?.cancel()
        noMatchRetry = null
    }

    /**
     * Fails a session that stopped reporting (block 8): when neither a result
     * nor an error arrives for [LISTEN_TIMEOUT_MS] of inactivity, the hung
     * session is cancelled and the loop drops to Error with a retry, instead of
     * pretending to listen. A session in which the user keeps talking reports
     * partials and levels, which re-arm this loop — a long phrase is never cut.
     */
    private fun startListenWatchdog(id: Int) {
        listenWatchdog?.cancel()
        listenWatchdog = scope.launch {
            var seenActivity = activityCount
            var quietMs = 0L
            while (true) {
                delay(WATCHDOG_TICK_MS)
                if (id != sessionId) return@launch
                if (activityCount != seenActivity) {
                    seenActivity = activityCount
                    quietMs = 0
                } else {
                    quietMs += WATCHDOG_TICK_MS
                }
                if (quietMs < LISTEN_TIMEOUT_MS) continue
                // A session that already moved on (the agent started talking)
                // is not ours to fail.
                if (_status.value != HandsFreeStatus.Listening) return@launch
                runCatching { speechToText?.cancel() }
                failSession(SpeechToTextError.Timeout)
                return@launch
            }
        }
    }

    private fun stopSession() {
        listenWatchdog?.cancel()
        listenWatchdog = null
        cancelNoMatchRetry()
        sessionId++
        capturing = false
        // A dead recognition service throws from cancel() (block 8: the mode
        // could not be switched off) — reaching Idle must not depend on it.
        runCatching { speechToText?.cancel() }
    }

    /**
     * Закрывает текущую сессию без cancel: движок останавливается через
     * [SpeechToText.stop], успевает декодировать удержанный хвост и отдать
     * финальный onResult. sessionId не сдвигается — этот финал ложится в
     * [transcript], не отправляясь (статус уже Idle). Следующий [listen]
     * или [stopSession] сдвинет id и отрежет поздние хвосты.
     */
    private fun finishSession() {
        listenWatchdog?.cancel()
        listenWatchdog = null
        cancelNoMatchRetry()
        capturing = false
        runCatching { speechToText?.stop() }
    }

    private fun noteActivity() {
        activityCount++
    }

    private inline fun updateRecording(block: (HandsFreeRecording) -> HandsFreeRecording) {
        val current = _recording.value ?: return
        _recording.value = block(current)
    }

    /**
     * Финал движка отправляется сразу: суммарные 3000 мс — это тишина движка
     * (RecognitionProfile.endOfSpeechSilenceMs), дополнительного окна нет.
     * Одна сессия = одна отправка: сессия закрывается до submit, поздний
     * onResult той же сессии игнорируется сменой sessionId.
     *
     * Ручной режим ([startManual]) сюда не попадает: его onResult только
     * обновляет transcript, отправка — явный sendNow() пользователя.
     */
    private fun holdBeforeSend(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            _status.value = HandsFreeStatus.Listening
            listen()
            return
        }
        val rest = stripSendTrigger(trimmed)
        _transcript.value = trimmed
        updateRecording { it.copy(phase = RecordingPhase.Sending, level = 0f) }
        if (rest != null && rest.isEmpty()) {
            _status.value = HandsFreeStatus.Listening
            listen()
            return
        }
        stopSession()
        submit(rest ?: trimmed, appendDraft = true)
    }

    /**
     * Hands the recognised text to the chat.
     *
     * [appendDraft] is false for [sendNow], whose argument is already the whole
     * composer text; a recognised result is appended to the draft instead.
     */
    private fun submit(text: String, appendDraft: Boolean) {
        listenWatchdog?.cancel()
        listenWatchdog = null
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            // Nothing to send: keep listening instead of ending the mode.
            _status.value = HandsFreeStatus.Listening
            listen()
            return
        }
        val message = if (appendDraft) joinDictation(dictationDraft, trimmed) else trimmed
        updateRecording { it.copy(phase = RecordingPhase.Sending, level = 0f) }
        _transcript.value = ""
        _status.value = HandsFreeStatus.Thinking
        onSubmit(message)
        _recording.value = null
    }
}

/**
 * Joins the text that was in the composer before dictation with what was said,
 * without gluing words together or adding a space to an empty draft.
 */
internal fun joinDictation(draft: String, spoken: String): String {
    val said = spoken.trim()
    return when {
        draft.isBlank() -> said
        said.isEmpty() -> draft
        draft.last().isWhitespace() -> draft + said
        else -> "$draft $said"
    }
}

/**
 * One write of a running dictation into the composer.
 *
 * [text] is the whole field to show, [tail] the stretch of it that the next
 * partial replaces, and [draft] the field with the dictation taken out — that
 * is, what the user typed.
 *
 * [draft] is returned instead of being left for the caller to subtract:
 * [submit] joins the final transcript to it, and a caller that recomputed it
 * from [text] got it wrong once, which sent every dictated phrase twice
 * whenever the composer already held typed text.
 */
internal data class DictationUpdate(
    val text: String,
    val tail: String,
    val draft: String,
)

/**
 * Writes the running transcript into the composer without eating what the user
 * typed.
 *
 * [tail] is the part of [field] the previous update wrote, so a new transcript
 * replaces exactly that stretch and leaves everything else alone — text typed
 * during the session survives, wherever the cursor was.
 */
internal fun applyDictation(field: String, tail: String, spoken: String): DictationUpdate {
    val index = if (tail.isEmpty()) -1 else field.lastIndexOf(tail)
    val manual = if (index >= 0) field.removeRange(index, index + tail.length) else field
    val written = joinDictation(manual, spoken)
    return DictationUpdate(
        text = written,
        tail = written.removePrefix(manual),
        draft = manual,
    )
}
