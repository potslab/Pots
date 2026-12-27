package com.pusios.pots.handsfree

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Дефолты политики сегментации — это параметры, выбранные по A/B под
 * full-context GigaAM v4 (30 с окно, пауза 1,2 с, partial-шаг 1 с).
 */
class DictationSegmentPolicyTest {

    @Test
    fun defaultsAreTheAbChosenValuesForFullContextGigaAmV4() {
        val policy = DictationSegmentPolicy()
        assertEquals(30_000L, policy.maxSegmentMs, "полное высказывание, а не 12 с")
        assertEquals(4_000L, policy.minSegmentMs, "пауза не режет сегмент до 4 с речи")
        assertEquals(1_200L, policy.trailingSilenceMs, "300 мс резали фразы на запятых")
        assertEquals(3_000L, policy.cutSearchMs, "fallback-рез ищет тихий кадр в последних 3 с")
        assertEquals(1_000L, policy.stepMs, "первый partial — за 1–2 с речи")
        assertEquals(250.0, policy.silenceRms)
        assertEquals(32, policy.bytesPerMs)
        assertEquals(20L, policy.frameMs)
    }

    @Test
    fun profileOverrideChangesOnlyTheSegmentLimit() {
        val default = DictationSegmentPolicy.forProfile(0)
        assertEquals(DictationSegmentPolicy(), default, "0 — дефолт движка")

        val twenty = DictationSegmentPolicy.forProfile(20_000)
        assertEquals(20_000L, twenty.maxSegmentMs)
        assertEquals(default.trailingSilenceMs, twenty.trailingSilenceMs, "пауза остаётся 1,2 с")
        assertEquals(default.minSegmentMs, twenty.minSegmentMs)
        assertEquals(default.stepMs, twenty.stepMs)
    }

    @Test
    fun defaultPolicyMemoryBoundIsOneMegabyteOfPcm() {
        val session = StreamingDictationSession(decodeWindow = { "" })
        assertEquals(30_000 * 32, session.maxSegmentBytes, "30 с × 32 байт/мс ≈ 960 КБ удержанного PCM")
    }
}
