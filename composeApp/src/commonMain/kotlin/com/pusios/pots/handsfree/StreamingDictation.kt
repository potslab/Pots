package com.pusios.pots.handsfree

/**
 * Потоковая диктовка поверх офлайн-декодера окон (Sherpa/GigaAM, Vosk).
 *
 * PCM пишется в ограниченное окно [windowMs] с перекрытием [overlapMs].
 * Декодирование — каждые [stepMs] мс новой речи (по умолчанию 1000 мс):
 * первая обновляемая гипотеза уходит вызывающему уже за 1–2 с, а не после
 * закрытия окна целиком. Когда окно заполнено, его голова выбрасывается, но
 * хвост длиной [overlapMs] остаётся началом следующего окна — его декодер
 * видит повторно, и [mergeOverlappingText] снимает дубль. Память ограничена
 * [windowBytes]: буфер никогда не растёт дольше окна.
 *
 * Частичное слово на границе окна в гипотезу не попадает: публикуется только
 * стабильный префикс (см. [stablePrefix]), хвост удерживается до следующего
 * окна. Финализация хвоста закрывает удержанное слово ровно один раз, без
 * дублей перекрытия.
 *
 * Сегменты ([onSegment] при [emitSegments]) — только НОВЫЙ стабильный текст с
 * момента прошлого сегмента, со своим span: накопленный `merged` не отдаётся
 * повторно, иначе получатель (SegmentGate в «Пине») склеит дубли. Короткая
 * дельта (меньше [segmentMinWords] слов или [segmentMinChars] символов) не
 * отдаётся сразу: она копится до gate-совместимой, иначе SegmentGate выбросит
 * её как TooShort и слова пропадут. Финальный хвост уходит всегда — если он
 * короткий, SegmentGate склеит его с предыдущим предложением.
 *
 * Сессия одна на один start(); [onFinalTail] идемпотентен.
 */
