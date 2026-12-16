package com.pusios.pots.voicenotes

/**
 * Назначение заметки в Obsidian vault: пара «Markdown + WAV» кладётся одной
 * операцией, чтобы заметка не осталась без аудио (и наоборот).
 *
 * Пути относительные vault'у, разделитель `/`. Реализации — платформенные:
 * Android пишет через SAF-дерево, Desktop — обычными файлами (см. KDoc
 * у [VoiceNoteStore]).
 */
interface VoiceNoteSink {
    /** Создаёт или перезаписывает Markdown по относительному пути в vault. */
    suspend fun putMarkdown(path: String, content: String)

    /** Создаёт или перезаписывает WAV; имя файла — только имя, без каталогов. */
    suspend fun putAudio(fileName: String, bytes: ByteArray)

    /** Удаляет файл vault по относительному пути; отсутствие файла — не ошибка. */
    suspend fun delete(path: String)
}

/** Каталог внутри vault, куда падают диктофонные заметки. */
const val VOICE_NOTE_VAULT_FOLDER = "Voice Notes"

/**
 * Платформенный приёмник Obsidian vault по настройкам приложения или null,
 * когда платформа его не поддерживает. Настроен ли vault прямо сейчас,
 * решает [VoiceNoteStore] через `vaultConfigured`.
 */
expect fun createVoiceNoteVaultSink(appSettings: com.pusios.pots.data.AppSettings): VoiceNoteSink?
