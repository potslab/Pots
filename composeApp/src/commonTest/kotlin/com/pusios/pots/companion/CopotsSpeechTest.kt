package com.pusios.pots.companion

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Speech while the agent writes. A remote backend streams one answer over a
 * minute and more; the cube must hear the first sentence as soon as it exists,
 * and must never hear the same words twice.
 */
class CopotsSpeechTest {

    @Test
    fun `a sentence is spoken as soon as it is finished, not when the turn ends`() {
        val feed = CopotsSpeechFeed()
        // A growing row, as the Hermes turn writes it.
        assertEquals(emptyList(), feed.update("Проверил лог"))
        assertEquals(emptyList(), feed.update("Проверил лог кубика и вижу ошибку"))
        val first = feed.update("Проверил лог кубика и вижу ошибку в канале.")
        assertEquals(listOf("Проверил лог кубика и вижу ошибку в канале."), first)
        assertTrue(feed.started)
        // The rest arrives later and is spoken then, without the head again.
        assertEquals(emptyList(), feed.update("Проверил лог кубика и вижу ошибку в канале. Сейчас починю"))
        assertEquals(
            listOf("Сейчас починю и перепроверю."),
            feed.update("Проверил лог кубика и вижу ошибку в канале. Сейчас починю и перепроверю."),
        )
    }

    @Test
    fun `an unfinished tail is held back until the turn ends`() {
        val feed = CopotsSpeechFeed()
        assertEquals(emptyList(), feed.update("Готово."))
        assertEquals(emptyList(), feed.update("Готово. Осталось"))
        // Nothing was long enough to end on its own, so the turn end speaks it whole.
        assertEquals(listOf("Готово. Осталось проверить"), feed.finish("Готово. Осталось проверить"))
    }

    @Test
    fun `the same text twice speaks nothing the second time`() {
        val feed = CopotsSpeechFeed()
        val text = "Первое предложение здесь достаточно длинное. Второе предложение тоже вполне длинное."
        assertEquals(
            listOf(
                "Первое предложение здесь достаточно длинное.",
                "Второе предложение тоже вполне длинное.",
            ),
            feed.update(text),
        )
        assertEquals(emptyList(), feed.update(text))
        assertEquals(emptyList(), feed.finish(text))
    }

    @Test
    fun `a final rewrite that is not an extension does not repeat the answer`() {
        val feed = CopotsSpeechFeed()
        assertEquals(listOf("Ответ был такой, и он длинный."), feed.update("Ответ был такой, и он длинный."))
        // The runner rewrote the row into something else entirely.
        assertEquals(emptyList(), feed.update("Совсем другой текст без продолжения."))
        assertEquals(emptyList(), feed.finish("Совсем другой текст без продолжения."))
    }

    @Test
    fun `a fenced block is never spoken, and text after it is`() {
        val feed = CopotsSpeechFeed()
        assertEquals(emptyList(), feed.update("Вот код: ```fun main() {"))
        assertEquals(emptyList(), feed.update("Вот код: ```fun main() {\n}\n```"))
        // The prose before the fence is real speech; the code inside is not.
        val spoken = feed.update("Вот код: ```fun main() {\n}\n``` Собралось без единой ошибки, всё чисто.")
        assertEquals(1, spoken.size)
        val sentence = spoken.single()
        assertTrue(sentence.contains("Собралось без единой ошибки, всё чисто."))
        assertFalse(sentence.contains("fun main"), "code is not read out")
        assertFalse(sentence.contains("```"), "fences are not read out")
    }

    @Test
    fun `an unpunctuated wall is cut at a space so it is not silent forever`() {
        val feed = CopotsSpeechFeed()
        val long = "слово ".repeat(60).trim()
        val spoken = feed.update(long)
        assertTrue(spoken.isNotEmpty(), "a 359-char line without a full stop must be spoken as it grows")
        assertTrue(spoken.all { it.length <= CopotsSpeechFeed.MAX_SENTENCE })
        assertFalse(spoken.joinToString(" ").contains("  "), "cut on a space, not inside a word")
    }

    @Test
    fun `short abbreviations are not split into their own sentence`() {
        val feed = CopotsSpeechFeed()
        // Under MIN_SENTENCE a full stop does not end a sentence.
        assertEquals(emptyList(), feed.update("т.е."))
        assertEquals(listOf("т.е. дальше идёт обычный текст."), feed.update("т.е. дальше идёт обычный текст."))
    }
}
