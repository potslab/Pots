package com.pusios.pots.handsfree

import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Тишина (комнатный шум) не уходит в офлайн-декодер и не режется на 20 мс.
 *
 * Регрессия 3.26 (ревью c140031a7/52383427c, R1+R2):
 * * GigaAM v4 на 0.2–2.5 с субпорогового шума стабильно «договаривает» слово
 *   («Okay.»/«Yeah.») — так в конце фразы появлялось лишнее слово
 *   («…к врачу. Okay.»), когда остаток после реза по паузе состоял из одной
 *   тишины. Тишина коммитится/финализируется как `""` без декода.
 * * Признак речи — **серия** из >= 6 подряд 20-мс кадров с RMS >= `silenceRms`
 *   (120 мс). «Все кадры ниже порога» не годится: в реальном brown-шуме
 *   (RMS 150) одиночный выброс выше 250 есть в каждом 2-секундном окне, и
 *   хвост 2.2 с всё равно декодировался с «Okay.» на конце.
 * * `maxSegmentCutBytes` на полностью тихом 30-с сегменте находил «паузу» с
 *   кадра 0 и резал окно в 20 мс (640 Б) на каждом 64-мс чанке — шторм
 *   декодов в тишине (1413 за 120 с). Сегмент без серии речи не копится и не
 *   режется.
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

    /**
     * Комнатный шум с детерминированными выбросами: [spikeFrames] подряд
     * громких 20-мс кадров (амплитуда 1500, RMS 1500 >> 250) каждые
     * [spikePeriodFrames] кадров. Серия короче 6 кадров — как одиночные
     * выбросы brown-шума ревьюера (max серия 4).
     */
    private fun spikyRoomNoise(
        ms: Int,
        amplitude: Int = 260,
        spikePeriodFrames: Int = 25,
        spikeFrames: Int = 3,
    ): ByteArray {
        val out = roomNoise(ms, amplitude)
        val frame = SyntheticSpeaker.FRAME_BYTES
        val totalFrames = out.size / frame
        var frameIndex = 12
        while (frameIndex + spikeFrames <= totalFrames) {
            for (f in 0 until spikeFrames) {
                val start = (frameIndex + f) * frame
                var sign = 1
                var index = start
                while (index + 1 < start + frame) {
                    val value = (1_500 * sign).toShort()
                    out[index] = (value.toInt() and 0xFF).toByte()
                    out[index + 1] = ((value.toInt() shr 8) and 0xFF).toByte()
                    sign = -sign
                    index += 2
                }
            }
            frameIndex += spikePeriodFrames
        }
        return out
    }

    /** RMS 20-мс кадра [index] окна. */
    private fun frameRmsAt(bytes: ByteArray, offset: Int): Double {
        val frame = SyntheticSpeaker.FRAME_BYTES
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
        return if (samples == 0) 0.0 else sqrt(sum / samples)
    }

    /** Максимальная длина серии подряд идущих 20-мс кадров с RMS >= порога. */
    private fun maxLoudRun(bytes: ByteArray, silenceRms: Double = 250.0): Int {
        val frame = SyntheticSpeaker.FRAME_BYTES
        var best = 0
        var run = 0
        var offset = 0
        while (offset + frame <= bytes.size) {
            if (frameRmsAt(bytes, offset) >= silenceRms) {
                run++
                if (run > best) best = run
            } else {
                run = 0
            }
            offset += frame
        }
        return best
    }

    /** Есть ли в окне серия речи: >= 6 подряд громких 20-мс кадров (120 мс). */
    private fun hasSpeechRun(bytes: ByteArray, silenceRms: Double = 250.0): Boolean = maxLoudRun(bytes, silenceRms) >= 6

    /** Все кадры по 20 мс (и хвост короче кадра) ниже порога тишины движка. */
    private fun allFramesSilent(bytes: ByteArray, silenceRms: Double = 250.0): Boolean {
        val frame = SyntheticSpeaker.FRAME_BYTES
        var offset = 0
        while (offset < bytes.size) {
            if (frameRmsAt(bytes, offset) >= silenceRms) return false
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

    /**
     * R1 ревью 52383427c: хвост фразы — комнатный шум с одиночными выбросами
     * (как brown-шум RMS 150: max серия 4 кадра, но отдельные кадры >= 250).
     * Старый предикат «все кадры < silenceRms» такой хвост декодировал и
     * получал «Okay.» в конце.
     */
    @Test
    fun tailNoiseWithSpikesAfterPhrasePauseIsFinalisedEmptyWithoutADecode() {
        val words = listOf("напомни", "мне", "завтра", "врачу")
        val speaker = SyntheticSpeaker(words, speechMs = 500, gapMs = 1_500)
        val noise = spikyRoomNoise(3_000, spikePeriodFrames = 75, spikeFrames = 3)
        val run = maxLoudRun(noise)
        assertTrue(run in 1 until 6, "в шуме есть выбросы, но серии речи нет: run=$run")
        assertTrue(!allFramesSilent(noise), "старый предикат «все кадры < 250» на этом шуме не срабатывает")

        val silentWindows = mutableListOf<ByteArray>()
        val decoder = SyntheticWindowDecoder(speaker)
        val session = StreamingDictationSession(
            decodeWindow = { window ->
                if (!hasSpeechRun(window)) {
                    silentWindows += window
                    "Okay."
                } else {
                    decoder(window)
                }
            },
        )

        feed(session, speaker.pcm() + noise)
        val final = session.onFinalPcm()

        assertEquals(words, tokens(final), "шум с выбросами не добавил лишнее слово")
        assertTrue(
            silentWindows.isEmpty(),
            "окно без серии речи не уходит в декодер: ${silentWindows.map { it.size }}",
        )
    }

    /** R2 ревью 52383427c: 120 с шума с выбросами — ноль декодов, нет 640-Б окон. */
    @Test
    fun twoMinutesOfRoomNoiseWithSpikesNeverDecodesAndCreatesNoTinyWindows() {
        val noise = spikyRoomNoise(120_000, spikePeriodFrames = 75, spikeFrames = 4)
        val run = maxLoudRun(noise)
        assertTrue(run in 1 until 6, "выбросы не должны складываться в серию речи: run=$run")
        assertTrue(!allFramesSilent(noise), "выбросы выше порога в шуме есть")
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

        assertEquals("", final, "на шуме без серии речи финальный текст пуст")
        assertEquals(0, calls, "ни одного декода на шуме с одиночными выбросами")
        assertTrue(windows.none { it.size == 640 }, "20-мс окна (640 Б) не режутся")
    }

    /** Короткое однословное высказывание (160–250 мс) — это речь, а не выброс. */
    @Test
    fun shortOneWordUtteranceIsStillDecoded() {
        val speaker = SyntheticSpeaker(listOf("да"), speechMs = 160, gapMs = 400)
        val decoder = SyntheticWindowDecoder(speaker)
        val session = StreamingDictationSession(decodeWindow = decoder)

        feed(session, speaker.pcm())
        val final = session.onFinalPcm()

        assertEquals(listOf("да"), tokens(final), "короткое слово распознано")
        assertEquals(1, decoder.windows.size, "окно короткого слова ушло в декодер один раз")
    }

    /** Граница предиката: 5 громких кадров (100 мс) — шум, 6 (120 мс) — речь. */
    @Test
    fun fiveFrameBurstIsNoiseAndSixFrameBurstIsSpeech() {
        fun burst(frames: Int): ByteArray {
            // 960 мс < шага partial (1 с): окно уходит в декодер только в onFinalPcm.
            val bytes = roomNoise(960)
            val frameBytes = SyntheticSpeaker.FRAME_BYTES
            for (f in 0 until frames) {
                val start = (10 + f) * frameBytes
                var sign = 1
                var index = start
                while (index + 1 < start + frameBytes) {
                    val value = (1_500 * sign).toShort()
                    bytes[index] = (value.toInt() and 0xFF).toByte()
                    bytes[index + 1] = ((value.toInt() shr 8) and 0xFF).toByte()
                    sign = -sign
                    index += 2
                }
            }
            return bytes
        }

        val five = burst(5)
        assertEquals(5, maxLoudRun(five))
        var fiveCalls = 0
        val fiveSession = StreamingDictationSession(
            decodeWindow = {
                fiveCalls++
                "Okay."
            },
        )
        feed(fiveSession, five)
        assertEquals("", fiveSession.onFinalPcm(), "5 кадров подряд — ещё шум")
        assertEquals(0, fiveCalls)

        val six = burst(6)
        assertEquals(6, maxLoudRun(six))
        var sixCalls = 0
        val sixSession = StreamingDictationSession(
            decodeWindow = {
                sixCalls++
                "да."
            },
        )
        feed(sixSession, six)
        assertEquals("да.", sixSession.onFinalPcm(), "6 кадров подряд (120 мс) — уже речь")
        assertEquals(1, sixCalls)
    }
}
