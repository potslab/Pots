package com.pusios.pots.speech.piper

import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Result of one install attempt; [Cancelled] cleans up, [Failed] keeps `.part` to resume later. */
enum class PiperInstallOutcome { Installed, Cancelled, Failed }

/** Why a [PiperVoiceDownloader.fetch] ended without a verified file. */
enum class PiperDownloadFailure { Network, Checksum }

/**
 * Resumable HTTPS downloader for one Piper voice file.
 *
 * The same shape as [com.pusios.pots.speech.sherpa.SherpaSttModels]' file
 * fetch: a partial file lives under `<name>.part`, a dropped connection is
 * retried with an HTTP `Range` request from the byte it stopped at, and a
 * server that ignores Range (answers 200 with the whole body) restarts the
 * part instead of appending. Size, Content-Length and SHA-256 are checked
 * before the part is renamed into place.
 */
class PiperVoiceDownloader(
    private val connectTimeoutMs: Int = 20_000,
    private val readTimeoutMs: Int = 60_000,
    private val maxAttempts: Int = 3,
    private val bufferBytes: Int = 64 * 1024,
) {
    @Volatile
    var cancelRequested: Boolean = false
        private set

    /** Last failure, for diagnostics. */
    @Volatile
    var lastError: String? = null
        private set

    /** Class of the last failure: a checksum mismatch is not a network problem. */
    @Volatile
    var lastFailure: PiperDownloadFailure? = null
        private set

    /** The settings-card error matching [lastFailure], or null when nothing failed. */
    fun lastErrorKind(): PiperVoiceError? = when (lastFailure) {
        PiperDownloadFailure.Checksum -> PiperVoiceError.Checksum
        PiperDownloadFailure.Network -> PiperVoiceError.Network
        null -> null
    }

    fun cancel() {
        cancelRequested = true
    }

    /**
     * Downloads [url] into [dest], resuming from `<dest>.part` when present.
     * Blocking — run it on an IO thread. Returns true only when the file at
     * [dest] has exactly [sizeBytes] and hashes to [sha256].
     */
    fun fetch(
        url: String,
        dest: File,
        sizeBytes: Long,
        sha256: String,
        baseDone: Long,
        totalBytes: Long,
        onProgress: (Int) -> Unit,
    ): Boolean {
        val parent = dest.parentFile ?: return false
        if (!parent.isDirectory && !parent.mkdirs()) return false
        val part = File(parent, "${dest.name}.part")
        lastFailure = null
        var attempt = 0
        while (attempt < maxAttempts) {
            attempt++
            if (cancelRequested) return false
            var resumeFrom = if (part.isFile) part.length() else 0L
            if (resumeFrom > sizeBytes) {
                part.delete()
                resumeFrom = 0L
            }
            if (resumeFrom == sizeBytes) {
                if (sha256File(part) == sha256 && replaceFile(part, dest)) {
                    lastFailure = null
                    return true
                }
                part.delete()
                resumeFrom = 0L
            }
            try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = connectTimeoutMs
                conn.readTimeout = readTimeoutMs
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "Pots/1")
                if (resumeFrom > 0) conn.setRequestProperty("Range", "bytes=$resumeFrom-")
                try {
                    val code = conn.responseCode
                    if (code !in 200..299) {
                        lastError = "http $code"
                        lastFailure = PiperDownloadFailure.Network
                        continue
                    }
                    val resuming = code == HttpURLConnection.HTTP_PARTIAL && resumeFrom > 0
                    if (resuming) {
                        // A 206 for a different total is not our file: start over.
                        val rangeTotal = conn.getHeaderField("Content-Range")
                            .orEmpty()
                            .substringAfterLast('/', "")
                            .toLongOrNull()
                        if (rangeTotal != sizeBytes) {
                            part.delete()
                            resumeFrom = 0L
                            continue
                        }
                    } else if (resumeFrom > 0) {
                        // Server ignored Range and answered 200 with the whole body.
                        resumeFrom = 0L
                    }
                    if (code == HttpURLConnection.HTTP_OK) {
                        val length = conn.contentLengthLong
                        if (length >= 0 && length != sizeBytes) {
                            lastError = "content-length $length != $sizeBytes"
                            lastFailure = PiperDownloadFailure.Network
                            continue
                        }
                    }
                    var got = if (resuming) resumeFrom else 0L
                    conn.inputStream.use { ins ->
                        FileOutputStream(part, resuming).use { out ->
                            val buf = ByteArray(bufferBytes)
                            while (true) {
                                if (cancelRequested) return false
                                val n = ins.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                got += n
                                onProgress((((baseDone + got) * 100L) / totalBytes).toInt().coerceIn(0, 100))
                            }
                        }
                    }
                    if (got != sizeBytes) {
                        // Closed early without an exception: keep the part and resume.
                        lastError = "short $got/$sizeBytes"
                        lastFailure = PiperDownloadFailure.Network
                        continue
                    }
                    if (sha256File(part) != sha256) {
                        lastError = "checksum mismatch: ${dest.name}"
                        lastFailure = PiperDownloadFailure.Checksum
                        part.delete()
                        continue
                    }
                    if (!replaceFile(part, dest)) {
                        lastError = "rename failed: ${dest.name}"
                        lastFailure = PiperDownloadFailure.Network
                        return false
                    }
                    lastFailure = null
                    return true
                } finally {
                    conn.disconnect()
                }
            } catch (t: Throwable) {
                if (cancelRequested) return false
                lastError = "dl ${t::class.simpleName}: ${t.message}"
                lastFailure = PiperDownloadFailure.Network
            }
        }
        return false
    }
}

