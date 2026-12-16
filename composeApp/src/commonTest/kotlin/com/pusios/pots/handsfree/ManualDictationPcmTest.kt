package com.pusios.pots.handsfree

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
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

        /** Если задано, stop() как реальный движок отдаёт финальный хвост. */
        var stopResult: String? = null

        override fun start(listener: SpeechToTextListener, profile: RecognitionProfile) {
            starts++
            lastListener = listener
        }
        override fun stop() {
            stops++
            stopResult?.let { lastListener?.onResult(it) }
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
    fun stopAndKeepReturnsEngineFinalTailFromStop() = runTest(testDispatcher) {
        val stt = FakeStt()
        stt.stopResult = "привет мир"
        val recorder = PcmChunkRecorder()
        val c = controller(stt, recorder)
        c.startManual()
        runCurrent()
        stt.lastListener?.onPcmChunk(ByteArray(256), 256, 0)
        stt.lastListener?.onPartial("привет ми")

        val text = c.stopAndKeep()
        runCurrent()

        assertEquals("привет мир", text, "stopAndKeep отдаёт финальный хвост движка, а не последний partial")
        assertEquals("привет мир", c.state.value.transcript)
        assertEquals(1, stt.stops)
        assertEquals(ManualPhase.Idle, c.state.value.phase)
        assertFalse(recorder.isActive())
    }

    @Test
    fun lateAsyncFinalTailAfterStopAndKeepLandsInTranscript() = runTest(testDispatcher) {
        val stt = FakeStt()
        val recorder = PcmChunkRecorder()
        val c = controller(stt, recorder)
        c.startManual()
        runCurrent()
        stt.lastListener?.onPartial("привет ми")

        val immediate = c.stopAndKeep()
        assertEquals("привет ми", immediate)
        // Асинхронный движок отдаёт финал уже после stopAndKeep — сессия та же.
        stt.lastListener?.onResult("привет мир")
        stt.lastListener?.onError(SpeechToTextError.Failed)

        assertEquals("привет мир", c.state.value.transcript, "поздний финал обновляет transcript")
        assertEquals(ManualPhase.Idle, c.state.value.phase, "ошибка закрытой сессии не возвращает Error")
    }

    @Test
    fun latePartialAfterStopAndKeepDoesNotResurrectSession() = runTest(testDispatcher) {
        val stt = FakeStt()
        val c = controller(stt, PcmChunkRecorder())
        c.startManual()
        runCurrent()
        stt.lastListener?.onPartial("привет ми")

        c.stopAndKeep()
        // Движок прислал запоздалый partial/calibrating старой сессии: фазой
        // снова не становится активной, текст не откатывается.
        stt.lastListener?.onPartial("другой текст")
        stt.lastListener?.onCalibrating()

        assertEquals(ManualPhase.Idle, c.state.value.phase)
        assertEquals("привет ми", c.state.value.transcript)
        assertFalse(c.isActive)
    }

    @Test
    fun stopAndKeepAndAwaitWaitsForDelayedFinalResult() = runTest(testDispatcher) {
        val stt = FakeStt()
        val c = controller(stt, PcmChunkRecorder())
        c.startManual()
        runCurrent()
        stt.lastListener?.onPartial("привет ми")

        val awaiting = async { c.stopAndKeepAndAwait(timeoutMs = 1_000) }
        runCurrent()
        assertEquals(1, stt.stops, "stop() уже вызван, финал движка ещё в пути")
        assertTrue(awaiting.isActive, "await держит возврат до onResult")

        stt.lastListener?.onResult("привет мир")
        runCurrent()

        assertEquals("привет мир", awaiting.await(), "возвращается гарантированный финальный текст движка")
        assertEquals("привет мир", c.state.value.transcript)
        assertEquals(ManualPhase.Idle, c.state.value.phase)
    }

    @Test
    fun stopAndKeepAndAwaitFallsBackToTranscriptOnTimeout() = runTest(testDispatcher) {
        val stt = FakeStt()
        val c = controller(stt, PcmChunkRecorder())
        c.startManual()
        runCurrent()
        stt.lastListener?.onPartial("привет ми")

        val awaiting = async { c.stopAndKeepAndAwait(timeoutMs = 500) }
        runCurrent()
        advanceTimeBy(501)
        runCurrent()

        assertEquals("привет ми", awaiting.await(), "движок не ответил — возвращаем накопленное")
        assertEquals(ManualPhase.Idle, c.state.value.phase)
    }

    @Test
    fun manualDictationHasNoAutoStopAfterTwentySecondsOfSilence() = runTest(testDispatcher) {
        val stt = FakeStt()
        val c = controller(stt, PcmChunkRecorder())
        c.startManual()
        runCurrent()

        advanceTimeBy(20_000)
        runCurrent()

        assertTrue(c.isActive, "ручной диктофон без автостопа: 20 с тишины — всё ещё Listening")
        assertEquals(ManualPhase.Listening, c.state.value.phase)
        assertNull(c.state.value.error)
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

    @Test
    fun acceptedChunksAreForwardedToTheStreamingSinkOnce() {
        val recorder = PcmChunkRecorder()
        val forwarded = mutableListOf<List<Byte>>()
        recorder.chunkSink = { chunk -> forwarded += chunk.toList() }
        recorder.begin()
        recorder.offer(byteArrayOf(1, 2, 3), 0)
        recorder.offer(byteArrayOf(4, 5, 6), 1) // перекрытие — не дублируем
        recorder.offer(byteArrayOf(4, 5), 3)
        assertEquals(2, forwarded.size, "в потоковый WAV уходят только принятые чанки")
        assertEquals(listOf<Byte>(1, 2, 3), forwarded[0])
        assertEquals(listOf<Byte>(4, 5), forwarded[1])
        recorder.finish()
        recorder.offer(byteArrayOf(9), 5)
        assertEquals(2, forwarded.size, "после finish чанки не пишутся")
    }
}
