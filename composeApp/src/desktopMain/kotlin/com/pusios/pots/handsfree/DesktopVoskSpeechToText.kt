package com.pusios.pots.handsfree

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.zip.ZipInputStream
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.TargetDataLine
import kotlin.concurrent.thread
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Desktop (Linux/Windows/macOS) локальный STT: javax.sound захват PCM 16 кГц
 * + JVM Vosk (`com.alphacephei:vosk`), модель — как на Android в
 * `~/.pots/stt/<id>`, скачивается лениво с alphacephei.com при первом старте.
 *
 * Реальный маршрут: TargetDataLine -> RMS-уровень -> AdaptiveSpeechGate ->
 * Recognizer.acceptWaveForm. Частичные («partial») результаты Vosk проходят
 * через stablePrefix-удержание последнего слова (StreamingDictation),
 * сегменты — при emitSegments, профиль исполняется (тишина диалога 3000 мс,
 * начальная тишина 8000 мс, maxSessionMs финализирует сессию). Не настроенная
 * модель не запускается: нет файлов — честная ошибка Failed/Unavailable на
 * первом start после попытки установки.
 */
class DesktopVoskSpeechToText(
    private val modelId: String,
    private val modelsRoot: File = File(System.getProperty("user.home"), ".pots/stt"),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : SpeechToText {

    @Volatile private var stopRequested = false

    @Volatile private var cancelRequested = false

    @Volatile private var worker: Thread? = null

    /**
     * Колбэки слушателю идут строго в порядке capture через один поток:
     * scope с Dispatchers.IO мог переставить onPartial/onResult местами.
     */
    private val callbackDispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "desktop-vosk-callbacks").apply { isDaemon = true }
    }.asCoroutineDispatcher()

    override val isAvailable: Boolean get() = true

    override fun start(listener: SpeechToTextListener, profile: RecognitionProfile) {
        worker?.let { previous ->
            cancelRequested = true
            previous.join(SESSION_JOIN_TIMEOUT_MS)
        }
        stopRequested = false
        cancelRequested = false
        worker = thread(name = "desktop-vosk-stt", isDaemon = true) {
            runSession(listener, profile)
        }
    }

    override fun stop() {
        stopRequested = true
    }
    override fun cancel() {
        cancelRequested = true
    }

    override fun release() {
        cancelRequested = true
        worker?.join(SESSION_JOIN_TIMEOUT_MS)
        worker = null
    }

    private fun runSession(listener: SpeechToTextListener, profile: RecognitionProfile) {
        val model = DesktopVoskModels.ensure(modelsRoot, modelId)
        if (model == null) {
            if (!cancelRequested) post(listener) { onError(SpeechToTextError.Failed) }
            if (worker === Thread.currentThread()) worker = null
            return
        }
        var line: TargetDataLine? = null
        var recognizer: Recognizer? = null
        try {
            val format = AudioFormat(16_000f, 16, 1, true, false)
            val info = DataLine.Info(TargetDataLine::class.java, format)
            line = AudioSystem.getLine(info) as TargetDataLine
            line.open(format)
            recognizer = Recognizer(model, 16_000f)
            line.start()

            val gate = AdaptiveSpeechGate()
            var wasSpeaking = false
            var floorReported = false
            var accumulated = ""
            var sessionBytes = 0L
            var silentBytes = 0L
            var speechStarted = false
            var segmentStartBytes = 0L
            post(listener) { onCalibrating() }
            val buffer = ByteArray(READ_BUFFER_BYTES)
            while (!stopRequested && !cancelRequested) {
                val n = line.read(buffer, 0, buffer.size)
                if (n < 0) {
                    if (!cancelRequested) post(listener) { onError(SpeechToTextError.Failed) }
                    return
                }
                if (n == 0) continue
                // Тот же захват в диктофон: PCM-чанк уходит слушателю до декода.
                // Копия и offset снимаются синхронно здесь: buffer
                // переиспользуется, а scope.launch исполняется позже.
                enqueuePcmChunk(buffer, n, sessionBytes) { pcm, length, offset ->
                    post(listener) { onPcmChunk(pcm, length, offset) }
                }
                sessionBytes += n

                val rawLevel = audioLevelOf(buffer, n)
                val speaking = gate.observe(rawLevel)
                val display = gate.displayLevel(rawLevel)
                post(listener) { onLevel(display) }
                if (!gate.isCalibrating && !floorReported) {
                    floorReported = true
                    val floor = gate.noiseFloor
                    post(listener) { onNoiseFloor(floor) }
                }
                if (speaking != wasSpeaking) {
                    wasSpeaking = speaking
                    if (speaking) post(listener) { onSpeechStart() } else post(listener) { onSpeechEnd() }
                }
                if (!gate.isCalibrating) {
                    if (speaking) {
                        silentBytes = 0
                        speechStarted = true
                    } else {
                        silentBytes += n
                    }
                }

                if (recognizer.acceptWaveForm(buffer, n)) {
                    val segment = textOf(recognizer.result)
                    if (profile.emitSegments && segment.isNotEmpty()) {
                        val startMs = segmentStartBytes / BYTES_PER_MS
                        val endMs = sessionBytes / BYTES_PER_MS
                        post(listener) { onSegment(segment, startMs, endMs) }
                    }
                    segmentStartBytes = sessionBytes
                    if (segment.isNotEmpty()) {
                        accumulated = combineText(accumulated, segment)
                        val partial = accumulated
                        post(listener) { onPartial(partial) }
                    }
                } else {
                    // Гипотеза без «сырых» частичных слов: удерживаем последнее слово.
                    val raw = combineText(accumulated, textOf(recognizer.partialResult))
                    val stable = stablePrefix(raw)
                    if (stable.isNotEmpty() && stable != accumulated) {
                        post(listener) { onPartial(stable) }
                    }
                }

                val endOfSpeech = profile.endOfSpeechSilenceMs > 0 && speechStarted &&
                    silentBytes >= profile.endOfSpeechSilenceMs * BYTES_PER_MS
                val noSpeech = profile.initialSilenceMs > 0 && !speechStarted &&
                    silentBytes >= profile.initialSilenceMs * BYTES_PER_MS
                if (noSpeech) {
                    post(listener) { onFinalising() }
                    post(listener) { onError(SpeechToTextError.NoMatch) }
                    return
                }
                if (sessionCapReached(profile, sessionBytes, BYTES_PER_MS)) {
                    finalise(recognizer, accumulated, segmentStartBytes, sessionBytes, profile, listener)
                    return
                }
                if (endOfSpeech) {
                    finalise(recognizer, accumulated, segmentStartBytes, sessionBytes, profile, listener)
                    return
                }
            }
            if (cancelRequested) return
            finalise(recognizer, accumulated, segmentStartBytes, sessionBytes, profile, listener)
        } catch (t: Throwable) {
            if (!cancelRequested) post(listener) { onError(SpeechToTextError.Failed) }
        } finally {
            try {
                line?.stop()
            } catch (_: Throwable) {}
            try {
                line?.close()
            } catch (_: Throwable) {}
            try {
                recognizer?.close()
            } catch (_: Throwable) {}
            if (worker === Thread.currentThread()) worker = null
        }
    }

    private fun finalise(
        recognizer: Recognizer,
        accumulated: String,
        segmentStartBytes: Long,
        sessionBytes: Long,
        profile: RecognitionProfile,
        listener: SpeechToTextListener,
    ) {
        post(listener) { onFinalising() }
        val tail = textOf(recognizer.finalResult)
        if (profile.emitSegments && tail.isNotEmpty()) {
            post(listener) { onSegment(tail, segmentStartBytes / BYTES_PER_MS, sessionBytes / BYTES_PER_MS) }
        }
        val result = combineText(accumulated, tail)
        if (result.isEmpty()) {
            post(listener) { onError(SpeechToTextError.NoMatch) }
        } else {
            post(listener) { onResult(result) }
        }
    }

    private fun post(listener: SpeechToTextListener, block: SpeechToTextListener.() -> Unit) {
        if (cancelRequested) return
        scope.launch(callbackDispatcher) { if (!cancelRequested) listener.block() }
    }

    private companion object {
        const val READ_BUFFER_BYTES = 2048
        const val BYTES_PER_MS = 32
        const val SESSION_JOIN_TIMEOUT_MS = 1500L
    }
}

