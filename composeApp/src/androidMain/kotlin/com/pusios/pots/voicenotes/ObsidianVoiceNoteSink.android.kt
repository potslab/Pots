package com.pusios.pots.voicenotes

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.pusios.pots.data.AppSettings

/**
 * Vault на Android — SAF-дерево из настроек (`KEY_OBSIDIAN_VAULT_URI`),
 * тот же источник, что у инструментов Obsidian. Пишет пару Markdown+WAV
 * в подкаталог [VOICE_NOTE_VAULT_FOLDER].
 */
fun createObsidianVoiceNoteSink(context: Context, appSettings: AppSettings): VoiceNoteSink = AndroidObsidianVoiceNoteSink(context, appSettings)

actual fun createVoiceNoteVaultSink(appSettings: AppSettings): VoiceNoteSink? = runCatching {
    val context: Context = org.koin.java.KoinJavaComponent.get(Context::class.java)
    createObsidianVoiceNoteSink(context, appSettings)
}.getOrNull()

private class AndroidObsidianVoiceNoteSink(
    private val context: Context,
    private val appSettings: AppSettings,
) : VoiceNoteSink {

    private fun root(): DocumentFile? {
        val uri = appSettings.getObsidianVaultUri()
        if (uri.isBlank()) return null
        return runCatching { DocumentFile.fromTreeUri(context, Uri.parse(uri)) }.getOrNull()
    }

    private fun folder(): DocumentFile? {
        val root = root() ?: return null
        return root.findFile(VOICE_NOTE_VAULT_FOLDER) ?: root.createDirectory(VOICE_NOTE_VAULT_FOLDER)
    }

    private fun putFile(dir: DocumentFile, name: String, mime: String, bytes: ByteArray) {
        val existing = dir.findFile(name)
        val doc = existing?.takeIf { it.isFile }
            ?: dir.createFile(mime, name)
            ?: error("Не удалось создать файл в vault: $name")
        context.contentResolver.openOutputStream(doc.uri, "w")?.use { it.write(bytes) }
            ?: error("Не удалось открыть файл в vault: $name")
    }

    override suspend fun putMarkdown(path: String, content: String) {
        val dir = folder() ?: error("Obsidian vault не настроен.")
        val name = path.substringAfterLast('/')
        putFile(dir, name, "text/markdown", content.encodeToByteArray())
    }

    override suspend fun putAudio(fileName: String, bytes: ByteArray) {
        val dir = folder() ?: error("Obsidian vault не настроен.")
        putFile(dir, fileName, "audio/wav", bytes)
    }

    override suspend fun delete(path: String) {
        val dir = folder() ?: return
        val name = path.substringAfterLast('/')
        dir.findFile(name)?.delete()
    }
}
