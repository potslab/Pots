package com.pusios.pots.handsfree

/**
 * Потоковая диктовка поверх офлайн-декодера окон (Sherpa/GigaAM, Vosk).
 *
 * PCM пишется в ограниченное окно с перекрытием. Декодирование — каждые
 * [stepMs] мс непрерывной речи (по умолчанию 1000 мс): первая обновляемая
 * гипотеза уходит вызывающему уже за 1–2 с, а не после закрытия окна целиком.
 * Частичное слово на границе окна в гипотезу не попадает: публикуется только
 * стабильный префикс (см. [stablePrefix]), хвост удерживается до следующего
 * окна. Финализация хвоста закрывает удержанное слово ровно один раз, без
 * дублей перекрытия.
 *
 * Сессия одна на один start(); [onFinalTail] идемпотентен.
 */
internal class StreamingDictationSession(
    private val decodeWindow: (ByteArray) -> String,
    private val windowMs: Long = 12_000,
    private val overlapMs: Long = 2_000,
    private val stepMs: Long = 1_000,
    private val bytesPerMs: Int = 32,
    private val onPartial: (String) -> Unit = {},
    private val onSegment: (String, Long, Long) -> Unit = { _, _, _ -> },
    private val emitSegments: Boolean = false,
) {
    private var stable: String = ""
    private var heldWord: String = ""
    private var finalized: String? = null
    private var pending = ByteArray(0)
    private var sessionBytes: Long = 0
    private var bytesSinceDecode: Long = 0
    private var segmentStartBytes: Long = 0

    val windowBytes: Int get() = (windowMs * bytesPerMs).toInt()
    val stepBytes: Int get() = (stepMs * bytesPerMs).toInt()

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
        // Окно ограничено: держим не больше window+шаг, остальное уже декодировано.
        val cap = windowBytes + stepBytes
        if (pending.size > cap) {
            pending = pending.copyOfRange(pending.size - cap, pending.size)
        }
        if (bytesSinceDecode < stepBytes) return stable
        bytesSinceDecode = 0
        val text = decodeWindow(pending)
        return onWindowText(text)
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
        if (emitSegments) {
            val endMs = sessionBytes / bytesPerMs
            onSegment(merged, segmentStartBytes / bytesPerMs, endMs)
            // Ротация окна: ничего не обрываем, просто сдвигаем начало сегмента.
            segmentStartBytes = sessionBytes
        }
        return stable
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