private fun textOf(json: String): String = try {
    val t = Regex(""""text"\s*:\s*"([^"]*)"""").find(json)?.groupValues?.get(1).orEmpty()
    val p = Regex(""""partial"\s*:\s*"([^"]*)"""").find(json)?.groupValues?.get(1).orEmpty()
    (t + " " + p).trim()
} catch (_: Throwable) {
    ""
}

internal fun combineText(accumulated: String, next: String): String = when {
    next.isEmpty() -> accumulated
    accumulated.isEmpty() -> next
    else -> "$accumulated $next"
}

private fun audioLevelOf(buffer: ByteArray, length: Int): Float {
    val samples = length / 2
    if (samples == 0) return 0f
    var sum = 0.0
    var i = 0
    while (i + 1 < length) {
        val sample = ((buffer[i + 1].toInt() shl 8) or (buffer[i].toInt() and 0xFF)).toShort()
        val v = sample / 32768f
        sum += v * v
        i += 2
    }
    val rms = sqrt(sum / samples).toFloat()
    val dbfs = if (rms <= 0f) -60f else 20f * log10(rms)
    return ((dbfs + 60f) / 45f).coerceIn(0f, 1f)
}

/** Владелец desktop-моделей Vosk: установка в ~/.pots/stt/<id>, ленивая загрузка. */
internal object DesktopVoskModels {
    private data class Spec(val id: String, val url: String)

    private val specs = listOf(
        Spec("vosk-model-small-ru-0.22", "https://alphacephei.com/vosk/models/vosk-model-small-ru-0.22.zip"),
        Spec("vosk-model-small-en-us-0.15", "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"),
        Spec("vosk-model-ru-0.42", "https://alphacephei.com/vosk/models/vosk-model-ru-0.42.zip"),
    )
    private val loaded = HashMap<String, Model>()

    fun ensure(root: File, id: String): Model? = synchronized(this) {
        loaded[id]?.let { return it }
        val spec = specs.firstOrNull { it.id == id } ?: specs[0]
        val dir = File(root, spec.id)
        try {
            if (!present(dir)) {
                dir.deleteRecursively()
                if (!download(spec.url, dir)) return null
            }
            val model = Model(dir.absolutePath)
            loaded[id] = model
            model
        } catch (_: Throwable) {
            null
        }
    }

    fun isPresent(root: File, id: String): Boolean {
        val spec = specs.firstOrNull { it.id == id } ?: specs[0]
        return present(File(root, spec.id))
    }

    private fun present(dir: File): Boolean = File(dir, "conf/mfcc.conf").isFile && File(dir, "am/final.mdl").isFile &&
        File(dir, "graph/HCLr.fst").isFile && File(dir, "graph/Gr.fst").isFile

    private fun download(url: String, dest: File): Boolean = try {
        dest.mkdirs()
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 20_000
        conn.readTimeout = 60_000
        conn.instanceFollowRedirects = true
        if (conn.responseCode !in 200..299) {
            conn.disconnect()
            return false
        }
        conn.inputStream.use { ins ->
            ZipInputStream(ins).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    val out = File(dest, entry.name)
                    if (entry.isDirectory) {
                        out.mkdirs()
                    } else {
                        out.parentFile?.mkdirs()
                        out.outputStream().use { zip.copyTo(it) }
                    }
                    entry = zip.nextEntry
                }
            }
        }
        conn.disconnect()
        present(dest)
    } catch (_: Throwable) {
        false
    }
}
