package com.pusios.pots.voicenotes

import com.pusios.pots.data.AppSettings
import java.io.File

/** Vault на Desktop — обычный каталог из настроек (`KEY_OBSIDIAN_VAULT_URI`). */
fun createObsidianVoiceNoteSink(appSettings: AppSettings): VoiceNoteSink = DesktopObsidianVoiceNoteSink(appSettings)

actual fun createVoiceNoteVaultSink(appSettings: AppSettings): VoiceNoteSink? = createObsidianVoiceNoteSink(appSettings)

private class DesktopObsidianVoiceNoteSink(
    private val appSettings: AppSettings,
) : VoiceNoteSink {

    private fun root(): File? {
        val uri = appSettings.getObsidianVaultUri()
        if (uri.isBlank()) return null
        val dir = File(uri)
        return if (dir.isDirectory) dir else null
    }

    private fun resolve(relative: String): File? {
        val root = root() ?: return null
        val parts = relative.split('/').filter { it.isNotBlank() && it != "." }
        if (parts.any { it == ".." }) return null
        var file = root
        for (part in parts) file = File(file, part)
        val canonicalRoot = root.canonicalFile
        val canonical = file.canonicalFile
        return if (canonical.path.startsWith(canonicalRoot.path + File.separator) ||
            canonical == canonicalRoot
        ) {
            canonical
        } else {
            null
        }
    }

    override suspend fun putMarkdown(path: String, content: String) {
        val file = resolve(path) ?: error("Vault не настроен или путь недопустим: $path")
        file.parentFile?.mkdirs()
        file.writeText(content, Charsets.UTF_8)
    }

    override suspend fun putAudio(fileName: String, bytes: ByteArray) {
        val file = resolve("$VOICE_NOTE_VAULT_FOLDER/$fileName")
            ?: error("Vault не настроен или путь недопустим: $fileName")
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
    }

    override suspend fun delete(path: String) {
        resolve(path)?.delete()
    }
}
