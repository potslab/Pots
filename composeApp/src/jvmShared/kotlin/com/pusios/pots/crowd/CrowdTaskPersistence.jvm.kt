package com.pusios.pots.crowd

import com.pusios.pots.data.AppSettings
import com.pusios.pots.getAppFilesDirectory
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

actual fun createCrowdTaskPersistence(appSettings: AppSettings): CrowdTaskPersistence = JvmCrowdTaskPersistence()

/**
 * File-backed crowd task store (Android + Desktop): one JSON file under the app files
 * directory, replaced atomically through a temp file in the same directory so a killed
 * process never leaves a half-written queue.
 */
class JvmCrowdTaskPersistence(private val baseDir: File = File(getAppFilesDirectory())) : CrowdTaskPersistence {

    private val target: File get() = File(baseDir, RELATIVE_PATH)

    override fun loadRaw(): String? = try {
        target.takeIf { it.isFile }?.readText()
    } catch (_: Exception) {
        null
    }

    override fun saveRaw(raw: String) {
        val file = target
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(raw)
        try {
            Files.move(
                tmp.toPath(),
                file.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private companion object {
        const val RELATIVE_PATH = "crowd/tasks.json"
    }
}
