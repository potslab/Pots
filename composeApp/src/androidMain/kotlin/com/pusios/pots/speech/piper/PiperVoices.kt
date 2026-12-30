package com.pusios.pots.speech.piper

import android.content.Context
import android.util.Log
import java.io.File

/**
 * The one owner of Piper voices on this device.
 *
 * One voice ships inside the APK (`assets/piper/<id>/`, irina); on first use
 * its files are copied once into the app's files dir, where the sherpa-onnx
 * runtime can load them by path. The other Russian voices are downloaded on
 * an explicit tap from Hugging Face into the same layout and verified against
 * pinned sizes and SHA-256 digests before the `.verified` marker makes them
 * installable.
 *
 * Only one download runs at a time; [installingId]/[progress]/[failedId]
 * describe it for the settings card (no view-model round trip needed). A
 * cancelled install leaves nothing behind; a failed one keeps `.part` files so
 * the retry resumes with an HTTP Range request.
 */
internal object PiperVoices {
    private const val TAG = "PiperVoices"
    private const val ASSET_ROOT = "piper"

    private val lock = Any()

    /** Every Russian voice the app knows, bundled or downloadable. */
    val all: List<PiperVoice> get() = PiperVoiceCatalog.all

    /** The voice a download is running for, or null when idle. */
    @Volatile
    var installingId: String? = null
        private set

    /** Download progress 0–100, or -1 while connecting. */
    @Volatile
    var progress: Int = -1
        private set

    /** The voice whose last download failed, or null. */
    @Volatile
    var failedId: String? = null
        private set

    /** Why [failedId] failed. */
    @Volatile
    var failure: PiperVoiceError? = null
        private set

    private var cancelRequested = false
    private var downloader: PiperVoiceDownloader? = null

    fun find(id: String): PiperVoice? = PiperVoiceCatalog.find(id)

    /** True when this voice ships inside the APK. */
    fun isBundled(ctx: Context, id: String): Boolean = !ctx.assets.list("$ASSET_ROOT/$id").isNullOrEmpty()

    /** The directory a voice lives in once installed. */
    fun dir(ctx: Context, id: String): File = File(ctx.filesDir, "$ASSET_ROOT/$id")

    /**
     * True when the voice can speak right now: a bundled voice with its assets,
     * or a downloaded voice with the `.verified` marker and complete files.
     */
    fun isInstalled(ctx: Context, id: String): Boolean {
        val voice = find(id) ?: return false
        if (voice.bundled) return isBundled(ctx, id)
        return PiperVoiceFiles.isInstalled(voice, dir(ctx, id))
    }

    /** The voice that actually speaks: [selectedId] when installed, else the built-in irina. */
    fun effectiveVoiceId(ctx: Context, selectedId: String): String? = PiperVoiceCatalog.effectiveVoiceId(selectedId) { id -> isInstalled(ctx, id) }

    /**
     * Makes an installed voice's files loadable by sherpa-onnx — metadata
     * appended to the model, `tokens.txt` with single-codepoint symbols only.
     * Bundled voices ship ready files; downloaded ones are repaired in place
     * without re-downloading (see [PiperVoiceFiles.prepareForRuntime]).
     */
    fun prepareForRuntime(ctx: Context, id: String): Boolean {
        val voice = find(id) ?: return false
        if (voice.bundled) return true
        return PiperVoiceFiles.prepareForRuntime(voice, dir(ctx, id))
    }

    /** True when there is room for the download plus the reserve. */
    fun freeSpaceCheck(ctx: Context, voice: PiperVoice): Boolean = PiperVoiceFiles.hasEnoughSpace(ctx.filesDir.usableSpace, voice)

