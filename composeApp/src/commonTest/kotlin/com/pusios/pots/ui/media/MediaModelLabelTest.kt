package com.pusios.pots.ui.media

import com.pusios.pots.media.MediaKind
import com.pusios.pots.media.MediaModel
import com.pusios.pots.media.modelDisplayName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Plan §6.2 / W6: the human model label and the model sheet's search. */
class MediaModelLabelTest {

    private fun model(
        id: String,
        kind: MediaKind = MediaKind.Image,
        note: String? = null,
        task: String? = null,
    ) = MediaModel(id = id, kind = kind, note = note, task = task)

    // -- modelDisplayName -----------------------------------------------------

    @Test
    fun `id becomes a spaced human label`() {
        assertEquals("GPT Image 2", modelDisplayName("gpt-image-2"))
        assertEquals("Sora 2", modelDisplayName("sora_2"))
        assertEquals("Eleven TTS V3", modelDisplayName("eleven-tts-v3"))
    }

    @Test
    fun `each part is capitalised once`() {
        assertEquals("Flux Pro", modelDisplayName("flux-pro"))
        // An already capitalised part keeps its shape.
        assertEquals("Flux Pro", modelDisplayName("Flux Pro"))
    }

    @Test
    fun `blank id has no label`() {
        assertEquals("", modelDisplayName(""))
        assertEquals("", modelDisplayName("   "))
    }

    // -- filterModels ---------------------------------------------------------

    private val catalog = listOf(
        model("gpt-image-2", note = "Новая модель OpenAI", task = "text-to-image"),
        model("flux-pro", note = "Быстрая генерация", task = "text-to-image"),
        model("veo-3", kind = MediaKind.Video, note = "Видео из текста", task = "text-to-video"),
        model("eleven-tts-v3", kind = MediaKind.Audio, note = "Озвучка", task = "tts"),
    )

    @Test
    fun `blank query keeps the whole list`() {
        assertEquals(catalog, filterModels(catalog, ""))
        assertEquals(catalog, filterModels(catalog, "   "))
    }

    @Test
    fun `query matches the raw id`() {
        assertEquals(listOf("flux-pro"), filterModels(catalog, "flux").map { it.id })
    }

    @Test
    fun `query matches the human label`() {
        // «GPT Image 2» is derived from the id; the query hits the label's words.
        assertEquals(listOf("gpt-image-2"), filterModels(catalog, "image 2").map { it.id })
    }

    @Test
    fun `query matches the note`() {
        assertEquals(listOf("flux-pro"), filterModels(catalog, "быстрая").map { it.id })
    }

    @Test
    fun `query matches the task`() {
        assertEquals(listOf("veo-3"), filterModels(catalog, "text-to-video").map { it.id })
        assertEquals(listOf("eleven-tts-v3"), filterModels(catalog, "tts").map { it.id })
    }

    @Test
    fun `search is case insensitive and trims the query`() {
        assertEquals(listOf("gpt-image-2"), filterModels(catalog, "  OPENAI ").map { it.id })
    }

    @Test
    fun `no match yields an empty list`() {
        assertTrue(filterModels(catalog, "нет-такой-модели").isEmpty())
    }

    @Test
    fun `model fields the sheet reads stay untouched by filtering`() {
        val only = filterModels(catalog, "sora")
        assertTrue(only.isEmpty())
        val kept = filterModels(catalog, "gpt").single()
        assertEquals("Новая модель OpenAI", kept.note)
        assertEquals("text-to-image", kept.task)
    }
}
