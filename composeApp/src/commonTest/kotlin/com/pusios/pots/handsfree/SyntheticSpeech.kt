package com.pusios.pots.handsfree

/**
 * Синтетический «говорящий» PCM для тестов сегментации, без модели и микрофона.
 *
 * Каждое слово — [framesPerWord] кадров по 20 мс подряд с узнаваемой громкостью:
 * кадр `k` слова `i` имеет амплитуду `base(i) + 10 * k`, где
 * `base(i) = 1000 + 400 * i`. Амплитуда кодирует и слово, и позицию кадра в нём,
 * поэтому [SyntheticWindowDecoder] узнаёт слово по последнему кадру окна, а
 * позицию первого кадра — по его громкости: окно, начавшееся с середины слова,
 * даёт обрезок вместо слова (имитация потери контекста у офлайн-декодера).
 * Слова разделены тишиной [gapMs].
 */
internal class SyntheticSpeaker(
    val words: List<String>,
    val speechMs: Int = 500,
    val gapMs: Int = 400,
) {
    /** Сколько 20-мс кадров занимает одно слово. */
    val framesPerWord: Int get() = speechMs / FRAME_MS

    /** Длительность всего «высказывания». */
    val durationMs: Int get() = words.size * periodMs

    private val periodMs: Int get() = speechMs + gapMs

    /** PCM от начала сессии до [upToMs] (по умолчанию — всё высказывание). */
    fun pcm(upToMs: Int = durationMs): ByteArray {
        val out = ByteArray(upToMs * BYTES_PER_MS)
        for (index in words.indices) {
            val wordStartMs = index * periodMs
            for (frame in 0 until framesPerWord) {
                val frameStartMs = wordStartMs + frame * FRAME_MS
                if (frameStartMs >= upToMs) break
                val ms = minOf(FRAME_MS, upToMs - frameStartMs)
                fillTone(out, frameStartMs, ms, baseAmplitude(index) + 10 * frame)
            }
        }
        return out
    }

    /** Громкость кадра: и слово, и позицию кадра внутри слова. */
    fun frameAmplitude(wordIndex: Int, frame: Int): Int = baseAmplitude(wordIndex) + 10 * frame

    private fun baseAmplitude(wordIndex: Int): Int = 1000 + 400 * wordIndex

    /** Слово, которому принадлежит база амплитуды, или null для мусора. */
    fun wordOfBase(base: Int): String? {
        val offset = base - 1000
        if (offset < 0 || offset % 400 != 0) return null
        return words.getOrNull(offset / 400)
    }

    /** Позиция первого кадра окна внутри слова; 0 — слово целиком. */
    fun frameOfAmplitude(wordIndex: Int, amplitude: Int): Int = (amplitude - baseAmplitude(wordIndex)) / 10

    private fun fillTone(out: ByteArray, startMs: Int, ms: Int, amplitude: Int) {
        val from = startMs * BYTES_PER_MS
        val to = minOf(out.size, (startMs + ms) * BYTES_PER_MS)
        var index = from
        var sign = 1
        while (index + 1 < to) {
            val value = (amplitude * sign).toShort()
            out[index] = (value.toInt() and 0xFF).toByte()
            out[index + 1] = ((value.toInt() shr 8) and 0xFF).toByte()
            sign = -sign
            index += 2
        }
    }

    companion object {
        const val BYTES_PER_MS = 32
        const val FRAME_MS = 20
        const val FRAME_BYTES = FRAME_MS * BYTES_PER_MS

        /** Пик кадра ниже этого — тишина между словами. */
        const val SILENT_PEAK = 100
    }
}

/**
 * Декодер окон для синтетики: из PCM достаёт слова.
 *
 * Правила повторяют то, что делает офлайн-декодер с обрезанным окном:
 * слово, полностью попавшее в окно, распознаётся целиком; слово, у которого
 * отрезан конец, не распознаётся вовсе; слово, у которого отрезано начало,
 * даёт суффикс. Каждое окно сохраняется — тесты проверяют границы сегментов.
 */
internal class SyntheticWindowDecoder(
    private val speaker: SyntheticSpeaker,
) : (ByteArray) -> String {

    /** Все окна, которые реально ушли в декодер. */
    val windows: MutableList<ByteArray> = mutableListOf()

    /** Токены последнего окна — для диагностики в тестах. */
    var lastTokens: List<String> = emptyList()
        private set

    override fun invoke(window: ByteArray): String {
        windows += window
        val tokens = tokensOf(window)
        lastTokens = tokens
        return tokens.joinToString(" ")
    }

    fun tokensOf(window: ByteArray): List<String> {
        val peaks = framePeaks(window)
        val out = mutableListOf<String>()
        var index = 0
        while (index < peaks.size) {
            if (peaks[index] < SyntheticSpeaker.SILENT_PEAK) {
                index++
                continue
            }
            val burst = mutableListOf<Int>()
            while (index < peaks.size && peaks[index] >= SyntheticSpeaker.SILENT_PEAK) {
                burst += peaks[index]
                index++
            }
            tokenOfBurst(burst)?.let { out += it }
        }
        return out
    }

    /** Слово из пачки кадров одного слова; null — кадры не складываются в целое слово. */
    private fun tokenOfBurst(burst: List<Int>): String? {
        val last = burst.last()
        val base = last - 10 * (speaker.framesPerWord - 1)
        val word = speaker.wordOfBase(base) ?: return null
        val wordIndex = speaker.words.indexOf(word)
        val firstFrame = speaker.frameOfAmplitude(wordIndex, burst.first())
        if (firstFrame < 0 || firstFrame >= speaker.framesPerWord) return null
        // Окно началось с середины слова: контекст потерян. Настоящий офлайн-
        // декодер слышит в таком обрезке другое слово — падеж и окончание
        // восстанавливаются не те, поэтому точное сравнение с прошлым окном не
        // сходится и повторно распознанный хвост дописывается целиком.
        return if (firstFrame == 0) word else "э" + word.takeLast(2)
    }

    private fun framePeaks(window: ByteArray): List<Int> {
        val frames = window.size / SyntheticSpeaker.FRAME_BYTES
        val peaks = ArrayList<Int>(frames)
        for (frame in 0 until frames) {
            val from = frame * SyntheticSpeaker.FRAME_BYTES
            val to = from + SyntheticSpeaker.FRAME_BYTES
            var peak = 0
            var index = from
            while (index + 1 < to) {
                val sample = ((window[index].toInt() and 0xFF) or (window[index + 1].toInt() shl 8)).toShort()
                val magnitude = if (sample < 0) -sample.toInt() else sample.toInt()
                if (magnitude > peak) peak = magnitude
                index += 2
            }
            peaks += peak
        }
        return peaks
    }
}
