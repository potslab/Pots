package com.pusios.pots.handsfree

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Регрессия на дубли слов и фраз в длинных записях (было: окно 12 с с
 * перекрытием 2 с, повторный декод хвоста и слияние текста; к 30–40 с в
 * финальном тексте появлялись повторы).
 *
 * Здесь сессия прогоняется через синтетический PCM часовой длины: слова
 * разделены короткими паузами, а фейковый декодер ведёт себя как офлайн-декодер
 * на обрезанном окне — слово, у которого отрезано начало, распознаётся только
 * суффиксом. Каждый сэмпл обязан попасть в финальный текст ровно один раз.
 */
class StreamingDictationLongSessionTest {

    /** 66 слов по 900 мс (500 мс речи + 400 мс паузы) ≈ 59,4 с речи. */
    private val words = (0 until 66).map { "слово$it" }

    private fun tokens(text: String): List<String> = text.split(" ").filter { it.isNotBlank() }

    private fun feed(session: StreamingDictationSession, pcm: ByteArray) {
        val chunk = 2_048 // кадр AudioRecord в проде: 64 мс
        var offset = 0
        while (offset < pcm.size) {
            val end = minOf(offset + chunk, pcm.size)
            session.onPcm(pcm.copyOfRange(offset, end))
            offset = end
        }
    }

    @Test
    fun oneMinuteOfContinuousSpeechKeepsEveryWordExactlyOnce() {
        val speaker = SyntheticSpeaker(words)
        val decoder = SyntheticWindowDecoder(speaker)
        val session = StreamingDictationSession(decodeWindow = decoder)

        feed(session, speaker.pcm())
        val final = session.onFinalPcm()

        assertEquals(
            words,
            tokens(final),
            "каждое слово ровно один раз и в порядке речи, без повторов и обрезков",
        )
        assertTrue(decoder.windows.size > 1, "длинная сессия режется на сегменты")
    }

    @Test
    fun everyPartialIsAPrefixOfTheFinalText() {
        val speaker = SyntheticSpeaker(words)
        val partials = mutableListOf<String>()
        val session = StreamingDictationSession(
            decodeWindow = SyntheticWindowDecoder(speaker),
            onPartial = { partials += it },
        )

        feed(session, speaker.pcm())
        val final = session.onFinalPcm()

        assertTrue(partials.size >= 8, "partial обновляется по мере роста окна (1, 2, 4, 8, 16 с): ${partials.size}")
        var previous = ""
        for (partial in partials) {
            assertTrue(
                final.startsWith(partial),
                "partial «$partial» должен быть префиксом финала «$final»",
            )
            assertTrue(
                partial.length >= previous.length,
                "partial не убывает: «$previous» -> «$partial»",
            )
            previous = partial
        }
    }

    @Test
    fun stoppingMidWordClosesTheTailOnceAndIsIdempotent() {
        val speaker = SyntheticSpeaker(listOf("раз", "два", "три"))
        val decoder = SyntheticWindowDecoder(speaker)
        val session = StreamingDictationSession(decodeWindow = decoder)

        // Останавливаемся на 2050 мс: третье слово началось в 1800 и оборвано в 2050.
        feed(session, speaker.pcm(upToMs = 2_050))
        val final = session.onFinalPcm()

        assertEquals(listOf("раз", "два"), tokens(final), "оборванное слово не дописывается")
        val decodeCount = decoder.windows.size
        assertEquals(final, session.onFinalPcm(), "повторный onFinalPcm идемпотентен")
        assertEquals(decodeCount, decoder.windows.size, "повторная финализация не декодирует остаток")
    }

    @Test
    fun emittedSegmentsGlueBackToTheFinalTextWithoutDuplicates() {
        val speaker = SyntheticSpeaker(listOf("я", "ты", "он", "мы", "вы", "они"))
        val segments = mutableListOf<Triple<String, Long, Long>>()
        val session = StreamingDictationSession(
            decodeWindow = SyntheticWindowDecoder(speaker),
            emitSegments = true,
            onSegment = { text, startMs, endMs -> segments += Triple(text, startMs, endMs) },
        )

        feed(session, speaker.pcm())
        val final = session.onFinalPcm()

        assertEquals(speaker.words, tokens(final))
        assertTrue(segments.isNotEmpty(), "сегменты отдаются")
        assertEquals(
            final,
            segments.joinToString(" ") { it.first },
            "склейка дельт равна финальному тексту: короткая дельта не потеряна",
        )
        val keys = segments.map { it.first }.filter { it.isNotBlank() }
        assertEquals(keys.distinct(), keys, "ни одна дельта не повторяется")
        assertTrue(
            segments.zipWithNext().all { (a, b) -> a.third <= b.second },
            "span-ы сегментов не перекрываются",
        )
    }

    @Test
    fun silenceOnlySessionProducesNoText() {
        val partials = mutableListOf<String>()
        val session = StreamingDictationSession(
            decodeWindow = { "" },
            onPartial = { partials += it },
        )
        feed(session, ByteArray(10_000 * SyntheticSpeaker.BYTES_PER_MS))
        assertEquals("", session.onFinalPcm())
        assertTrue(partials.isEmpty(), "тишина не публикует partial: $partials")
    }
}
