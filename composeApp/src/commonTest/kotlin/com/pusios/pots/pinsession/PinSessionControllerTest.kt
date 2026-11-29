// The session end to end, with a recognizer the test drives: what a kill costs,
// what «завершить» posts, and what happens to a session that heard nothing.
//
// The controller runs on a scope of its own over the test scheduler rather than
// on `backgroundScope`: this version of kotlinx-coroutines-test does not run
// background-scope coroutines under `advanceUntilIdle`, so the analysis would
// never start and the assertions would test nothing.

package com.pusios.pots.pinsession

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalTime::class)
class PinSessionControllerTest {

    private val now = 1_760_000_000_000L

    private val quietModel = PinModel { _, _ -> """{"summary":"ничего конкретного"}""" }

    private fun store() = PinSessionStore(MemoryPinIo(), ReversingPinSealer(), { now })

    private fun TestScope.scopeForController() = CoroutineScope(StandardTestDispatcher(testScheduler))

    private fun stored(id: String, startedAtMs: Long, state: PinSessionState) = PinSession(
        id = id,
        startedAtMs = startedAtMs,
        state = state,
        segments = listOf(PinSegment(0, 0, 10_000, "позвони маме завтра утром")),
    )

    @Test
    fun `a session a kill left behind is resumed, not duplicated`() = runTest {
        val store = store()
        store.save(stored("pin-killed", now - 60_000, PinSessionState.Recording))
        val stt = FakePinSpeechToText()
        val controller = PinSessionController(store, stt, quietModel, scopeForController(), { now })

        controller.start()
        advanceUntilIdle()

        assertEquals("pin-killed", controller.state.value.sessionId)
        assertEquals(1, stt.starts)
        assertEquals(1, store.list().size, "the tap must not open a second session")

        stt.say("и купи хлеба по дороге", 12_000, 20_000)
        assertEquals(2, store.load("pin-killed")!!.segments.size)
    }

    @Test
    fun `the session runs under the continuous profile, not the dialogue one`() = runTest {
        val stt = FakePinSpeechToText()
        val controller = PinSessionController(store(), stt, quietModel, scopeForController(), { now })

        controller.start()
        advanceUntilIdle()

        assertEquals(0, stt.lastProfile!!.endOfSpeechSilenceMs)
        assertTrue(stt.lastProfile!!.emitSegments)
    }

    @Test
    fun `finishing posts one card and nothing else`() = runTest {
        val store = store()
        val stt = FakePinSpeechToText()
        val posted = mutableListOf<String>()
        val controller = PinSessionController(
            store = store,
            speechToText = stt,
            model = quietModel,
            scope = scopeForController(),
            now = { now },
            postMessage = { posted += it },
        )

        controller.start()
        advanceUntilIdle()
        stt.say("позвони маме завтра утром", 0, 2_000)
        controller.finish()
        advanceUntilIdle()

        assertEquals(1, posted.size)
        val message = posted.single()
        assertTrue(message.startsWith("```pin-session"), message)
        assertTrue(message.contains("pin-$now"), message)
        assertFalse(message.contains("позвони"), "the transcript must not be pasted into the chat")
        assertEquals(PinSessionState.Ready, store.load("pin-$now")!!.state)
        assertEquals(PinRunPhase.Idle, controller.state.value.phase)
    }

    @Test
    fun `pausing a session does not analyse it`() = runTest {
        val store = store()
        val stt = FakePinSpeechToText()
        val posted = mutableListOf<String>()
        val controller = PinSessionController(
            store = store,
            speechToText = stt,
            model = quietModel,
            scope = scopeForController(),
            now = { now },
            postMessage = { posted += it },
        )

        controller.start()
        advanceUntilIdle()
        stt.say("позвони маме завтра утром", 0, 2_000)
        controller.pause()
        advanceUntilIdle()

        assertEquals(PinRunPhase.Paused, controller.state.value.phase)
        assertTrue(posted.isEmpty(), "a pause is not a finish: no card, no analysis")
        assertEquals(PinSessionState.Recording, store.load("pin-$now")!!.state)

        controller.resume()
        advanceUntilIdle()
        assertEquals(PinRunPhase.Listening, controller.state.value.phase)
        assertEquals(2, stt.starts, "«продолжить» reopens the recognizer")

        controller.finish()
        advanceUntilIdle()
        assertEquals(1, posted.size)
        assertEquals(PinSessionState.Ready, store.load("pin-$now")!!.state)
    }

    @Test
    fun `a session that heard nothing says so and leaves no file`() = runTest {
        val store = store()
        val posted = mutableListOf<String>()
        val controller = PinSessionController(
            store = store,
            speechToText = FakePinSpeechToText(),
            model = quietModel,
            scope = scopeForController(),
            now = { now },
            postMessage = { posted += it },
        )

        controller.start()
        advanceUntilIdle()
        controller.finish()
        advanceUntilIdle()

        assertEquals(listOf("ничего не распознано — сессия пуста"), posted)
        assertNull(store.load("pin-$now"))
        assertEquals(PinRunPhase.Idle, controller.state.value.phase)
    }

    @Test
    fun `a session the process died on mid-analysis is analysed at the next start`() = runTest {
        val store = store()
        store.save(stored("pin-interrupted", now - 60_000, PinSessionState.Analysing))
        val posted = mutableListOf<String>()
        val controller = PinSessionController(
            store = store,
            speechToText = FakePinSpeechToText(),
            model = quietModel,
            scope = scopeForController(),
            now = { now },
            postMessage = { posted += it },
        )

        controller.start()
        advanceUntilIdle()

        assertTrue(posted.any { it.contains("pin-interrupted") }, posted.toString())
        assertEquals(PinSessionState.Ready, store.load("pin-interrupted")!!.state)
        // …and the tap still opened the new session it was asked for.
        assertEquals("pin-$now", controller.state.value.sessionId)
    }

    @Test
    fun `discarding a session closes the microphone and deletes the transcript`() = runTest {
        val store = store()
        val controller = PinSessionController(store, FakePinSpeechToText(), quietModel, scopeForController(), { now })

        controller.start()
        advanceUntilIdle()
        controller.discard()

        assertNull(store.load("pin-$now"))
        assertEquals(PinRunPhase.Idle, controller.state.value.phase)
    }
}
