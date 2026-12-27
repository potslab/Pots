package com.pusios.pots.ui.media

import com.pusios.pots.handsfree.RecognitionProfile
import com.pusios.pots.handsfree.SpeechToText
import com.pusios.pots.handsfree.SpeechToTextError
import com.pusios.pots.handsfree.SpeechToTextListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Voice input in the media prompt field: one manual dictation session driving
 * [MediaDictationController]. Partial text streams into the draft after what
 * the user already typed, the final replaces the dictated tail, a second tap
 * stops and keeps the text, cancel restores the pre-session draft, and every
 * failure surfaces a concrete [SpeechToTextError] without losing the draft.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MediaDictationControllerTest {

    private val dispatcher = StandardTestDispatcher()

    private class FakeStt(
        override val isAvailable: Boolean = true,
    ) : SpeechToText {
        var listener: SpeechToTextListener? = null
        var startCalls = 0
        var stopCalls = 0
        var cancelCalls = 0
        var profile: RecognitionProfile? = null

        /** When set, stop() synchronously emits the final, like a sync engine. */
        var stopResult: String? = null

        override fun start(listener: SpeechToTextListener, profile: RecognitionProfile) {
            startCalls++
            this.listener = listener
            this.profile = profile
        }

        override fun stop() {
            stopCalls++
            stopResult?.let { listener?.onResult(it) }
        }

        override fun cancel() {
            cancelCalls++
        }
    }

    private fun scope() = CoroutineScope(SupervisorJob() + dispatcher)

    @Test
    fun partialIsAppendedAfterExistingDraftAndFinalReplacesIt() = runTest(dispatcher) {
        val stt = FakeStt()
        val controller = MediaDictationController(scope(), stt)
        var draft = "кот на"
        controller.start(draft) { draft = it }
        runCurrent()

        assertEquals(1, stt.startCalls)
        assertEquals(RecognitionProfile.ManualDictation, stt.profile)
        assertTrue(controller.state.value.isListening)
        assertEquals("кот на", draft)

        stt.listener!!.onPartial("крыше")
        runCurrent()
        assertEquals("кот на крыше", draft)
        assertEquals("крыше", controller.state.value.transcript)

        stt.listener!!.onResult("крыше спит")
        runCurrent()
        assertEquals("кот на крыше спит", draft)
    }

    @Test
    fun stopKeepsTextAndLateAsyncFinalLands() = runTest(dispatcher) {
        val stt = FakeStt()
        val controller = MediaDictationController(scope(), stt)
        var draft = "кот"
        controller.start(draft) { draft = it }
        runCurrent()

        stt.listener!!.onPartial("спит")
        runCurrent()
        assertEquals("кот спит", draft)

        controller.stop()
        runCurrent()
        assertFalse(controller.state.value.isListening)
        assertEquals(1, stt.stopCalls)
        assertEquals("кот спит", draft)

        // Asynchronous engine finalises after stop(): the tail is replaced with the final text.
        stt.listener!!.onResult("спит крепко")
        runCurrent()
        assertEquals("кот спит крепко", draft)
    }

    @Test
    fun stopKeepsSynchronousEngineFinal() = runTest(dispatcher) {
        val stt = FakeStt().apply { stopResult = "готово" }
        val controller = MediaDictationController(scope(), stt)
        var draft = ""
        controller.start(draft) { draft = it }
        runCurrent()

        stt.listener!!.onPartial("готов")
        runCurrent()
        assertEquals("готов", draft)

        controller.stop()
        runCurrent()
        assertEquals("готово", draft)
        assertFalse(controller.state.value.isListening)
    }

    @Test
    fun cancelRestoresDraftFromBeforeTheSession() = runTest(dispatcher) {
        val stt = FakeStt()
        val controller = MediaDictationController(scope(), stt)
        var draft = "кот на"
        controller.start(draft) { draft = it }
        runCurrent()

        stt.listener!!.onPartial("собака")
        runCurrent()
        assertEquals("кот на собака", draft)

        controller.cancel()
        runCurrent()
        assertEquals("кот на", draft)
        assertFalse(controller.state.value.isListening)
        assertTrue(stt.cancelCalls >= 2, "start() and cancel() both cancel the engine: ${stt.cancelCalls}")
    }

    @Test
    fun permissionDeniedShowsErrorAndKeepsDraft() = runTest(dispatcher) {
        val stt = FakeStt()
        val controller = MediaDictationController(scope(), stt)
        var draft = "кот"

        controller.onPermissionDenied()
        assertEquals(SpeechToTextError.PermissionDenied, controller.state.value.error)
        assertFalse(controller.state.value.isListening)
        assertEquals(0, stt.startCalls)
        assertEquals("кот", draft)

        // The next start clears the error and opens the session.
        controller.start(draft) { draft = it }
        runCurrent()
        assertNull(controller.state.value.error)
        assertTrue(controller.state.value.isListening)
        assertEquals(1, stt.startCalls)
    }

    @Test
    fun unavailableEngineShowsErrorWithoutStarting() = runTest(dispatcher) {
        val stt = FakeStt(isAvailable = false)
        val controller = MediaDictationController(scope(), stt)
        var draft = "кот"
        controller.start(draft) { draft = it }
        runCurrent()

        assertEquals(SpeechToTextError.Unavailable, controller.state.value.error)
        assertEquals(0, stt.startCalls)
        assertFalse(controller.state.value.isListening)
        assertEquals("кот", draft)
        assertTrue(controller.isSupported)
    }

    @Test
    fun missingPlatformRecognizerIsUnsupportedAndFailsCleanly() = runTest(dispatcher) {
        val controller = MediaDictationController(scope(), speechToText = null)
        assertFalse(controller.isSupported)
        var draft = "кот"
        controller.start(draft) { draft = it }
        assertEquals(SpeechToTextError.Unavailable, controller.state.value.error)
        assertEquals("кот", draft)
    }

    @Test
    fun engineFailureRestoresDraftAndShowsError() = runTest(dispatcher) {
        val stt = FakeStt()
        val controller = MediaDictationController(scope(), stt)
        var draft = "кот"
        controller.start(draft) { draft = it }
        runCurrent()

        stt.listener!!.onPartial("пёс")
        runCurrent()
        assertEquals("кот пёс", draft)

        stt.listener!!.onError(SpeechToTextError.Failed)
        runCurrent()
        assertEquals("кот", draft)
        assertEquals(SpeechToTextError.Failed, controller.state.value.error)
        assertFalse(controller.state.value.isListening)
    }

    @Test
    fun noMatchKeepsListeningWithoutTouchingDraft() = runTest(dispatcher) {
        val stt = FakeStt()
        val controller = MediaDictationController(scope(), stt)
        var draft = "кот"
        controller.start(draft) { draft = it }
        runCurrent()

        stt.listener!!.onError(SpeechToTextError.NoMatch)
        runCurrent()
        assertTrue(controller.state.value.isListening)
        assertNull(controller.state.value.error)
        assertEquals("кот", draft)
    }

    @Test
    fun appendTranscriptKeepsDraftAndAddsSpacingOnlyWhenNeeded() {
        assertEquals("кот спит", appendTranscript("кот", "спит"))
        assertEquals("кот спит", appendTranscript("кот ", "спит"))
        assertEquals("спит", appendTranscript("", "спит"))
        assertEquals("кот", appendTranscript("кот", "   "))
        assertEquals("кот на крыше", appendTranscript("кот на", "  крыше  "))
    }
}
