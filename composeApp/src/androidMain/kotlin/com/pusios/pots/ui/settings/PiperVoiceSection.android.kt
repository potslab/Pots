package com.pusios.pots.ui.settings

import android.content.Context
import com.pusios.pots.speech.piper.PiperVoiceDownloadState
import com.pusios.pots.speech.piper.PiperVoices
import org.koin.java.KoinJavaComponent.inject
import kotlin.concurrent.thread

private fun piperContextOrNull(): Context? = try {
    val context: Context by inject(Context::class.java)
    context
} catch (_: Exception) {
    null
}

actual fun piperVoiceOptions(): List<PiperVoiceOption> {
    val ctx = piperContextOrNull()
    return PiperVoices.all.map { voice ->
        PiperVoiceOption(
            id = voice.id,
            nameRu = voice.nameRu,
            nameEn = voice.nameEn,
            sizeMb = voice.approxSizeMb,
            bundled = voice.bundled,
            installed = voice.bundled || (ctx != null && PiperVoices.isInstalled(ctx, voice.id)),
        )
    }
}

actual fun piperVoiceDownloadState(): PiperVoiceDownloadState? = PiperVoices.downloadState()

/**
 * The download runs on its own thread: 63 MB of network must never block a
 * frame, and the card polls [piperVoiceDownloadState] for progress.
 */
actual fun downloadPiperVoice(voiceId: String) {
    val ctx = piperContextOrNull() ?: return
    thread(name = "piper-voice-download", isDaemon = true) {
        PiperVoices.download(ctx, voiceId)
    }
}

actual fun cancelPiperVoiceDownload() = PiperVoices.cancel()

actual fun deletePiperVoice(voiceId: String) {
    val ctx = piperContextOrNull() ?: return
    PiperVoices.deleteDownloaded(ctx, voiceId)
}
