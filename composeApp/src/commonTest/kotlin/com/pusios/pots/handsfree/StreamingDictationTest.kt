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
    ): StreamingDictationSession = StreamingDictationSession(
        decodeWindow = decoder,
        onPartial = { partials += it },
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
}