class StreamingDictationSession(
    private val decodeWindow: (ByteArray) -> String,
    private val windowMs: Long = 12_000,
    private val overlapMs: Long = 2_000,
    private val stepMs: Long = 1_000,
    private val bytesPerMs: Int = 32,
    private val onPartial: (String) -> Unit = {},
    private val onSegment: (String, Long, Long) -> Unit = { _, _, _ -> },
    private val emitSegments: Boolean = false,
    /** Gate-совместимость дельты — пороги SegmentGateRules по умолчанию. */
    private val segmentMinWords: Int = 2,
    private val segmentMinChars: Int = 8,
) {
    private var stable: String = ""
    private var heldWord: String = ""
    private var finalized: String? = null
    private var pending = ByteArray(0)
    private var sessionBytes: Long = 0
    private var bytesSinceDecode: Long = 0
    private var lastSegmentEndMs: Long = 0
    private var emittedStable: String = ""

    val windowBytes: Int get() = (windowMs * bytesPerMs).toInt()
    val stepBytes: Int get() = (stepMs * bytesPerMs).toInt()
    val overlapBytes: Int get() = (overlapMs * bytesPerMs).toInt()

    fun stableText(): String = stable
    fun isFinalized(): Boolean = finalized != null

    /**
     * Принимает кусок PCM (16 кГц mono 16-бит). Возвращает новый стабильный
     * префикс, возможно тот же, если порог шага ещё не набран.
     */
    fun onPcm(chunk: ByteArray, length: Int = chunk.size): String {
        finalized?.let { return it }
        if (length <= 0) return stable
        pending = pending + chunk.copyOf(length)
        sessionBytes += length
        bytesSinceDecode += length
        // Окно ограничено: при переполнении оставляем перекрытие, а не старый хвост.
        rotateIfWindowFull()
        if (bytesSinceDecode < stepBytes) return stable
        bytesSinceDecode = 0
        val text = decodeWindow(pending)
        return onWindowText(text)
    }

    /**
     * Окно переполнено: отбрасывает старую голову, оставляя хвост [overlapMs]
     * уже декодированного окна плюс всё, что пришло после последнего декода.
     * Следующее окно перекроет предыдущее ровно на [overlapMs], и слияние
     * ([mergeOverlappingText]) снимет повтор.
     */
    private fun rotateIfWindowFull() {
        if (pending.size <= windowBytes) return
        val keep = minOf(pending.size, overlapBytes + bytesSinceDecode.toInt())
        var drop = pending.size - keep
        // Страховка от гигантского чанка: окно в памяти не больше windowBytes.
        if (pending.size - drop > windowBytes) drop = pending.size - windowBytes
        if (drop > 0) pending = pending.copyOfRange(drop, pending.size)
    }

    /** Декодированный текст промежуточного окна: публикует только стабильный префикс. */
    fun onWindowText(windowText: String): String {
        finalized?.let { return it }
        val text = windowText.trim()
        if (text.isEmpty()) return stable
        val merged = mergeOverlappingText(stable, text)
        val prefix = stablePrefix(merged)
        if (prefix.length > stable.length) stable = prefix
        heldWord = merged.removePrefix(stable).trim()
        if (stable.isNotEmpty()) onPartial(stable)
        if (emitSegments) emitSegmentDelta(stable)
        return stable
    }

    /**
     * Отдаёт [onSegment] только новый кусок стабильного текста со своим span.
     * Промежуточная дельта копится, пока не станет gate-совместимой; финальный
     * хвост ([final]) уходит даже коротким — его склеит SegmentGate.
     */
    private fun emitSegmentDelta(currentStable: String, final: Boolean = false) {
        val delta = deltaFragment(emittedStable, currentStable)
        if (delta.isEmpty()) return
        if (!final && !isGateCompatible(delta)) return
        val endMs = sessionBytes / bytesPerMs
        onSegment(delta, lastSegmentEndMs, endMs)
        lastSegmentEndMs = endMs
        emittedStable = currentStable
    }

    private fun isGateCompatible(delta: String): Boolean {
        val words = delta.split(Regex("\\s+")).filter { it.isNotEmpty() }
        return words.size >= segmentMinWords && delta.length >= segmentMinChars
    }

    /** Финализация хвоста: закрывает удержанное слово ровно один раз. Идемпотентно. */
    fun onFinalTail(windowText: String): String {
        finalized?.let { return it }
        val text = windowText.trim()
        val result = (
            if (text.isEmpty()) {
                mergeOverlappingText(stable, heldWord)
            } else {
                mergeOverlappingText(stable, text)
            }
            ).trim()
        finalized = result
        stable = result
        heldWord = ""
        if (emitSegments) emitSegmentDelta(result, final = true)
        return result
    }

    /** Финализация из PCM: декодирует остаток окна и закрывает хвост. */
    fun onFinalPcm(): String {
        finalized?.let { return it }
        val text = if (pending.isEmpty()) "" else decodeWindow(pending)
        return onFinalTail(text)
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

/**
 * Слияние двух текстовых окон с перекрытием: убирает общий суффикс/префикс
 * и стыкует без дублей.
 */
internal fun mergeOverlappingText(stable: String, next: String): String {
    val s = stable.trim()
    val n = next.trim()
    if (n.isEmpty()) return s
    if (s.isEmpty()) return n
    if (n.startsWith(s)) return n
    if (s.endsWith(n)) return s
    val sWords = s.split(Regex("\\s+")).filter { it.isNotEmpty() }
    val nWords = n.split(Regex("\\s+")).filter { it.isNotEmpty() }
    var overlap = 0
    val maxOverlap = minOf(sWords.size, nWords.size)
    for (k in maxOverlap downTo 1) {
        if (sWords.takeLast(k) == nWords.take(k)) {
            overlap = k
            break
        }
    }
    if (overlap > 0) return (sWords + nWords.drop(overlap)).joinToString(" ")
    val charLimit = minOf(s.length, n.length)
    for (k in charLimit downTo 1) {
        if (s.takeLast(k) == n.take(k)) return (s + n.drop(k)).trim()
    }
    return "$s $n"
}

/** Стабилен только префикс, оканчивающийся пробелом/пунктуацией; последнее слово удерживается. */
internal fun stablePrefix(text: String): String {
    val t = text.trim()
    if (t.isEmpty()) return ""
    val lastSpace = t.lastIndexOf(' ')
    if (lastSpace < 0) return ""
    return t.substring(0, lastSpace).trim()
}
