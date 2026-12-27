package com.pusios.pots.handsfree

import com.pusios.pots.pinsession.GateVerdict
import com.pusios.pots.pinsession.RawSegment
import com.pusios.pots.pinsession.SegmentGate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Сквозная проверка production-потребителя: дельта-сегменты потокового декодера
 * (Sherpa непрерывной сессии «Пин») проходят через SegmentGate без потери слов.
 * Регрессия ревью раунда 2: однословные дельты и финальный хвост с нулевым span
 * отбрасывались как TooShort/TooBrief, и «Пин» терял слова.
 */
class StreamingDictationSegmentGateTest {

    private val words = listOf("привет", "мир", "как", "дела", "сегодня", "утром", "хорошо")

    @Test
    fun streamingDeltaSegmentsKeepEveryWordThroughSegmentGate() {
        val speaker = SyntheticSpeaker(words, speechMs = 400, gapMs = 400)
        val gate = SegmentGate()
        val kept = mutableListOf<String>()
        val dropped = mutableListOf<String>()
        val s = StreamingDictationSession(
            decodeWindow = SyntheticWindowDecoder(speaker),
            // Сегменты по 1–2 слова: каждая дельта проходит gate по отдельности.
            policy = DictationSegmentPolicy(minSegmentMs = 800, trailingSilenceMs = 300),
            emitSegments = true,
            onSegment = { text, startMs, endMs ->
                when (val verdict = gate.offer(RawSegment(startMs, endMs, text))) {
                    is GateVerdict.Keep -> {
                        if (verdict.merged) {
                            kept[kept.lastIndex] = verdict.segment.text
                        } else {
                            kept += verdict.segment.text
                        }
                    }

                    is GateVerdict.Drop -> dropped += "$text:${verdict.reason}"
                }
            },
        )
        var offset = 0
        val pcm = speaker.pcm()
        while (offset < pcm.size) {
            val end = minOf(offset + 2_048, pcm.size)
            s.onPcm(pcm.copyOfRange(offset, end))
            offset = end
        }
        val final = s.onFinalPcm()

        assertEquals(words, final.split(" ").filter { it.isNotBlank() })
        assertTrue(dropped.isEmpty(), "ни одна дельта не потеряна: $dropped")
        assertEquals(kept.single(), final, "все дельты одной фразы склеены в один сегмент")
    }

    @Test
    fun firstShortStreamingFragmentIsNotLost() {
        // Первый стабильный префикс может быть одним словом: сессия накапливает
        // дельту до gate-совместимой, а не отдаёт её под TooShort.
        val windows = ArrayDeque(listOf("привет мир", "привет мир как дела", "привет мир как дела"))
        val gate = SegmentGate()
        val kept = mutableListOf<String>()
        val s = StreamingDictationSession(
            decodeWindow = { if (windows.isEmpty()) "" else windows.removeFirst() },
            emitSegments = true,
            onSegment = { text, startMs, endMs ->
                val verdict = gate.offer(RawSegment(startMs, endMs, text))
                if (verdict is GateVerdict.Keep) {
                    if (verdict.merged) {
                        kept[kept.lastIndex] = verdict.segment.text
                    } else {
                        kept += verdict.segment.text
                    }
                }
            },
        )
        val pcm = ByteArray(1_000 * 32) { index -> if (index % 2 == 0) 0x40 else 0x1F }
        s.onPcm(pcm)
        assertEquals("привет", s.stableText())
        assertTrue(kept.isEmpty(), "однословная дельта «привет» накоплена, а не отдана под TooShort")
        s.onPcm(pcm)
        assertEquals("привет мир как", s.stableText())
        val final = s.onFinalPcm()
        assertEquals("привет мир как дела", final)
        assertEquals(final, kept.joinToString(" "))
    }
}
