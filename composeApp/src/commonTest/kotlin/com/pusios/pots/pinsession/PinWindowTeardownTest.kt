// The window goes away while «Пин» is being finished.
//
// The cloud's close() asks the recorder to end the session and waits for the
// engine's tail; the analysis that turns the transcript into a card runs on
// the scope the controller was built with. When that scope was the cloud's
// window scope, close() cancelling it killed the analysis with the window: the
// card never landed and the controller stayed «разбираю». The cloud therefore
// builds the controller on a scope that outlives the window (pinScope).

package com.pusios.pots.pinsession

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PinWindowTeardownTest {

    private val now = 1_760_000_000_000L

    private val model = PinModel { _, _ -> """{"summary":"итог"}""" }

    private fun store() = PinSessionStore(MemoryPinIo(), ReversingPinSealer(), { now })

    private fun TestScope.scopeForController(): Pair<CoroutineScope, Job> {
        val job = SupervisorJob()
        return CoroutineScope(job + StandardTestDispatcher(testScheduler)) to job
    }

    @Test
    fun `a session finished by the closing window still posts its card`() = runTest {
        val stt = FakePinSpeechToText()
        val posted = mutableListOf<String>()
        // The window-independent pin scope: the cloud cancels its own window
        // scope in close(), never this one.
        val (pinScope, pinJob) = scopeForController()
        val controller = PinSessionController(
            store = store(),
            speechToText = stt,
            model = model,
            scope = pinScope,
            now = { now },
            postMessage = { posted += it },
        )

        controller.start()
        advanceUntilIdle()
        assertEquals(PinRunPhase.Listening, controller.state.value.phase)
        stt.say("позвони маме завтра утром", 0, 2_000)

        controller.finish()
        advanceUntilIdle()

        assertTrue(
            posted.isNotEmpty(),
            "a session finished by the closing window must still post its card: $posted",
        )
        assertEquals(
            PinRunPhase.Idle,
            controller.state.value.phase,
            "and the controller must be idle again, not stuck analysing",
        )
        pinJob.cancel()
    }

    @Test
    fun `the window scope cancelled in close loses the card, which is why the pin scope is separate`() = runTest {
        val stt = FakePinSpeechToText()
        val posted = mutableListOf<String>()
        // The old wiring: the controller built on the window's own scope.
        val (windowScope, windowJob) = scopeForController()
        val controller = PinSessionController(
            store = store(),
            speechToText = stt,
            model = model,
            scope = windowScope,
            now = { now },
            postMessage = { posted += it },
        )

        controller.start()
        advanceUntilIdle()
        stt.say("позвони маме завтра утром", 0, 2_000)

        controller.finish()
        // close() cancelling the window scope with the window.
        windowJob.cancel()
        advanceUntilIdle()

        assertTrue(
            posted.isEmpty(),
            "the reproduced defect: with the window's scope the card is lost: $posted",
        )
        assertEquals(
            PinRunPhase.Listening,
            controller.state.value.phase,
            "and the analysis that would idle the controller was cancelled with the window",
        )
    }
}
