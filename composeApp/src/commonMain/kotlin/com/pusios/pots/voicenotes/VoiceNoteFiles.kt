package com.pusios.pots.voicenotes

/**
 * Файловый слой хранилища диктофонных заметок.
 *
 * Пути относительные, разделитель — `/`, база — каталог приложения
 * ([com.pusios.pots.getAppFilesDirectory]). Реализации обязаны отвергать
 * сегменты `..`: путь собирает вызывающий код, а не пользователь.
 */
interface VoiceNoteFiles {
    /** Атомарная запись: файл появляется целиком или не появляется вовсе. */
    fun atomicWrite(path: String, bytes: ByteArray)

    /** Дописывает байты в конец файла, создавая его при необходимости. */
    fun append(path: String, bytes: ByteArray)

    /**
     * Перезаписывает [bytes] по смещению [offset] (файл создаётся/дополняется
     * при необходимости). Нужен для обновления WAV-заголовка по ходу записи.
     */
    fun writeAt(path: String, offset: Int, bytes: ByteArray)

    /** Читает файл целиком или возвращает null, когда его нет. */
    fun read(path: String): ByteArray?

    fun exists(path: String): Boolean

    /** Удаляет файл; false, когда файла не было. */
    fun delete(path: String): Boolean

    /** Относительные пути файлов напрямую в [dir] (без вложенных каталогов). */
    fun list(dir: String): List<String>
}

/** Создаёт платформенное хранилище файлов заметок. */
expect fun createVoiceNoteFiles(): VoiceNoteFiles
