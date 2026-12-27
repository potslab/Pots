package com.pusios.pots.handsfree

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Границы сегментов: что реально уходит в декодер.
 *
 * Паузы между словами 300 мс короче порога [DictationSegmentPolicy.trailingSilenceMs]
 * (1,2 с), поэтому сегмент закрывает только предел [StreamingDictationSession.maxSegmentBytes]
 * (30 с), который режет по кадру минимальной энергии. Проверяем, что окна не
 * превышают предел и что коммит-окна начинаются и заканчиваются кадром тишины:
 * тогда ни одно слово не разрезано между сегментами и дублей не будет.
 */
class StreamingDictationSegmentBoundaryTest {

    /** 79 слов × (500 + 300) мс ≈ 63 с: на пределе 30 с это два коммита. */
    private val words = (0 until 79).map { "слово$it" }

    private fun tokens(text: String): List<String> = text.split(" ").filter { it.isNotBlank() }

    @Test
    fun decodeWindowsAreBoundedAndCommitWindowsCutAtSilence() {
        val speaker = SyntheticSpeaker(words, speechMs = 500, gapMs = 300)
        val decoder = SyntheticWindowDecoder(speaker)
        val windows = mutableListOf<Pair<DictationWindowKind, ByteArray>>()
        val session = StreamingDictationSession(decodeWindow = decoder)
        session.onDecodedWindow = { kind, bytes -> windows += kind to bytes }

        var offset = 0
        val pcm = speaker.pcm()
        while (offset < pcm.size) {
            val end = minOf(offset + 2_048, pcm.size)
            session.onPcm(pcm.copyOfRange(offset, end))
            offset = end
        }
        val final = session.onFinalPcm()

        // Текст целый: суффиксов нет, каждое слово один раз.
        assertEquals(words, tokens(final))
        assertEquals(
            emptySet(),
            windows.flatMap { decoder.tokensOf(it.second) }.toSet() - words.toSet(),
            "ни одно окно не начинается с середины слова — иначе декодер вернул бы суффикс",
        )

        assertTrue(windows.isNotEmpty(), "сессия действительно декодировала окна")
        for ((kind, bytes) in windows) {
            assertTrue(
                bytes.size <= session.maxSegmentBytes,
                "окно $kind длиной ${bytes.size} больше предела ${session.maxSegmentBytes}",
            )
        }

        val commits = windows.filter { it.first == DictationWindowKind.Segment }
        assertTrue(commits.size >= 2, "предел 30 с при 63 с речи даёт несколько коммитов: ${commits.size}")
        // Первое окно сессии начинается с начала записи, а не с реза.
        for ((_, bytes) in commits.drop(1)) {
            assertTrue(isSilentFrame(bytes, 0), "коммит-окно начинается в кадре тишины")
            val lastFrame = bytes.size / SyntheticSpeaker.FRAME_BYTES - 1
            assertTrue(
                isSilentFrame(bytes, lastFrame * SyntheticSpeaker.FRAME_BYTES),
                "коммит-окно заканчивается кадром тишины",
            )
        }
    }

    @Test
    fun partialWindowsGrowWithTheSegmentAndNeverExceedTheLimit() {
        val speaker = SyntheticSpeaker(words, speechMs = 500, gapMs = 120)
        val windows = mutableListOf<Pair<DictationWindowKind, ByteArray>>()
        val session = StreamingDictationSession(decodeWindow = SyntheticWindowDecoder(speaker))
        session.onDecodedWindow = { kind, bytes -> windows += kind to bytes }

        var offset = 0
        val pcm = speaker.pcm()
        while (offset < pcm.size) {
            val end = minOf(offset + 2_048, pcm.size)
            session.onPcm(pcm.copyOfRange(offset, end))
            offset = end
        }

        val partials = windows.filter { it.first == DictationWindowKind.Partial }.map { it.second.size }
        assertTrue(partials.isNotEmpty(), "partial-декоды есть")
        assertTrue(partials.all { it <= session.maxSegmentBytes }, "partial-окно в пределе")

        // Внутри сегмента окно только растёт; после коммита начинается новый.
        var previous = 0
        for ((kind, bytes) in windows) {
            if (kind != DictationWindowKind.Partial) {
                previous = 0
                continue
            }
            assertTrue(bytes.size >= previous, "partial-окно растёт от начала сегмента")
            previous = bytes.size
        }
    }

    /** RMS кадра 20 мс ниже порога тишины сессии — тишина. */
    private fun isSilentFrame(bytes: ByteArray, offset: Int): Boolean {
        val end = minOf(offset + SyntheticSpeaker.FRAME_BYTES, bytes.size)
        var sum = 0.0
        var index = offset
        var samples = 0
        while (index + 1 < end) {
            val sample = ((bytes[index].toInt() and 0xFF) or (bytes[index + 1].toInt() shl 8)).toShort()
            sum += sample.toDouble() * sample.toDouble()
            samples++
            index += 2
        }
        if (samples == 0) return true
        return kotlin.math.sqrt(sum / samples) < 250.0
    }
}
