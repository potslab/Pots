package com.pusios.pots.tools

import com.pusios.pots.data.AppSettings
import com.pusios.pots.network.tools.ParameterSchema
import com.pusios.pots.network.tools.Tool
import com.pusios.pots.network.tools.ToolInfo
import com.pusios.pots.network.tools.ToolSchema
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.tool_save_to_downloads_description
import pots.composeapp.generated.resources.tool_save_to_downloads_name
import pots.composeapp.generated.resources.tool_save_to_notes_description
import pots.composeapp.generated.resources.tool_save_to_notes_name
import java.io.File
import java.io.RandomAccessFile

/**
 * Desktop half of the 3.24 save tools.
 *
 * Unlike Android there is no sandbox and no MediaStore: `~/Downloads/Pots` is a plain folder the
 * user can open from the file manager, so the writer is just `java.io.File` and the tool needs no
 * permissions or runtime consent.
 */

private const val DOWNLOAD_SUBDIR = "Pots"

internal fun defaultDownloadsDirectory(): File = File(System.getProperty("user.home"), "Downloads/$DOWNLOAD_SUBDIR")

/** Writes into the Downloads folder, uniquifying the name so nothing is ever overwritten. */
internal class DownloadsDirSink(private val directory: File) : DownloadsSink {

    override suspend fun save(bytes: ByteArray, filename: String, mimeType: String): SavedDownload {
        return try {
            if (!directory.isDirectory && !directory.mkdirs()) {
                return SavedDownload(false, filename, 0, error = "Could not create the folder $directory")
            }
            val name = uniqueSaveFileName(filename) { File(directory, it).exists() }
            val target = File(directory, name)
            target.writeBytes(bytes)
            SavedDownload(
                success = true,
                filename = name,
                bytes = bytes.size.toLong(),
                path = target.absolutePath,
            )
        } catch (e: Exception) {
            SavedDownload(false, filename, 0, error = "Could not save to Downloads: ${e.message}")
        }
    }
}

object SaveToDownloadsTool {

    const val ID = "save_to_downloads"

    val toolInfo = ToolInfo(
        id = ID,
        name = "Save to Downloads",
        description = "Save generated text or a local file into ~/Downloads/Pots",
        nameRes = Res.string.tool_save_to_downloads_name,
        descriptionRes = Res.string.tool_save_to_downloads_description,
    )

