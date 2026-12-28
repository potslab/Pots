package com.pusios.pots.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Cloud TTS chunker: sentence-first packing with a word-boundary fallback. */
class CloudSpeechChunkTest {

    @Test
    fun blankTextHasNoChunks() {
        assertTrue(chunkTextForCloudSpeech("").isEmpty())
        assertTrue(chunkTextForCloudSpeech("   \n  ").isEmpty())
    }

    @Test
    fun shortTextStaysOneChunk() {
        assertEquals(listOf("Привет, Потсик!"), chunkTextForCloudSpeech("Привет, Потсик!"))
    }

    @Test
    fun sentencesArePackedUpToTheLimit() {
        val text = "Первое предложение. Второе. Третье длинное предложение тут."
        assertEquals(
            listOf("Первое предложение. Второе.", "Третье длинное предложение тут."),
            chunkTextForCloudSpeech(text, maxChars = 40),
        )
    }

    @Test
    fun sentenceWithTrailingQuoteStaysWhole() {
        val text = "Он сказал: «Привет!» И ушёл."
        assertEquals(
            listOf("Он сказал: «Привет!»", "И ушёл."),
            chunkTextForCloudSpeech(text, maxChars = 25),
        )
    }

    @Test
    fun longSentenceIsSplitByWordsNotLetters() {
        val text = List(20) { "слово$it" }.joinToString(" ") + " конец."
        val chunks = chunkTextForCloudSpeech(text, maxChars = 30)

        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.length <= 30 }, "chunks: ${chunks.map { it.length }}")
        assertEquals(text, chunks.joinToString(" "))
    }

    @Test
    fun newlinesStartNewSentencesWithoutAStop() {
        val text = "Первая строка\nВторая строка"
        assertEquals(listOf("Первая строка", "Вторая строка"), chunkTextForCloudSpeech(text, maxChars = 20))
        assertEquals(listOf("Первая строка Вторая строка"), chunkTextForCloudSpeech(text, maxChars = 100))
    }

    @Test
    fun everyChunkFitsTheDefaultLimitAndNothingIsLost() {
        val sentences = List(10) { index -> "Предложение номер $index — " + "слово ".repeat(40).trim() + "." }
        val text = sentences.joinToString(" ")
        val chunks = chunkTextForCloudSpeech(text)

        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.length <= MAX_CLOUD_SPEECH_CHUNK_CHARS }, "chunks: ${chunks.map { it.length }}")
        assertEquals(text, chunks.joinToString(" "))
        sentences.forEach { sentence -> assertTrue(chunks.any { it.contains(sentence) }, "lost sentence: $sentence") }
    }
}
