package com.pusios.pots.handsfree

import com.pusios.pots.data.SttEngine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The engine is re-decided on every session start: a model that finished
 * downloading while the app runs is used by the next phrase, and a memory
 * shortfall that appeared meanwhile moves the session back to Vosk.
 */
class SessionRoutedSpeechToTextTest {

    private val created = mutableListOf<SttEngine>()
    private val engines = mutableMapOf<SttEngine, FakeSpeechToText>()
    private var facts = SttRuntimeFacts(neuralModelInstalled = false, availableMemoryMb = 2_000)

    private fun routed(
        requested: SttEngine = SttEngine.Neural,
        available: Boolean = true,
    ) = SessionRoutedSpeechToText(
        requested = requested,
        voskModelId = "vosk-small",
        neuralModelId = "gigaam-v4-rnnt-punct-int8",
        facts = { facts },
        create = { engine, _, _ ->
            if (!available) {
                null
            } else {
                created += engine
                engines.getOrPut(engine) { FakeSpeechToText() }
            }
        },
    )

    @Test
    fun `a session starts on the bundled engine while the neural model is missing`() {
        val recognizer = routed()
        val listener = RecordingListener()

        recognizer.start(listener)

        assertEquals(listOf(SttEngine.Vosk), created)
        assertEquals(1, engines.getValue(SttEngine.Vosk).started)
        assertTrue(recognizer.isAvailable)
    }

    @Test
    fun `a model downloaded mid-process is used by the next session`() {
        val recognizer = routed()
        val listener = RecordingListener()
        recognizer.start(listener)

        facts = facts.copy(neuralModelInstalled = true)
        recognizer.start(listener)

        assertEquals(listOf(SttEngine.Vosk, SttEngine.Neural), created)
        val vosk = engines.getValue(SttEngine.Vosk)
        assertEquals(1, vosk.cancelled)
        assertEquals(1, vosk.released)
        assertEquals(1, engines.getValue(SttEngine.Neural).started)
    }

    @Test
    fun `the same engine is not rebuilt between sessions`() {
        facts = facts.copy(neuralModelInstalled = true)
        val recognizer = routed()
        val listener = RecordingListener()

        recognizer.start(listener)
        recognizer.start(listener)

        assertEquals(listOf(SttEngine.Neural), created)
        assertEquals(2, engines.getValue(SttEngine.Neural).started)
    }

    @Test
    fun `a memory shortfall that appears later moves the next session back to Vosk`() {
        facts = facts.copy(neuralModelInstalled = true)
        val recognizer = routed()
        val listener = RecordingListener()
        recognizer.start(listener)

        facts = facts.copy(availableMemoryMb = 100)
        recognizer.start(listener)

        assertEquals(listOf(SttEngine.Neural, SttEngine.Vosk), created)
        assertEquals(1, engines.getValue(SttEngine.Neural).released)
    }

    @Test
    fun `stop and cancel reach the engine that ran`() {
        val recognizer = routed()
        recognizer.start(RecordingListener())

        recognizer.stop()
        recognizer.cancel()
        recognizer.release()

        val vosk = engines.getValue(SttEngine.Vosk)
        assertEquals(1, vosk.stopped)
        assertEquals(1, vosk.cancelled)
        assertEquals(1, vosk.released)
    }

    @Test
    fun `a platform without a recognizer reports unavailable instead of crashing`() {
        val recognizer = routed(available = false)
        val listener = RecordingListener()

        recognizer.start(listener)

        assertEquals(SpeechToTextError.Unavailable, listener.error)
        assertTrue(created.isEmpty())
    }

    @Test
    fun `vosk and system keep their own engine`() {
        assertEquals(SttEngine.Vosk, engineFor(SttEngine.Vosk))
        assertEquals(SttEngine.System, engineFor(SttEngine.System))
    }

    private fun engineFor(requested: SttEngine): SttEngine {
        created.clear()
        val recognizer = routed(requested = requested)
        recognizer.start(RecordingListener())
        return created.single()
    }

    private class RecordingListener : SpeechToTextListener {
        var error: SpeechToTextError? = null

        override fun onResult(text: String) = Unit

        override fun onError(error: SpeechToTextError) {
            this.error = error
        }
    }

    private class FakeSpeechToText : SpeechToText {
        var started = 0
        var stopped = 0
        var cancelled = 0
        var released = 0

        override val isAvailable: Boolean = true

        override fun start(listener: SpeechToTextListener, profile: RecognitionProfile) {
            started++
        }

        override fun stop() {
            stopped++
        }

        override fun cancel() {
            cancelled++
        }

        override fun release() {
            released++
        }
    }
}