/**
 * On-disk layout and atomic installation of downloaded Piper voices.
 *
 * Everything here works on a plain [File] directory so it is shared by
 * Android (`filesDir/piper/<id>`) and the desktop tests. A voice is installed
 * only when the `.verified` marker — written last, after both SHA-256 digests
 * matched — sits next to the model, its json and the generated `tokens.txt`;
 * a failure or cancellation can never leave a half-installed voice that the
 * runtime would pick up.
 */
object PiperVoiceFiles {
    const val MARKER_FILE = ".verified"
    const val TOKENS_FILE = "tokens.txt"

    /** Free space beyond the download itself, covering temp files and filesystem slack. */
    const val FREE_SPACE_RESERVE_BYTES: Long = 8L * 1024 * 1024

    fun onnxFile(dir: File, id: String): File = File(dir, "$id.onnx")

    fun onnxJsonFile(dir: File, id: String): File = File(dir, "$id.onnx.json")

    fun tokensFile(dir: File): File = File(dir, TOKENS_FILE)

    fun markerFile(dir: File): File = File(dir, MARKER_FILE)

    /** sha256sum-style listing of the two verified downloads. */
    fun markerText(voice: PiperVoice): String = "${voice.onnxSha256}  ${voice.id}.onnx\n" +
        "${voice.onnxJsonSha256}  ${voice.id}.onnx.json\n"

    fun hasEnoughSpace(freeBytes: Long, voice: PiperVoice): Boolean = freeBytes >= voice.totalBytes + FREE_SPACE_RESERVE_BYTES

    /**
     * True when the downloaded voice is complete on disk: the marker names the
     * pinned digests, and the model, json and generated tokens are present at
     * their pinned sizes. Cheap enough to poll from the settings card; the
     * digests themselves were checked when the marker was written.
     */
    fun isInstalled(voice: PiperVoice, dir: File): Boolean {
        val marker = markerFile(dir)
        if (!marker.isFile) return false
        val markerText = runCatching { marker.readText() }.getOrNull() ?: return false
        if (markerText.trimEnd() != markerText(voice).trimEnd()) return false
        val onnx = onnxFile(dir, voice.id)
        if (!onnx.isFile || onnx.length() != voice.sizeBytes) return false
        val json = onnxJsonFile(dir, voice.id)
        if (!json.isFile || json.length() != voice.jsonSizeBytes) return false
        val tokens = tokensFile(dir)
        return tokens.isFile && tokens.length() > 0
    }

