package com.pusios.pots.ui.tts

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpeechChunksTest {
    @Test
    fun `blank text produces no utterances`() {
        assertEquals(emptyList(), chunkTextForSpeech("   \n\t"))
    }

    @Test
    fun `short text stays in one chunk`() {
        assertEquals(listOf("Hello Pots"), chunkTextForSpeech("Hello Pots"))
    }

    @Test
    fun `long text is split below the platform limit`() {
        val text = buildString {
            repeat(1000) { append("word").append(it % 10).append(' ') }
        }
        val chunks = chunkTextForSpeech(text, maxChars = 120)
        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.length <= 120 })
        assertEquals(text.trim(), chunks.joinToString(" "))
    }

    @Test
    fun `a single oversized token is hard split`() {
        val chunks = chunkTextForSpeech("x".repeat(25), maxChars = 10)
        assertEquals(listOf("x".repeat(10), "x".repeat(10), "x".repeat(5)), chunks)
    }

    /** A voice that remembers what it was asked to say and counts stop presses. */
    private class RecordingVoice(private val stopAfterChunk: Int = -1) : PotsTextToSpeech {
        val spoken = mutableListOf<String>()
        private var stops = 0
        override val isAvailable: Boolean = true
        override val stopGeneration: Int get() = stops
        override suspend fun say(text: String, flush: Boolean, interrupt: Boolean) {
            spoken += text
            if (spoken.size == stopAfterChunk) stop() // the owner pressed stop mid-answer
        }
        override fun stop() {
            stops += 1
        }
        override fun close() = Unit
    }

    @Test
    fun `a stop between chunks drops the rest of the answer`() = runTest {
        // The auto-read path of a long reply: stop during the first piece must
        // silence the pieces after it, not just the utterance that was playing.
        val voice = RecordingVoice(stopAfterChunk = 1)
        voice.sayChunked("x".repeat(MAX_SPEECH_CHUNK_CHARS + 20))
        assertEquals(1, voice.spoken.size)
    }
}
