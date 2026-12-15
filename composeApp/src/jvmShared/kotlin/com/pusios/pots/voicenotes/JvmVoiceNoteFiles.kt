package com.pusios.pots.voicenotes

import com.pusios.pots.getAppFilesDirectory
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * JVM-реализация файлов заметок (Android + Desktop): атомарная запись через
 * временный файл и переименование в том же каталоге, чтобы читатель никогда
 * не увидел полфайла.
 */
actual fun createVoiceNoteFiles(): VoiceNoteFiles = JvmVoiceNoteFiles()

private class JvmVoiceNoteFiles : VoiceNoteFiles {
    private val base = File(getAppFilesDirectory())

    private fun resolve(path: String): File {
        val parts = path.split('/').filter { it.isNotBlank() && it != "." }
        require(parts.none { it == ".." }) { "Недопустимый путь заметки: $path" }
        var file = base
        for (part in parts) file = File(file, part)
        return file
    }

    override fun atomicWrite(path: String, bytes: ByteArray) {
        val target = resolve(path)
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeBytes(bytes)
        try {
            Files.move(
                tmp.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    override fun append(path: String, bytes: ByteArray) {
        val file = resolve(path)
        file.parentFile?.mkdirs()
        file.appendBytes(bytes)
    }

    override fun writeAt(path: String, offset: Int, bytes: ByteArray) {
        val file = resolve(path)
        file.parentFile?.mkdirs()
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(offset.toLong())
            raf.write(bytes)
        }
    }

    override fun read(path: String): ByteArray? {
        val file = resolve(path)
        return if (file.isFile) file.readBytes() else null
    }

    override fun exists(path: String): Boolean = resolve(path).isFile

    override fun delete(path: String): Boolean {
        val file = resolve(path)
        return if (file.exists()) file.delete() else false
    }

    override fun list(dir: String): List<String> {
        val folder = resolve(dir)
        if (!folder.isDirectory) return emptyList()
        val prefix = dir.trimEnd('/')
        return folder.listFiles()
            ?.filter { it.isFile }
            ?.map { "$prefix/${it.name}" }
            ?.sorted()
            .orEmpty()
    }
}
