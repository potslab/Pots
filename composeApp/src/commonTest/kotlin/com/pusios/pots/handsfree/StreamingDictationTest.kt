package com.pusios.pots.handsfree

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Потоковый локальный STT без пауз: частичное слово не публикуется, хвост
 * финализируется без дублей, первая гипотеза — за 1–2 с непрерывной речи
 * (шаг декода 1000 мс), а не после закрытия окна 12 с. Без модели и микрофона:
 * PCM заменён текстовыми «окнами» через инъектируемый декодер.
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
        windowMs: Long = 12_000,
        overlapMs: Long = 2_000,
    ): StreamingDictationSession = StreamingDictationSession(
        decodeWindow = decoder,
        windowMs = windowMs,
        overlapMs = overlapMs,
        onPartial = { partials += it },
        onSegment = { t, s, e -> segments += Triple(t, s, e) },
        emitSegments = emitSegments,
    )

    private fun pcm(ms: Int): ByteArray = ByteArray(ms * 32)

    @Test
    fun firstHypothesisPublishedWithinTwoSecondsOfContinuousSpeech() {
        // 1500 мс непрерывной речи, без единой паузы: шаг 1000 мс уже декодировал.
        val decoder = FakeDecoder("купи хлеб и молоко")
        val partials = mutableListOf<String>()
        val s = session(decoder, partials)
        s.onPcm(pcm(1_500))
        assertEquals(1, decoder.calls, "декод окна произошёл на шаге 1000 мс, не в конце 12 с окна")
        assertEquals(listOf("купи хлеб и"), partials, "стабильный префикс опубликован за <2 с")
    }

    @Test
    fun partialWordAtWindowEdgeIsHeldBackNotPublished() {
        val decoder = FakeDecoder("купи хлеб и мол")
        val s = session(decoder)
        val partial = s.onWindowText("купи хлеб и мол")
        assertEquals("купи хлеб и", partial)
        assertEquals("купи хлеб и", s.stableText())
    }

    @Test
    fun continuousSpeechWithoutPausesReachesFinalWithoutDuplicates() {
        val decoder = FakeDecoder(
            "первое предложение второе слово мол",
            "молоко третье предложение",
        )
        val s = session(decoder)
        s.onWindowText("первое предложение второе слово мол")
        val stable = s.onWindowText("молоко третье предложение")
        assertEquals("первое предложение второе слово молоко третье", stable)
        val final = s.onFinalTail("предложение конец")
        assertEquals("первое предложение второе слово молоко третье предложение конец", final)
        assertEquals(1, final.split("молоко").size - 1)
    }

    @Test
    fun finalTailClosesTheHeldWordExactlyOnce() {
        val s = session(FakeDecoder())
        s.onWindowText("запиши заметку про моло")
        val fin = s.onFinalTail("молоко и хлеб")
        assertEquals("запиши заметку про молоко и хлеб", fin)
        assertEquals(fin, s.onFinalTail("молоко и хлеб"), "повторная финализация идемпотентна")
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
        s.onPcm(pcm(1_000))
        assertEquals(1, calls)
        val fin = s.onFinalPcm()
        assertEquals("", fin)
        assertTrue(s.isFinalized())
        val callsAfterFinal = calls
        assertEquals("", s.onPcm(pcm(1_000)), "финализированная сессия больше не декодирует")
        assertEquals(callsAfterFinal, calls)
        assertEquals("", s.onFinalPcm(), "повторная финализация идемпотентна")
        assertEquals(callsAfterFinal, calls)
    }

    @Test
    fun emptyAndNoiseWindowsPublishNothing() {
        val decoder = FakeDecoder()
        val s = session(decoder)
        assertEquals("", s.onWindowText(""))
        assertEquals("", s.onWindowText("   "))
        assertTrue(decoder.calls == 0)
        assertEquals("", s.onFinalTail(""))
    }

    @Test
    fun stablePrefixNeverShrinks() {
        val s = session(FakeDecoder())
        // «три» — последнее слово окна: удерживается (trim срезает закрывающий пробел).
        val a = s.onWindowText("раз два три ")
        assertEquals("раз два", a)
        // Следующее окно закрывает «три»: стабильный префикс только вырос.
        val b = s.onWindowText("раз два три че")
        assertTrue(b.startsWith(a), "stable только растёт: $a -> $b")
        assertEquals("раз два три", b, "«че» не закрыто — удерживается")
    }

    @Test
    fun pcmBelowStepDoesNotDecode() {
        val decoder = FakeDecoder("раз два три")
        val s = session(decoder)
        assertEquals("", s.onPcm(pcm(500)))
        assertEquals(0, decoder.calls)
        s.onPcm(pcm(600))
        assertEquals(1, decoder.calls, "шаг 1000 мс набран суммарно")
    }

    @Test
    fun emitSegmentsReportsOnlyNewDeltaFragmentsWithSpans() {
        // Накопленный декодер (как Sherpa непрерывной сессии): каждое окно
        // возвращает весь текст с начала, а не только новый кусок.
        val decoder = FakeDecoder(
            "привет мир как",
            "привет мир как дела",
            "привет мир как дела сегодня",
        )
        val segments = mutableListOf<Triple<String, Long, Long>>()
        val s = session(decoder, segments = segments, emitSegments = true)
        s.onPcm(pcm(1_000))
        s.onPcm(pcm(1_000))
        s.onPcm(pcm(1_000))

        assertEquals(
            listOf("привет мир", "как дела"),
            segments.map { it.first },
            "короткая однословная дельта «как» накоплена до gate-совместимой «как дела»",
        )
        assertEquals(listOf(0L to 1_000L, 1_000L to 3_000L), segments.map { it.second to it.third })
        val joined = segments.joinToString(" ") { it.first }
        assertEquals("привет мир как дела", joined, "склейка сегментов равна стабильному тексту без дублей")
        assertEquals(1, joined.split("привет").size - 1)
    }

    @Test
    fun emitSegmentsFinalTailGoesOutOnceAsDelta() {
        val decoder = FakeDecoder("раз два три")
        val segments = mutableListOf<Triple<String, Long, Long>>()
        val s = session(decoder, segments = segments, emitSegments = true)
        s.onWindowText("раз два три ")
        s.onWindowText("раз два три че")
        // «раз два» (< 8 символов) накоплено до gate-совместимого «раз два три»,
        // «че» удержано; финальный хвост «четыре пять» уходит отдельной дельтой.
        val final = s.onFinalTail("четыре пять")
        assertEquals("раз два три четыре пять", final)
        assertEquals(listOf("раз два три", "четыре пять"), segments.map { it.first })
        assertEquals(final, segments.joinToString(" ") { it.first })
        val countAfterFinal = segments.size
        s.onFinalTail("четыре пять")
        assertEquals(countAfterFinal, segments.size, "повторная финализация не плодит сегменты")
    }

    @Test
    fun boundedWindowWithOverlapAfterTwelveSeconds() {
        // Каждое окно — не больше windowBytes; после заполнения 12 с окно
        // перекрывает предыдущее на overlapMs (2 с) и дедуп снимает повтор.
        val windows = mutableListOf<Triple<Int, Long, String>>()
        var fed = 0L
        var calls = 0
        val decoder: (ByteArray) -> String = { bytes ->
            calls++
            val startMs = fed - bytes.size / 32L
            windows += Triple(bytes.size, startMs, "w$calls")
            "w$calls"
        }
        val s = StreamingDictationSession(decodeWindow = decoder)
        repeat(13) {
            fed += 1_000
            s.onPcm(pcm(1_000))
        }
        // 12 декодов до переполнения окна (на каждом шаге 1000 мс), затем
        // ротация: 13-й декод идёт по окну [10 с .. 13 с] = 3 с.
        assertEquals(13, windows.size)
        val firstWindow = windows.first()
        assertEquals(1_000 * 32, firstWindow.first)
        val afterRotate = windows.last()
        assertEquals(3_000 * 32, afterRotate.first, "переполнение 12 с → окно 2 с перекрытия + 1 с новой речи")
        assertEquals(10_000L, afterRotate.second, "окно начинается с 10 с: перекрытие с прошлым окном [0..12] — 2 с")
        assertTrue(windows.all { it.first <= s.windowBytes }, "окно ограничено windowBytes: ${windows.maxOf { it.first }}")
    }

    @Test
    fun overlapTailOfPreviousWindowIsDeduplicatedOnMerge() {
        val s = session(FakeDecoder(), emitSegments = false)
        // Прошлое окно [0..12] дало стабильное "раз два три"; новое окно
        // [10..13] начинается с тех же двух слов перекрытия.
        s.onWindowText("раз два три")
        val merged = s.onWindowText("два три четыре")
        assertEquals("раз два три", merged, "последнее слово удерживается до финализации")
        assertEquals("раз два три четыре", s.onFinalTail("два три четыре"), "слова перекрытия не дублируются")
    }
}
