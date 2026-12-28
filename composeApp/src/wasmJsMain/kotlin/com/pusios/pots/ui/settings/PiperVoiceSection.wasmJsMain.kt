package com.pusios.pots.ui.settings

import com.pusios.pots.speech.piper.PiperVoiceDownloadState

/** Piper voices are Android-only today; other platforms show no voice list. */
actual fun piperVoiceOptions(): List<PiperVoiceOption> = emptyList()

actual fun piperVoiceDownloadState(): PiperVoiceDownloadState? = null

actual fun downloadPiperVoice(voiceId: String) = Unit

actual fun cancelPiperVoiceDownload() = Unit

actual fun deletePiperVoice(voiceId: String) = Unit
