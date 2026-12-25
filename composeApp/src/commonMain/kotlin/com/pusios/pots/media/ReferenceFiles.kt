package com.pusios.pots.media

// Reference files picked from the gallery keep their real extension: the
// provider derives the inline data-URI MIME and the Files API filename from the
// name. Saving a JPEG/WebP as `.png` sent `data:image/png;base64,…` around
// JPEG bytes and uploaded a misnamed file.

/** Files API upload cap documented in `/docs/files` (95 MiB); larger → 413. */
const val MAX_UPLOAD_FILE_BYTES = 99_614_720

/** Extensions the reference picker accepts; everything else falls back. */
private val REFERENCE_FILE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "mp4", "mov")

/**
 * Extension to store a picked reference under: the source extension when it is
 * one of the accepted ones, otherwise `mp4` for video and `png` for a picture.
 */
fun referenceFileExtension(fileName: String, isVideo: Boolean): String {
    val ext = fileName.substringAfterLast('.', missingDelimiterValue = "").lowercase()
    if (ext in REFERENCE_FILE_EXTENSIONS) return ext
    return if (isVideo) "mp4" else "png"
}

/** MIME type of an app-storage file by extension; octet-stream when unknown. */
internal fun mediaMimeForPath(path: String): String = when {
    path.endsWith(".png", ignoreCase = true) -> "image/png"
    path.endsWith(".jpg", ignoreCase = true) || path.endsWith(".jpeg", ignoreCase = true) -> "image/jpeg"
    path.endsWith(".webp", ignoreCase = true) -> "image/webp"
    path.endsWith(".gif", ignoreCase = true) -> "image/gif"
    path.endsWith(".mp4", ignoreCase = true) -> "video/mp4"
    path.endsWith(".mov", ignoreCase = true) -> "video/quicktime"
    else -> "application/octet-stream"
}

/** File extension for a [mediaMimeForPath] result (used for the upload filename). */
internal fun fileExtensionForMime(mime: String): String = when (mime.lowercase()) {
    "image/png" -> "png"
    "image/jpeg" -> "jpg"
    "image/webp" -> "webp"
    "image/gif" -> "gif"
    "video/mp4" -> "mp4"
    "video/quicktime" -> "mov"
    else -> "bin"
}
