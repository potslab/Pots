package com.pusios.pots.handsfree

import kotlin.math.sqrt

/** Какое окно реально ушло в декодер — для тестов границ сегментов. */
internal enum class DictationWindowKind {
    /** Промежуточный декод текущего сегмента для partial. */
    Partial,

    /** Декод левой части при закрытии сегмента: текст идёт в committed. */
    Segment,

    /** Декод остатка в [StreamingDictationSession.onFinalPcm]. */
    Final,
}

/**
 * Как поток аудио режется на окна офлайн-декодера.
 *
 * Значения по умолчанию выбраны под **full-context** модель (GigaAM v4 в
 * sherpa-onnx): она видит всё окно целиком, и обрез посреди слова или фразы
 * портит не только стык, но и соседнее окно — на тестовом корпусе рез в
 * 300-мс паузе превращал «любви Посмотрит» в «любви… Смотрит», «грешные мои»
 * в «грешной. Мои», а рез на 12 с — в «Ты сладкой» / «Этом любви».
 *
 * Поэтому:
 * * [maxSegmentMs] = 30 с — предел памяти сессии (30 с × 32 Б/мс ≈ 960 КБ PCM);
 *   до него высказывание декодируется целиком, как модель и обучена.
 * * [trailingSilenceMs] = 1,2 с — пауза, которая действительно является концом
 *   фразы, а не межсловным зазором. 300 мс резали фразы на запятых: в
 *   потоковой диктовке фраза «…купить молоко, хлеб, сыр…» распадалась на
 *   «…хлеб. Сыр…».
 * * [minSegmentMs] = 4 с — раньше этого порога паузой сегмент не закрываем,
 *   чтобы короткие реплики не дробились на окна.
 * * [cutSearchMs] = 3 с — если пауз нет всю речь (или последняя раньше, чем
 *   за 3 с до предела), режем по самому тихому кадру в последних 3 с:
 *   fallback для непрерывной речи длиннее 30 с.
 * * [stepMs] = 1 с — первый partial-декод; дальше шаг растёт вместе с окном
 *   (см. [StreamingDictationSession.onPcm]).
 */
data class DictationSegmentPolicy(
    val maxSegmentMs: Long = DEFAULT_MAX_SEGMENT_MS,
    val minSegmentMs: Long = DEFAULT_MIN_SEGMENT_MS,
    val trailingSilenceMs: Long = DEFAULT_TRAILING_SILENCE_MS,
    val cutSearchMs: Long = DEFAULT_CUT_SEARCH_MS,
    val stepMs: Long = DEFAULT_STEP_MS,
    val silenceRms: Double = DEFAULT_SILENCE_RMS,
    val bytesPerMs: Int = DEFAULT_BYTES_PER_MS,
    val frameMs: Long = DEFAULT_FRAME_MS,
) {
    companion object {
        /** Полное высказывание GigaAM v4: 30 с ≈ 960 КБ PCM. */
        const val DEFAULT_MAX_SEGMENT_MS = 30_000L

        /** До этой длины сегмент не режем по паузе: иначе partial слишком редки. */
        const val DEFAULT_MIN_SEGMENT_MS = 4_000L

        /** Пауза, которая считается концом фразы, а не межсловным зазором. */
        const val DEFAULT_TRAILING_SILENCE_MS = 1_200L

        /** Где искать тихий кадр, если паузы нет всю речь (fallback реза по пределу). */
        const val DEFAULT_CUT_SEARCH_MS = 3_000L

        /** Шаг первого partial-декода: первая гипотеза за 1–2 с речи. */
        const val DEFAULT_STEP_MS = 1_000L

        /** RMS кадра ниже этого — тишина комнаты, а не речь. */
        const val DEFAULT_SILENCE_RMS = 250.0

        /** 16 кГц mono 16-бит = 32 байта на миллисекунду. */
        const val DEFAULT_BYTES_PER_MS = 32

        /** 20 мс: граница реза, кратная кадру PCM16. */
        const val DEFAULT_FRAME_MS = 20L

        /** Политика профиля: `segmentMs <= 0` — дефолт движка. */
        fun forProfile(segmentMs: Long): DictationSegmentPolicy = if (segmentMs > 0) DictationSegmentPolicy(maxSegmentMs = segmentMs) else DictationSegmentPolicy()
    }
}

