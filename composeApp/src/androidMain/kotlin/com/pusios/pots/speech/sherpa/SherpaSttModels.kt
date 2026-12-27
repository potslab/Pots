package com.pusios.pots.speech.sherpa

import android.content.Context
import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.pusios.pots.data.AppSettings
import com.pusios.pots.speech.SherpaSttConfig
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * The one owner of the neural (sherpa-onnx) speech models on this device.
 *
 * The models are **not** in the APK: the one GigaAM v4 model is four files
 * (encoder, decoder, joiner, tokens) downloaded on first use from the Hugging
 * Face mirror of the upstream sherpa-onnx release, at a pinned revision, and
 * checked against pinned SHA-256 digests before the model is marked installed.
 * The runtime that reads them (`libsherpa-onnx-jni.so`) already ships with the
 * app for Piper, so the engine itself adds no native code.
 *
 * One download runs at a time; [progress]/[status] describe it for the settings
 * card. A partially downloaded file is kept under `.part` and resumed with an
 * HTTP `Range` request, so a dropped connection costs the tail, not the whole
 * 236 MB.
 */
internal object SherpaSttModels {
    private const val TAG = "SherpaSttModels"

    /** One file of a model: where it comes from and what it must hash to. */
    data class ModelFile(
        val name: String,
        val url: String,
        val sizeBytes: Long,
        val sha256: String,
    )

    /** One downloadable model. Labels live in the Compose string resources. */
    data class ModelSpec(
        val id: String,
        /** Approximate installed size, for the settings UI. */
        val sizeMb: Int,
        /** True when the model also emits punctuation and capitalisation. */
        val punctuated: Boolean,
        val files: List<ModelFile>,
    )

    private const val ENCODER_FILE = "encoder.int8.onnx"
    private const val DECODER_FILE = "decoder.onnx"
    private const val JOINER_FILE = "joiner.onnx"
    private const val TOKENS_FILE = "tokens.txt"

    /** Written last: its presence is what «installed» means. */
    private const val MARKER_FILE = ".verified"

    private const val SAMPLE_RATE_HZ = 16_000

    /** GigaAM v4 transducer export (RU/EN, with punctuation) from the sherpa-onnx project. */
    private val GIGAAM_V4 = "https://huggingface.co/csukuangfj/" +
        "sherpa-onnx-nemo-transducer-punct-giga-am-v4-ru-en-2026-11-28/resolve/" +
        "963201ca6ea635f0c37efa8b1d1ab62f9b47cdb1"

    val MODELS: List<ModelSpec> = listOf(
        ModelSpec(
            id = AppSettings.DEFAULT_STT_NEURAL_MODEL,
            sizeMb = 236,
            punctuated = true,
            files = listOf(
                ModelFile(
                    name = ENCODER_FILE,
                    url = "$GIGAAM_V4/$ENCODER_FILE",
                    sizeBytes = 240_077_125,
                    sha256 = "fb46dc31e87e4984dae9a2505dceb2cb9bf7b45dc12992dd09425dc0a773ce9d",
                ),
                ModelFile(
                    name = DECODER_FILE,
                    url = "$GIGAAM_V4/$DECODER_FILE",
                    sizeBytes = 4_600_143,
                    sha256 = "af4b2b18119edd8886f7f1707e425fdf6d33b04fecee10694946c097b75073d2",
                ),
                ModelFile(
                    name = JOINER_FILE,
                    url = "$GIGAAM_V4/$JOINER_FILE",
                    sizeBytes = 2_712_927,
                    sha256 = "5dd00da87105cefba92ee239a04d6e1fdb8b22c3e8240223aa435da732828aee",
                ),
                ModelFile(
                    name = TOKENS_FILE,
                    url = "$GIGAAM_V4/$TOKENS_FILE",
                    sizeBytes = 9_982,
                    sha256 = "4af4f59269ff664ea6a55838b12fa0cb5e07bd5e019202b4d38b3fbc9275e923",
                ),
            ),
        ),
    )

    /** Directories of the GigaAM v3 models earlier releases downloaded. */
    private val LEGACY_MODEL_IDS = listOf("gigaam-v3-ctc-punct-int8", "gigaam-v3-ctc-int8")

    /** Unknown and legacy ids resolve to the single model this build ships. */
    fun model(id: String): ModelSpec = MODELS.firstOrNull { it.id == AppSettings.normalizeSttNeuralModel(id) } ?: MODELS[0]

    private val lock = Any()
    private val loaded = HashMap<String, OfflineRecognizer>()

    @Volatile
    private var cancelRequested = false

    /** Download progress 0–100 (-1 = idle or indeterminate). */
    @Volatile
    var progress: Int = -1
        private set

    /** The model a download is running for, or null when idle. */
    @Volatile
    var installingId: String? = null
        private set

    /** Human-readable state for diagnostics and the settings card. */
    @Volatile
    var status: String = "init"
        private set

    /** True while a download is in flight. */
    fun isDownloading(): Boolean = installingId != null

