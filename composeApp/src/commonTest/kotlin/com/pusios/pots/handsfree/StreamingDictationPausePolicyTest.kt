package com.pusios.pots.handsfree

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Пауза 1,2 с — конец фразы, короткий межсловный зазор — нет.
 *
 * Регрессия 3.26: GigaAM v4 — full-context офлайн-модель, и рез в 300-мс паузе
 * после 4 с речи рвал фразу на окна: «любви Посмотрит» превращалось в
 * «любви… Смотрит», «грешные мои» — в «грешной. Мои», «хлеб, сыр» — в
 * «хлеб. Сыр». Теперь сегмент закрывает только пауза ≥ 1,2 с, а левая часть
 * заканчивается одним кадром тишины после последнего кадра речи.
 */
class StreamingDictationPausePolicyTest {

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

    @Test
    fun shortWordGapDoesNotCloseTheSegment() {
        // 900 мс между словами — короче порога 1,2 с: окно одно, до финала.
        val words = (0 until 8).map { "слово$it" }
        val speaker = SyntheticSpeaker(words, speechMs = 500, gapMs = 900)
        val windows = mutableListOf<Pair<DictationWindowKind, ByteArray>>()
        val session = StreamingDictationSession(decodeWindow = SyntheticWindowDecoder(speaker))
        session.onDecodedWindow = { kind, bytes -> windows += kind to bytes }

        feed(session, speaker.pcm())
        val final = session.onFinalPcm()

        assertEquals(words, tokens(final), "короткая пауза не режет фразу: все слова целые, по одному разу")
        assertTrue(
            windows.none { it.first == DictationWindowKind.Segment },
            "сегмент не закрывался: ${windows.map { it.first }}",
        )
        val finalWindow = windows.last { it.first == DictationWindowKind.Final }.second
        assertEquals(words, SyntheticWindowDecoder(speaker).tokensOf(finalWindow), "финал получил всю фразу")
    }

    @Test
    fun phrasePauseClosesTheSegmentAtItsStartAndKeepsBothSidesIntact() {
        // 1,5 с паузы после третьего слова: сегмент закрывается в начале паузы,
        // одно окно не дублирует и не теряет ни одного слова.
        val words = (0 until 4).map { "слово$it" }
        val speaker = SyntheticSpeaker(words, speechMs = 500, gapMs = 1_500)
        val windows = mutableListOf<Pair<DictationWindowKind, ByteArray>>()
        val session = StreamingDictationSession(decodeWindow = SyntheticWindowDecoder(speaker))
        session.onDecodedWindow = { kind, bytes -> windows += kind to bytes }

        feed(session, speaker.pcm())
        val final = session.onFinalPcm()

        assertEquals(words, tokens(final), "все слова ровно один раз и в порядке речи")

        val commits = windows.filter { it.first == DictationWindowKind.Segment }.map { it.second }
        assertEquals(1, commits.size, "ровно один сегмент закрыт длинной паузой")
        val left = commits.first()
        // Слова 0..2 (0–4,5 с) + один кадр тишины 20 мс после последнего кадра речи.
        assertEquals(4_520 * SyntheticSpeaker.BYTES_PER_MS, left.size, "левая часть = речь + 1 кадр тишины")
        assertEquals(
            words.take(3),
            SyntheticWindowDecoder(speaker).tokensOf(left),
            "сегмент не разрезал третье слово",
        )
        val leftFrames = left.size / SyntheticSpeaker.FRAME_BYTES
        assertTrue(
            isSilentFrame(left, (leftFrames - 1) * SyntheticSpeaker.FRAME_BYTES),
            "левая часть заканчивается кадром тишины",
        )
        assertTrue(!isSilentFrame(left, 0), "первое окно начинается с речи, а не с реза")

        // Правая часть начинается в тишине: следующее окно (partial после коммита)
        // не начинается с середины слова.
        val afterCommit = windows.dropWhile { it.first != DictationWindowKind.Segment }.getOrNull(1)
        assertTrue(afterCommit != null, "после коммита сессия декодирует остаток")
        assertTrue(isSilentFrame(afterCommit.second, 0), "остаток начинается кадром тишины")

        // Покрытие PCM ровно один раз: Segment + Final без пропусков и наложений.
        val decodedBytes = windows
            .filter { it.first != DictationWindowKind.Partial }
            .sumOf { it.second.size }
        assertEquals(speaker.pcm().size, decodedBytes, "Segment + Final покрывают PCM целиком")
    }

    @Test
    fun segmentLimitCutsAtTheLastRealPauseAndNeverMidWord() {
        // 38,5 с речи с паузами 600 мс (< 1,2 с, сегмент ими не закрыть):
        // предел 30 с режет по последней паузе перед пределом, а не по
        // случайному кадру в середине слова.
        val words = (0 until 35).map { "слово$it" }
        val speaker = SyntheticSpeaker(words, speechMs = 500, gapMs = 600)
        val windows = mutableListOf<Pair<DictationWindowKind, ByteArray>>()
        val session = StreamingDictationSession(decodeWindow = SyntheticWindowDecoder(speaker))
        session.onDecodedWindow = { kind, bytes -> windows += kind to bytes }

        feed(session, speaker.pcm())
        val final = session.onFinalPcm()

        assertEquals(words, tokens(final), "предел не разрезал ни одного слова: все слова целые, по одному разу")
        val commits = windows.filter { it.first == DictationWindowKind.Segment }.map { it.second }
        assertTrue(commits.isNotEmpty(), "предел 30 с закрыл хотя бы один сегмент")
        for (left in commits) {
            assertTrue(left.size <= session.maxSegmentBytes, "сегмент не превышает предел")
            val leftFrames = left.size / SyntheticSpeaker.FRAME_BYTES
            assertTrue(
                isSilentFrame(left, (leftFrames - 1) * SyntheticSpeaker.FRAME_BYTES),
                "рез по пределу оставляет кадр тишины в конце левой части",
            )
        }
        val afterCommit = windows.dropWhile { it.first != DictationWindowKind.Segment }.getOrNull(1)
        assertTrue(afterCommit != null, "после коммита есть остаток")
        assertTrue(isSilentFrame(afterCommit.second, 0), "остаток начинается с тишины, а не с середины слова")
    }
}
