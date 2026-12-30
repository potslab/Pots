package com.pusios.pots.handsfree

import com.pusios.pots.ui.chat.History
import com.pusios.pots.ui.chat.PotsVoiceEffect
import com.pusios.pots.ui.chat.PotsVoiceMode
import com.pusios.pots.ui.chat.PotsVoiceState
import com.pusios.pots.ui.chat.PotsVoiceTopBarAction
import com.pusios.pots.ui.chat.ToolCallInfo
import com.pusios.pots.ui.chat.closePotsVoiceMicrophone
import com.pusios.pots.ui.chat.finalSpokenReply
import com.pusios.pots.ui.chat.potsVoiceSelect
import com.pusios.pots.ui.chat.potsVoiceTopBarAction
import com.pusios.pots.ui.tts.PotsTextToSpeech
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The hands-free loop's contract, in two blocks of history.
 *
 * Block 8 (owner): on a phone with a dead system recognition service the mode
 * never listened and never switched off. The device logs showed the service
 * accepting sessions without a single callback, and `SpeechRecognizer.cancel()`
 * throwing when the service died.
 *
 * 3.21.4 (owner): a phrase longer than fifteen seconds was cut in the middle.
 * The watchdog measured the length of the session, not inactivity, and a
 * cancelled session reports neither a result nor an error — so what was said
 * simply vanished. The tests below pin both halves of the fix: the watchdog is
 * re-armed by partials and by microphone levels, and no exit path drops the
 * text that was already recognised.
 *
 * 3.21.8 (owner): the final transcript went to the model the instant the engine
 * produced it, and every assistant message of a turn — reasoning, tool calls,
 * half-streamed text — was read out loud. Now the phrase waits
 * [HandsFreeController.SUBMIT_WINDOW_MS] and a tap on the composer takes it over,
 * and only the answer a finished turn ends with is spoken.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HandsFreeControllerTest {

    private val testDispatcher = StandardTestDispatcher()

    private class FakeStt(
        private val throwOnCancel: Boolean = false,
        /** Общий журнал с TTS: порядок «тишина → микрофон» проверяется по нему. */
        private val events: MutableList<String>? = null,
    ) : SpeechToText {
        override val isAvailable: Boolean = true
        var cancelCalls = 0
        var startCalls = 0
        var stopCalls = 0
        var lastListener: SpeechToTextListener? = null

        /** Если задано, stop() как реальный движок синхронно отдаёт финальный хвост. */
        var stopResult: String? = null

        override fun start(listener: SpeechToTextListener, profile: RecognitionProfile) {
            startCalls++
            lastListener = listener
            events?.add("stt.start")
        }

        override fun stop() {
            stopCalls++
            events?.add("stt.stop")
            stopResult?.let { lastListener?.onResult(it) }
        }

        override fun cancel() {
            cancelCalls++
            events?.add("stt.cancel")
            if (throwOnCancel) throw IllegalStateException("DeadObjectException: recognition service died")
        }
    }

    private class FakeTts(
        private val events: MutableList<String>? = null,
    ) : PotsTextToSpeech {
        override val isAvailable: Boolean = true

        /** Every chunk handed to the synthesizer, in order: «что сказано». */
        val said = mutableListOf<String>()

        /** Сколько раз у синтезатора просили тишины. */
        var stops = 0

        /** Если задано, say() падает как сломанный TTS. */
        var failure: Throwable? = null

        override suspend fun say(text: String, flush: Boolean, interrupt: Boolean) {
            failure?.let { throw it }
            said += text
            events?.add("tts.say")
        }

        override fun stop() {
            stops++
            events?.add("tts.stop")
        }

        override fun close() = Unit
    }

    /** TTS, который «говорит», пока тест не отпустит ворота: состояние видно во время речи. */
    private class GatedTts(
        private val events: MutableList<String>? = null,
    ) : PotsTextToSpeech {
        override val isAvailable: Boolean = true
        val said = mutableListOf<String>()
        val gate = CompletableDeferred<Unit>()
        var stops = 0

        override suspend fun say(text: String, flush: Boolean, interrupt: Boolean) {
            said += text
            events?.add("tts.say")
            gate.await()
        }

        override fun stop() {
            stops++
            events?.add("tts.stop")
        }

        override fun close() = Unit
    }

    private fun controller(
        stt: SpeechToText,
        tts: PotsTextToSpeech = FakeTts(),
        onSubmit: (String) -> Unit = {},
    ): HandsFreeController = HandsFreeController(
        scope = CoroutineScope(SupervisorJob() + testDispatcher),
        textToSpeech = tts,
        speechToText = stt,
        onSubmit = onSubmit,
    )

    /**
     * Речь погасили ПОСЛЕ того, как она началась, и ДО открытия микрофона:
     * `tts.stop` лежит между последним `tts.say` и последним `stt.start`.
     */
    private fun assertSilencedBeforeMicrophone(events: List<String>) {
        val spoke = events.indexOfLast { it == "tts.say" }
        val silenced = events.indexOfLast { it == "tts.stop" }
        val opened = events.indexOfLast { it == "stt.start" }
        assertTrue(
            spoke >= 0 && silenced > spoke && silenced < opened,
            "speech is silenced before the microphone opens, and only after it started: $events",
        )
    }

    @Test
    fun stopReachesIdleEvenWhenCancelThrows() = runTest(testDispatcher) {
        val stt = FakeStt(throwOnCancel = true)
        val controller = controller(stt)
        controller.start()
        runCurrent()
        assertEquals(HandsFreeStatus.Listening, controller.status.value)

        // The exact field failure: cancel() on a dead service throws — the
        // mode must still switch off.
        controller.stop()

        assertEquals(HandsFreeStatus.Idle, controller.status.value)
        assertTrue(controller.error.value == null)
    }

    @Test
    fun stopFromEveryStatusReachesIdle() = runTest(testDispatcher) {
        // Listening
        run {
            val stt = FakeStt()
            val controller = controller(stt)
            controller.start()
            runCurrent()
            controller.stop()
            assertEquals(HandsFreeStatus.Idle, controller.status.value)
        }
        // Thinking (transcript submitted, agent working)
        run {
            val stt = FakeStt()
            val submitted = mutableListOf<String>()
            val controller = controller(stt, onSubmit = { submitted += it })
            controller.start()
            runCurrent()
            stt.lastListener?.onResult("привет")
            advanceTimeBy(HandsFreeController.SUBMIT_WINDOW_MS)
            runCurrent()
            assertEquals(HandsFreeStatus.Thinking, controller.status.value)
            assertEquals(listOf("привет"), submitted)
            controller.stop()
            assertEquals(HandsFreeStatus.Idle, controller.status.value)
        }
        // Error
        run {
            val stt = FakeStt()
            val controller = controller(stt)
            controller.start()
            runCurrent()
            stt.lastListener?.onError(SpeechToTextError.Failed)
            assertEquals(HandsFreeStatus.Error, controller.status.value)
            controller.stop()
            assertEquals(HandsFreeStatus.Idle, controller.status.value)
        }
        // Speaking
        run {
            val stt = FakeStt()
            val controller = controller(stt)
            controller.start()
            runCurrent()
            stt.lastListener?.onResult("привет")
            controller.onAssistantReply("m1", "ответ")
            assertEquals(HandsFreeStatus.Speaking, controller.status.value)
            controller.stop()
            assertEquals(HandsFreeStatus.Idle, controller.status.value)
        }
    }

    @Test
    fun deadServiceWithoutCallbacksTimesOutOfListening() = runTest(testDispatcher) {
        val stt = FakeStt() // start() records the listener but nothing ever fires
        val controller = controller(stt)
        controller.start()
        runCurrent()
        assertEquals(HandsFreeStatus.Listening, controller.status.value)

        advanceTimeBy(HandsFreeController.LISTEN_TIMEOUT_MS + 100)
        runCurrent()

        assertEquals(HandsFreeStatus.Error, controller.status.value, "a hung session must fail visibly")
        assertEquals(SpeechToTextError.Timeout, controller.error.value, "«сервис завис» is its own reason")
        assertEquals(RecordingPhase.Error, controller.recording.value?.phase)
    }

    @Test
    fun resultBeforeTimeoutCancelsWatchdog() = runTest(testDispatcher) {
        val stt = FakeStt()
        val controller = controller(stt)
        controller.start()
        runCurrent()
        stt.lastListener?.onResult("привет")
        advanceTimeBy(HandsFreeController.SUBMIT_WINDOW_MS)
        runCurrent()
        assertEquals(HandsFreeStatus.Thinking, controller.status.value)

        advanceTimeBy(HandsFreeController.LISTEN_TIMEOUT_MS + 100)
        runCurrent()

        assertEquals(HandsFreeStatus.Thinking, controller.status.value, "the watchdog must not override a live session")
    }

    @Test
    fun partialsKeepALongSessionAlive() = runTest(testDispatcher) {
        val stt = FakeStt()
        val controller = controller(stt)
        controller.start()
        runCurrent()

        // Forty seconds of speech, reported the way a real engine reports it: a
        // new partial every five seconds. Under the old fixed 15 s timeout the
        // session was cancelled after the third one and the phrase was lost.
        for (second in 1..8) {
            advanceTimeBy(5_000)
            stt.lastListener?.onPartial("слово $second")
        }
        runCurrent()

        assertEquals(HandsFreeStatus.Listening, controller.status.value, "a talking session is never timed out")
        assertNull(controller.error.value)
        assertEquals("слово 8", controller.transcript.value)
    }

    @Test
    fun microphoneLevelsAlsoKeepTheSessionAlive() = runTest(testDispatcher) {
        val stt = FakeStt()
        val controller = controller(stt)
        controller.start()
        runCurrent()

        // The system recognizer may deliver levels without partials (its partial
        // results are implementation-defined). Forty seconds of loud audio is
        // still a session in which the user is talking.
        for (tick in 1..40) {
            advanceTimeBy(1_000)
            stt.lastListener?.onLevel(0.8f)
        }
        runCurrent()

        assertEquals(HandsFreeStatus.Listening, controller.status.value)
        assertEquals(RecordingPhase.SpeechDetected, controller.recording.value?.phase)
        assertEquals(0.8f, controller.recording.value?.level)
    }

    @Test
    fun aTimeoutKeepsWhatWasAlreadyRecognised() = runTest(testDispatcher) {
        val stt = FakeStt()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })
        controller.start()
        runCurrent()
        stt.lastListener?.onPartial("привет как дела")

        // The partial re-arms the watchdog: the session was alive when it came in.
        advanceTimeBy(HandsFreeController.LISTEN_TIMEOUT_MS)
        runCurrent()
        assertEquals(
            HandsFreeStatus.Listening,
            controller.status.value,
            "a partial resets the inactivity clock",
        )

        // …and then the engine goes quiet for the full timeout.
        advanceTimeBy(HandsFreeController.WATCHDOG_TICK_MS * 2)
        runCurrent()

        assertEquals(HandsFreeStatus.Error, controller.status.value)
        assertEquals("привет как дела", controller.transcript.value, "the recognised text must not be dropped")
        assertTrue(submitted.isEmpty(), "a failed session does not send anything by itself")
        assertEquals(RecordingPhase.Error, controller.recording.value?.phase)
    }

    @Test
    fun anErrorKeepsTheTranscriptAndSaysWhy() = runTest(testDispatcher) {
        val stt = FakeStt()
        val controller = controller(stt)
        controller.start()
        runCurrent()
        stt.lastListener?.onPartial("проверка связи")

        stt.lastListener?.onError(SpeechToTextError.Unavailable)

        assertEquals(HandsFreeStatus.Error, controller.status.value)
        assertEquals(SpeechToTextError.Unavailable, controller.error.value)
        assertEquals("проверка связи", controller.transcript.value)
        assertEquals(SpeechToTextError.Unavailable, controller.recording.value?.error)
    }

    @Test
    fun noMatchIsAnnouncedAndThenListensAgain() = runTest(testDispatcher) {
        val stt = FakeStt()
        val controller = controller(stt)
        controller.start()
        runCurrent()
        assertEquals(1, stt.startCalls)

        stt.lastListener?.onError(SpeechToTextError.NoMatch)

        // «Не расслышал, повторите» has a status of its own: the chat pauses the
        // loop on Error, and a missed phrase must not pause anything.
        assertEquals(HandsFreeStatus.NoMatch, controller.status.value)
        assertEquals(SpeechToTextError.NoMatch, controller.error.value)

        advanceTimeBy(HandsFreeController.NO_MATCH_NOTICE_MS + 100)
        runCurrent()

        assertEquals(HandsFreeStatus.Listening, controller.status.value, "the loop reopens the microphone by itself")
        assertEquals(2, stt.startCalls, "exactly one new session after the notice")
    }

    @Test
    fun aTapDuringTheNoMatchNoticeDoesNotOpenTwoSessions() = runTest(testDispatcher) {
        val stt = FakeStt()
        val controller = controller(stt)
        controller.start()
        runCurrent()
        stt.lastListener?.onError(SpeechToTextError.NoMatch)
        assertEquals(HandsFreeStatus.NoMatch, controller.status.value)

        // The chat's button during the notice: skip the wait and listen now.
        controller.resume()
        runCurrent()
        assertEquals(HandsFreeStatus.Listening, controller.status.value)
        assertEquals(2, stt.startCalls)

        advanceTimeBy(HandsFreeController.NO_MATCH_NOTICE_MS + 100)
        runCurrent()
        assertEquals(2, stt.startCalls, "the pending notice must not add a session on top of the tap's")
    }

    @Test
    fun fullCycleReturnsToListeningAfterReply() = runTest(testDispatcher) {
        val stt = FakeStt()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })

        controller.start()
        runCurrent()
        assertEquals(HandsFreeStatus.Listening, controller.status.value)

        stt.lastListener?.onResult("как дела")
        advanceTimeBy(HandsFreeController.SUBMIT_WINDOW_MS)
        runCurrent()
        assertEquals(HandsFreeStatus.Thinking, controller.status.value)
        assertEquals(listOf("как дела"), submitted)

        controller.onAssistantReply("m1", "Хорошо!")
        runCurrent()

        assertEquals(HandsFreeStatus.Listening, controller.status.value, "after the reply the loop listens again")

        // The reopened session is hung as well (the fake never calls back) — it
        // too must fail visibly instead of pretending to listen.
        advanceTimeBy(HandsFreeController.LISTEN_TIMEOUT_MS + 100)
        runCurrent()
        assertEquals(HandsFreeStatus.Error, controller.status.value)
    }

    @Test
    fun aResultSubmitsTheDraftPlusWhatWasSaid() = runTest(testDispatcher) {
        val stt = FakeStt()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })
        controller.start()
        runCurrent()
        controller.dictationDraft = "Заметка:"
        stt.lastListener?.onPartial("купи хлеб")
        stt.lastListener?.onResult("купи хлеб и молоко")
        advanceTimeBy(HandsFreeController.SUBMIT_WINDOW_MS)
        runCurrent()

        assertEquals(listOf("Заметка: купи хлеб и молоко"), submitted, "text typed before dictation is kept")
        assertEquals(HandsFreeStatus.Thinking, controller.status.value)
        assertEquals("", controller.transcript.value)
        assertNull(controller.recording.value, "the strip leaves once the transcript is sent")
    }

    @Test
    fun recordingPhasesFollowTheSession() = runTest(testDispatcher) {
        val stt = FakeStt()
        val phases = mutableListOf<RecordingPhase?>()
        var controllerRef: HandsFreeController? = null
        val controller = controller(
            stt,
            onSubmit = { phases += controllerRef?.recording?.value?.phase },
        )
        controllerRef = controller

        controller.start()
        runCurrent()
        assertEquals(RecordingPhase.Listening, controller.recording.value?.phase)

        stt.lastListener?.onSpeechStart()
        assertEquals(RecordingPhase.SpeechDetected, controller.recording.value?.phase)

        stt.lastListener?.onFinalising()
        assertEquals(RecordingPhase.Finalising, controller.recording.value?.phase)

        stt.lastListener?.onResult("готово")
        // Финал уходит сразу (3000 мс суммарно — тишина движка, без окна):
        // фаза Sending видна только в момент передачи в onSubmit.
        assertEquals(HandsFreeStatus.Thinking, controller.status.value)
        assertEquals(listOf<RecordingPhase?>(RecordingPhase.Sending), phases, "the strip says «отправляю» while the text is handed over")
        assertNull(controller.recording.value)
    }

    @Test
    fun stopAndKeepDoesNotSubmitAndKeepsTheText() = runTest(testDispatcher) {
        val stt = FakeStt()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })
        controller.start()
        runCurrent()
        stt.lastListener?.onPartial("оставить в поле")

        controller.finishListening()

        assertEquals(HandsFreeStatus.Idle, controller.status.value)
        assertNull(controller.recording.value)
        assertTrue(submitted.isEmpty(), "«Остановить и вставить» must not send")
        assertEquals("оставить в поле", controller.transcript.value)
    }

    @Test
    fun restartDropsTheDictationAndOpensANewSession() = runTest(testDispatcher) {
        val stt = FakeStt()
        val controller = controller(stt)
        controller.start()
        runCurrent()
        stt.lastListener?.onPartial("лишнее")

        controller.restartListening()

        assertEquals(HandsFreeStatus.Listening, controller.status.value)
        assertEquals(RecordingPhase.Listening, controller.recording.value?.phase)
        assertEquals("", controller.transcript.value, "only this session's text is dropped")
        assertEquals(2, stt.startCalls)
    }

    @Test
    fun sendNowSubmitsTheComposerTextAsIs() = runTest(testDispatcher) {
        val stt = FakeStt()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })
        controller.start()
        runCurrent()
        controller.dictationDraft = "черновик"
        stt.lastListener?.onPartial("текст")

        controller.sendNow("черновик текст")

        assertEquals(listOf("черновик текст"), submitted, "the composer text is already complete")
        assertEquals(HandsFreeStatus.Thinking, controller.status.value)
    }

    @Test
    fun theComposerSendButtonSendsOnceAndClosesTheSession() = runTest(testDispatcher) {
        val stt = FakeStt()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })
        controller.start()
        runCurrent()
        controller.dictationDraft = "Заметка:"
        stt.lastListener?.onPartial("купи хлеб")

        // The composer's own send button while the loop is recording. ChatScreen
        // routes it through sendComposerText, so the session is closed first.
        controller.sendComposerText("Заметка: купи хлеб") { submitted += it }

        // The recognizer of the session that was just sent reports its final
        // result anyway — it was not stopped in time. It must add nothing.
        stt.lastListener?.onResult("купи хлеб")

        assertEquals(
            listOf("Заметка: купи хлеб"),
            submitted,
            "the composer's send button must not let the live session send the phrase a second time",
        )
        assertEquals(HandsFreeStatus.Thinking, controller.status.value)
        assertNull(controller.recording.value, "the send ends the session")
    }

    @Test
    fun theComposerSendButtonLetsTheChatSendWhenTheLoopIsOff() = runTest(testDispatcher) {
        val stt = FakeStt()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })

        controller.sendComposerText("привет") { submitted += it }

        assertEquals(listOf("привет"), submitted, "with the loop off the chat sends the text itself")
        assertEquals(0, stt.startCalls, "no microphone is opened")
        assertEquals(HandsFreeStatus.Idle, controller.status.value)
    }

    @Test
    fun joinDictationAppendsWithoutGlueingWords() {
        assertEquals("привет", joinDictation("", " привет "))
        assertEquals("Заметка:", joinDictation("Заметка:", ""))
        assertEquals("Заметка: купи хлеб", joinDictation("Заметка:", "купи хлеб"))
        assertEquals("слово купи хлеб", joinDictation("слово ", "купи хлеб"))
    }

    @Test
    fun dictationReplacesItsOwnTailAndKeepsWhatWasTyped() {
        // First partial: the field had a draft, dictation appends to it.
        val first = applyDictation("Заметка:", "", "купи хлеб")
        assertEquals("Заметка: купи хлеб", first.text)
        assertEquals(" купи хлеб", first.tail)
        assertEquals("Заметка:", first.draft, "the draft is what the user typed, never the dictation")

        // The user types an exclamation mark at the end while still speaking.
        // The next partial replaces only the stretch dictation wrote.
        val second = applyDictation("${first.text}!", first.tail, "купи хлеб и молоко")
        assertEquals(
            "Заметка:! купи хлеб и молоко",
            second.text,
            "nothing typed is dropped, only the dictation tail is replaced",
        )
        assertEquals(" купи хлеб и молоко", second.tail)
        assertEquals("Заметка:!", second.draft)
    }

    @Test
    fun dictationDoesNotDuplicateTheTranscriptWhenTheTailIsGone() {
        // The field no longer contains the previous tail (the user cleared it):
        // the new transcript is appended to what is there, once.
        val update = applyDictation("привет", "", "как дела")
        assertEquals("привет как дела", update.text)
        assertEquals(" как дела", update.tail)

        val afterClear = applyDictation("привет", update.tail, "как дела")
        assertEquals("привет как дела", afterClear.text)
        assertEquals(" как дела", afterClear.tail)
    }

    @Test
    fun theComposerChainSendsTheDictationExactlyOnce() = runTest(testDispatcher) {
        val stt = FakeStt()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })
        controller.start()
        runCurrent()

        // The composer exactly as ChatScreen keeps it: the field text, the
        // stretch the dictation wrote, and the draft the controller joins the
        // final result to. A previous version recomputed the draft from the
        // field and sent the phrase twice when the field held typed text.
        var field = "Заметка:"
        var tail = ""
        controller.dictationDraft = field

        fun writeTranscript(spoken: String) {
            val update = applyDictation(field, tail, spoken)
            field = update.text
            tail = update.tail
            controller.dictationDraft = update.draft
        }

        writeTranscript("купи хлеб")
        assertEquals("Заметка: купи хлеб", field)

        // The user types a symbol while the phrase is still running.
        field += "!"
        writeTranscript("купи хлеб и молоко")
        assertEquals("Заметка:! купи хлеб и молоко", field)

        stt.lastListener?.onResult("купи хлеб и молоко")
        advanceTimeBy(HandsFreeController.SUBMIT_WINDOW_MS)
        runCurrent()

        assertEquals(
            listOf("Заметка:! купи хлеб и молоко"),
            submitted,
            "the message must be exactly what the field showed, with the phrase once",
        )
    }

    @Test
    fun restartRestoresTheDraftWithoutTheDictation() = runTest(testDispatcher) {
        val stt = FakeStt()
        val controller = controller(stt)
        controller.start()
        runCurrent()
        controller.dictationDraft = "Заметка:"

        val update = applyDictation("Заметка:", "", "купи хлеб")
        controller.dictationDraft = update.draft

        // «Отменить и начать заново» puts dictationDraft back into the composer.
        controller.restartListening()

        assertEquals("Заметка:", controller.dictationDraft, "restart must not keep the dropped phrase in the field")
        assertEquals(2, stt.startCalls)
    }

    // --- 3.23 (archi): 3000 мс суммарно без окна, ручной режим без автоотправки ---

    @Test
    fun aFinalPhraseIsSentImmediatelyOnce() = runTest(testDispatcher) {
        val stt = FakeStt()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })
        controller.start()
        runCurrent()

        stt.lastListener?.onResult("как дела")
        runCurrent()

        assertEquals(listOf("как дела"), submitted, "финал уходит сразу: 3000 мс суммарно — тишина движка, окна SUBMIT_WINDOW нет")
        assertEquals(HandsFreeStatus.Thinking, controller.status.value)
    }

    @Test
    fun aSecondFinalResultOfTheSameSessionDoesNotSendTwice() = runTest(testDispatcher) {
        val stt = FakeStt()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })
        controller.start()
        runCurrent()

        stt.lastListener?.onResult("первая")
        runCurrent()
        // Поздний onResult уже закрытой сессии не должен отправить вторую копию.
        stt.lastListener?.onResult("вторая")
        runCurrent()

        assertEquals(listOf("первая"), submitted, "одна сессия — одна отправка")
    }

    @Test
    fun manualModeNeverAutoSubmitsAndKeepsTheText() = runTest(testDispatcher) {
        val stt = FakeStt()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })
        controller.startManual()
        runCurrent()
        assertTrue(controller.isManualMode)

        stt.lastListener?.onPartial("как дела")
        stt.lastListener?.onResult("как дела и молока")
        runCurrent()
        advanceTimeBy(10_000)
        runCurrent()

        assertTrue(submitted.isEmpty(), "ручной режим: финал движка не отправляет")
        assertEquals("как дела и молока", controller.transcript.value)

        controller.finishListening()
        runCurrent()
        assertTrue(submitted.isEmpty(), "finishListening оставляет текст, не отправляет")
        assertEquals("как дела и молока", controller.transcript.value)
        assertEquals(HandsFreeStatus.Idle, controller.status.value)
    }

    @Test
    fun manualFinishListeningFinalisesEngineTailWithoutSending() = runTest(testDispatcher) {
        val stt = FakeStt()
        stt.stopResult = "привет мир"
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })
        controller.startManual()
        runCurrent()
        stt.lastListener?.onPartial("привет ми")
        runCurrent()

        controller.finishListening()
        runCurrent()

        assertEquals(1, stt.stopCalls, "ручное завершение — stop(), а не cancel(): движок финализирует хвост")
        assertEquals("привет мир", controller.transcript.value, "финальный хвост дошёл до transcript")
        assertTrue(submitted.isEmpty(), "финал ручной сессии не отправляется")
        assertEquals(HandsFreeStatus.Idle, controller.status.value)
    }

    @Test
    fun manualFinishedSessionAcceptsLateFinalTailWithoutSending() = runTest(testDispatcher) {
        val stt = FakeStt()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })
        controller.startManual()
        runCurrent()
        stt.lastListener?.onPartial("привет ми")
        runCurrent()

        controller.finishListening()
        runCurrent()
        // Асинхронный движок отдаёт финал после finishListening — сессия та же.
        stt.lastListener?.onResult("привет мир")
        // Запоздалый partial той же закрытой сессии не должен перетереть финал.
        stt.lastListener?.onPartial("привет ми")
        runCurrent()

        assertEquals("привет мир", controller.transcript.value)
        assertTrue(submitted.isEmpty(), "поздний финал завершённой ручной сессии не отправляется")
        assertEquals(HandsFreeStatus.Idle, controller.status.value)
    }

    @Test
    fun finishListeningFinalisesEngineTailWithoutSendingInDialogueMode() = runTest(testDispatcher) {
        val stt = FakeStt()
        stt.stopResult = "привет мир"
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })
        controller.start()
        runCurrent()
        stt.lastListener?.onPartial("привет ми")
        runCurrent()

        controller.finishListening()
        runCurrent()

        assertEquals(1, stt.stopCalls, "finishListening — stop(), не cancel(): хвост последнего слова не теряется")
        assertEquals("привет мир", controller.transcript.value)
        assertTrue(submitted.isEmpty(), "финал, закрытый кнопкой «остановить», не отправляется")
        assertEquals(HandsFreeStatus.Idle, controller.status.value)
    }

    @Test
    fun dialogueFinishAcceptsDelayedEngineFinalWithoutSubmitting() = runTest(testDispatcher) {
        val stt = FakeStt()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })
        controller.start()
        runCurrent()
        stt.lastListener?.onPartial("привет ми")

        controller.finishListening()
        runCurrent()
        // Android Handler.post отдаёт onResult позже, когда статус уже Idle.
        stt.lastListener?.onResult("привет мир")
        runCurrent()

        assertEquals("привет мир", controller.transcript.value)
        assertTrue(submitted.isEmpty(), "поздний финал закрытой сессии не уходит в чат")
        assertEquals(HandsFreeStatus.Idle, controller.status.value)
    }

    @Test
    fun manualRestartKeepsManualModeAndNeverAutoSends() = runTest(testDispatcher) {
        val stt = FakeStt()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })
        controller.startManual()
        runCurrent()
        stt.lastListener?.onPartial("лишнее")

        controller.restartListening()
        runCurrent()

        assertTrue(controller.isManualMode, "повтор прослушивания в ручном режиме остаётся ручным")
        assertEquals(HandsFreeStatus.Listening, controller.status.value)
        stt.lastListener?.onResult("новое")
        runCurrent()
        assertTrue(submitted.isEmpty())
        assertEquals("новое", controller.transcript.value)
    }

    @Test
    fun manualModeSurvivesTwentySecondsOfSilenceWithoutTimeout() = runTest(testDispatcher) {
        val stt = FakeStt()
        val controller = controller(stt)
        controller.startManual()
        runCurrent()

        advanceTimeBy(20_000)
        runCurrent()

        assertEquals(HandsFreeStatus.Listening, controller.status.value, "ручной режим без автостопа: 20 с тишины не Error")
        assertNull(controller.error.value)
        assertEquals(RecordingPhase.Listening, controller.recording.value?.phase)
    }

    @Test
    fun manualModeSendsOnlyViaExplicitSendNow() = runTest(testDispatcher) {
        val stt = FakeStt()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })
        controller.startManual()
        runCurrent()
        controller.dictationDraft = ""

        stt.lastListener?.onResult("привет")
        runCurrent()
        assertTrue(submitted.isEmpty())

        controller.sendNow("привет")
        runCurrent()
        assertEquals(listOf("привет"), submitted, "отправляет только явное действие пользователя")
    }

    @Test
    fun leavingTheScreenStopsTheLoop() = runTest(testDispatcher) {
        val stt = FakeStt()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })
        controller.start()
        runCurrent()
        stt.lastListener?.onResult("не отправляй")
        runCurrent()

        // onDispose экрана: петля умирает. Финал уже ушёл один раз синхронно
        // (без окна), stop не должен открыть вторую сессию и не должен дублировать.
        controller.stop()
        runCurrent()
        advanceTimeBy(HandsFreeController.SUBMIT_WINDOW_MS * 2)
        runCurrent()

        assertEquals(listOf("не отправляй"), submitted, "один финал — одна отправка")
        assertEquals(HandsFreeStatus.Idle, controller.status.value)
    }

    @Test
    fun intermediateStepsOfATurnAreNeverSpoken() = runTest(testDispatcher) {
        val stt = FakeStt()
        val tts = FakeTts()
        val controller = controller(stt, tts)
        controller.start()
        runCurrent()
        stt.lastListener?.onResult("сколько будет два плюс два")
        advanceTimeBy(HandsFreeController.SUBMIT_WINDOW_MS)
        runCurrent()

        // A whole turn as the chat builds it: reasoning, then a tool-call request,
        // then the tool's row, then the answer. The decision of what to speak is
        // the chat's own — `finalSpokenReply(!isLoading)` — so the test drives the
        // same function the effect does instead of copying its rules.
        val history = mutableListOf<History>()
        fun effect(turnFinished: Boolean) {
            history.finalSpokenReply(turnFinished)?.let { controller.onAssistantReply(it.id, it.content) }
        }

        history += History(id = "h1", role = History.Role.ASSISTANT, content = "думаю", isThinking = true)
        effect(turnFinished = false)
        history += History(
            id = "h2",
            role = History.Role.ASSISTANT,
            content = "",
            toolCalls = persistentListOf(ToolCallInfo(id = "c1", name = "search", arguments = "{}")),
        )
        effect(turnFinished = false)
        history += History(id = "h3", role = History.Role.TOOL, content = "результат поиска", toolName = "search")
        effect(turnFinished = false)
        history += History(id = "h4", role = History.Role.ASSISTANT, content = "Четыре")
        // Streaming: the text is already in the history, the turn is not finished.
        effect(turnFinished = false)
        runCurrent()

        assertTrue(tts.said.isEmpty(), "nothing of an unfinished turn is read out loud")

        // The turn ends — now, and only now, the answer is spoken.
        effect(turnFinished = true)
        runCurrent()

        assertEquals(listOf("Четыре"), tts.said)
        assertEquals(HandsFreeStatus.Listening, controller.status.value, "after the reply the loop listens again")
    }

    @Test
    fun aTurnThatEndsOnAToolCallHasNoAnswerToSpeak() {
        val history = listOf(
            History(
                id = "a1",
                role = History.Role.ASSISTANT,
                content = "Секунду, проверю",
                toolCalls = persistentListOf(ToolCallInfo(id = "c1", name = "search", arguments = "{}")),
            ),
        )

        assertNull(history.finalSpokenReply(turnFinished = true), "a tool-call request is not an answer")
    }

    @Test
    fun theSameFinalAnswerIsNeverSpokenTwice() = runTest(testDispatcher) {
        val stt = FakeStt()
        val tts = FakeTts()
        val controller = controller(stt, tts)
        controller.start()
        runCurrent()
        stt.lastListener?.onResult("привет")
        advanceTimeBy(HandsFreeController.SUBMIT_WINDOW_MS)
        runCurrent()

        controller.onAssistantReply("m1", "Привет!")
        runCurrent()
        assertEquals(listOf("Привет!"), tts.said)

        // The effect restarts on the same last answer (a re-render, a tool update
        // that leaves it in place): the agent must not repeat itself.
        controller.onAssistantReply("m1", "Привет!")
        runCurrent()
        assertEquals(listOf("Привет!"), tts.said, "one answer — one reading")
    }

    @Test
    fun aSpeechFailureStillReopensTheMicrophone() = runTest(testDispatcher) {
        val stt = FakeStt()
        val tts = FakeTts().apply { failure = IllegalStateException("tts broken") }
        val controller = controller(stt, tts)
        controller.start()
        runCurrent()
        stt.lastListener?.onResult("привет")
        runCurrent()

        controller.onAssistantReply("m1", "ответ")
        runCurrent()

        assertEquals(HandsFreeStatus.Listening, controller.status.value, "сбой TTS не ломает петлю прослушивания")
        assertEquals(2, stt.startCalls, "после сбоя TTS микрофон снова открывается")
    }

    @Test
    fun theCalibrationWindowIsShownAsSuch() = runTest(testDispatcher) {
        val stt = FakeStt()
        val controller = controller(stt)
        controller.start()
        runCurrent()

        stt.lastListener?.onCalibrating()
        runCurrent()
        assertEquals(RecordingPhase.Calibrating, controller.recording.value?.phase)

        // A loud frame during calibration does not pretend to be speech.
        stt.lastListener?.onLevel(0.9f)
        runCurrent()
        assertEquals(RecordingPhase.Calibrating, controller.recording.value?.phase)

        stt.lastListener?.onNoiseFloor(0.45f)
        stt.lastListener?.onSpeechStart()
        runCurrent()
        assertEquals(RecordingPhase.SpeechDetected, controller.recording.value?.phase)
        assertEquals(0.45f, controller.recording.value?.noiseFloor)
    }

    @Test
    fun thePhraseContinuesAfterTheVoiceStops() = runTest(testDispatcher) {
        val stt = FakeStt()
        val controller = controller(stt)
        controller.start()
        runCurrent()

        stt.lastListener?.onCalibrating()
        stt.lastListener?.onSpeechStart()
        runCurrent()
        assertEquals(RecordingPhase.SpeechDetected, controller.recording.value?.phase)

        // The user paused. The session is still open and still listening: the
        // end-of-speech silence is the engine's business, not the indicator's.
        stt.lastListener?.onSpeechEnd()
        runCurrent()
        assertEquals(RecordingPhase.Listening, controller.recording.value?.phase)
        assertEquals(HandsFreeStatus.Listening, controller.status.value)
    }

    @Test
    fun anEngineThatMeasuresTheRoomDecidesWhatSpeechIs() = runTest(testDispatcher) {
        val stt = FakeStt()
        val controller = controller(stt)
        controller.start()
        runCurrent()

        // Calibration reported: from now on a level above the absolute
        // threshold is not by itself "speech" — on a street it is the street.
        stt.lastListener?.onCalibrating()
        stt.lastListener?.onNoiseFloor(0.62f)
        runCurrent()
        stt.lastListener?.onLevel(0.9f)
        runCurrent()

        assertEquals(
            RecordingPhase.Calibrating,
            controller.recording.value?.phase,
            "the level alone does not claim speech once the engine owns the decision",
        )
    }

    @Test
    fun theSendTriggerIsStrippedCaseAndPunctuationBlind() {
        assertEquals(null, stripSendTrigger("какая погода"))
        assertEquals("какая погода", stripSendTrigger("какая погода, выполняй"))
        assertEquals("какая погода", stripSendTrigger("Выполняй, какая погода"))
        assertEquals("", stripSendTrigger("Выполняй!"), "the command alone carries no request")
        assertEquals(null, stripSendTrigger("выполняйте"), "a word that merely begins like the trigger stays")
    }

    @Test
    fun aSendTriggerInAPartialSendsAtOnce() = runTest(testDispatcher) {
        val stt = FakeStt()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })
        controller.start()
        runCurrent()
        assertEquals(HandsFreeStatus.Listening, controller.status.value)

        // The engine keeps talking (partials) and never reports its own end of
        // speech — «Выполняй» has to end the phrase and send the rest now, with
        // no wait for the window and no tap on the send button.
        stt.lastListener?.onPartial("какая погода в краснодаре выполняй")
        runCurrent()

        assertEquals(HandsFreeStatus.Thinking, controller.status.value)
        assertEquals(listOf("какая погода в краснодаре"), submitted, "the command is not sent to the agent")
        assertNull(controller.recording.value, "the strip leaves once the transcript is sent")
    }

    @Test
    fun aSendTriggerInAResultSendsWithoutTheWindow() = runTest(testDispatcher) {
        val stt = FakeStt()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })
        controller.start()
        runCurrent()

        stt.lastListener?.onResult("напомни позвонить маме, выполняй")
        runCurrent()

        assertEquals(listOf("напомни позвонить маме"), submitted, "sent before the window, command stripped")
        assertEquals(HandsFreeStatus.Thinking, controller.status.value)
    }

    @Test
    fun aTriggerAloneKeepsListening() = runTest(testDispatcher) {
        val stt = FakeStt()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })
        controller.start()
        runCurrent()

        stt.lastListener?.onPartial("выполняй")
        runCurrent()

        assertTrue(submitted.isEmpty(), "the command alone carries nothing to send")
        assertEquals(HandsFreeStatus.Listening, controller.status.value, "the mode keeps listening")
    }

    @Test
    fun aTriggerInAPartialBeatsTheEngineResult() = runTest(testDispatcher) {
        val stt = FakeStt()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })
        controller.start()
        runCurrent()

        // The trigger already sent the partial; the engine's own final result
        // arrives after the session was replaced and must be dropped, not
        // double-sent.
        stt.lastListener?.onPartial("купи хлеб выполняй")
        runCurrent()
        stt.lastListener?.onResult("купи хлеб выполняй и молоко")
        advanceTimeBy(HandsFreeController.SUBMIT_WINDOW_MS)
        runCurrent()

        assertEquals(listOf("купи хлеб"), submitted, "the result of the replaced session does not send again")
    }

    @Test
    fun pauseClosesTheMicrophoneAndKeepsThePlate() = runTest(testDispatcher) {
        val stt = FakeStt()
        val controller = controller(stt)
        controller.start()
        runCurrent()
        stt.lastListener?.onPartial("купить хлеб")
        runCurrent()
        val cancelsBefore = stt.cancelCalls

        controller.pauseListening()
        runCurrent()

        // The microphone is really closed — a pause that kept recording would be
        // a lie the user cannot see — but the session stays on screen.
        assertEquals(HandsFreeStatus.Paused, controller.status.value)
        assertTrue(stt.cancelCalls > cancelsBefore, "the recognizer must be released")
        assertEquals(RecordingPhase.Paused, controller.recording.value?.phase)
        assertEquals("купить хлеб", controller.transcript.value, "what was said is kept")
    }

    @Test
    fun resumingContinuesTheSameDictation() = runTest(testDispatcher) {
        val stt = FakeStt()
        val controller = controller(stt)
        controller.start()
        runCurrent()
        val startsBefore = stt.startCalls
        stt.lastListener?.onPartial("купить хлеб")
        runCurrent()

        controller.pauseListening()
        runCurrent()
        controller.resumeListening()
        runCurrent()

        // A new recognition session, the same dictation: the transcript starts
        // empty because the composer already holds what was said, and the fresh
        // partials are appended to it there.
        assertEquals(HandsFreeStatus.Listening, controller.status.value)
        assertEquals(startsBefore + 1, stt.startCalls)
        assertEquals(RecordingPhase.Listening, controller.recording.value?.phase)
        assertEquals("", controller.transcript.value)
    }

    @Test
    fun stoppingFromAPauseEndsTheSessionAndKeepsTheText() = runTest(testDispatcher) {
        val stt = FakeStt()
        val controller = controller(stt)
        controller.start()
        runCurrent()
        stt.lastListener?.onPartial("позвонить маме")
        runCurrent()

        controller.pauseListening()
        runCurrent()
        controller.finishListening()
        runCurrent()

        assertEquals(HandsFreeStatus.Idle, controller.status.value)
        assertNull(controller.recording.value, "the plate goes away, the field stays")
        assertEquals("позвонить маме", controller.transcript.value)
    }

    @Test
    fun aPhraseWaitingToBeSentIsNotSentWhenTheUserPauses() = runTest(testDispatcher) {
        val sent = mutableListOf<String>()
        val stt = FakeStt()
        val controller = controller(stt, onSubmit = { sent += it })
        controller.startManual()
        runCurrent()

        // Ручной режим: финал движка — только текст, пауза его не отправляет.
        stt.lastListener?.onResult("привет")
        runCurrent()
        controller.pauseListening()
        advanceTimeBy(HandsFreeController.SUBMIT_WINDOW_MS * 3)
        runCurrent()

        assertTrue(sent.isEmpty(), "a paused recording must not send anything: $sent")
        assertEquals(HandsFreeStatus.Paused, controller.status.value)
    }

    /**
     * Ручная сессия (кнопка «Диктовка») не разбирает команду «Выполняй».
     *
     * Раунд 3 ревью 3.23: режим «Диктовка» запускал hands-free цикл, и триггер
     * уходил прямо в `submit` — фраза летела модели, а поле очищалось. В ручном
     * режиме триггер — обычный текст: ни отправки, ни окна ожидания, микрофон
     * остаётся открыт.
     */
    @Test
    fun aManualSessionIgnoresTheSendTrigger() = runTest(testDispatcher) {
        val stt = FakeStt()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })
        controller.startManual()
        runCurrent()
        assertTrue(controller.isManualMode)

        stt.lastListener?.onPartial("купить хлеб выполняй")
        runCurrent()
        stt.lastListener?.onResult("купить хлеб выполняй")
        advanceTimeBy(HandsFreeController.SUBMIT_WINDOW_MS * 3)
        runCurrent()

        assertTrue(submitted.isEmpty(), "ручная сессия ничего не отправляет: $submitted")
        assertEquals(HandsFreeStatus.Listening, controller.status.value, "hands-free цикл не подхватывает")
        assertEquals(
            "купить хлеб выполняй",
            controller.transcript.value,
            "в ручном режиме триггер — обычный распознанный текст",
        )
    }

    @Test
    fun theNextHandsFreeSessionSendsAfterAManualOne() = runTest(testDispatcher) {
        val stt = FakeStt()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })
        controller.startManual()
        runCurrent()
        stt.lastListener?.onPartial("купить хлеб")
        runCurrent()
        controller.finishListening()
        runCurrent()

        // Ручной режим не должен протекать в следующую hands-free сессию.
        controller.start()
        runCurrent()
        stt.lastListener?.onPartial("какая погода выполняй")
        runCurrent()

        assertEquals(listOf("какая погода"), submitted)
        assertEquals(HandsFreeStatus.Thinking, controller.status.value)
    }

    // --- 3.27.2: микрофон и озвучка взаимоисключающи ---

    /**
     * Главный инвариант. Ответ, пришедший в режиме прослушивания (например,
     * авто-ход «Толпы»), раньше говорил поверх открытого микрофона: распознаватель
     * слышал ассистента и отправлял его текст в следующий запрос. Теперь речь
     * начинается только после закрытия сессии распознавания.
     */
    @Test
    fun aReplyArrivingWhileListeningClosesTheMicrophoneBeforeSpeaking() = runTest(testDispatcher) {
        val stt = FakeStt()
        val tts = GatedTts()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, tts, onSubmit = { submitted += it })
        controller.start()
        runCurrent()
        val listeningListener = stt.lastListener
        assertEquals(HandsFreeStatus.Listening, controller.status.value)
        assertTrue(controller.isCapturing)
        val cancelsBefore = stt.cancelCalls

        controller.onAssistantReply("m1", "Ответ Толпы")

        assertEquals(HandsFreeStatus.Speaking, controller.status.value)
        assertEquals(cancelsBefore + 1, stt.cancelCalls, "the recognizer session is cancelled before the voice starts")
        assertTrue(!controller.isCapturing, "the microphone is closed while the voice speaks")
        assertNull(controller.recording.value, "the recording plate goes with the microphone")
        runCurrent()
        assertEquals(listOf("Ответ Толпы"), tts.said)

        // Голос ассистента, услышанный старым слушателем, не попадает в запрос.
        listeningListener?.onResult("Ответ Толпы")
        listeningListener?.onPartial("Ответ")
        runCurrent()
        assertTrue(submitted.isEmpty(), "the assistant's own voice must not become the next request: $submitted")

        tts.gate.complete(Unit)
        runCurrent()
        assertEquals(HandsFreeStatus.Listening, controller.status.value, "after the reply the loop listens again")
        assertEquals(2, stt.startCalls)
    }

    /**
     * Ручная диктовка не разговор: микрофон захватывает речь пользователя, и
     * приход ответа (реакция Толпы на субагента) её не прерывает. Ответ не
     * теряется — он звучит, когда запись закончилась штатно.
     */
    @Test
    fun aReplyDuringManualDictationWaitsAndKeepsTheRecordingAlive() = runTest(testDispatcher) {
        val stt = FakeStt()
        val tts = FakeTts()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, tts, onSubmit = { submitted += it })
        controller.startManual()
        runCurrent()
        stt.lastListener?.onPartial("мой запрос")
        runCurrent()
        val cancelsBefore = stt.cancelCalls
        val startsBefore = stt.startCalls

        controller.onAssistantReply("m1", "Ответ Толпы")
        runCurrent()

        assertEquals(HandsFreeStatus.Listening, controller.status.value, "the recording keeps running")
        assertEquals(RecordingPhase.SpeechDetected, controller.recording.value?.phase, "the plate is untouched")
        assertEquals(cancelsBefore, stt.cancelCalls, "the live session is not cancelled")
        assertEquals(startsBefore, stt.startCalls, "no second session is opened")
        assertTrue(tts.said.isEmpty(), "no speech over an open microphone")
        assertTrue(submitted.isEmpty(), "the answer is not sent as a phrase")

        controller.finishListening()
        runCurrent()

        assertEquals(listOf("Ответ Толпы"), tts.said, "the deferred answer is read once the mic is released")
        assertEquals(HandsFreeStatus.Idle, controller.status.value)
        assertEquals(startsBefore, stt.startCalls, "manual dictation never reopens the microphone by itself")
        assertTrue(submitted.isEmpty())
    }

    /**
     * После «Отправить сейчас» микрофон уже закрыт: ответ на новый вопрос звучит
     * сразу, а ручная сессия не открывает микрофон заново. Прежний отложенный
     * ответ выбрасывается — новый вопрос его перекрыл.
     */
    @Test
    fun aReplyAfterManualSendIsSpokenAndDoesNotReopenTheMicrophone() = runTest(testDispatcher) {
        val stt = FakeStt()
        val tts = FakeTts()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, tts, onSubmit = { submitted += it })
        controller.startManual()
        runCurrent()
        stt.lastListener?.onPartial("мой вопрос")
        runCurrent()

        controller.onAssistantReply("m0", "старый ответ")
        controller.sendNow("мой вопрос")
        runCurrent()

        assertEquals(listOf("мой вопрос"), submitted)
        assertEquals(HandsFreeStatus.Thinking, controller.status.value)
        assertTrue(tts.said.isEmpty(), "the stale answer is dropped when the user sends a new question")

        controller.onAssistantReply("m1", "новый ответ")
        runCurrent()

        assertEquals(listOf("новый ответ"), tts.said, "the microphone is closed after sendNow")
        assertEquals(HandsFreeStatus.Idle, controller.status.value, "manual dictation does not reopen the microphone")
        assertEquals(1, stt.startCalls)
    }

    /**
     * Тот же ход при выключенной «Озвучке»: ответ не читается, но ручная
     * сессия после «Отправить сейчас» закрывается, а не висит вечно в Thinking.
     */
    @Test
    fun aSilentReplyAfterManualSendClosesTheSessionInsteadOfHangingInThinking() = runTest(testDispatcher) {
        val stt = FakeStt()
        val tts = FakeTts()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, tts, onSubmit = { submitted += it })
        controller.startManual()
        runCurrent()
        stt.lastListener?.onPartial("мой вопрос")
        runCurrent()
        controller.setSpeechOutputEnabled(false)

        controller.sendNow("мой вопрос")
        runCurrent()
        assertEquals(HandsFreeStatus.Thinking, controller.status.value)
        assertEquals(1, stt.startCalls, "the microphone is closed by sendNow")

        controller.onAssistantReply("m1", "ответ")
        runCurrent()

        assertEquals(HandsFreeStatus.Idle, controller.status.value, "the silent reply closes the finished dictation")
        assertFalse(controller.isActive)
        assertFalse(controller.isManualMode, "the manual mode is released with the session")
        assertTrue(tts.said.isEmpty(), "read-aloud is off")
        assertEquals(1, stt.startCalls, "the closed dictation never reopens the microphone")

        // Следующий ответ с включённой «Озвучкой» тоже не воскрешает петлю.
        controller.setSpeechOutputEnabled(true)
        controller.onAssistantReply("m2", "второй ответ")
        runCurrent()
        assertEquals(HandsFreeStatus.Idle, controller.status.value)
        assertTrue(tts.said.isEmpty())
        assertEquals(1, stt.startCalls)
    }

    /**
     * Два ответа подряд: новый голос отменяет предыдущий, и отменённая речь не
     * смеет открыть микрофон посреди новой.
     */
    @Test
    fun aNewReplyCutsTheOldSpeechWithoutReopeningTheMicrophone() = runTest(testDispatcher) {
        val stt = FakeStt()
        val tts = GatedTts()
        val controller = controller(stt, tts)
        controller.start()
        runCurrent()
        val startsBefore = stt.startCalls

        controller.onAssistantReply("m1", "первый")
        runCurrent()
        assertEquals(HandsFreeStatus.Speaking, controller.status.value)

        controller.onAssistantReply("m2", "второй")
        runCurrent()

        assertEquals(HandsFreeStatus.Speaking, controller.status.value)
        assertEquals(startsBefore, stt.startCalls, "the cancelled answer must not reopen the microphone")
        assertTrue(!controller.isCapturing, "the microphone stays closed while the new answer plays")
        assertEquals(listOf("первый", "второй"), tts.said)

        tts.gate.complete(Unit)
        runCurrent()
        assertEquals(HandsFreeStatus.Listening, controller.status.value)
        assertEquals(startsBefore + 1, stt.startCalls)
    }

    @Test
    fun aReplyDuringPauseDoesNotBreakThePause() = runTest(testDispatcher) {
        val stt = FakeStt()
        val tts = FakeTts()
        val controller = controller(stt, tts)
        controller.start()
        runCurrent()
        controller.pauseListening()
        runCurrent()
        val startsBefore = stt.startCalls

        controller.onAssistantReply("m1", "ответ")
        runCurrent()

        assertEquals(HandsFreeStatus.Paused, controller.status.value, "a paused loop is not spoken over")
        assertTrue(tts.said.isEmpty())
        assertEquals(startsBefore, stt.startCalls, "the microphone stays closed on pause")
    }

    @Test
    fun aDeferredReplyIsDroppedWhenReadAloudIsSwitchedOff() = runTest(testDispatcher) {
        val stt = FakeStt()
        val tts = FakeTts()
        val controller = controller(stt, tts)
        controller.startManual()
        runCurrent()
        controller.onAssistantReply("m1", "ответ")
        controller.setSpeechOutputEnabled(false)
        controller.finishListening()
        runCurrent()

        assertTrue(tts.said.isEmpty(), "read-aloud off means silence")
        assertEquals(HandsFreeStatus.Idle, controller.status.value)
    }

    @Test
    fun turningReadAloudOffWhileTheDeferredAnswerSpeaksEndsTheSession() = runTest(testDispatcher) {
        val stt = FakeStt()
        val tts = GatedTts()
        val controller = controller(stt, tts)
        controller.startManual()
        runCurrent()
        controller.onAssistantReply("m1", "ответ")
        controller.finishListening()
        runCurrent()
        assertEquals(HandsFreeStatus.Speaking, controller.status.value)

        controller.setSpeechOutputEnabled(false)
        runCurrent()

        assertEquals(HandsFreeStatus.Idle, controller.status.value, "manual dictation has no microphone to reopen")
        assertEquals(1, stt.startCalls)
    }

    @Test
    fun closingDictationWhileTheDeferredAnswerSpeaksSilencesIt() = runTest(testDispatcher) {
        val stt = FakeStt()
        val tts = GatedTts()
        val controller = controller(stt, tts)
        controller.startManual()
        runCurrent()
        controller.onAssistantReply("m1", "ответ")
        controller.finishListening()
        runCurrent()
        assertEquals(HandsFreeStatus.Speaking, controller.status.value)

        // «Оставить текст» / закрытие чипа во время отложенной речи: режим
        // закрывается, звук обрывается, микрофон не открывается.
        controller.finishListening()
        runCurrent()

        assertEquals(HandsFreeStatus.Idle, controller.status.value)
        assertTrue(!controller.isCapturing)
        assertEquals(1, stt.startCalls, "dictation has no microphone to reopen")
    }

    /**
     * Двухсекундное окно «Не расслышал, повторите» не должно открывать микрофон
     * посреди речи: ответ, пришедший в окно, говорит, а отложенный перезапуск
     * сессии аннулируется. Иначе распознаватель снова слышит ассистента — тот же
     * баг, что и в исходной жалобе.
     */
    @Test
    fun aReplyDuringTheNoMatchNoticeDoesNotReopenTheMicrophoneMidSpeech() = runTest(testDispatcher) {
        val stt = FakeStt()
        val tts = GatedTts()
        val controller = controller(stt, tts)
        controller.start()
        runCurrent()
        stt.lastListener?.onError(SpeechToTextError.NoMatch)
        assertEquals(HandsFreeStatus.NoMatch, controller.status.value)
        assertEquals(RecordingPhase.Error, controller.recording.value?.phase, "the «не расслышал» plate is on screen")
        val startsBefore = stt.startCalls

        controller.onAssistantReply("m1", "Ответ ассистента")
        runCurrent()
        assertEquals(HandsFreeStatus.Speaking, controller.status.value)
        assertFalse(controller.isCapturing)
        // Плашка «не расслышал» несёт кнопки «Повторить»/«Заново», которые
        // открывают микрофон: во время речи её на экране быть не должно.
        assertNull(controller.recording.value, "the error plate goes as soon as the voice starts")

        // Окно NoMatch истекло, пока синтезатор ещё говорит.
        advanceTimeBy(HandsFreeController.NO_MATCH_NOTICE_MS + 100)
        runCurrent()

        assertEquals(HandsFreeStatus.Speaking, controller.status.value, "the NoMatch retry must not fire while the voice speaks")
        assertFalse(controller.isCapturing, "the microphone stays closed while the assistant talks")
        assertEquals(startsBefore, stt.startCalls, "no recognition session is opened over the voice")

        // Речь кончилась — теперь слушаем, и ровно одну новую сессию.
        tts.gate.complete(Unit)
        runCurrent()
        assertEquals(HandsFreeStatus.Listening, controller.status.value)
        assertTrue(controller.isCapturing)
        assertEquals(startsBefore + 1, stt.startCalls)
    }

    @Test
    fun stoppingDuringTheNoMatchNoticeDoesNotReopenTheMicrophone() = runTest(testDispatcher) {
        val stt = FakeStt()
        val controller = controller(stt)
        controller.start()
        runCurrent()
        stt.lastListener?.onError(SpeechToTextError.NoMatch)

        controller.stop()
        advanceTimeBy(HandsFreeController.NO_MATCH_NOTICE_MS + 100)
        runCurrent()

        assertEquals(HandsFreeStatus.Idle, controller.status.value, "a stopped loop stays stopped")
        assertFalse(controller.isCapturing)
        assertEquals(1, stt.startCalls)
    }

    @Test
    fun aReplyDuringAPausedDictationLeavesThePauseAlone() = runTest(testDispatcher) {
        val stt = FakeStt()
        val tts = FakeTts()
        val controller = controller(stt, tts)
        controller.startManual()
        runCurrent()
        stt.lastListener?.onPartial("купить хлеб")
        runCurrent()
        controller.pauseListening()
        runCurrent()
        assertEquals(HandsFreeStatus.Paused, controller.status.value)
        val startsBefore = stt.startCalls

        controller.onAssistantReply("m1", "ответ")
        runCurrent()

        assertEquals(HandsFreeStatus.Paused, controller.status.value, "the pause survives a reply in manual dictation too")
        assertTrue(tts.said.isEmpty(), "no speech while the user holds the dictation paused")
        assertEquals(RecordingPhase.Paused, controller.recording.value?.phase, "the plate stays on screen")
        assertEquals(startsBefore, stt.startCalls, "the microphone stays closed")

        controller.finishListening()
        runCurrent()
        assertTrue(tts.said.isEmpty(), "the reply of a paused dictation is not read afterwards either")
    }

    /**
     * Верхняя кнопка петли при живой ручной диктовке: одним нажатием закрыть
     * диктовку и открыть петлю. Ровно один владелец микрофона, а отложенный
     * ответ диктовки сбрасывается и не звучит поверх нового микрофона.
     */
    @Test
    fun theTopBarLoopButtonTurnsLiveDictationIntoTheLoop() = runTest(testDispatcher) {
        val stt = FakeStt()
        val tts = FakeTts()
        val controller = controller(stt, tts)
        controller.startManual()
        runCurrent()
        stt.lastListener?.onPartial("мой вопрос")
        runCurrent()
        controller.onAssistantReply("m1", "старый ответ")
        assertEquals(1, stt.startCalls)

        val action = potsVoiceTopBarAction(PotsVoiceMode.Dictation, manualDictation = controller.isManualMode)
        assertEquals(PotsVoiceTopBarAction.SwitchDictationToHandsFree, action)
        if (action == PotsVoiceTopBarAction.SwitchDictationToHandsFree) controller.stop()
        controller.toggle()
        runCurrent()

        assertEquals(HandsFreeStatus.Listening, controller.status.value, "one tap opens the loop")
        assertTrue(controller.isCapturing, "the loop owns the microphone")
        assertFalse(controller.isManualMode, "the manual session is closed")
        assertEquals(2, stt.startCalls, "dictation session + exactly one loop session")

        advanceTimeBy(HandsFreeController.NO_MATCH_NOTICE_MS * 2)
        runCurrent()
        assertTrue(tts.said.isEmpty(), "the deferred dictation answer never speaks over the new microphone")
        assertEquals(HandsFreeStatus.Listening, controller.status.value)
    }

    @Test
    fun aReplyArrivingWhileReadAloudIsOffStaysSilentWhenItTurnsOnLater() = runTest(testDispatcher) {
        val stt = FakeStt()
        val tts = FakeTts()
        val controller = controller(stt, tts)
        controller.setSpeechOutputEnabled(false)
        controller.startManual()
        runCurrent()
        controller.onAssistantReply("m1", "ответ")
        controller.setSpeechOutputEnabled(true)
        controller.finishListening()
        runCurrent()

        assertTrue(tts.said.isEmpty(), "the read-aloud decision is made when the reply arrives, same as in the dialogue")
        assertEquals(HandsFreeStatus.Idle, controller.status.value)
    }

    @Test
    fun silentHandsFreeStillListensAfterTheReply() = runTest(testDispatcher) {
        val stt = FakeStt()
        val tts = FakeTts()
        val controller = controller(stt, tts)
        controller.setSpeechOutputEnabled(false)
        controller.start()
        runCurrent()
        stt.lastListener?.onResult("привет")
        runCurrent()
        assertEquals(HandsFreeStatus.Thinking, controller.status.value)

        controller.onAssistantReply("m1", "ответ")
        runCurrent()

        assertEquals(HandsFreeStatus.Listening, controller.status.value, "the loop keeps listening without reading")
        assertTrue(tts.said.isEmpty())
        assertEquals(2, stt.startCalls)
    }

    /**
     * «Повторить» в окне NoMatch/Error не открывает микрофон поверх речи.
     *
     * Раунд 2 ревью 3.27.2: ответ, пришедший после «не расслышал», начинал
     * говорить, а плашка оставалась в фазе Error — tap по «Повторить» звал
     * resume(), который не глушил синтезатор и поднимал распознаватель поверх
     * голоса ассистента (тот же баг, что в исходной жалобе).
     */
    @Test
    fun retryingDuringAReplySilencesTheVoiceBeforeOpeningTheMicrophone() = runTest(testDispatcher) {
        val events = mutableListOf<String>()
        val stt = FakeStt(events = events)
        val tts = GatedTts(events = events)
        val controller = controller(stt, tts)
        controller.start()
        runCurrent()
        stt.lastListener?.onError(SpeechToTextError.NoMatch)
        val startsBefore = stt.startCalls

        controller.onAssistantReply("m1", "Ответ ассистента")
        runCurrent()
        assertEquals(HandsFreeStatus.Speaking, controller.status.value)
        assertNull(controller.recording.value, "no plate, so no retry button to tap")

        // Даже прямой вызов resume() (кнопка) обязан сначала замолчать.
        controller.resume()
        runCurrent()

        assertEquals(HandsFreeStatus.Listening, controller.status.value)
        assertTrue(controller.isCapturing, "the retry opens the microphone — after the voice is gone")
        assertEquals(startsBefore + 1, stt.startCalls)
        assertSilencedBeforeMicrophone(events)

        // Отменённая речь не воскресает и не перетирает фазу после ворот.
        tts.gate.complete(Unit)
        runCurrent()
        assertEquals(HandsFreeStatus.Listening, controller.status.value)
        assertEquals(startsBefore + 1, stt.startCalls, "the cancelled answer never opens a second session")
        assertEquals(listOf("Ответ ассистента"), tts.said, "and it never speaks again")
    }

    @Test
    fun restartingDuringAReplySilencesTheVoiceBeforeOpeningTheMicrophone() = runTest(testDispatcher) {
        val events = mutableListOf<String>()
        val stt = FakeStt(events = events)
        val tts = GatedTts(events = events)
        val controller = controller(stt, tts)
        controller.start()
        runCurrent()
        stt.lastListener?.onError(SpeechToTextError.NoMatch)
        val startsBefore = stt.startCalls

        controller.onAssistantReply("m1", "Ответ ассистента")
        runCurrent()
        assertEquals(HandsFreeStatus.Speaking, controller.status.value)

        // «Заново» из плашки ошибки.
        controller.restartListening()
        runCurrent()

        assertEquals(HandsFreeStatus.Listening, controller.status.value)
        assertTrue(controller.isCapturing)
        assertEquals(startsBefore + 1, stt.startCalls)
        assertSilencedBeforeMicrophone(events)

        tts.gate.complete(Unit)
        runCurrent()
        assertEquals(HandsFreeStatus.Listening, controller.status.value)
        assertEquals(startsBefore + 1, stt.startCalls)
    }

    /**
     * Решение «не читать» на паузе запоминается: тот же id, пересданный после
     * resumeListening() (пересоздание LaunchedEffect), не произносится задним
     * числом. Новый ответ после продолжения читается как обычно.
     */
    @Test
    fun aReplySkippedOnPauseIsNotSpokenWhenItsIdIsDeliveredAgainAfterResume() = runTest(testDispatcher) {
        val stt = FakeStt()
        val tts = FakeTts()
        val controller = controller(stt, tts)
        controller.start()
        runCurrent()
        controller.pauseListening()
        runCurrent()
        assertEquals(HandsFreeStatus.Paused, controller.status.value)

        controller.onAssistantReply("m1", "старый ответ")
        runCurrent()
        assertTrue(tts.said.isEmpty(), "no speech while paused")

        controller.resumeListening()
        runCurrent()
        controller.onAssistantReply("m1", "старый ответ")
        runCurrent()

        assertTrue(tts.said.isEmpty(), "the decision not to read is already made: ${tts.said}")
        assertEquals(HandsFreeStatus.Listening, controller.status.value)

        controller.onAssistantReply("m2", "новый ответ")
        runCurrent()
        assertEquals(listOf("новый ответ"), tts.said)
    }

    /**
     * Раунд 4 ревью 3.27.2: смена чипа «Диктовка → Заметка» при отложенном
     * ответе не говорит этот ответ поверх открытого микрофона заметки (и хвост
     * речи не гасит её сессию на общем распознавателе). Последовательность та
     * же, что в ChatScreen.selectVoiceMode.
     */
    @Test
    fun switchingLiveDictationToTheNoteDropsTheDeferredAnswerBeforeTheNoteOpensItsMicrophone() = runTest(testDispatcher) {
        val events = mutableListOf<String>()
        val stt = FakeStt(events = events)
        val tts = FakeTts(events = events)
        val handsFree = controller(stt, tts)
        val note = ManualDictationController(CoroutineScope(SupervisorJob() + testDispatcher), stt)
        handsFree.startManual()
        runCurrent()
        stt.lastListener?.onPartial("мой вопрос")
        handsFree.onAssistantReply("m1", "Ответ ассистента")
        runCurrent()
        assertTrue(tts.said.isEmpty(), "the dictation itself never speaks")
        assertEquals(1, stt.startCalls)

        val transition = potsVoiceSelect(
            PotsVoiceState(mode = PotsVoiceMode.Dictation),
            PotsVoiceMode.Note,
            noteAvailable = true,
            loopActive = handsFree.isActive,
        )
        assertEquals(
            listOf(PotsVoiceEffect.CloseMicrophone, PotsVoiceEffect.OpenMicrophone),
            transition.effects,
        )
        val opening = PotsVoiceEffect.OpenMicrophone in transition.effects
        if (PotsVoiceEffect.CloseMicrophone in transition.effects) {
            closePotsVoiceMicrophone(
                opening = opening,
                handsFree = handsFree,
                noteRecording = note.isActive,
                stopNote = { note.stopAndKeep() },
            )
        }
        if (opening) {
            tts.stop()
            note.startManual()
        }
        runCurrent()
        advanceTimeBy(HandsFreeController.NO_MATCH_NOTICE_MS * 2)
        runCurrent()

        assertTrue(tts.said.isEmpty(), "the deferred answer never speaks over the note: ${tts.said}")
        assertEquals(HandsFreeStatus.Idle, handsFree.status.value)
        assertFalse(handsFree.isCapturing)
        assertEquals(ManualPhase.Listening, note.state.value.phase, "the note keeps its microphone")
        assertEquals(2, stt.startCalls, "dictation session, then one note session")
        val noteStart = events.indexOfLast { it == "stt.start" }
        assertFalse(
            events.drop(noteStart + 1).contains("stt.stop"),
            "nothing closes the note session after it starts: $events",
        )

        // Заметка по-прежнему слышит пользователя.
        stt.lastListener?.onPartial("купить хлеб")
        assertEquals("купить хлеб", note.state.value.transcript)
    }

    /**
     * Раунд 4 ревью 3.27.2: петля, запущенная assist-жестом/QS-плиткой, живёт
     * при чипе Off. Чип «Заметка» обязан закрыть её до открытия своего
     * микрофона: иначе заметка открывает вторую сессию на общем распознавателе
     * поверх петли, а любой ответ потом гасит сессию заметки.
     */
    @Test
    fun choosingTheNoteChipOverALoopStartedOffThePlatformLeavesOneMicrophoneOwner() = runTest(testDispatcher) {
        val events = mutableListOf<String>()
        val stt = FakeStt(events = events)
        val tts = FakeTts(events = events)
        val handsFree = controller(stt, tts)
        val note = ManualDictationController(CoroutineScope(SupervisorJob() + testDispatcher), stt)
        handsFree.start()
        runCurrent()
        assertTrue(handsFree.isCapturing)
        assertEquals(1, stt.startCalls)

        val transition = potsVoiceSelect(
            PotsVoiceState(mode = PotsVoiceMode.Off),
            PotsVoiceMode.Note,
            noteAvailable = true,
            loopActive = handsFree.isActive,
        )
        assertEquals(
            listOf(PotsVoiceEffect.CloseMicrophone, PotsVoiceEffect.OpenMicrophone),
            transition.effects,
        )
        closePotsVoiceMicrophone(
            opening = PotsVoiceEffect.OpenMicrophone in transition.effects,
            handsFree = handsFree,
            noteRecording = note.isActive,
            stopNote = { note.stopAndKeep() },
        )
        note.startManual()
        runCurrent()

        assertEquals(HandsFreeStatus.Idle, handsFree.status.value, "the loop is closed before the note takes the microphone")
        assertFalse(handsFree.isCapturing, "one microphone owner: the note")
        assertEquals(ManualPhase.Listening, note.state.value.phase)
        assertEquals(2, stt.startCalls, "one loop session, then one note session")

        // Ответ, пришедший после переключения, не говорит и не трогает заметку.
        handsFree.onAssistantReply("m1", "Ответ ассистента")
        runCurrent()
        assertTrue(tts.said.isEmpty(), "the closed loop says nothing: ${tts.said}")
        assertEquals(ManualPhase.Listening, note.state.value.phase)
        assertEquals(2, stt.startCalls, "no recognizer session was cancelled or reopened")
        stt.lastListener?.onPartial("заметка")
        assertEquals("заметка", note.state.value.transcript)
    }

    @Test
    fun choosingDictationOverALoopStartedOffThePlatformClosesTheLoopFirst() = runTest(testDispatcher) {
        val stt = FakeStt()
        val tts = FakeTts()
        val handsFree = controller(stt, tts)
        handsFree.start()
        runCurrent()

        val transition = potsVoiceSelect(
            PotsVoiceState(mode = PotsVoiceMode.Off),
            PotsVoiceMode.Dictation,
            noteAvailable = false,
            loopActive = handsFree.isActive,
        )
        assertEquals(
            listOf(PotsVoiceEffect.CloseMicrophone, PotsVoiceEffect.OpenMicrophone),
            transition.effects,
        )
        closePotsVoiceMicrophone(
            opening = true,
            handsFree = handsFree,
            noteRecording = false,
            stopNote = {},
        )
        handsFree.startManual()
        runCurrent()

        assertEquals(HandsFreeStatus.Listening, handsFree.status.value)
        assertTrue(handsFree.isManualMode, "the manual session owns the microphone")
        assertTrue(handsFree.isCapturing)
        assertEquals(2, stt.startCalls, "one loop session, then one dictation session")
        assertTrue(tts.said.isEmpty())
    }
}
