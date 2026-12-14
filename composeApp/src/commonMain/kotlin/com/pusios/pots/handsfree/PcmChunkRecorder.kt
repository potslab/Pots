package com.pusios.pots.handsfree

/**
 * PCM-путь отдельного диктофона: те же чанки, что кормит распознавание
 * ([SpeechToTextListener.onPcmChunk] из read-loop движка), без второго
 * захвата микрофона.
 *
 * Lifecycle: [begin] при старте ручной сессии → [offer] на каждый чанк →
 * [finish] на stopAndKeep (PCM остаётся у пользователя) или [discard] на
 * cancel (PCM выбрасывается). Повторный [begin] сбрасывает предыдущее.
 * Чанки вне активной сессии (до begin/после finish/discard) игнорируются.
 *
 * Потокобезопасен: read-loop движка и UI-поток могут звать его параллельно.
 */
class PcmChunkRecorder {
    private val lock = Any()
    private val chunks = mutableListOf<ByteArray>()
    private var active = false
    private var finished = false
    private var totalBytes = 0L

    fun begin() = synchronized(lock) {
        chunks.clear()
        totalBytes = 0L
        active = true
        finished = false
    }

    fun offer(chunk: ByteArray, sessionByteOffset: Long) = synchronized(lock) {
        if (!active || finished) return@synchronized
        if (chunk.isEmpty()) return@synchronized
        // Дубли от перекрытия окна не дублируем: offset уже покрыт.
        if (sessionByteOffset < totalBytes) return@synchronized
        chunks += chunk.copyOf()
        totalBytes = sessionByteOffset + chunk.size
    }

    /** Оставляет PCM пользователю; дальнейшие offer игнорируются до следующего [begin]. */
    fun finish() = synchronized(lock) {
        finished = true
        active = false
    }

    /** Выбрасывает PCM (cancel). */
    fun discard() = synchronized(lock) {
        chunks.clear()
        totalBytes = 0L
        active = false
        finished = false
    }

    fun isActive(): Boolean = synchronized(lock) { active && !finished }

    /** Все принятые чанки одним массивом (16 кГц mono PCM16LE, порядок захвата). */
    fun toByteArray(): ByteArray = synchronized(lock) {
        val out = ByteArray(totalBytes.toInt())
        var pos = 0
        for (c in chunks) {
            c.copyInto(out, pos)
            pos += c.size
        }
        out
    }

    fun chunkCount(): Int = synchronized(lock) { chunks.size }
    fun byteCount(): Long = synchronized(lock) { totalBytes }
}
