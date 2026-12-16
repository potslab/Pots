package com.pusios.pots.voicenotes

/**
 * Распознавание голосовой команды «стоп запись» / «стоп заметка» в конце
 * транскрипта.
 *
 * Команда работает только как суффикс: фраза «стоп запись» в середине текста —
 * часть заметки, а не указание закончить. Суффикс отрезается из текста,
 * чтобы он не попадал в сохранённую заметку. Пунктуация после команды
 * (`стоп запись!`, `стоп заметка.`) допустима.
 */
data class StopSuffix(val stopped: Boolean, val text: String)

private val STOP_SUFFIXES = listOf("стоп заметка", "стоп запись", "stop recording", "stop note")

fun detectStopSuffix(raw: String): StopSuffix {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return StopSuffix(stopped = false, text = raw)
    val lower = trimmed.lowercase()
    for (suffix in STOP_SUFFIXES) {
        if (lower == suffix || lower == "$suffix." || lower == "$suffix!" || lower == "$suffix?") {
            return StopSuffix(stopped = true, text = "")
        }
        if (lower.endsWith(" $suffix") ||
            lower.endsWith(" $suffix.") ||
            lower.endsWith(" $suffix!") ||
            lower.endsWith(" $suffix?")
        ) {
            // Суффикс кончается в конце строки (возможно, с одним знаком
            // пунктуации): режем по его началу и триммим остаток.
            val start = lower.lastIndexOf(suffix)
            val text = trimmed.substring(0, start).trim()
            return StopSuffix(stopped = true, text = text)
        }
    }
    return StopSuffix(stopped = false, text = trimmed)
}
