// The recorder's own rules, which the controller cannot see: a pause is not a
// finish, a stop always ends the session even when the engine never answers, and
// a resumed session continues where the stored one stopped.
//
// Both defects these tests pin down were real: `pause()` closed the microphone
// through the same call as `stop()`, and every engine answers a stop with a
// result — so a pause started the analysis; and a recognizer cancelled
// underneath a session answers nothing at all, so a stop could wait forever.

package com.pusios.pots.pinsession

import com.pusios.pots.handsfree.SpeechToTextError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PinSessionRecorderTest {

    private val now = 1_760_000_000_000L

    private fun TestScope.newRecorder(
        stt: FakePinSpeechToText,
        kept: MutableList<PinSegment> = mutableListOf(),
        finished: MutableList<Boolean> = mutableListOf(),
        merges: MutableList<Boolean> = mutableListOf(),
    ): PinSessionRecorder {
        val recorder = PinSessionRecorder(
            speechToText = stt,
            clock = { now },
            onKept = { segment, merged ->
                kept += segment
                merges += merged
            },
            // The stop guard is a coroutine: it runs on the test scheduler, so the
            // test advances the clock instead of sleeping.
            scope = CoroutineScope(StandardTestDispatcher(testScheduler)),
        )
        recorder.onFinished { finished += true }
        return recorder
    }

    @Test
    fun `a pause closes the microphone and keeps the session`() = runTest {
        val stt = FakePinSpeechToText()
        val finished = mutableListOf<Boolean>()
        val recorder = newRecorder(stt, finished = finished)

        recorder.start()
        stt.say("позвони маме завтра утром", 0, 2_000)
        recorder.pause()
        advanceUntilIdle()

        assertEquals(PinRecorderPhase.Paused, recorder.state.value.phase)
        assertTrue(finished.isEmpty(), "a pause must not start the analysis")
        assertEquals(1, recorder.state.value.segmentCount)

        recorder.resume()
        assertEquals(PinRecorderPhase.Listening, recorder.state.value.phase)
        assertEquals(2, stt.starts, "«продолжить» reopens the recognizer")

        stt.say("и купи хлеба по дороге", 4_000, 6_000)
        assertEquals(2, recorder.state.value.segmentCount, "the numbering continues after a pause")
        assertTrue(finished.isEmpty())
    }

    @Test
    fun `a stop takes the tail fragment and finishes once`() = runTest {
        val stt = FakePinSpeechToText().apply { answersStop = false }
        val kept = mutableListOf<PinSegment>()
        val finished = mutableListOf<Boolean>()
        val recorder = newRecorder(stt, kept, finished)

        recorder.start()
        stt.say("позвони маме завтра утром", 0, 2_000)
        recorder.stop()
        assertEquals(PinRecorderPhase.Paused, recorder.state.value.phase, "the tail is still to come")

        // The engine finalises what the user was saying when they tapped «стоп».
        stt.say("и купи хлеба по дороге", 4_000, 6_000)
        stt.emitResult()

        assertEquals(PinRecorderPhase.Finished, recorder.state.value.phase)
        assertEquals(2, kept.size)
        assertEquals(1, finished.size, "the analysis starts exactly once")
    }

    @Test
    fun `an engine that never answers the stop is given three seconds`() = runTest {
        val stt = FakePinSpeechToText().apply { answersStop = false }
        val finished = mutableListOf<Boolean>()
        val recorder = newRecorder(stt, finished = finished)

        recorder.start()
        stt.say("позвони маме завтра утром", 0, 2_000)
        recorder.stop()

        advanceTimeBy(2_999)
        assertEquals(PinRecorderPhase.Paused, recorder.state.value.phase)
        assertTrue(finished.isEmpty())

        advanceTimeBy(2)
        assertEquals(PinRecorderPhase.Finished, recorder.state.value.phase)
        assertEquals(1, finished.size)
    }

    @Test
    fun `the finalisation of a paused run does not end the resumed one`() = runTest {
        val stt = FakePinSpeechToText().apply { answersStop = false }
        val finished = mutableListOf<Boolean>()
        val recorder = newRecorder(stt, finished = finished)

        recorder.start()
        stt.say("позвони маме завтра утром", 0, 2_000)
        recorder.pause()
        recorder.resume()

        // The paused run answers late — it is not this session's end.
        stt.emitResult(run = 0)
        advanceUntilIdle()

        assertEquals(PinRecorderPhase.Listening, recorder.state.value.phase)
        assertTrue(finished.isEmpty())
    }

    @Test
    fun `a resumed session continues the timestamps of the stored transcript`() = runTest {
        val stt = FakePinSpeechToText()
        val kept = mutableListOf<PinSegment>()
        val recorder = newRecorder(stt, kept)
        val existing = PinSession(
            id = "pin-old",
            startedAtMs = now - 3_600_000,
            segments = listOf(PinSegment(0, 0, 20_000, "позвони маме завтра утром")),
        )

        recorder.start(existing)
        // The engine counts from its own start, so the first fragment is at zero.
        stt.say("и купи хлеба по дороге", 0, 2_000)

        val resumed = kept.single()
        assertEquals(1, resumed.index, "the numbering continues the stored transcript")
        assertTrue(
            resumed.startMs >= 20_000 + 1_500,
            "a resumed fragment follows the stored one and keeps the gate's gap, was ${resumed.startMs}",
        )
        assertEquals(2, recorder.state.value.segmentCount)
    }

    @Test
    fun `a fragment after a pause continues the session clock instead of restarting it`() = runTest {
        val stt = FakePinSpeechToText()
        val kept = mutableListOf<PinSegment>()
        val merges = mutableListOf<Boolean>()
        val recorder = newRecorder(stt, kept, merges = merges)

        recorder.start()
        stt.say("позвони маме завтра утром", 40_000, 60_000)
        recorder.pause()
        advanceUntilIdle()
        recorder.resume()

        // The engine's clock started again with the new run: this fragment is at zero.
        stt.say("и купи хлеба по дороге", 0, 2_000)

        val after = kept.last()
        assertEquals(1, after.index, "the numbering continues after a pause")
        assertTrue(
            after.startMs >= 60_000,
            "a fragment after «продолжить» must follow the last kept one, was ${after.startMs}",
        )
        assertTrue(after.endMs > after.startMs, "the transcript must not run backwards")
        assertFalse(merges.last(), "the pause ends the sentence: no glue across it")
    }

    @Test
    fun `an error while listening pauses the session instead of analysing it`() = runTest {
        val stt = FakePinSpeechToText()
        val finished = mutableListOf<Boolean>()
        val recorder = newRecorder(stt, finished = finished)

        recorder.start()
        stt.say("позвони маме завтра утром", 0, 2_000)
        // A call took the microphone away.
        stt.emitError(SpeechToTextError.Failed)
        advanceUntilIdle()

        assertEquals(PinRecorderPhase.Paused, recorder.state.value.phase)
        assertEquals(SpeechToTextError.Failed, recorder.state.value.error)
        assertTrue(finished.isEmpty(), "an interrupted session is kept, not analysed")

        // The user decides when the session is over.
        recorder.stop()
        advanceUntilIdle()
        assertEquals(PinRecorderPhase.Finished, recorder.state.value.phase)
        assertEquals(1, finished.size)
    }

    @Test
    fun `an engine that fails before the first fragment ends the session`() = runTest {
        val stt = FakePinSpeechToText()
        val finished = mutableListOf<Boolean>()
        val recorder = newRecorder(stt, finished = finished)

        recorder.start()
        // The recognizer could not start at all: there is no session worth keeping.
        stt.emitError(SpeechToTextError.Unavailable)
        advanceUntilIdle()

        assertEquals(PinRecorderPhase.Finished, recorder.state.value.phase)
        assertEquals(SpeechToTextError.Unavailable, recorder.state.value.error)
        assertEquals(1, finished.size)
    }

    @Test
    fun `the engine's own cap ends the session`() = runTest {
        val stt = FakePinSpeechToText()
        val finished = mutableListOf<Boolean>()
        val recorder = newRecorder(stt, finished = finished)

        recorder.start()
        stt.emitResult()

        assertEquals(PinRecorderPhase.Finished, recorder.state.value.phase)
        assertTrue(recorder.state.value.autoStopped)
        assertEquals(1, finished.size)
    }

    @Test
    fun `cancelling forgets the session and the engine`() = runTest {
        val stt = FakePinSpeechToText()
        val recorder = newRecorder(stt)

        recorder.start()
        recorder.cancel()

        assertEquals(PinRecorderPhase.Idle, recorder.state.value.phase)
        assertEquals(0, recorder.state.value.segmentCount)
        assertNull(recorder.state.value.error)
        // A late fragment from the cancelled run is not kept.
        stt.emitResult(run = 0)
        assertEquals(PinRecorderPhase.Idle, recorder.state.value.phase)
    }
}