    private fun dir(ctx: Context, id: String) = File(ctx.filesDir, "stt/${model(id).id}")

    /**
     * True when every file of [id] is on disk at its pinned size and the model
     * was verified after the download. Cheap enough to call from composition.
     */
    fun isInstalled(ctx: Context, id: String): Boolean {
        val spec = model(id)
        val d = dir(ctx, id)
        if (!File(d, MARKER_FILE).isFile) return false
        return spec.files.all { File(d, it.name).let { f -> f.isFile && f.length() == it.sizeBytes } }
    }

    /** Total bytes of an installed model on disk (0 = not installed). */
    fun installedSize(ctx: Context, id: String): Long {
        val d = dir(ctx, id)
        if (!d.isDirectory) return 0
        var s = 0L
        d.walkTopDown().forEach { if (it.isFile) s += it.length() }
        return s
    }

    /** Stops the running download and forgets its partial file. */
    fun cancel() {
        cancelRequested = true
    }

    /**
     * Downloads and verifies [id]. Blocking — run it off the main thread.
     *
     * Returns true when the model is installed and ready to load. Cancelling
     * leaves nothing behind: the partial file is removed so the next attempt
     * starts from a known state.
     */
    fun download(ctx: Context, id: String): Boolean {
        val spec = model(id)
        synchronized(lock) {
            if (installingId != null) return false
            installingId = spec.id
            cancelRequested = false
        }
        try {
            val d = dir(ctx, spec.id)
            d.mkdirs()
            File(d, MARKER_FILE).delete()
            val totalBytes = spec.files.sumOf { it.sizeBytes }
            var doneBefore = 0L
            for (file in spec.files) {
                val dest = File(d, file.name)
                if (dest.isFile && dest.length() == file.sizeBytes && sha256Of(dest) == file.sha256) {
                    doneBefore += file.sizeBytes
                    progress = ((doneBefore * 100) / totalBytes).toInt()
                    continue
                }
                if (!fetch(file, dest, doneBefore, totalBytes)) {
                    File(d, "${file.name}.part").delete()
                    if (cancelRequested) {
                        status = "cancelled"
                        d.deleteRecursively()
                    } else {
                        status = "download failed"
                    }
                    return false
                }
                doneBefore += file.sizeBytes
            }
            File(d, MARKER_FILE).writeText(spec.files.joinToString("\n") { "${it.sha256}  ${it.name}" })
            progress = 100
            status = "installed"
            Log.i(TAG, "neural model installed: ${spec.id}")
            // The v3 model this replaces is never read again: drop its files
            // only now, after the v4 install verified, so a failed download
            // leaves the device exactly as it was.
            removeLegacyModels(ctx)
            return true
        } catch (t: Throwable) {
            Log.w(TAG, "download failed: ${spec.id}", t)
            status = "download: ${t::class.simpleName}: ${t.message}"
            return false
        } finally {
            installingId = null
        }
    }

    /** Removes the directories of GigaAM v3 models downloaded by earlier releases. */
    private fun removeLegacyModels(ctx: Context) {
        for (legacyId in LEGACY_MODEL_IDS) {
            val legacyDir = File(ctx.filesDir, "stt/$legacyId")
            if (legacyDir.isDirectory && legacyDir.deleteRecursively()) {
                Log.i(TAG, "removed legacy neural model: $legacyId")
            }
        }
    }

    /** Removes a model from disk and releases the loaded recognizer. */
    fun delete(ctx: Context, id: String) {
        synchronized(lock) {
            loaded.remove(model(id).id)?.release()
            dir(ctx, id).deleteRecursively()
            status = "removed"
            progress = -1
        }
    }

    /**
     * The loaded recognizer for [id], or null when the model is not installed
     * or could not be loaded. Blocking on the first call — run it off the main
     * thread.
     */
    fun recognizer(ctx: Context, id: String): OfflineRecognizer? = synchronized(lock) {
        val spec = model(id)
        loaded[spec.id]?.let { return it }
        if (!isInstalled(ctx, spec.id)) {
            status = "not installed"
            return null
        }
        val d = dir(ctx, spec.id)
        val config = recognizerConfig(
            spec = SherpaSttConfig.GigaAmV4,
            encoder = File(d, ENCODER_FILE).absolutePath,
            decoder = File(d, DECODER_FILE).absolutePath,
            joiner = File(d, JOINER_FILE).absolutePath,
            tokens = File(d, TOKENS_FILE).absolutePath,
        )
        // assetManager must stay null: the model lives in filesDir, not in
        // assets. With a non-null one, sherpa-onnx sends every path through
        // AAssetManager_open — even an absolute one — and exits the process
        // from native code when the asset is not found (no exception to catch).
        // Piper loads its voice the same way, for the same reason.
        val created = runCatching { OfflineRecognizer(null, config) }
            .onFailure { Log.w(TAG, "load failed: ${spec.id}", it) }
            .getOrNull()
        if (created != null) {
            loaded[spec.id] = created
            status = "ready"
        } else {
            status = "load failed"
        }
        created
    }

