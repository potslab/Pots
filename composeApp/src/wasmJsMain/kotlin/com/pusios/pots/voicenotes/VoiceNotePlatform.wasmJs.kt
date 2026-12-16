package com.pusios.pots.voicenotes

/** На wasm файлового хранилища заметок пока нет: фабрика обязана существовать для компиляции. */
actual fun createVoiceNoteFiles(): VoiceNoteFiles = throw UnsupportedOperationException(
    "Voice notes are not available on wasm yet.",
)

actual fun createVoiceNoteVaultSink(appSettings: com.pusios.pots.data.AppSettings): VoiceNoteSink? = null

actual fun createVoiceNotePlayer(): VoiceNotePlayer = UnsupportedVoiceNotePlayer

private object UnsupportedVoiceNotePlayer : VoiceNotePlayer {
    override val isSupported: Boolean = false
    override fun load(bytes: ByteArray) = Unit
    override fun play() = Unit
    override fun pause() = Unit
    override fun stop() = Unit
    override fun release() = Unit
}
