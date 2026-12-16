package com.pusios.pots.handsfree

import com.pusios.pots.ui.chat.History
import com.pusios.pots.ui.chat.ToolCallInfo
import com.pusios.pots.ui.chat.finalSpokenReply
import com.pusios.pots.ui.tts.PotsTextToSpeech
import kotlinx.collections.immutable.persistentListOf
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
    ) : SpeechToText {
        override val isAvailable: Boolean = true
        var cancelCalls = 0
        var startCalls = 0
        var lastListener: SpeechToTextListener? = null

        override fun start(listener: SpeechToTextListener, profile: RecognitionProfile) {
            startCalls++
            lastListener = listener
        }

        override fun stop() = Unit

        override fun cancel() {
            cancelCalls++
            if (throwOnCancel) throw IllegalStateException("DeadObjectException: recognition service died")
        }
    }

    private class FakeTts : PotsTextToSpeech {
        override val isAvailable: Boolean = true

        /** Every chunk handed to the synthesizer, in order: «что сказано». */
        val said = mutableListOf<String>()

        override suspend fun say(text: String, flush: Boolean, interrupt: Boolean) {
            said += text
        }

        override fun stop() = Unit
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
        assertEquals(
            RecordingPhase.Sending,
            controller.recording.value?.phase,
            "the strip says the send is coming while the window runs",
        )
        assertEquals(HandsFreeStatus.Listening, controller.status.value, "the loop has not left listening yet")

        advanceTimeBy(HandsFreeController.SUBMIT_WINDOW_MS)
        runCurrent()

        assertEquals(listOf<RecordingPhase?>(RecordingPhase.Sending), phases, "the strip says «отправляю» while the text is handed over")
        assertEquals(HandsFreeStatus.Thinking, controller.status.value)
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

    // --- 3.21.8: the two-second window, and speech for the answer only ---

    @Test
    fun aFinalPhraseIsSentOnlyAfterTheWindow() = runTest(testDispatcher) {
        val stt = FakeStt()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })
        controller.start()
        runCurrent()

        stt.lastListener?.onResult("как дела")
        runCurrent()

        assertEquals(emptyList(), submitted, "the phrase must not reach the chat the instant the engine finalises")
        assertEquals(
            RecordingPhase.Sending,
            controller.recording.value?.phase,
            "while the window runs the strip says the send is coming",
        )

        advanceTimeBy(HandsFreeController.SUBMIT_WINDOW_MS - 1)
        runCurrent()
        assertEquals(emptyList(), submitted, "a millisecond short of the window is still no send")

        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf("как дела"), submitted, "the phrase leaves once the window has passed")
        assertEquals(HandsFreeStatus.Thinking, controller.status.value)
    }

    @Test
    fun aTapOnTheComposerTakesThePhraseOverInsteadOfSending() = runTest(testDispatcher) {
        val stt = FakeStt()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })
        controller.start()
        runCurrent()

        // The composer as ChatModeScreen keeps it: every transcript the loop
        // publishes is dictated into the field by the same function the screen
        // uses. The phrase a tap takes over is therefore the one the loop put
        // there, not one the test wrote into a variable of its own.
        var field = ""
        var tail = ""
        backgroundScope.launch {
            controller.transcript.collect { spoken ->
                if (spoken.isEmpty()) return@collect
                val update = applyDictation(field, tail, spoken)
                field = update.text
                tail = update.tail
                controller.dictationDraft = update.draft
            }
        }
        runCurrent()

        stt.lastListener?.onResult("как дела и молока")
        runCurrent()
        assertEquals(
            "как дела и молока",
            field,
            "while the window runs the phrase is in the composer — that is what a tap takes over",
        )

        advanceTimeBy(500)
        controller.cancelPendingSubmit()
        runCurrent()

        advanceTimeBy(HandsFreeController.SUBMIT_WINDOW_MS * 2)
        runCurrent()

        assertTrue(submitted.isEmpty(), "a tap inside the window sends nothing")
        assertEquals("", controller.transcript.value, "the loop drops its own copy: the phrase is the composer's now")
        assertEquals("как дела и молока", field, "the phrase stays in the field as an ordinary draft")
        assertEquals(HandsFreeStatus.Listening, controller.status.value, "the loop goes back to listening")
        assertEquals(2, stt.startCalls, "the taken-over session is replaced by a listening one")
    }

    @Test
    fun aSecondFinalResultReplacesTheOpenWindow() = runTest(testDispatcher) {
        val stt = FakeStt()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })
        controller.start()
        runCurrent()

        stt.lastListener?.onResult("первая")
        advanceTimeBy(1_000)
        // The engine corrects itself before the window closes.
        stt.lastListener?.onResult("вторая")

        advanceTimeBy(HandsFreeController.SUBMIT_WINDOW_MS - 1)
        runCurrent()
        assertEquals(emptyList(), submitted, "the first window was replaced, not queued")

        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf("вторая"), submitted, "only the latest phrase is sent, and once")
    }

    @Test
    fun leavingTheScreenStopsTheLoopAndDropsTheOpenWindow() = runTest(testDispatcher) {
        val stt = FakeStt()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })
        controller.start()
        runCurrent()
        stt.lastListener?.onResult("не отправляй")

        // What ChatModeScreen's onDispose does when the user leaves for the
        // interactive mode, Pots Build or a mini-app: the loop ends with the
        // screen. Reopening a session here — the tap path — left the microphone
        // listening to a screen that no longer exists, and the phrase it heard
        // there went to the chat.
        controller.stop()
        runCurrent()
        advanceTimeBy(HandsFreeController.SUBMIT_WINDOW_MS * 2)
        runCurrent()

        assertTrue(submitted.isEmpty(), "a window cancelled by the stop must not fire afterwards")
        assertEquals(1, stt.startCalls, "no recognition session is opened after the screen is gone")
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
        controller.start()
        runCurrent()

        // The engine produced the final phrase: it is held for a couple of
        // seconds before it leaves, and the user pauses inside that window.
        stt.lastListener?.onResult("привет")
        runCurrent()
        controller.pauseListening()
        advanceTimeBy(HandsFreeController.SUBMIT_WINDOW_MS * 3)
        runCurrent()

        assertTrue(sent.isEmpty(), "a paused recording must not send anything: $sent")
        assertEquals(HandsFreeStatus.Paused, controller.status.value)
    }

    /**
     * «Диктовка» used to run the hands-free loop, so the spoken command
     * «Выполняй» went straight to `submit`: the dictated phrase flew to the
     * model and the composer was cleared, and the loop reopened the microphone
     * as a hands-free dialogue. A dictation session only writes what is said
     * into the field — it never sends and never ends on its own mid-phrase.
     */
    @Test
    fun aDictationSessionIgnoresTheSendTrigger() = runTest(testDispatcher) {
        val stt = FakeStt()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })
        controller.startDictation()
        runCurrent()
        assertEquals(HandsFreeStatus.Listening, controller.status.value)

        stt.lastListener?.onPartial("купить хлеб выполняй")
        runCurrent()
        // Nothing may leave later either: no submit window is open in dictation.
        advanceTimeBy(HandsFreeController.SUBMIT_WINDOW_MS * 3)
        runCurrent()

        assertTrue(submitted.isEmpty(), "dictation never sends: $submitted")
        assertEquals(HandsFreeStatus.Listening, controller.status.value, "the hands-free loop must not take over")
        assertEquals(RecordingPhase.SpeechDetected, controller.recording.value?.phase)
        assertEquals(
            "купить хлеб выполняй",
            controller.transcript.value,
            "the trigger is ordinary dictated text in a dictation session",
        )
    }

    @Test
    fun aDictationResultEndsInIdleAndLeavesTheTextForEditing() = runTest(testDispatcher) {
        val stt = FakeStt()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })
        controller.startDictation()
        runCurrent()

        stt.lastListener?.onPartial("купить хлеб")
        runCurrent()
        stt.lastListener?.onResult("купить хлеб и молоко")
        runCurrent()
        advanceTimeBy(HandsFreeController.SUBMIT_WINDOW_MS * 3)
        runCurrent()

        assertTrue(submitted.isEmpty(), "the final phrase stays in the field: $submitted")
        assertEquals(HandsFreeStatus.Idle, controller.status.value)
        assertNull(controller.recording.value, "the plate leaves with the microphone")
        assertEquals("купить хлеб и молоко", controller.transcript.value, "the text is kept for editing")
    }

    @Test
    fun aDictationSessionDoesNotSpeakTheAnswer() = runTest(testDispatcher) {
        val stt = FakeStt()
        val tts = FakeTts()
        val controller = controller(stt, tts = tts)
        controller.startDictation()
        runCurrent()

        // A reply to an earlier typed question may land while the user dictates.
        // Read aloud it would be transcribed back into the field, and dictation
        // is not supposed to make the app talk at all.
        controller.onAssistantReply("reply-1", "Готово, записал.")
        runCurrent()

        assertTrue(tts.said.isEmpty(), "dictation does not read the answer out: ${tts.said}")
        assertEquals(HandsFreeStatus.Listening, controller.status.value, "the microphone stays open")
    }

    @Test
    fun theNextHandsFreeSessionSendsAfterADictationSession() = runTest(testDispatcher) {
        val stt = FakeStt()
        val submitted = mutableListOf<String>()
        val controller = controller(stt, onSubmit = { submitted += it })
        controller.startDictation()
        runCurrent()
        stt.lastListener?.onPartial("купить хлеб")
        runCurrent()
        controller.finishListening()
        runCurrent()

        // The dictation flag must not leak into the next hands-free session.
        controller.start()
        runCurrent()
        stt.lastListener?.onPartial("какая погода выполняй")
        runCurrent()

        assertEquals(listOf("какая погода"), submitted)
        assertEquals(HandsFreeStatus.Thinking, controller.status.value)
    }
}
