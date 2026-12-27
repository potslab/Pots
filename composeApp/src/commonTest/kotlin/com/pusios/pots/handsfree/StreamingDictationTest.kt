package com.pusios.pots.handsfree

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Потоковая локальная STT без пауз на уровне сессии: частичное слово не
 * публикуется, хвост финализируется без дублей, первая гипотеза — за 1–2 с
 * непрерывной речи (шаг декода 1000 мс), а не после закрытия окна 12 с.
 * Без модели и микрофона: PCM заменён текстовыми «окнами» через инъектируемый
 * декодер. Длинные сессии — в [StreamingDictationLongSessionTest].
 */
class StreamingDictationTest {

    /** Фейковый офлайн-декодер окон: возвращает заранее заданный текст окна. */
    private class FakeDecoder(vararg texts: String) : (ByteArray) -> String {
        private val queue = ArrayDeque(texts.toList())
        var calls = 0
        override fun invoke(window: ByteArray): String {
            calls++
            return if (queue.isEmpty()) "" else queue.removeFirst()
        }
    }

    private fun session(
        decoder: FakeDecoder,
        partials: MutableList<String> = mutableListOf(),
        segments: MutableList<Triple<String, Long, Long>> = mutableListOf(),
        emitSegments: Boolean = false,
    ): StreamingDictationSession = StreamingDictationSession(
        decodeWindow = decoder,
        onPartial = { partials += it },
        onSegment = { text, startMs, endMs -> segments += Triple(text, startMs, endMs) },
        emitSegments = emitSegments,
    )

    /** Громкая «речь»: тишины нет, поэтому сегмент закрывает только предел 12 с. */
    private fun speech(ms: Int): ByteArray = ByteArray(ms * 32) { index -> if (index % 2 == 0) 0x40 else 0x1F }

    @Test
    fun firstHypothesisPublishedWithinTwoSecondsOfContinuousSpeech() {
        // 1500 мс непрерывной речи, без единой паузы: шаг 1000 мс уже декодировал.
        val decoder = FakeDecoder("купи хлеб и молоко")
        val partials = mutableListOf<String>()
        val s = session(decoder, partials)
        s.onPcm(speech(1_500))
        assertEquals(1, decoder.calls, "декод окна произошёл на шаге 1000 мс, не в конце 12 с окна")
        assertEquals(listOf("купи хлеб и"), partials, "стабильный префикс опубликован за <2 с")
    }

    @Test
    fun partialWordAtWindowEdgeIsHeldBackNotPublished() {
        val decoder = FakeDecoder("купи хлеб и мол")
        val s = session(decoder)
        s.onPcm(speech(1_000))
        assertEquals("купи хлеб и", s.stableText(), "последнее слово окна удержано")
    }

    @Test
    fun heldWordIsClosedExactlyOnceOnFinalise() {
        val decoder = FakeDecoder("запиши заметку про моло", "запиши заметку про молоко", "запиши заметку про молоко и хлеб")
        val partials = mutableListOf<String>()
        val s = session(decoder, partials)
        s.onPcm(speech(1_000))
        s.onPcm(speech(1_000))
        assertEquals("запиши заметку про", partials.first())
        val fin = s.onFinalPcm()
        assertEquals("запиши заметку про молоко и хлеб", fin)
        assertTrue(fin.startsWith(partials.last()), "partial — префикс финала: «${partials.last()}»")
        assertEquals(fin, s.onFinalPcm(), "повторная финализация идемпотентна")
        assertEquals(1, fin.split("молоко").size - 1, "удержанное слово не удвоилось")
    }

    @Test
    fun finalAfterEmptyWindowStillCountsAsFinalisedAndDoesNotDecodeAgain() {
        // Пустой финал (тишина после слов) закрывает сессию: повторный onPcm
        // не должен снова декодировать и двигать stable.
        var calls = 0
        val s = StreamingDictationSession(decodeWindow = {
            calls++
            ""
        })
        s.onPcm(speech(1_000))
        assertEquals(1, calls)
        val fin = s.onFinalPcm()
        assertEquals("", fin)
        assertTrue(s.isFinalized())
        val callsAfterFinal = calls
        assertEquals("", s.onPcm(speech(1_000)), "финализированная сессия больше не декодирует")
        assertEquals(callsAfterFinal, calls)
        assertEquals("", s.onFinalPcm(), "повторная финализация идемпотентна")
        assertEquals(callsAfterFinal, calls)
    }