/**
 * Потоковая диктовка поверх офлайн-декодера окон (Sherpa/GigaAM, Vosk).
 *
 * Декодер принимает только целое окно, поэтому длинная речь режется на
 * сегменты. Сегмент попадает в декодер **ровно один раз**: ни перекрытия
 * аудио, ни склейки текста. Каждый сэмпл попадает в финальный текст ровно
 * один раз, память ограничена [maxSegmentMs].
 *
 * Схема с перекрывающимися окнами (12 с окно, 2 с overlap, повторный декод
 * хвоста и [mergeOverlappingText]) давала дубли слов и фраз на записях длиннее
 * ~30 с: после оборота окна его начало приходилось на середину слова, декодер
 * возвращал суффикс вместо слова, точное сравнение слов не сходилось и остаток
 * окна дописывался целиком — вместе с уже распознанным. Поэтому окна теперь
 * не перекрываются:
 *
 * 1. Partial-декоды идут не чаще [DictationSegmentPolicy.stepMs], а по мере
 *    роста окна шаг растёт (1 с → 2 с → 4 с → 8 с → …): столько же аудио,
 *    сколько уже в окне. Декодирование всего окна на каждый 1 с речи не
 *    успевает за микрофоном (на 8-секундном окне один декод дольше секунды
 *    даже на десктопе), а partial — это только предпросмотр. Наружу идёт
 *    `committed + stablePrefix(text)`: последнее слово удерживается, конец
 *    сегмента может резать его.
 * 2. Сегмент закрывается по естественной паузе (после [minSegmentMs] в хвосте
 *    есть тишина >= [trailingSilenceMs]; режем в её начале) или по пределу
 *    [maxSegmentMs] (режем по последней паузе перед пределом, иначе по кадру
 *    минимальной энергии в последних [cutSearchMs]). Режем только по границе
 *    кадра PCM16, поэтому следующее окно начинается с целого кадра, а не с
 *    середины слова.
 * 3. При закрытии левая часть декодируется один раз и её **полный** текст
 *    дописывается в `committed`; правая часть становится началом следующего
 *    сегмента.
 * 4. [onFinalPcm] декодирует остаток и дописывает его ровно один раз
 *    (идемпотентно).
 * 5. Признак речи — **серия** подряд идущих громких кадров: не меньше
 *    [SPEECH_RUN_FRAMES] (6 × 20 мс = 120 мс) кадров с RMS >=
 *    [DictationSegmentPolicy.silenceRms]. Окно/сегмент без такой серии в
 *    декодер не уходит вовсе: GigaAM v4 на 0.2–2.5 с комнатного шума
 *    стабильно «договаривает» слово («Okay.»/«Yeah.» — лишнее слово в конце
 *    фразы), а рез сегмента без речи по пределу находил «паузу» с кадра 0 и
 *    давал 20-мс окна на каждом чанке (шторм декодов в тишине). «Все кадры
 *    ниже порога» для этого не годится: в реальном brown-шуме (RMS 150)
 *    одиночный выброс выше 250 случается в каждом 2-секундном окне, а речь и
 *    короткое слово («да», 160–250 мс) дают серию из 8+ кадров подряд.
 *    Тихий остаток финализируется как `""`, а тихий сегмент, доросший до
 *    предела, отбрасывается без декода и без реза.
 *
 * Сегменты ([onSegment] при [emitSegments]) — только НОВЫЕ слова относительно
 * уже отданных ([deltaFragment]); короткая дельта копится до gate-совместимой,
 * иначе SegmentGate выбросит её как TooShort и слова пропадут. Финальная
 * дельта уходит всегда.
 *
 * Сессия одна на один start(). Считается синхронной: декодирование внутри
 * [onPcm] блокирует вызывающего, поэтому Android-движок ([SherpaSpeechToText])
 * кормит её из отдельного потока декода, а не из цикла чтения микрофона.
 */
