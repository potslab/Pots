package com.pusios.pots.handsfree

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Пятиминутная ручная диктовка: внутренняя нарезка 30 с (профиль
 * [RecognitionProfile.ManualDictation]) не должна обрезать слова, повторять
 * текст или растить память сессии. PCM синтетический, декодер подменён —
 * модель и микрофон не нужны.
 *
 * Слова идут без пауз ≥ 1,2 с, поэтому единственный способ закрыть сегмент —
 * предел: рез обязан попасть в паузу между словами.
 */
class StreamingDictationFiveMinuteTest {

    /** 60 «слов» по 4,76 с речи + 240 мс паузы = ровно 5 минут. */
    private val words = (0 until 60).map { "слово$it" }
    private val speaker = SyntheticSpeaker(words, speechMs = 4_760, gapMs = 240)

    /** Кадр AudioRecord в проде: 2 КБ ≈ 64 мс. */
    private val chunkBytes = 2_048

    private fun tokens(text: String): List<String> = text.split(" ").filter { it.isNotBlank() }

    @Test
    fun fiveMinuteDictationKeepsEverySampleOnceAndMemoryBounded() {
        val decoder = SyntheticWindowDecoder(speaker)
        val windows = mutableListOf<Pair<DictationWindowKind, ByteArray>>()
        val session = StreamingDictationSession(
            decodeWindow = decoder,
            policy = DictationSegmentPolicy.forProfile(RecognitionProfile.ManualDictation.segmentMs),
        )
        session.onDecodedWindow = { kind, bytes -> windows += kind to bytes }

        val pcm = speaker.pcm()
        var offset = 0
        while (offset < pcm.size) {
            val end = minOf(offset + chunkBytes, pcm.size)
            session.onPcm(pcm.copyOfRange(offset, end))
            assertTrue(
                session.retainedBytes <= session.maxSegmentBytes + chunkBytes,
                "удержано ${session.retainedBytes} байт при пределе ${session.maxSegmentBytes}",
            )
            offset = end
        }
        val final = session.onFinalPcm()

        // Текст без повторов и обрезков: 30-с рез не рвёт слово.
        assertEquals(words, tokens(final), "каждое слово ровно один раз и в порядке речи")

        // Каждый сэмпл ушёл в декодер ровно один раз: Segment+Final окна
        // разбивают PCM без пропусков и наложений (Partial — диагностика).
        val decodedBytes = windows
            .filter { it.first != DictationWindowKind.Partial }
            .sumOf { it.second.size }
        assertEquals(pcm.size, decodedBytes, "Segment+Final окна покрывают PCM целиком")

        val commits = windows.filter { it.first == DictationWindowKind.Segment }.map { it.second.size }
        assertTrue(commits.size >= 8, "пятиминутная запись режется на 25–30-с сегменты: ${commits.size}")
        val limitBytes = 30_000 * SyntheticSpeaker.BYTES_PER_MS
        // Рез по пределу идёт по последней паузе перед ним; при ритме слов
        // 5 с она бывает на 25 с, а не ровно на 30-й.
        val minBytes = 24_000 * SyntheticSpeaker.BYTES_PER_MS
        for (bytes in commits) {
            assertTrue(bytes <= limitBytes, "сегмент $bytes байт больше 30 с")
            assertTrue(bytes >= minBytes, "сегмент $bytes байт заметно короче 30 с")
        }
    }
}
