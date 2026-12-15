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

    @Test
    fun streamingDeltaSegmentsKeepEveryWordThroughSegmentGate() {
        val windows = ArrayDeque(
            listOf(
                "привет мир как",
                "привет мир как дела",
                "привет мир как дела сегодня",
            ),
        )
        val gate = SegmentGate()
        val kept = mutableListOf<String>()
        val dropped = mutableListOf<String>()
        val s = StreamingDictationSession(
            decodeWindow = { if (windows.isEmpty()) "" else windows.removeFirst() },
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
        val pcm = ByteArray(1_000 * 32)
        s.onPcm(pcm)
        s.onPcm(pcm)
        s.onPcm(pcm)
        s.onFinalTail("привет мир как дела сегодня")

        assertEquals(emptyList(), kept.drop(1), "все дельты одной фразы склеены в один сегмент")
        assertEquals("привет мир как дела сегодня", kept.single())
        assertTrue(dropped.isEmpty(), "ни одна дельта не потеряна: $dropped")
    }

    @Test
    fun firstShortStreamingFragmentIsNotLost() {
        // Первый стабильный префикс может быть одним словом («привет» < 8 символов):
        // сессия накапливает дельту до gate-совместимой, а не отдаёт её под TooShort.
        val windows = ArrayDeque(listOf("привет мир", "привет мир как дела"))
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
        val pcm = ByteArray(1_000 * 32)
        s.onPcm(pcm)
        assertEquals("привет", s.stableText())
        assertTrue(kept.isEmpty(), "однословная дельта «привет» накоплена, а не отдана под TooShort")
        s.onPcm(pcm)
        assertEquals("привет мир как", s.stableText())
        s.onFinalTail("привет мир как дела")
        assertEquals("привет мир как дела", kept.joinToString(" "))
    }
}
