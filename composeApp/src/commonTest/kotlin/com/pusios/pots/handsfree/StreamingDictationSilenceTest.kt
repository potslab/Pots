package com.pusios.pots.handsfree

import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Тишина (комнатный шум) не уходит в офлайн-декодер и не режется на 20 мс.
 *
 * Регрессия 3.26 (ревью c140031a7, R1+R2):
 * * GigaAM v4 на 0.2–2.5 с субпорогового шума стабильно «договаривает» слово
 *   («Okay.»/«Yeah.») — так в конце фразы появлялось лишнее слово
 *   («…к врачу. Okay.»), когда остаток после реза по паузе состоял из одной
 *   тишины. Тишина коммитится/финализируется как `""` без декода.
 * * `maxSegmentCutBytes` на полностью тихом 30-с сегменте находил «паузу» с
 *   кадра 0 и резал окно в 20 мс (640 Б) на каждом 64-мс чанке — шторм
 *   декодов в тишине (1413 за 120 с). Тихий сегмент не копится и не режется.
 */
class StreamingDictationSilenceTest {

    private fun tokens(text: String): List<String> = text.split(" ").filter { it.isNotBlank() }

    private fun feed(session: StreamingDictationSession, pcm: ByteArray, chunk: Int = 2_048) {
        var offset = 0
        while (offset < pcm.size) {
            val end = minOf(offset + chunk, pcm.size)
            session.onPcm(pcm.copyOfRange(offset, end))
            offset = end
        }
    }

    /**
     * Детерминированный «комнатный шум»: равномерно в ±[amplitude], RMS ≈
     * amplitude/√3. По умолчанию RMS ≈ 150 (i16), как в ревьюерском brown-шуме,
     * и все 20-мс кадры ниже `silenceRms = 250`.
     */
    private fun roomNoise(ms: Int, amplitude: Int = 260): ByteArray {
        val samples = ms * 16
        val out = ByteArray(samples * 2)
        var state = 0x1234567
        for (index in 0 until samples) {
            state = state * 1103515245 + 12345
            val value = ((state ushr 16) and 0x7FFF) % (amplitude * 2 + 1) - amplitude
            out[index * 2] = (value and 0xFF).toByte()
            out[index * 2 + 1] = ((value shr 8) and 0xFF).toByte()
        }
        return out
    }

    /** Все кадры по 20 мс (и хвост короче кадра) ниже порога тишины движка. */
    private fun allFramesSilent(bytes: ByteArray, silenceRms: Double = 250.0): Boolean {
        val frame = SyntheticSpeaker.FRAME_BYTES
        var offset = 0
        while (offset < bytes.size) {
            val end = minOf(offset + frame, bytes.size) and 1.inv()
            var sum = 0.0
            var samples = 0
            var index = offset
            while (index + 1 < end) {
                val sample = ((bytes[index].toInt() and 0xFF) or (bytes[index + 1].toInt() shl 8)).toShort()
                sum += sample.toDouble() * sample.toDouble()
                samples++
                index += 2
            }
            if (samples > 0 && sqrt(sum / samples) >= silenceRms) return false
            offset += frame
        }
        return true
    }

    @Test
    fun tailNoiseAfterPhrasePauseIsFinalisedEmptyWithoutADecode() {
        val words = listOf("напомни", "мне", "завтра", "врачу")
        val speaker = SyntheticSpeaker(words, speechMs = 500, gapMs = 1_500)
        val noise = roomNoise(3_000)
        assertTrue(allFramesSilent(noise), "шум должен быть субпороговым по всем 20-мс кадрам")

        // Модель на чистой тишине «договаривает» слово — так в конце фразы и
        // появлялось лишнее («…к врачу. Okay.»). Декодер здесь это имитирует.
        val silentWindows = mutableListOf<ByteArray>()
        val decoder = SyntheticWindowDecoder(speaker)
        val session = StreamingDictationSession(
            decodeWindow = { window ->
                if (allFramesSilent(window)) {
                    silentWindows += window
                    "Okay."
                } else {
                    decoder(window)
                }
            },
        )

        feed(session, speaker.pcm() + noise)
        val final = session.onFinalPcm()

        assertEquals(words, tokens(final), "хвостовой шум не добавил лишнее слово")
        assertTrue(
            silentWindows.isEmpty(),
            "окно из одной тишины не уходит в декодер: ${silentWindows.map { it.size }}",
        )
    }

    @Test
    fun shortSilenceOnlySessionFinalisesEmptyWithoutDecoding() {
        var calls = 0
        val session = StreamingDictationSession(
            decodeWindow = {
                calls++
                "Okay."
            },
        )
        feed(session, roomNoise(800))
        val final = session.onFinalPcm()

        assertEquals("", final, "тишина — пустой результат, а не «Okay.»")
        assertEquals(0, calls, "декодер не звали для окна из одной тишины")
    }

    @Test
    fun twoMinutesOfRoomNoiseNeverDecodesAndCreatesNoTinyWindows() {
        val noise = roomNoise(120_000)
        var calls = 0
        val windows = mutableListOf<ByteArray>()
        val session = StreamingDictationSession(
            decodeWindow = { window ->
                calls++
                windows += window
                "Okay."
            },
            policy = DictationSegmentPolicy.forProfile(RecognitionProfile.ContinuousSession.segmentMs),
        )

        feed(session, noise)
        val final = session.onFinalPcm()

        assertEquals("", final, "на одной тишине финальный текст пуст")
        assertEquals(0, calls, "ни одного декода в тишине")
        assertTrue(windows.none { it.size == 640 }, "20-мс окна (640 Б) не режутся")
    }

    @Test
    fun speechAfterALongSilentPrefixIsStillRecognised() {
        val words = listOf("раз", "два", "три")
        val speaker = SyntheticSpeaker(words, speechMs = 500, gapMs = 300)
        // Шум тихий и по синтетическому порогу (пики < SILENT_PEAK): декодер
        // видит его как тишину, сессия — как субпороговый шум (< silenceRms).
        val noise = roomNoise(8_000, amplitude = 90)
        assertTrue(allFramesSilent(noise))
        val decoder = SyntheticWindowDecoder(speaker)
        val session = StreamingDictationSession(decodeWindow = decoder)

        feed(session, noise + speaker.pcm())
        val final = session.onFinalPcm()

        assertEquals(words, tokens(final), "тихий префикс не съел речь")
    }
}