class StreamingDictationSession(
    private val decodeWindow: (ByteArray) -> String,
    private val policy: DictationSegmentPolicy = DictationSegmentPolicy(),
    private val onPartial: (String) -> Unit = {},
    private val onSegment: (String, Long, Long) -> Unit = { _, _, _ -> },
    private val emitSegments: Boolean = false,
    /** Gate-совместимость дельты — пороги SegmentGateRules по умолчанию. */
    private val segmentMinWords: Int = 2,
    private val segmentMinChars: Int = 8,
) {
    /** Текст закрытых сегментов — уже не изменится. */
    private var committed: String = ""

    /** Текущий сегмент: ещё не декодированный остаток речи. */
    private var segment = ByteArray(0)

    private var sessionBytes: Long = 0
    private var bytesSinceDecode: Long = 0

    /** Сколько полных кадров сегмента уже проверено на речь (инкрементально). */
    private var scannedFrames: Int = 0

    /** Длина текущей серии подряд идущих громких кадров (до [SPEECH_RUN_FRAMES]). */
    private var loudRunFrames: Int = 0

    /** В сегменте набралась серия речи (>= [SPEECH_RUN_FRAMES] громких кадров подряд). */
    private var speechInSegment: Boolean = false
    private var partialStepBytes: Int = stepBytes
    private var stable: String = ""
    private var finalized: String? = null
    private var lastSegmentEndMs: Long = 0
    private var emittedStable: String = ""

    /** Диагностика границ: тесты проверяют, что реально ушло в декодер. */
    internal var onDecodedWindow: ((DictationWindowKind, ByteArray) -> Unit)? = null

    val maxSegmentBytes: Int get() = (policy.maxSegmentMs * policy.bytesPerMs).toInt()
    private val stepBytes: Int get() = (policy.stepMs * policy.bytesPerMs).toInt()
    private val frameBytes: Int get() = (policy.frameMs * policy.bytesPerMs).toInt()

    /** Сколько PCM-байт сессии удержано сейчас — для тестов памяти. */
    internal val retainedBytes: Int get() = segment.size

    fun stableText(): String = stable
    fun isFinalized(): Boolean = finalized != null

    /**
     * Принимает кусок PCM (16 кГц mono 16-бит). Возвращает новый стабильный
     * префикс, возможно тот же, если порог шага ещё не набран.
     */
    fun onPcm(chunk: ByteArray, length: Int = chunk.size): String {
        finalized?.let { return it }
        if (length <= 0) return stable
        segment = segment + chunk.copyOf(length)
        sessionBytes += length
        bytesSinceDecode += length
        scanNewFrames()
        if (closeSegmentIfDue()) return stable
        if (bytesSinceDecode < partialStepBytes) return stable
        // Partial по одной тишине не декодируем: модель «договаривает» слово,
        // а предпросмотру всё равно нечего показать. Шаг не сбрасываем — первая
        // же речь в сегменте сразу даст partial.
        if (!segmentHasSpeech()) return stable
        bytesSinceDecode = 0
        val decodedAtBytes = segment.size
        val text = decodeSegment(segment, DictationWindowKind.Partial)
        // Следующий partial — когда набежит столько же аудио, сколько уже
        // в окне: шаг растёт вместе с окном (1 → 2 → 4 → 8 → 16 с), доля CPU
        // остаётся около RTF, и декодер не отстаёт от микрофона.
        partialStepBytes = maxOf(stepBytes, decodedAtBytes)
        return publishStable(joinText(committed, stablePrefix(text)))
    }

    /** Финализация из PCM: декодирует остаток сегмента и закрывает хвост. */
    fun onFinalPcm(): String {
        finalized?.let { return it }
        return finalizeWith(
            if (segment.isEmpty()) "" else decodeSegment(segment, DictationWindowKind.Final),
        )
    }

    // --- сегментация -------------------------------------------------------

    /**
     * Закрывает сегмент, если он дозрел: сначала ищем естественную паузу
     * (речь уже длится [DictationSegmentPolicy.minSegmentMs]), иначе режем по
     * пределу [DictationSegmentPolicy.maxSegmentMs].
     * Сегмент без серии речи (комнатный шум, даже с одиночными выбросами)
     * не декодируется и не режется: доросший до предела отбрасывается, чтобы
     * память оставалась ограничена.
     * Возвращает true, если сегмент был закрыт или сброшен.
     */
    private fun closeSegmentIfDue(): Boolean {
        if (!segmentHasSpeech()) {
            if (segment.size < maxSegmentBytes) return false
            segment = ByteArray(0)
            resetSegmentScan()
            bytesSinceDecode = 0
            partialStepBytes = stepBytes
            return true
        }
        if (segment.size >= minSegmentBytes()) {
            val pauseCut = trailingSilenceCutBytes()
            if (pauseCut != null) return commitAt(pauseCut)
        }
        if (segment.size < maxSegmentBytes) return false
        return commitAt(maxSegmentCutBytes())
    }

    /**
     * Начало хвостовой тишины, если её набралось не меньше
     * [DictationSegmentPolicy.trailingSilenceMs]. Кадры считаются от конца
     * сегмента, поэтому рез идёт по границе кадра.
     */
    private fun trailingSilenceCutBytes(): Int? {
        val frame = frameBytes
        if (frame <= 0) return null
        val frames = segment.size / frame
        val needed = (((policy.trailingSilenceMs * policy.bytesPerMs).toInt() + frame - 1) / frame).coerceAtLeast(1)
        var silent = 0
        var index = frames - 1
        while (index >= 0 && isSilentFrame(index * frame, frame)) {
            silent++
            index--
        }
        if (silent < needed) return null
        // Сплошная тишина: резать некуда, пусть сегмент закроет предел.
        if (index < 0) return null
        // Один кадр тишины остаётся в левой части: декодер должен слышать конец
        // слова, а не обрыв на последнем сэмпле.
        val cut = (index + 2) * frame
        return if (cut in 1 until segment.size) cut else null
    }

    /**
     * Рез по пределу [DictationSegmentPolicy.maxSegmentMs]: сначала ищем
     * последнюю настоящую паузу (≥ [MIN_PAUSE_FRAMES] кадров подряд тишины)
     * не позже предела и режем в её начале — тогда слово не разрезано, даже
     * если до предела осталось меньше [DictationSegmentPolicy.cutSearchMs].
     * Если паузы нет всю речь, режем по самому тихому кадру в последних
     * [DictationSegmentPolicy.cutSearchMs].
     */
    private fun maxSegmentCutBytes(): Int {
        val frame = frameBytes
        if (frame <= 0) return segment.size / 2
        val frames = segment.size / frame
        if (frames <= 1) return segment.size / 2
        val lastFrame = minOf(frames - 1, maxSegmentBytes / frame - 1)
        var end = lastFrame
        while (end >= 0) {
            if (!isSilentFrame(end * frame, frame)) {
                end--
                continue
            }
            var start = end
            while (start > 0 && isSilentFrame((start - 1) * frame, frame)) start--
            // Пауза должна иметь речь перед собой: тишина с кадра 0 — не пауза,
            // а полностью тихий сегмент (его не режем вовсе, см. выше).
            if (start > 0 && end - start + 1 >= MIN_PAUSE_FRAMES) {
                // Один кадр паузы остаётся в левой части, остаток — в правой:
                // следующее окно начинается с тишины, а не с середины слова.
                val cut = (start + 1) * frame
                if (cut in 1 until segment.size) return cut
            }
            end = start - 1
        }
        return lowestEnergyCutBytes()
    }

    /**
     * Рез по самому тихому кадру в последних [DictationSegmentPolicy.cutSearchMs]:
     * там, где нет паузы, лучшая граница — минимум энергии. Всегда возвращает
     * непустую левую часть.
     */
    private fun lowestEnergyCutBytes(): Int {
        val frame = frameBytes
        if (frame <= 0) return segment.size / 2
        val frames = segment.size / frame
        if (frames <= 1) return segment.size / 2
        val searchFrames = ((policy.cutSearchMs * policy.bytesPerMs) / frame).toInt().coerceAtLeast(1)
        val first = (frames - searchFrames).coerceAtLeast(0)
        // Левая часть не может быть длиннее окна декодера: чанк мог переполнить
        // сегмент на несколько кадров.
        val last = minOf(frames - 1, maxSegmentBytes / frame - 1)
        var bestFrame = first
        var bestEnergy = Double.MAX_VALUE
        for (index in first..last) {
            val energy = frameRms(index * frame, frame)
            if (energy < bestEnergy) {
                bestEnergy = energy
                bestFrame = index
            }
        }
        val cut = if (bestFrame > 0) (bestFrame + 1) * frame else frame
        return if (cut in 1 until segment.size) cut else segment.size / 2
    }

    /**
     * Декодирует левую часть один раз, дописывает её полный текст в
     * [committed], правую оставляет началом следующего сегмента.
     */
    private fun commitAt(cutBytes: Int): Boolean {
        val frame = frameBytes
        val cut = if (frame > 0) cutBytes - cutBytes % frame else cutBytes
        if (cut <= 0 || cut >= segment.size) return false
        val left = segment.copyOfRange(0, cut)
        val right = segment.copyOfRange(cut, segment.size)
        val text = decodeSegment(left, DictationWindowKind.Segment).trim()
        segment = right
        resetSegmentScan()
        bytesSinceDecode = 0
        partialStepBytes = stepBytes
        if (text.isNotEmpty()) committed = joinText(committed, text)
        publishStable(committed)
        if (emitSegments && text.isNotEmpty()) emitSegmentDelta(committed, final = false)
        return true
    }

    // --- текст -------------------------------------------------------------

    private fun publishStable(text: String): String {
        val next = text.trim()
        if (next == stable) return stable
        stable = next
        if (next.isNotEmpty()) onPartial(next)
        return stable
    }

    /** Финализация: остаток дописывается ровно один раз. Идемпотентно. */
    private fun finalizeWith(remainderText: String): String {
        finalized?.let { return it }
        val result = joinText(committed, remainderText.trim())
        finalized = result
        stable = result
        segment = ByteArray(0)
        if (emitSegments) emitSegmentDelta(result, final = true)
        return result
    }

    /**
     * Отдаёт [onSegment] только новый кусок committed со своим span.
     * Промежуточная дельта копится, пока не станет gate-совместимой; финальная
     * ([final]) уходит даже короткой — её склеит SegmentGate.
     */
    private fun emitSegmentDelta(current: String, final: Boolean) {
        val delta = deltaFragment(emittedStable, current)
        if (delta.isEmpty()) return
        if (!final && !isGateCompatible(delta)) return
        val endMs = sessionBytes / policy.bytesPerMs
        onSegment(delta, lastSegmentEndMs, endMs)
        lastSegmentEndMs = endMs
        emittedStable = current
    }

    private fun isGateCompatible(delta: String): Boolean {
        val words = delta.split(Regex("\\s+")).filter { it.isNotEmpty() }
        return words.size >= segmentMinWords && delta.length >= segmentMinChars
    }

    // --- декод и энергия ---------------------------------------------------

    private fun decodeSegment(bytes: ByteArray, kind: DictationWindowKind): String {
        if (bytes.isEmpty()) return ""
        // Окно без серии речи (120 мс подряд громких кадров) не декодируем:
        // GigaAM v4 на субпороговом шуме «договаривает» слово («Okay.»/
        // «Yeah.»), и это лишнее слово в конце фразы. Исключение из
        // [onDecodedWindow] — тесты видят только то, что реально ушло в сеть.
        if (!hasSpeech(bytes)) return ""
        val text = decodeWindow(bytes)
        onDecodedWindow?.invoke(kind, bytes)
        return text
    }

    private fun minSegmentBytes(): Int = (policy.minSegmentMs * policy.bytesPerMs).toInt()

    private fun isSilentFrame(offset: Int, frame: Int): Boolean = frameRms(offset, frame) < policy.silenceRms

    /** Есть ли в окне серия речи: >= [SPEECH_RUN_FRAMES] громких кадров подряд. */
    private fun hasSpeech(bytes: ByteArray): Boolean {
        val frame = frameBytes
        if (frame <= 0) return true
        var run = 0
        var offset = 0
        while (offset + frame <= bytes.size) {
            if (rmsOf(bytes, offset, offset + frame) >= policy.silenceRms) {
                run++
                if (run >= SPEECH_RUN_FRAMES) return true
            } else {
                run = 0
            }
            offset += frame
        }
        return false
    }

    /**
     * Досчитывает [speechInSegment] по новым полным кадрам сегмента: каждый
     * байт проверяется один раз, поэтому тишина не сканируется на каждом
     * 64-мс чанке.
     */
    private fun scanNewFrames() {
        val frame = frameBytes
        if (frame <= 0) return
        val frames = segment.size / frame
        if (!speechInSegment) {
            while (scannedFrames < frames) {
                if (isSilentFrame(scannedFrames * frame, frame)) {
                    loudRunFrames = 0
                } else {
                    loudRunFrames++
                    if (loudRunFrames >= SPEECH_RUN_FRAMES) {
                        speechInSegment = true
                        break
                    }
                }
                scannedFrames++
            }
        }
        scannedFrames = frames
    }

    private fun resetSegmentScan() {
        scannedFrames = 0
        loudRunFrames = 0
        speechInSegment = false
        scanNewFrames()
    }

    /** В текущем сегменте набралась серия речи; иначе это только комнатный шум. */
    private fun segmentHasSpeech(): Boolean = speechInSegment

    private companion object {
        /** 6 кадров = 120 мс подряд тишины: пауза, а не смычка глухого согласного. */
        const val MIN_PAUSE_FRAMES = 6

        /** 6 кадров = 120 мс подряд громких кадров: речь, а не одиночный выброс шума. */
        const val SPEECH_RUN_FRAMES = 6
    }

    /** RMS кадра PCM16 little-endian в пределах сегмента. */
    private fun frameRms(offset: Int, frame: Int): Double = rmsOf(segment, offset, offset + frame)

    /** RMS PCM16 little-endian на полуинтервале [offset, endExclusive). */
    private fun rmsOf(bytes: ByteArray, offset: Int, endExclusive: Int): Double {
        val end = minOf(endExclusive, bytes.size) and 1.inv()
        var sum = 0.0
        var index = offset
        while (index + 1 < end) {
            val sample = ((bytes[index].toInt() and 0xFF) or (bytes[index + 1].toInt() shl 8)).toShort()
            sum += sample.toDouble() * sample.toDouble()
            index += 2
        }
        val samples = (end - offset) / 2
        return if (samples <= 0) 0.0 else sqrt(sum / samples)
    }
}

