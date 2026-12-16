package com.pusios.pots.voicenotes

/**
 * Воспроизведение записанного WAV заметки.
 *
 * Байты, а не путь: хранилище резолвит файл заметки, плеер о платформе знает
 * сам. Платформы без встроенного плеера честно отвечают [isSupported] = false.
 */
interface VoiceNotePlayer {
    /** False на платформах без встроенного плеера (UI прячет кнопку Play). */
    val isSupported: Boolean

    /** Загружает WAV-байты; предыдущая загрузка отпускается. */
    fun load(bytes: ByteArray)

    fun play()
    fun pause()
    fun stop()

    /** Освобождает ресурсы; экземпляр после вызова не используется. */
    fun release()
}

/** Создаёт платформенный плеер диктофонных заметок. */
expect fun createVoiceNotePlayer(): VoiceNotePlayer
