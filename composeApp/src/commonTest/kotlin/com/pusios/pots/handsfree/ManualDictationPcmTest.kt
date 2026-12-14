package com.pusios.pots.handsfree

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Production PCM-путь диктофона: чанки приходят из того же захвата, что
 * кормит распознавание ([SpeechToTextListener.onPcmChunk]), lifecycle
 * stop/cancel — stopAndKeep оставляет PCM, cancel выбрасывает, поздние
 * чанки старой сессии отрезаются.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ManualDictationPcmTest {

    private val testDispatcher = StandardTestDispatcher()

    private class FakeStt : SpeechToText {
        override val isAvailable: Boolean = true
        var starts = 0
        var stops = 0
        var cancels = 0
        var lastListener: SpeechToTextListener? = null
        override fun start(listener: SpeechToTextListener, profile: RecognitionProfile) {
            starts++
            lastListener = listener
        }
        override fun stop() {
            stops++
        }
        override fun cancel() {
            cancels++
        }
    }

    private fun controller(stt: FakeStt, recorder: PcmChunkRecorder): ManualDictationController = ManualDictationController(
        scope = CoroutineScope(SupervisorJob() + testDispatcher),
        speechToText = stt,
        pcmRecorder = recorder,
    )

    @Test
    fun pcmChunksFlowFromSameCaptureIntoRecorder() = runTest(testDispatcher) {
        val stt = FakeStt()
        val recorder = PcmChunkRecorder()
        val c = controller(stt, recorder)
        c.startManual()
        runCurrent()

        val chunk1 = ByteArray(2048) { it.toByte() }
        val chunk2 = ByteArray(1024) { (it * 3).toByte() }
        stt.lastListener?.onPcmChunk(chunk1, chunk1.size, 0)
        stt.lastListener?.onPcmChunk(chunk2, chunk2.size, chunk1.size.toLong())
        stt.lastListener?.onPartial("привет мир")

        assertEquals(2, recorder.chunkCount())
        assertEquals(3072L, recorder.byteCount())
        val pcm = recorder.toByteArray()
        assertEquals(chunk1.toList(), pcm.take(chunk1.size))
        assertEquals(chunk2.toList(), pcm.drop(chunk1.size))
        assertTrue(recorder.isActive())
    }

    @Test
    fun stopAndKeepFinalizesCaptureAndKeepsPcmAndText() = runTest(testDispatcher) {
        val stt = FakeStt()
        val recorder = PcmChunkRecorder()
        val c = controller(stt, recorder)
        c.startManual()
        runCurrent()
        stt.lastListener?.onPcmChunk(ByteArray(512), 512, 0)
        stt.lastListener?.onPartial("запиши это")

        val text = c.stopAndKeep()
        runCurrent()

        assertEquals("запиши это", text)
        assertEquals(1, stt.stops, "движок остановлен ровно один раз")
        assertFalse(recorder.isActive())
        assertEquals(512L, recorder.byteCount(), "PCM остался у пользователя")

        // Поздний чанк закрытой сессии не должен попасть в запись.
        stt.lastListener?.onPcmChunk(ByteArray(512), 512, 512)
        assertEquals(512L, recorder.byteCount())
    }

    @Test
    fun cancelDiscardsPcmAndStopsCapture() = runTest(testDispatcher) {
        val stt = FakeStt()
        val recorder = PcmChunkRecorder()
        val c = controller(stt, recorder)
        c.startManual()
        runCurrent()
        stt.lastListener?.onPcmChunk(ByteArray(1024), 1024, 0)
        stt.lastListener?.onPartial("выбрось")

        c.cancel()
        runCurrent()

        assertTrue(stt.cancels >= 1, "движок остановлен cancel-ом (пре-стартовый cancel в startManual тоже виден)")
        assertEquals(0L, recorder.byteCount(), "cancel выбрасывает PCM")
        assertEquals("", c.state.value.transcript)
        assertFalse(c.isActive)
    }

    @Test
    fun chunksBeforeStartAreIgnoredAndSecondStartResets() = runTest(testDispatcher) {
        val stt = FakeStt()
        val recorder = PcmChunkRecorder()
        val c = controller(stt, recorder)

        // До старта: слушателя нет — чанки некому слать; рекордер неактивен.
        assertFalse(recorder.isActive())
        recorder.offer(ByteArray(16), 0)
        assertEquals(0L, recorder.byteCount())

        c.startManual()
        runCurrent()
        stt.lastListener?.onPcmChunk(ByteArray(100), 100, 0)
        assertEquals(100L, recorder.byteCount())

        c.startManual()
        runCurrent()
        assertEquals(0L, recorder.byteCount(), "новый begin сбрасывает прошлую запись")
        stt.lastListener?.onPcmChunk(ByteArray(64), 64, 0)
        assertEquals(64L, recorder.byteCount())
    }

    @Test
    fun duplicateOverlapChunkIsNotDuplicated() {
        val recorder = PcmChunkRecorder()
        recorder.begin()
        recorder.offer(ByteArray(100), 0)
        recorder.offer(ByteArray(100), 50) // перекрытие уже видено
        assertEquals(100L, recorder.byteCount())
        recorder.offer(ByteArray(50), 100)
        assertEquals(150L, recorder.byteCount())
    }
}
