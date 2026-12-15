package com.pusios.pots.voicenotes

import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** Каталог локального хранилища черновиков внутри файлов приложения. */
const val VOICE_NOTE_DIR = "voice-notes"

/**
 * Базовое имя заметки из timestamp и короткого случайного суффикса:
 * `2026-06-15T14-30-05-123`. Символы `:` и разделители каталогов заменены,
 * чтобы имя было безопасно на любой файловой системе (Android SAF, NTFS).
 */
fun voiceNoteBaseName(epochMs: Long, suffix: String): String {
    val dt = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(TimeZone.currentSystemDefault())
    fun pad(v: Int) = v.toString().padStart(2, '0')
    val stamp = "${dt.year}-${pad(dt.monthNumber)}-${pad(dt.dayOfMonth)}" +
        "T${pad(dt.hour)}-${pad(dt.minute)}-${pad(dt.second)}-${dt.nanosecond / 1_000_000}"
    val clean = suffix.filter { it.isLetterOrDigit() || it == '-' }.take(8)
    return if (clean.isEmpty()) stamp else "$stamp-$clean"
}
