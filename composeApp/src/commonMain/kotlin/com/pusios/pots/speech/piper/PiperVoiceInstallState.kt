package com.pusios.pots.speech.piper

/** Why a Piper voice download did not finish, for the message under the voice. */
enum class PiperVoiceError { Network, NoSpace, Checksum }

/** The voice a download is running for (or failed for). */
data class PiperVoiceDownloadState(
    val voiceId: String,
    /** 0–100, or -1 while connecting. */
    val progress: Int,
    val error: PiperVoiceError? = null,
)
