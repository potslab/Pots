package com.pusios.pots.adb

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * File mirror of [PotsAdbLog] under `filesDir/adb/adb-log.txt`.
 *
 * The same directory as the host key and the device registry: the file holds only step lines
 * (endpoints, verdicts, gate outcomes — no secrets, no pairing codes) and is written through one
 * lock and a temp-file rename, so a process death mid-write cannot leave half a line behind.
 */
class FileAdbLogMirror(private val file: File) : AdbLogMirror {
    private val lock = Any()

    /** Best-effort: a failed write (full disk, missing permission) is swallowed, never thrown. */
    override fun write(lines: List<String>) {
        runCatching {
            synchronized(lock) {
                file.parentFile?.mkdirs()
                val payload = lines.takeLast(PotsAdbLog.CAPACITY).joinToString("\n")
                val temp = File(file.parentFile, "${file.name}.tmp")
                temp.writeText(payload)
                runCatching {
                    Files.move(
                        temp.toPath(),
                        file.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE,
                    )
                }.onFailure {
                    file.writeText(payload)
                    temp.delete()
                }
            }
        }
    }

    override fun read(): List<String> = runCatching {
        synchronized(lock) {
            if (!file.isFile) return@synchronized emptyList()
            file.readLines().filter { line -> line.isNotBlank() }.takeLast(PotsAdbLog.CAPACITY)
        }
    }.getOrDefault(emptyList())
}