/**
 * Новый кусок [current], ещё не отданный в [emitted]: снимает общий префикс
 * (словами), чтобы сегмент не повторял уже отправленное.
 */
internal fun deltaFragment(emitted: String, current: String): String {
    val e = emitted.trim()
    val c = current.trim()
    if (c.isEmpty() || c == e) return ""
    if (e.isEmpty()) return c
    if (c.startsWith(e)) return c.removePrefix(e).trim()
    val eWords = e.split(Regex("\\s+")).filter { it.isNotEmpty() }
    val cWords = c.split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (eWords.isEmpty() || cWords.isEmpty()) return c
    var common = 0
    while (common < eWords.size && common < cWords.size && eWords[common] == cWords[common]) common++
    if (common == 0) return c
    return cWords.drop(common).joinToString(" ")
}

/** Стабилен только префикс, оканчивающийся пробелом/пунктуацией; последнее слово удерживается. */
internal fun stablePrefix(text: String): String {
    val t = text.trim()
    if (t.isEmpty()) return ""
    val lastSpace = t.lastIndexOf(' ')
    if (lastSpace < 0) return ""
    return t.substring(0, lastSpace).trim()
}

/** Приклеивает текст сегмента к уже закрытому через один пробел. */
internal fun joinText(head: String, tail: String): String {
    val h = head.trim()
    val t = tail.trim()
    return when {
        h.isEmpty() -> t
        t.isEmpty() -> h
        else -> "$h $t"
    }
}