    fun create(directory: File = defaultDownloadsDirectory()): Tool = object : Tool {

        override val schema = ToolSchema(
            name = ID,
            description = "Save a file the user asked for into ~/Downloads/Pots. For a file you " +
                "wrote yourself (HTML landing page, Markdown, JSON, CSV, code) pass content and " +
                "filename — do not paste the whole file into the chat. Pass path to copy an " +
                "existing file instead. The name is sanitized and never overwrites: a duplicate " +
                "becomes name-1.ext. Generated text is capped at 8 MB.",
            parameters = mapOf(
                "content" to ParameterSchema("string", "Full file content, written as UTF-8", false),
                "filename" to ParameterSchema(
                    "string",
                    "File name with extension, e.g. landing.html. Defaults to pots-<timestamp>.txt",
                    false,
                ),
                "path" to ParameterSchema("string", "Path of an existing file to copy instead of content", false),
            ),
        )

        override suspend fun execute(args: Map<String, Any>): Any {
            val content = args["content"] as? String
            val path = (args["path"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            val requestedName = (args["filename"] as? String)?.takeIf { it.isNotBlank() }

            val bytes = when {
                content != null -> content.encodeToByteArray()

                path != null -> {
                    val source = File(path)
                    if (!source.isFile) return fail("File not found: $path")
                    source.readBytes()
                }

                else -> return fail("content or path is required — pass the generated text in content")
            }
            // Generated text is capped; a copied file is the user's own and keeps its size.
            if (content != null && bytes.size > MAX_SAVED_CONTENT_BYTES) {
                val megabytes = (bytes.size + (1024 * 1024) - 1) / (1024 * 1024)
                return fail("The content is about $megabytes MB; the limit is 8 MB. Trim it or split the file.")
            }

            val baseName = requestedName ?: path
            val name = planSaveFileName(baseName, currentTimestampSeconds()) { File(directory, it).exists() }
            val mime = mimeTypeForFileName(name)
            val saved = DownloadsDirSink(directory).save(bytes, name, mime)
            return buildMap<String, Any?> {
                put("success", saved.success)
                put("filename", saved.filename)
                put("bytes", saved.bytes)
                put("mime_type", mime)
                saved.path?.let { put("path", it) }
                saved.error?.let { put("error", it) }
            }
        }

        private fun fail(error: String): Map<String, Any?> = mapOf("success" to false, "error" to error)
    }
}

/**
 * `save_to_notes` on the desktop: the vault is a plain folder from Settings → Tools, so the write
 * is a `File` write once [planNoteTarget] has vouched for the relative path.
 */
object SaveToNotesTool {

    const val ID = "save_to_notes"

    val toolInfo = ToolInfo(
        id = ID,
        name = "Save to Notes",
        description = "Save a generated note into the configured notes vault",
        nameRes = Res.string.tool_save_to_notes_name,
        descriptionRes = Res.string.tool_save_to_notes_description,
    )

    fun create(appSettings: AppSettings): Tool = object : Tool {

        override val schema = ToolSchema(
            name = ID,
            description = "Save generated text as a note in the user's notes vault (the folder from " +
                "Settings → Tools). Pass filename, content and optionally mode and folder; the .md " +
                "extension is added when the name has none. mode=create (default) refuses to " +
                "clobber an existing note, overwrite replaces it, append adds to it. Without a " +
                "configured vault it returns error_code=notes_not_configured — then use " +
                "save_to_downloads instead. Prefer this over pasting the note into the chat.",
            parameters = mapOf(
                "filename" to ParameterSchema("string", "Note name, e.g. summary (.md is added when missing)", true),
                "content" to ParameterSchema("string", "Full note body (Markdown)", true),
                "mode" to ParameterSchema("string", "create (default), overwrite or append", false),
                "folder" to ParameterSchema("string", "Optional subfolder inside the vault, e.g. Pots/2026", false),
            ),
        )

        override suspend fun execute(args: Map<String, Any>): Any {
            val content = args["content"] as? String ?: return fail("content is required")
            val bytes = content.encodeToByteArray()
            if (bytes.size > MAX_SAVED_CONTENT_BYTES) {
                val megabytes = (bytes.size + (1024 * 1024) - 1) / (1024 * 1024)
                return fail("The note is about $megabytes MB; the limit is 8 MB. Trim it or split the file.")
            }
            val target = planNoteTarget(
                filename = args["filename"] as? String,
                folder = args["folder"] as? String,
                mode = args["mode"] as? String,
            )
            if (target is NoteTarget.Invalid) return fail(target.error)

            val parsed = target as NoteTarget.Valid
            val root = vaultRoot(appSettings) ?: return notesNotConfigured()
            val file = resolveNoteFile(root, parsed.relativePath)
                ?: return fail("Invalid note path: ${parsed.relativePath}")
            if (file.isDirectory) return fail("Not a file: ${parsed.relativePath}")
            if (parsed.mode == NoteWriteMode.CREATE && file.exists()) {
                return mapOf(
                    "success" to false,
                    "error_code" to "note_exists",
                    "error" to "Note ${parsed.relativePath} already exists. Pass mode=overwrite to " +
                        "replace it or mode=append to add to it.",
                )
            }

            return try {
                file.parentFile?.mkdirs()
                if (parsed.mode == NoteWriteMode.APPEND) {
                    val text = noteAppendText(existingEndsWithNewline = endsWithNewline(file), content = content)
                    file.appendText(text, Charsets.UTF_8)
                } else {
                    file.writeText(content, Charsets.UTF_8)
                }
                mapOf(
                    "success" to true,
                    "path" to parsed.relativePath,
                    "absolute_path" to file.absolutePath,
                    "bytes" to file.length(),
                    "mode" to parsed.mode.id,
                )
            } catch (e: Exception) {
                fail("Could not write note: ${e.message}")
            }
        }

        private fun fail(error: String): Map<String, Any?> = mapOf("success" to false, "error" to error)

        private fun notesNotConfigured(): Map<String, Any?> = mapOf(
            "success" to false,
            "error_code" to "notes_not_configured",
            "error" to "No notes vault is configured. Pick a vault folder in Settings → Tools, or save " +
                "the file with save_to_downloads instead.",
        )
    }
}

/** The vault-relative path can only land inside the vault: resolved and checked again here. */
private fun resolveNoteFile(root: File, relativePath: String): File? {
    val canonicalRoot = root.canonicalFile
    val file = File(canonicalRoot, relativePath).canonicalFile
    val inside = file == canonicalRoot || file.path.startsWith(canonicalRoot.path + File.separator)
    return file.takeIf { inside }
}

/** True for an absent or empty file, so an append does not start with a blank line. */
private fun endsWithNewline(file: File): Boolean {
    if (!file.exists() || file.length() == 0L) return true
    return try {
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(raf.length() - 1)
            raf.read() == '\n'.code
        }
    } catch (_: Exception) {
        true
    }
}
