package com.pusios.pots.tools

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore

/**
 * MediaStore writer shared by `save_to_downloads` and `download_file_to_downloads`.
 *
 * MediaStore happily accepts the same DISPLAY_NAME twice, so uniqueness is checked against the
 * Download/Pots entries before inserting — otherwise a second save looks successful while the
 * first file is shadowed by a duplicate name. The 8 MB / 25 MB caps and the name sanitization live
 * in commonMain; this class only stores bytes.
 */
internal class MediaStoreDownloadsSink(private val context: Context) : DownloadsSink {

    override suspend fun save(bytes: ByteArray, filename: String, mimeType: String): SavedDownload {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return SavedDownload(
                success = false,
                filename = filename,
                bytes = 0,
                error = "Saving to Downloads requires Android 10 or newer.",
            )
        }
        val name = uniqueSaveFileName(filename) { downloadsEntryExists(context, it) }
        val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/$DOWNLOAD_SUBDIR"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }

        val uri = try {
            context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        } catch (e: Exception) {
            null
        } ?: return SavedDownload(false, name, 0, error = "Could not create the Downloads entry.")

        return try {
            context.contentResolver.openOutputStream(uri)?.use { output ->
                output.write(bytes)
            } ?: error("Could not open the Downloads entry")
            context.contentResolver.update(
                uri,
                ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) },
                null,
                null,
            )
            SavedDownload(
                success = true,
                filename = name,
                bytes = bytes.size.toLong(),
                path = "$relativePath/$name",
                uri = uri.toString(),
            )
        } catch (e: Exception) {
            context.contentResolver.delete(uri, null, null)
            SavedDownload(false, name, 0, error = "Could not save to Downloads: ${e.message}")
        }
    }
}

/** True when Download/Pots already holds an entry named [name]. */
internal fun downloadsEntryExists(context: Context, name: String): Boolean = runCatching {
    context.contentResolver.query(
        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
        arrayOf(MediaStore.Downloads._ID),
        "${MediaStore.Downloads.DISPLAY_NAME} = ? AND ${MediaStore.Downloads.RELATIVE_PATH} LIKE ?",
        arrayOf(name, "%${Environment.DIRECTORY_DOWNLOADS}/$DOWNLOAD_SUBDIR%"),
        null,
    )?.use { it.count > 0 } ?: false
}.getOrDefault(false)