    @Test
    fun emptyAndNoiseWindowsPublishNothing() {
        val partials = mutableListOf<String>()
        val s = session(FakeDecoder(), partials)
        s.onPcm(speech(2_000))
        assertTrue(partials.isEmpty(), "декодер вернул пусто — partial не публикуется: $partials")
        assertEquals("", s.onFinalPcm())
    }

    @Test
    fun stablePrefixNeverShrinks() {
        val s = session(FakeDecoder("раз два три", "раз два три че"))
        s.onPcm(speech(1_000))
        val a = s.stableText()
        assertEquals("раз два", a)
        s.onPcm(speech(1_000))
        val b = s.stableText()
        assertTrue(b.startsWith(a), "stable только растёт: $a -> $b")
        assertEquals("раз два три", b, "«че» не закрыто — удерживается")
    }

    @Test
    fun pcmBelowStepDoesNotDecode() {
        val decoder = FakeDecoder("раз два три")
        val s = session(decoder)
        assertEquals("", s.onPcm(speech(500)))
        assertEquals(0, decoder.calls)
        s.onPcm(speech(600))
        assertEquals(1, decoder.calls, "шаг 1000 мс набран суммарно")
    }

    @Test
    fun segmentLimitDefaultsToEngineWindowAndHonoursTheRequestedValue() {
        // 0 — дефолт движка (30 с полного высказывания GigaAM v4), профиль
        // ручной диктовки просит 30 с; расчёт maxSegmentBytes остаётся
        // арифметикой байт на миллисекунду.
        assertEquals(30_000, StreamingDictationSession(decodeWindow = { "" }).maxSegmentBytes / 32)
        assertEquals(
            20_000,
            StreamingDictationSession(
                decodeWindow = { "" },
                policy = DictationSegmentPolicy(maxSegmentMs = 20_000),
            ).maxSegmentBytes / 32,
        )
    }

    @Test
    fun partialCadenceDoublesWithTheWindowInsteadOfDecodingEverySecond() {
        // Partial — предпросмотр. Декод всего окна на каждый 1 с речи
        // пережигает CPU и не успевает за микрофоном, поэтому шаг растёт
        // вместе с окном: 1 → 2 → 4 → 8 → 16 с.
        val decoder = FakeDecoder()
        val s = session(decoder)
        repeat(16) { s.onPcm(speech(1_000)) }
        assertEquals(5, decoder.calls, "partial на 1, 2, 4, 8 и 16 с — пять декодов за 16 с речи")
    }

    @Test
    fun shortSegmentDeltasAccumulateUntilGateCompatible() {
        // Сегменты по 1–2 слова: дельта «я ты» короче порога gate (8 символов),
        // поэтому копится до «я ты он», а не выбрасывается как TooShort.
        val speaker = SyntheticSpeaker(listOf("я", "ты", "он", "мы"), speechMs = 400, gapMs = 400)
        val segments = mutableListOf<Triple<String, Long, Long>>()
        val s = StreamingDictationSession(
            decodeWindow = SyntheticWindowDecoder(speaker),
            policy = DictationSegmentPolicy(minSegmentMs = 800, trailingSilenceMs = 300),
            emitSegments = true,
            onSegment = { text, startMs, endMs -> segments += Triple(text, startMs, endMs) },
        )
        var offset = 0
        val pcm = speaker.pcm()
        while (offset < pcm.size) {
            val end = minOf(offset + 2_048, pcm.size)
            s.onPcm(pcm.copyOfRange(offset, end))
            offset = end
        }
        val final = s.onFinalPcm()

        assertEquals(speaker.words, final.split(" ").filter { it.isNotBlank() })
        assertEquals(final, segments.joinToString(" ") { it.first }, "дельты склеиваются в финальный текст")
        segments.dropLast(1).forEach {
            assertTrue(it.first.length >= 8, "нефинальная дельта gate-совместима: «${it.first}»")
        }
    }
}