    /**
     * Transcribes one utterance of 16 kHz mono PCM.
     *
     * Blocking: the model is offline and returns the whole phrase at once, so
     * callers run this on the recognition thread, never on the main one.
     *
     * Serialised on the shared recognizer: a session that was cancelled while a
     * decode was in flight and a newly started session must never drive the same
     * recognizer/ORT session concurrently. The new session keeps capturing while
     * it waits here (its audio is queued), so the lock costs latency, not words.
     */
    fun transcribe(recognizer: OfflineRecognizer, samples: FloatArray): String {
        if (samples.isEmpty()) return ""
        synchronized(recognizer) {
            val stream = recognizer.createStream()
            try {
                stream.acceptWaveform(samples, SAMPLE_RATE_HZ)
                recognizer.decode(stream)
                return recognizer.getResult(stream).text.trim()
            } finally {
                stream.release()
            }
        }
    }

    /** One file: resume from `.part` when the server allows it, verify, then move into place. */
    private fun fetch(file: ModelFile, dest: File, doneBefore: Long, totalBytes: Long): Boolean {
        val part = File(dest.parentFile, "${dest.name}.part")
        var attempt = 0
        while (attempt < MAX_ATTEMPTS) {
            attempt++
            if (cancelRequested) return false
            var resumeFrom = if (part.isFile) part.length() else 0L
            if (resumeFrom > file.sizeBytes) {
                part.delete()
                resumeFrom = 0L
            }
            if (resumeFrom == file.sizeBytes && sha256Of(part) == file.sha256) {
                if (!part.renameTo(dest)) return false
                return true
            }
            try {
                val conn = URL(file.url).openConnection() as HttpURLConnection
                conn.connectTimeout = CONNECT_TIMEOUT_MS
                conn.readTimeout = READ_TIMEOUT_MS
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "Pots/1")
                if (resumeFrom > 0) conn.setRequestProperty("Range", "bytes=$resumeFrom-")
                try {
                    val code = conn.responseCode
                    if (code !in 200..299) {
                        status = "http $code"
                        continue
                    }
                    // A server that ignored Range answers 200 with the whole
                    // file: start the part over rather than appending to it.
                    val resuming = code == HttpURLConnection.HTTP_PARTIAL && resumeFrom > 0
                    if (!resuming) resumeFrom = 0L
                    var got = resumeFrom
                    conn.inputStream.use { ins ->
                        FileOutputStream(part, resuming).use { out ->
                            val buf = ByteArray(BUFFER_BYTES)
                            while (true) {
                                if (cancelRequested) return false
                                val n = ins.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                got += n
                                progress = (((doneBefore + got) * 100) / totalBytes).toInt().coerceIn(0, 100)
                            }
                        }
                    }
                    if (got != file.sizeBytes) {
                        status = "short ${part.length()}/${file.sizeBytes}"
                        part.delete()
                        continue
                    }
                    if (sha256Of(part) != file.sha256) {
                        status = "checksum mismatch: ${file.name}"
                        part.delete()
                        continue
                    }
                    if (!part.renameTo(dest)) return false
                    return true
                } finally {
                    conn.disconnect()
                }
            } catch (t: Throwable) {
                if (cancelRequested) return false
                status = "dl ${t::class.simpleName}: ${t.message}"
                Log.w(TAG, "download attempt $attempt failed for ${file.name}", t)
            }
        }
        return false
    }

    private fun sha256Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { ins ->
            val buf = ByteArray(BUFFER_BYTES)
            while (true) {
                val n = ins.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        val bytes = digest.digest()
        val hex = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            if (v < 0x10) hex.append('0')
            hex.append(v.toString(16))
        }
        return hex.toString()
    }

    private const val CONNECT_TIMEOUT_MS = 20_000
    private const val READ_TIMEOUT_MS = 60_000
    private const val BUFFER_BYTES = 64 * 1024

    /** A dropped connection is retried from the byte it stopped at. */
    private const val MAX_ATTEMPTS = 3
}

/**
 * Sherpa recognizer config from the pure-Kotlin [SherpaSttConfig] spec and the
 * four files on disk. Kept as a plain function so [SherpaSttConfig] defaults are
 * the single source of truth for the A/B-chosen decoding parameters.
 */
internal fun recognizerConfig(
    spec: SherpaSttConfig,
    encoder: String,
    decoder: String,
    joiner: String,
    tokens: String,
): OfflineRecognizerConfig = OfflineRecognizerConfig(
    featConfig = FeatureConfig(
        sampleRate = spec.sampleRateHz,
        featureDim = spec.featureDim,
        dither = spec.dither,
    ),
    modelConfig = OfflineModelConfig(
        transducer = OfflineTransducerModelConfig(
            encoder = encoder,
            decoder = decoder,
            joiner = joiner,
        ),
        tokens = tokens,
        numThreads = spec.numThreads,
        modelType = spec.modelType,
        debug = false,
    ),
    decodingMethod = spec.decodingMethod,
    maxActivePaths = spec.maxActivePaths,
    blankPenalty = spec.blankPenalty,
)