    /**
     * Downloads both files, verifies size and SHA-256, derives `tokens.txt`
     * from the downloaded json and writes the marker last. Blocking — run it
     * off the main thread. A cancelled install removes its directory; a failed
     * one keeps `.part` files so the retry resumes.
     */
    fun installDownloaded(
        voice: PiperVoice,
        dir: File,
        downloader: PiperVoiceDownloader,
        onProgress: (Int) -> Unit,
    ): PiperInstallOutcome {
        if (!dir.isDirectory && !dir.mkdirs()) return PiperInstallOutcome.Failed
        markerFile(dir).delete()
        val total = voice.totalBytes
        val onnx = onnxFile(dir, voice.id)
        if (onnx.isFile && onnx.length() == voice.sizeBytes && sha256Of(onnx) == voice.onnxSha256) {
            onProgress(((voice.sizeBytes * 100L) / total).toInt().coerceIn(0, 100))
        } else {
            onnx.delete()
            val ok = downloader.fetch(
                url = voice.onnxUrl,
                dest = onnx,
                sizeBytes = voice.sizeBytes,
                sha256 = voice.onnxSha256,
                baseDone = 0L,
                totalBytes = total,
                onProgress = onProgress,
            )
            if (!ok) return failureOutcome(dir, downloader)
        }
        val json = onnxJsonFile(dir, voice.id)
        if (json.isFile && json.length() == voice.jsonSizeBytes && sha256Of(json) == voice.onnxJsonSha256) {
            onProgress((((voice.sizeBytes + voice.jsonSizeBytes) * 100L) / total).toInt().coerceIn(0, 100))
        } else {
            json.delete()
            val ok = downloader.fetch(
                url = voice.onnxJsonUrl,
                dest = json,
                sizeBytes = voice.jsonSizeBytes,
                sha256 = voice.onnxJsonSha256,
                baseDone = voice.sizeBytes,
                totalBytes = total,
                onProgress = onProgress,
            )
            if (!ok) return failureOutcome(dir, downloader)
        }
        val jsonText = runCatching { json.readText() }.getOrNull() ?: return cleanupFailed(dir)
        val tokensText = PiperVoiceCatalog.tokensFromPhonemeIdMap(jsonText) ?: return cleanupFailed(dir)
        val tokensPart = File(dir, "$TOKENS_FILE.part")
        if (runCatching { tokensPart.writeText(tokensText) }.isFailure) return cleanupFailed(dir)
        if (!replaceFile(tokensPart, tokensFile(dir))) return cleanupFailed(dir)
        val markerPart = File(dir, "$MARKER_FILE.part")
        if (runCatching { markerPart.writeText(markerText(voice)) }.isFailure) return cleanupFailed(dir)
        if (!replaceFile(markerPart, markerFile(dir))) return cleanupFailed(dir)
        onProgress(100)
        return PiperInstallOutcome.Installed
    }

    /** Removes a downloaded voice from disk. */
    fun delete(dir: File) {
        if (dir.exists()) dir.deleteRecursively()
    }

    fun sha256Of(file: File): String = sha256File(file)

    private fun failureOutcome(dir: File, downloader: PiperVoiceDownloader): PiperInstallOutcome {
        if (!downloader.cancelRequested) return PiperInstallOutcome.Failed
        dir.deleteRecursively()
        return PiperInstallOutcome.Cancelled
    }

    private fun cleanupFailed(dir: File): PiperInstallOutcome {
        dir.deleteRecursively()
        return PiperInstallOutcome.Failed
    }
}

private fun sha256File(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { ins ->
        val buf = ByteArray(64 * 1024)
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

private fun replaceFile(from: File, to: File): Boolean {
    if (to.exists() && !to.delete()) return false
    if (from.renameTo(to)) return true
    from.delete()
    return false
}
