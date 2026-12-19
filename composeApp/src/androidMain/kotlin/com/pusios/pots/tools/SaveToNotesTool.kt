package com.pusios.pots.tools

import android.content.Context
import androidx.documentfile.provider.DocumentFile
import com.pusios.pots.data.AppSettings
import com.pusios.pots.network.tools.ParameterSchema
import com.pusios.pots.network.tools.Tool
import com.pusios.pots.network.tools.ToolInfo
import com.pusios.pots.network.tools.ToolSchema
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.tool_save_to_notes_description
import pots.composeapp.generated.resources.tool_save_to_notes_name
import java.io.InputStream
import java.io.OutputStreamWriter

/**
 * `save_to_notes` on Android.
 *
 * The vault is a SAF tree picked in Settings → Tools (`vaultRoot`), so a missing vault is a normal
 * state rather than a failure to hide: the tool answers `notes_not_configured` and points the model
 * at `save_to_downloads`. Path validation — no `..`, no separators in the file name, `.md` by
 * default — happens in [planNoteTarget] before any document is touched.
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

    fun create(context: Context, appSettings: AppSettings): Tool = object : Tool {

        override val schema = ToolSchema(
            name = ID,
            description = "Save generated text as a note in the user's notes vault (the folder picked in " +
                "Settings → Tools). Pass filename, content and optionally mode and folder; the .md " +
                "extension is added when the name has none. mode=create (default) refuses to clobber " +
                "an existing note, overwrite replaces it, append adds to it. Without a configured " +
                "vault it returns error_code=notes_not_configured — then use save_to_downloads " +
                "instead. Prefer this over pasting the note into the chat.",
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
            val root = vaultRoot(context, appSettings) ?: return notesNotConfigured()

            var current = root
            val segments = parsed.relativePath.split('/').filter { it.isNotBlank() }
            for (part in segments.dropLast(1)) {
                current = current.findFile(part) ?: current.createDirectory(part)
                    ?: return fail("Could not create folder: $part")
            }
            val fileName = segments.last()
            var document = current.findFile(fileName)
            if (document != null && !document.isFile) return fail("Not a file: ${parsed.relativePath}")
            if (document != null && parsed.mode == NoteWriteMode.CREATE) {
                return mapOf(
                    "success" to false,
                    "error_code" to "note_exists",
                    "error" to "Note ${parsed.relativePath} already exists. Pass mode=overwrite to " +
                        "replace it or mode=append to add to it.",
                )
            }
            if (document == null) {
                document = current.createFile(mimeTypeForFileName(fileName), fileName)
                    ?: return fail("Could not create note: $fileName")
            }

            return try {
                val append = parsed.mode == NoteWriteMode.APPEND
                val body = if (append) {
                    noteAppendText(existingEndsWithNewline = endsWithNewline(context, document), content = content)
                } else {
                    content
                }
                context.contentResolver.openOutputStream(document.uri, if (append) "wa" else "w")?.use { output ->
                    OutputStreamWriter(output, Charsets.UTF_8).use { it.write(body) }
                } ?: return fail("Could not open the note for writing.")
                mapOf(
                    "success" to true,
                    "path" to parsed.relativePath,
                    "uri" to document.uri.toString(),
                    "bytes" to document.length(),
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

/**
 * Whether the note already ends with a newline, read by streaming the document so a large note is
 * not loaded twice. An empty or unreadable note counts as "ends with a newline" — an append then
 * starts without a leading blank line.
 */
private fun endsWithNewline(context: Context, document: DocumentFile): Boolean {
    if (document.length() == 0L) return true
    return try {
        context.contentResolver.openInputStream(document.uri)?.use { input -> lastByteIsNewline(input) } ?: true
    } catch (e: Exception) {
        true
    }
}

private fun lastByteIsNewline(input: InputStream): Boolean {
    var last = -1
    val buffer = ByteArray(8 * 1024)
    while (true) {
        val read = input.read(buffer)
        if (read <= 0) break
        last = buffer[read - 1].toInt()
    }
    return last == -1 || last == '\n'.code
}
