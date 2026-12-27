package com.pusios.pots.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * [PromptEnhancer.clean] prepares the model answer for the prompt field:
 * markdown fences and service labels are stripped, line breaks and section
 * tags stay intact, and a long answer is cut on a line boundary instead of
 * in the middle of a song.
 */
class PromptEnhancerCleanTest {

    @Test
    fun stripsMarkdownFencesAndKeepsLyricsAndSections() {
        val raw = "```markdown\nСтиль: инди-рок, тёплый вокал, живые барабаны\n\n[Verse 1]\nПервая строка\nВторая строка\n\n[Chorus]\nПрипев целиком\n```"
        val cleaned = PromptEnhancer.clean(raw)
        assertFalse(cleaned.contains("```"), cleaned)
        assertFalse(cleaned.contains("markdown"), cleaned)
        assertTrue(cleaned.startsWith("Стиль: инди-рок, тёплый вокал, живые барабаны"), cleaned)
        assertTrue(cleaned.contains("[Verse 1]\nПервая строка\nВторая строка\n\n[Chorus]\nПрипев целиком"), cleaned)
    }

    @Test
    fun stripsServicePrefixBeforeContent() {
        val ru = PromptEnhancer.clean("Вот улучшенный промпт:\n\n[Intro]\nТихий дождь за окном")
        assertTrue(ru.startsWith("[Intro]\nТихий дождь за окном"), ru)

        val en = PromptEnhancer.clean("Prompt:\n\nA cat sleeping on a warm roof")
        assertEquals("A cat sleeping on a warm roof", en)
    }

    @Test
    fun keepsWrappedQuotesOffTheAnswer() {
        assertEquals("кот на крыше", PromptEnhancer.clean("«кот на крыше»"))
    }

    @Test
    fun defaultLimitKeepsAFullSongLongerThanFourThousandChars() {
        val lines = mutableListOf<String>()
        var i = 1
        while (lines.joinToString("\n").length <= 4500) {
            lines += "Строка номер $i — слова песни про дом"
            i++
        }
        val song = lines.joinToString("\n")
        assertTrue(song.length in 4001..PromptEnhancer.DEFAULT_MAX_CHARS, "fixture length ${song.length}")
        val cleaned = PromptEnhancer.clean(song)
        assertEquals(song, cleaned)
    }

    @Test
    fun truncatesOnALineBoundaryNotMidLine() {
        val song = (1..40).joinToString("\n") { "Строка номер $it — слова песни про дорогу домой" }
        val cleaned = PromptEnhancer.clean(song, maxChars = 260)
        assertTrue(cleaned.length <= 260, "length ${cleaned.length}")
        assertTrue(song.startsWith(cleaned), cleaned)
        // Every kept line is a complete fixture line.
        cleaned.lines().forEach { line ->
            assertTrue(line.startsWith("Строка номер ") && line.endsWith("домой"), "cut mid-line: $line")
        }
    }

    @Test
    fun truncationDropsADanglingSectionTag() {
        val song = "[Verse 1]\naaaa\n[Chorus]\nbbbb"
        val cut = song.indexOf("[Chorus]") + "[Chorus]".length + 1
        val cleaned = PromptEnhancer.clean(song, maxChars = cut)
        assertEquals("[Verse 1]\naaaa", cleaned)
    }

    @Test
    fun blankAnswerStaysBlank() {
        assertEquals("", PromptEnhancer.clean("   \n```\n```\n"))
    }
}
