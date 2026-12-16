package com.pusios.pots.handsfree

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Регрессия гонки переиспользуемого read-buffer: копия PCM и абсолютное
 * смещение обязаны сниматься до отложенного callback (scope.launch /
 * Handler.post), иначе диктофон получает байты и offset от другого кадра.
 */
class PcmChunkSnapshotTest {

    @Test
    fun delayedCallbackSeesOriginalBufferAndOffset() {
        val buffer = byteArrayOf(1, 2, 3, 4, 5)
        val queued = mutableListOf<() -> Unit>()
        val delivered = mutableListOf<Triple<List<Byte>, Int, Long>>()

        enqueuePcmChunk(buffer, length = 4, sessionByteOffset = 128L) { pcm, length, offset ->
            // Имитация асинхронной доставки: сам callback исполняется позже,
            // когда read-loop уже переписал buffer и ушёл на следующий кадр.
            queued += { delivered += Triple(pcm.copyOf().toList(), length, offset) }
        }

        buffer.fill(9)
        buffer[0] = 7
        queued.forEach { it() }

        val chunk = delivered.single()
        assertEquals(listOf<Byte>(1, 2, 3, 4), chunk.first, "копия снята до мутации buffer и без хвоста буфера")
        assertEquals(4, chunk.second)
        assertEquals(128L, chunk.third, "offset зафиксирован на момент этого кадра")
    }

    @Test
    fun eachFrameKeepsItsOwnOffset() {
        val buffer = byteArrayOf(10, 11)
        val queued = mutableListOf<() -> Unit>()
        val offsets = mutableListOf<Long>()

        var sessionBytes = 0L
        repeat(3) { frame ->
            buffer[0] = (10 + frame).toByte()
            enqueuePcmChunk(buffer, buffer.size, sessionBytes) { _, _, offset ->
                queued += { offsets += offset }
            }
            sessionBytes += buffer.size
        }
        buffer.fill(0)
        queued.forEach { it() }

        assertEquals(listOf(0L, 2L, 4L), offsets)
    }
}
