package com.pusios.pots.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Prompt enhancement is content-type aware: image, video, music and TTS each
 * get their own enhancement template, and the raw user text always survives.
 * Each template must ask the model for the artefact its content type needs:
 * a production plan for video, a style line plus FULL lyrics with sections for
 * music, plain spoken text for voice-over.
 */
class PromptEnhancerTemplateTest {

    @Test
    fun imageTargetKeepsImageTemplate() {
        val prompt = PromptEnhancer.buildPrompt("кот на крыше", PromptTarget.Image)
        assertTrue(prompt.contains("изображения"), prompt)
        assertTrue(prompt.contains("композиц"), prompt)
        assertTrue(prompt.contains("свет"), prompt)
        assertTrue(prompt.contains("Запрос: кот на крыше"), prompt)
    }

    @Test
    fun videoTargetUsesVideoTemplate() {
        val prompt = PromptEnhancer.buildPrompt("машина едет", PromptTarget.Video)
        assertTrue(prompt.contains("видео"), prompt)
        assertTrue(prompt.contains("движение"), prompt)
        assertTrue(prompt.contains("Запрос: машина едет"), prompt)
    }

    @Test
    fun videoTemplateAsksForProductionPlan() {
        val prompt = PromptEnhancer.buildPrompt("сделай классное видео про кота", PromptTarget.Video)
        // Scene/plot, characters, action, spoken lines, camera work, light, style, timing, sound.
        assertTrue(prompt.contains("сцен"), prompt)
        assertTrue(prompt.contains("персонаж"), prompt)
        assertTrue(prompt.contains("действие"), prompt)
        assertTrue(prompt.contains("реплик"), prompt)
        assertTrue(prompt.contains("диалог"), prompt)
        assertTrue(prompt.contains("камер"), prompt)
        assertTrue(prompt.contains("раскадровк"), prompt)
        assertTrue(prompt.contains("свет"), prompt)
        assertTrue(prompt.contains("атмосфер"), prompt)
        assertTrue(prompt.contains("стиль"), prompt)
        assertTrue(prompt.contains("тайминг"), prompt)
        assertTrue(prompt.contains("звук"), prompt)
        assertTrue(prompt.contains("на языке исходного запроса"), prompt)
    }

    @Test
    fun musicTargetUsesMusicTemplate() {
        val prompt = PromptEnhancer.buildPrompt("лоуфай бит", PromptTarget.Music)
        assertTrue(prompt.contains("музык"), prompt)
        assertTrue(prompt.contains("Запрос: лоуфай бит"), prompt)
    }

    @Test
    fun musicTemplateAsksForStyleAndFullLyricsWithSections() {
        val prompt = PromptEnhancer.buildPrompt("сделай классный трек про любовь", PromptTarget.Music)
        // Style block: genre, mood, instruments, vocal character, production.
        assertTrue(prompt.contains("жанр"), prompt)
        assertTrue(prompt.contains("настроен"), prompt)
        assertTrue(prompt.contains("инструмент"), prompt)
        assertTrue(prompt.contains("вокал"), prompt)
        assertTrue(prompt.contains("продакшен"), prompt)
        // Full lyrics with section tags.
        assertTrue(prompt.contains("ПОЛНЫЙ текст песни"), prompt)
        assertTrue(prompt.contains("[Intro]"), prompt)
        assertTrue(prompt.contains("[Verse 1]"), prompt)
        assertTrue(prompt.contains("[Chorus]"), prompt)
        assertTrue(prompt.contains("[Bridge]"), prompt)
        assertTrue(prompt.contains("[Outro]"), prompt)
        // User's own words are kept; instrumental requests skip the lyrics.
        assertTrue(prompt.contains("сохрани"), prompt)
        assertTrue(prompt.contains("инструментал"), prompt)
        // No technical mix/BPM description instead of a song.
        assertTrue(prompt.contains("эквалайзер"), prompt)
        assertTrue(prompt.contains("BPM"), prompt)
        assertTrue(prompt.contains("тихие низы"), prompt)
        assertTrue(prompt.contains("не заменяй песню"), prompt)
        assertTrue(prompt.contains("на языке исходного запроса"), prompt)
        assertTrue(prompt.contains("Suno/PlusVibe"), prompt)
    }

    @Test
    fun ttsTargetUsesVoiceoverTemplate() {
        val prompt = PromptEnhancer.buildPrompt("Привет, запятая, мир", PromptTarget.Tts)
        assertTrue(prompt.contains("озвуч"), prompt)
        assertTrue(prompt.contains("пунктуаци"), prompt)
        // Stage directions like «запятая» must be stripped from the spoken text.
        assertTrue(prompt.contains("ремарк"), prompt)
        assertTrue(prompt.contains("Запрос: Привет, запятая, мир"), prompt)
    }

    @Test
    fun eachTargetHasItsOwnTemplate() {
        val targets = PromptTarget.entries.toList()
        val templates = targets.map { PromptEnhancer.buildPrompt("x", it) }.toSet()
        assertEquals(targets.size, templates.size)
    }

    @Test
    fun defaultTargetIsImageForBackwardCompatibility() {
        assertEquals(PromptEnhancer.buildPrompt("x", PromptTarget.Image), PromptEnhancer.buildPrompt("x"))
    }

    @Test
    fun modelPromptLimitIsPassedToTheModel() {
        val prompt = PromptEnhancer.buildPrompt(
            "трек про дождь",
            PromptTarget.Music,
            PromptEnhancerModel(id = "suno", promptLimit = 5000),
        )
        assertTrue(prompt.contains("Запрос: трек про дождь"), prompt)
        assertTrue(prompt.contains("5000"), prompt)
        // A missing or non-positive limit adds nothing.
        assertTrue(!PromptEnhancer.buildPrompt("x", PromptTarget.Image, PromptEnhancerModel(promptLimit = 0)).contains("уложись"))
    }
}