    /**
     * Copies the bundled voice from the APK assets into the files dir
     * (skipping files that are already there) and returns its directory, or
     * null when the voice is not bundled or a file could not be installed.
     *
     * Blocking — run it off the main thread.
     */
    fun installBundled(ctx: Context, id: String): File? {
        if (!isBundled(ctx, id)) return null
        val dest = dir(ctx, id)
        if (!dest.isDirectory && !dest.mkdirs()) return null
        for (name in assetsOf(ctx, id)) {
            val file = File(dest, name)
            if (file.isFile && file.length() > 0) continue
            val part = File(dest, "$name.part")
            try {
                ctx.assets.open("$ASSET_ROOT/$id/$name").use { input ->
                    part.outputStream().use { out -> input.copyTo(out) }
                }
                if (!part.renameTo(file)) {
                    part.delete()
                    return null
                }
            } catch (t: Throwable) {
                Log.w(TAG, "failed to install piper voice file $id/$name", t)
                part.delete()
                return null
            }
        }
        return dest
    }

    /**
     * Downloads and installs [id]. Blocking — run it off the main thread.
     *
     * Refuses bundled voices (they ship in the APK) and refuses to start while
     * another download is in flight. On success the voice is verified and
     * ready to load; on failure the state carries the reason and the partial
     * files stay for a resuming retry.
     */
    fun download(ctx: Context, id: String): Boolean {
        val voice = find(id) ?: return false
        if (voice.bundled || isInstalled(ctx, id)) return false
        synchronized(lock) {
            if (installingId != null) return false
            installingId = id
            progress = -1
            failedId = null
            failure = null
            cancelRequested = false
        }
        val appCtx = ctx.applicationContext
        var outcome = PiperInstallOutcome.Failed
        try {
            if (!freeSpaceCheck(appCtx, voice)) {
                failure = PiperVoiceError.NoSpace
                return false
            }
            val dl = PiperVoiceDownloader()
            synchronized(lock) { downloader = dl }
            outcome = PiperVoiceFiles.installDownloaded(voice, dir(appCtx, id), dl) { value ->
                progress = value
            }
            if (outcome == PiperInstallOutcome.Installed) {
                progress = 100
                Log.i(TAG, "piper voice installed: $id")
                return true
            }
            return false
        } catch (t: Throwable) {
            Log.w(TAG, "piper voice download failed: $id", t)
            outcome = PiperInstallOutcome.Failed
            return false
        } finally {
            synchronized(lock) {
                when (outcome) {
                    PiperInstallOutcome.Installed -> Unit

                    PiperInstallOutcome.Cancelled -> Unit

                    PiperInstallOutcome.Failed -> {
                        failedId = id
                        if (failure == null) {
                            failure = downloader?.lastErrorKind() ?: PiperVoiceError.Network
                        }
                    }
                }
                installingId = null
                downloader = null
            }
        }
    }

    /** Stops the running download; the partial install is removed. */
    fun cancel() {
        synchronized(lock) {
            cancelRequested = true
            downloader?.cancel()
            failedId = null
            failure = null
        }
    }

    /** Clears a remembered download failure for [id]. */
    fun clearError(id: String) {
        synchronized(lock) {
            if (failedId == id) {
                failedId = null
                failure = null
            }
        }
    }

    /**
     * Deletes a downloaded voice, releasing its cached engine first. Bundled
     * voices cannot be deleted; a voice being downloaded must be cancelled
     * first. The caller is responsible for switching the selection away from
     * a deleted voice (see [com.pusios.pots.ui.settings.piperSelectionAfterDelete]).
     */
    fun deleteDownloaded(ctx: Context, id: String): Boolean {
        val voice = find(id) ?: return false
        if (voice.bundled) return false
        synchronized(lock) {
            if (installingId == id) return false
            if (failedId == id) {
                failedId = null
                failure = null
            }
        }
        PiperTts.release(ctx, id)
        PiperVoiceFiles.delete(dir(ctx, id))
        return true
    }

    /** Current download state for the settings card, or null when idle. */
    fun downloadState(): PiperVoiceDownloadState? {
        installingId?.let { return PiperVoiceDownloadState(it, progress) }
        failedId?.let { return PiperVoiceDownloadState(it, -1, failure ?: PiperVoiceError.Network) }
        return null
    }

    private fun assetsOf(ctx: Context, id: String): List<String> = ctx.assets.list("$ASSET_ROOT/$id").orEmpty().toList()
}
