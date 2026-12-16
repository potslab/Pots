package com.pusios.pots.handsfree

/**
 * Снимает копию PCM-чанка и его абсолютное смещение ДО асинхронной доставки.
 *
 * Read-loop движков переиспользует один `buffer` и инкрементит `sessionBytes`
 * на следующей итерации; если копировать/читать offset внутри отложенного
 * callback (coroutine/Handler.post), слушатель получит байты и смещение от
 * другого кадра (или уже обрезанный буфер). Вызывать синхронно из read-loop.
 */
internal fun enqueuePcmChunk(
    buffer: ByteArray,
    length: Int,
    sessionByteOffset: Long,
    post: (pcm: ByteArray, length: Int, sessionByteOffset: Long) -> Unit,
) {
    post(buffer.copyOf(length), length, sessionByteOffset)
}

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

    /**
     * Необязательный приёмник принятых чанков — потоковая запись WAV диктофона.
     * Зовётся вне [lock] с копией чанка, поэтому медленный диск не блокирует
     * read-loop распознавания; перекрытые/отброшенные чанки сюда не попадают.
     */
    var chunkSink: ((ByteArray) -> Unit)? = null

    fun begin() = synchronized(lock) {
        chunks.clear()
        totalBytes = 0L
        active = true
        finished = false
    }

    fun offer(chunk: ByteArray, sessionByteOffset: Long) {
        val accepted = synchronized(lock) {
            if (!active || finished) return
            if (chunk.isEmpty()) return
            // Дубли от перекрытия окна не дублируем: offset уже покрыт.
            if (sessionByteOffset < totalBytes) return
            val copy = chunk.copyOf()
            chunks += copy
            totalBytes = sessionByteOffset + copy.size
            copy
        }
        chunkSink?.invoke(accepted)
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
