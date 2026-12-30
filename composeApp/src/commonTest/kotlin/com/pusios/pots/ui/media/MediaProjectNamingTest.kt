package com.pusios.pots.ui.media

import com.pusios.pots.media.MediaProjectMeta
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Plan §6.5 / W7: the name a duplicated project gets. «<name> (копия)» first,
 * then numbered copies so two duplicates never collide.
 */
class MediaProjectNamingTest {

    private fun meta(id: String, name: String) = MediaProjectMeta(
        id = id,
        name = name,
        updatedAtMs = 0L,
        elementCount = 0,
    )

    @Test
    fun `first copy is named with the default suffix`() {
        assertEquals("Проект, 14 ноя (копия)", uniqueCopyName("Проект, 14 ноя", emptyList()))
    }

    @Test
    fun `an existing copy pushes the number to two`() {
        val existing = listOf(meta("1", "Проект (копия)"), meta("2", "Проект"))
        assertEquals("Проект (копия 2)", uniqueCopyName("Проект", existing))
    }

    @Test
    fun `existing numbered copies are skipped in order`() {
        val existing = listOf(
            meta("1", "Проект (копия)"),
            meta("2", "Проект (копия 2)"),
            meta("3", "Проект (копия 3)"),
        )
        assertEquals("Проект (копия 4)", uniqueCopyName("Проект", existing))
    }

    @Test
    fun `a blank source name falls back to a readable one`() {
        assertEquals("Без названия (копия)", uniqueCopyName("   ", emptyList()))
    }

    @Test
    fun `the source name is trimmed`() {
        assertEquals("Дом (копия)", uniqueCopyName("  Дом  ", emptyList()))
    }

    @Test
    fun `a longer source name keeps its own numbering`() {
        val existing = listOf(meta("1", "Дом (копия)"))
        assertEquals("Дом (копия 2)", uniqueCopyName("Дом", existing))
    }
}
