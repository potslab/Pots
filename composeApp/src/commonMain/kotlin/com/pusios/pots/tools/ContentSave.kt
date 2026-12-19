package com.pusios.pots.tools

import com.pusios.pots.httpClient
import com.pusios.pots.network.tools.ParameterSchema
import com.pusios.pots.network.tools.Tool
import com.pusios.pots.network.tools.ToolInfo
import com.pusios.pots.network.tools.ToolSchema
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.Url
import io.ktor.http.decodeURLPart
import io.ktor.http.isSuccess
import io.ktor.utils.io.readBuffer
import kotlinx.io.readByteArray
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.tool_download_file_description
import pots.composeapp.generated.resources.tool_download_file_name
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/*
 * Shared rules for the 3.24 save tools: file names, mime types, note targets and download URLs.
 *
 * The Android half writes through MediaStore and the desktop half through `java.io.File`, but both
 * must refuse the same names, derive the same extensions and reject the same URLs. Keeping that in
 * commonMain is what makes the platform halves thin shells and lets one test suite cover both.
 */

/** Text the agent writes itself: an HTML landing page, Markdown, JSON, CSV or code. */
internal const val MAX_SAVED_CONTENT_BYTES: Int = 8 * 1024 * 1024

/** A downloaded file is capped higher than generated text — it is bytes the user asked for. */
internal const val MAX_DOWNLOAD_BYTES: Long = 25L * 1024 * 1024

internal const val DEFAULT_SAVE_MIME = "application/octet-stream"

/** Extension → mime type. Also read backwards for naming a download that arrived without a name. */
private val MIME_BY_EXTENSION = mapOf(
    "html" to "text/html",
    "htm" to "text/html",
    "md" to "text/markdown",
    "markdown" to "text/markdown",
    "txt" to "text/plain",
    "json" to "application/json",
    "csv" to "text/csv",
    "svg" to "image/svg+xml",
    "xml" to "application/xml",
    "css" to "text/css",
    "js" to "text/javascript",
    "kt" to "text/x-kotlin",
    "py" to "text/x-python",
    "pdf" to "application/pdf",
    "png" to "image/png",
    "jpg" to "image/jpeg",
    "jpeg" to "image/jpeg",
    "gif" to "image/gif",
    "webp" to "image/webp",
    "zip" to "application/zip",
    "mp3" to "audio/mpeg",
    "mp4" to "video/mp4",
)

private val EXTENSION_BY_MIME = mapOf(
    "text/html" to "html",
    "text/markdown" to "md",
    "text/plain" to "txt",
    "application/json" to "json",
    "text/csv" to "csv",
    "image/svg+xml" to "svg",
    "application/xml" to "xml",
    "text/xml" to "xml",
    "text/css" to "css",
    "text/javascript" to "js",
    "application/javascript" to "js",
    "application/pdf" to "pdf",
    "image/png" to "png",
    "image/jpeg" to "jpg",
    "image/gif" to "gif",
    "image/webp" to "webp",
    "application/zip" to "zip",
    "audio/mpeg" to "mp3",
    "video/mp4" to "mp4",
)

/** Lowercase extension without the dot, or null when the name has no usable one. */
internal fun extensionOf(name: String): String? {
    val raw = name.substringAfterLast('/').substringAfterLast('.', "")
    val ext = raw.lowercase()
    return ext.takeIf { it.isNotEmpty() && it.length <= 8 && it.all { ch -> ch.isLetterOrDigit() } }
}

internal fun mimeTypeForFileName(name: String): String = extensionOf(name)?.let { MIME_BY_EXTENSION[it] } ?: DEFAULT_SAVE_MIME

/** `text/html; charset=utf-8` → `html`; null for anything we have no extension for. */
internal fun extensionForMimeType(contentType: String?): String? {
    val bare = contentType?.substringBefore(';')?.trim()?.lowercase()
    if (bare.isNullOrBlank()) return null
    return EXTENSION_BY_MIME[bare]
}

/**
 * The mime type to store a download under: the file name wins when its extension is known (the
 * name is what the user will see in Files), otherwise the server's content type, otherwise
 * `application/octet-stream`.
 */
internal fun mimeTypeForDownload(fileName: String, contentType: String?): String {
    val fromName = extensionOf(fileName)?.let { MIME_BY_EXTENSION[it] }
    if (fromName != null) return fromName
    val bare = contentType?.substringBefore(';')?.trim()?.lowercase()
    return bare?.takeIf { it.contains('/') && it.length in 3..100 } ?: DEFAULT_SAVE_MIME
}

/**
 * A safe file name, or null when nothing usable survives.
 *
 * Directories are stripped rather than escaped — the agent always writes into one folder, so a
 * name that spells a path is a mistake, and `..` inside a bare name is never traversal anyway.
 * Anything that is not a letter, digit, dot, dash or underscore (control characters, quotes,
 * colons, spaces) becomes an underscore, runs of dots collapse so `..` cannot survive.
 */
internal fun sanitizeSaveFileName(raw: String?): String? {
    if (raw.isNullOrBlank()) return null
    val base = raw.substringAfterLast('/').substringAfterLast('\\')
    val cleaned = buildString(base.length) {
        for (ch in base) {
            append(if (ch.isLetterOrDigit() || ch == '.' || ch == '-' || ch == '_') ch else '_')
        }
    }
    val collapsed = cleaned.replace(MULTI_DOT, ".")
    val trimmed = collapsed.trim('.', '_').trim()
    if (trimmed.isEmpty() || trimmed == "." || trimmed == "..") return null
    return trimmed
}

private val MULTI_DOT = Regex("\\.{2,}")

/** `pots-<timestamp>.<ext>` — what an empty or dangerous name turns into. */
internal fun fallbackSaveFileName(requested: String?, timestampSeconds: Long): String {
    val ext = requested?.let { extensionOf(it) }?.takeIf { it in MIME_BY_EXTENSION } ?: "txt"
    return "pots-$timestampSeconds.$ext"
}

/** `report.html` → `report-1.html` when the plain name is taken. Never returns a taken name. */
internal fun uniqueSaveFileName(name: String, exists: (String) -> Boolean): String {
    if (!exists(name)) return name
    val stem = name.substringBeforeLast('.', name)
    val extension = name.takeIf { it.contains('.') }?.let { ".${it.substringAfterLast('.')}" }.orEmpty()
    var index = 1
    while (true) {
        val candidate = "$stem-$index$extension"
        if (!exists(candidate)) return candidate
        index++
    }
}

/** Sanitize, fall back to a timestamped name and uniquify — the name a save will actually use. */
internal fun planSaveFileName(requested: String?, timestampSeconds: Long, exists: (String) -> Boolean): String {
    val sanitized = sanitizeSaveFileName(requested) ?: fallbackSaveFileName(requested, timestampSeconds)
    return uniqueSaveFileName(sanitized, exists)
}

internal fun currentTimestampSeconds(): Long = Clock.System.now().epochSeconds

// --- notes -------------------------------------------------------------------------------------

internal enum class NoteWriteMode(val id: String) {
    CREATE("create"),
    OVERWRITE("overwrite"),
    APPEND("append"),
}

internal sealed interface NoteTarget {
    /** [relativePath] is already inside the vault and holds no `..` or absolute prefix. */
    data class Valid(val relativePath: String, val mode: NoteWriteMode) : NoteTarget

    data class Invalid(val error: String) : NoteTarget
}

/**
 * Validates `save_to_notes` arguments into a vault-relative path.
 *
 * `filename` must be a bare name (the folder argument is what makes subfolders), `.md` is added
 * when the name has no extension, and every folder segment is sanitized the same way a file name
 * is. Anything that tries to climb out of the vault is refused here, so both platform writers can
 * trust the resulting path.
 */
internal fun planNoteTarget(filename: String?, folder: String?, mode: String?): NoteTarget {
    val requestedMode = when {
        mode.isNullOrBlank() -> NoteWriteMode.CREATE

        else -> NoteWriteMode.entries.firstOrNull { it.id == mode.trim().lowercase() }
            ?: return NoteTarget.Invalid("mode must be create, overwrite or append")
    }
    if (filename.isNullOrBlank()) return NoteTarget.Invalid("filename is required")
    if (filename.contains('/') || filename.contains('\\') || filename.any { it.isISOControl() }) {
        return NoteTarget.Invalid("filename must be a plain file name without path separators")
    }
    if (filename.contains("..")) return NoteTarget.Invalid("filename must not contain ..")
    val name = sanitizeSaveFileName(filename) ?: return NoteTarget.Invalid("unsafe filename: $filename")
    val fileName = if (extensionOf(name) == null) "$name.md" else name

    val segments = mutableListOf<String>()
    for (segment in folder.orEmpty().split('/').filter { it.isNotBlank() }) {
        if (segment == "." || segment == "..") return NoteTarget.Invalid("folder must not contain . or ..")
        val safe = sanitizeSaveFileName(segment) ?: return NoteTarget.Invalid("unsafe folder: $segment")
        segments += safe
    }
    return NoteTarget.Valid((segments + fileName).joinToString("/"), requestedMode)
}

/**
 * Text an append adds: one newline between the old body and the new block, one at the end. Called
 * with whether the existing note already ends with a newline (or is empty/absent).
 */
internal fun noteAppendText(existingEndsWithNewline: Boolean, content: String): String {
    val prefix = if (existingEndsWithNewline) "" else "\n"
    val suffix = if (content.endsWith("\n")) "" else "\n"
    return prefix + content + suffix
}

// --- downloads ---------------------------------------------------------------------------------

/**
 * Why [raw] may not be downloaded, or null when it may.
 *
 * Same host rules as `fetch_url`: an http(s) requirement, plus loopback/LAN addresses refused so
 * the agent cannot be talked into downloading from the device's own services.
 */
internal fun downloadUrlError(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return "url is required"
    val url = runCatching { Url(trimmed) }.getOrNull() ?: return "invalid URL"
    val scheme = url.protocol.name.lowercase()
    if (scheme != "http" && scheme != "https") return "only http and https URLs can be downloaded"
    if (isBlockedFetchHost(url.host)) return "blocked host: ${url.host}"
    return null
}

/**
 * Name from `Content-Disposition`, preferring the RFC 5987 `filename*=UTF-8''…` form so non-ASCII
 * names survive. Clients disagree wildly here, hence two regexes and a percent-decode that falls
 * back to the raw value.
 */
internal fun fileNameFromContentDisposition(header: String?): String? {
    if (header.isNullOrBlank()) return null
    val extended = Regex("(?i)filename\\*\\s*=\\s*([^;]+)").find(header)?.groupValues?.get(1)?.trim()?.trim('"')
    if (!extended.isNullOrBlank()) {
        val encoded = if (extended.contains("''")) extended.substringAfter("''") else extended.substringAfter('=', extended)
        val decoded = runCatching { encoded.decodeURLPart() }.getOrDefault(encoded)
        val name = decoded.substringAfterLast('/').substringAfterLast('\\').trim()
        if (name.isNotEmpty()) return name
    }
    val plain = Regex("(?i)filename\\s*=\\s*(\"[^\"]*\"|[^;]+)").find(header)?.groupValues?.get(1)?.trim()?.trim('"')
    val name = plain?.substringAfterLast('/')?.substringAfterLast('\\')?.trim()
    return name?.takeIf { it.isNotEmpty() }
}

/** Last path segment of [url], percent-decoded; null for a site root or a bare host. */
internal fun fileNameFromUrl(url: String): String? {
    val parsed = runCatching { Url(url) }.getOrNull() ?: return null
    val segment = parsed.segments.lastOrNull()?.takeIf { it.isNotBlank() } ?: return null
    val decoded = runCatching { segment.decodeURLPart() }.getOrDefault(segment)
    return decoded.trim().takeIf { it.isNotEmpty() }
}

/**
 * The name a download is stored under: `Content-Disposition`, then the URL's last segment, then
 * a timestamped fallback — sanitized, with an extension derived from the content type when the
 * name carries none.
 */
internal fun downloadFileName(contentDisposition: String?, url: String, contentType: String?, timestampSeconds: Long): String {
    val raw = fileNameFromContentDisposition(contentDisposition) ?: fileNameFromUrl(url)
    val sanitized = sanitizeSaveFileName(raw) ?: fallbackSaveFileName(raw, timestampSeconds)
    return ensureDownloadExtension(sanitized, contentType)
}

/** Adds the extension the content type implies when the name carries none. */
internal fun ensureDownloadExtension(name: String, contentType: String?): String {
    if (extensionOf(name) != null) return name
    val ext = extensionForMimeType(contentType) ?: return name
    return "$name.$ext"
}

// --- the sink both platforms implement ---------------------------------------------------------

/** One stored file: what the platform writer reports back to the tool. */
data class SavedDownload(
    val success: Boolean,
    val filename: String,
    val bytes: Long,
    val path: String? = null,
    val uri: String? = null,
    val error: String? = null,
)

/**
 * Where `save_to_downloads` and `download_file_to_downloads` put bytes: MediaStore on Android,
 * a folder on the desktop. Uniqueness and the 8 MB/25 MB caps stay in the tool, not here.
 */
interface DownloadsSink {
    suspend fun save(bytes: ByteArray, filename: String, mimeType: String): SavedDownload
}

/** Anything that looks like a link, so a failure message can be stored without the signed query. */
private val URL_IN_MESSAGE = Regex("""https?://[^\s\],)]+""")

/** Query parameters that are credentials by another name; the value never survives. */
private val SECRET_IN_MESSAGE = Regex("""(?i)([?&](?:token|sig|signature|key|auth|expires|access_token)=)[^&\s\],)]*""")

/**
 * Turns a download failure into text safe to hand back as a tool result.
 *
 * Results are written to the chat transcript and to the SQLite history, while Ktor's timeout
 * exception repeats the full request URL (`Request timeout has expired [url=https://…?token=…]`).
 * So the URL, not the message, is what gets dropped.
 */
internal fun describeDownloadFailure(error: Throwable): String {
    if (error is HttpRequestTimeoutException) return "the request timed out after 30 s"
    val message = error.message
        ?.replace(URL_IN_MESSAGE, "<url>")
        ?.replace(SECRET_IN_MESSAGE, "$1<redacted>")
        ?.trim()
        .orEmpty()
    if (message.isEmpty()) return "network error (${error::class.simpleName ?: "unknown"})"
    return message
}

/**
 * Downloads an http(s) URL into the platform Downloads folder.
 *
 * Deliberately no logging of the URL: download links routinely carry signed tokens in the query
 * string and tool results end up in the conversation.
 */
object DownloadFileToDownloadsTool {

    const val ID = "download_file_to_downloads"

    private const val MAX_REDIRECTS = 5

    /**
     * One client for the process. `create()` runs inside `getAvailableTools()` on every chat turn
     * (twice per request) and nothing ever closes the tools, so a client per call would leak a
     * dispatcher and a connection pool each time.
     */
    private val sharedClient: HttpClient by lazy { newClient() }

    val toolInfo = ToolInfo(
        id = ID,
        name = "Download File",
        description = "Download a file from an http(s) URL into the device Downloads folder",
        nameRes = Res.string.tool_download_file_name,
        descriptionRes = Res.string.tool_download_file_description,
    )

    fun create(sink: DownloadsSink, client: HttpClient = sharedClient): Tool = object : Tool {

        // A 25 MB file on a slow link outlives the default 30s tool timeout.
        override val timeout = 120.seconds

        override val schema = ToolSchema(
            name = ID,
            description = "Download a file from an http(s) URL straight into Download/Pots (desktop: " +
                "~/Downloads/Pots). Use this instead of fetch_url whenever the user wants the file " +
                "itself — the body never enters the chat. The name comes from Content-Disposition or " +
                "the URL, duplicates get -1, and anything over 25 MB is refused.",
            parameters = mapOf(
                "url" to ParameterSchema("string", "Absolute http or https URL of the file", true),
                "filename" to ParameterSchema(
                    "string",
                    "Optional file name to save as (the extension is kept from the URL or content type)",
                    false,
                ),
            ),
        )

        override suspend fun execute(args: Map<String, Any>): Any {
            val rawUrl = (args["url"] as? String) ?: return fail("url is required")
            downloadUrlError(rawUrl)?.let { return fail(it) }

            var url = runCatching { Url(rawUrl.trim()) }.getOrNull() ?: return fail("invalid URL")
            return try {
                var response = send(client, url)
                var hops = 0
                while (response.status.value in 300..399) {
                    val location = response.headers[HttpHeaders.Location] ?: break
                    if (++hops > MAX_REDIRECTS) return fail("too many redirects")
                    url = runCatching { resolveRedirect(url, location) }.getOrNull()
                        ?: return fail("invalid redirect")
                    downloadUrlError(url.toString())?.let { return fail("redirect $it") }
                    response = send(client, url)
                }
                if (!response.status.isSuccess()) {
                    return fail("download failed: HTTP ${response.status.value}")
                }

                val bytes = response.bodyAsChannel().readBuffer(MAX_DOWNLOAD_BYTES + 1).readByteArray()
                if (bytes.size > MAX_DOWNLOAD_BYTES) {
                    return fail("The file is larger than 25 MB (${bytes.size / (1024 * 1024)} MB). Download it in the browser instead.")
                }

                val contentType = response.headers[HttpHeaders.ContentType]
                val requested = sanitizeSaveFileName(args["filename"] as? String)
                val name = if (requested != null) {
                    ensureDownloadExtension(requested, contentType)
                } else {
                    downloadFileName(
                        contentDisposition = response.headers[HttpHeaders.ContentDisposition],
                        url = url.toString(),
                        contentType = contentType,
                        timestampSeconds = currentTimestampSeconds(),
                    )
                }
                val mime = mimeTypeForDownload(name, contentType)
                val saved = sink.save(bytes, name, mime)
                buildMap<String, Any?> {
                    put("success", saved.success)
                    put("filename", saved.filename)
                    put("bytes", saved.bytes)
                    put("mime_type", mime)
                    saved.path?.let { put("path", it) }
                    saved.uri?.let { put("uri", it) }
                    saved.error?.let { put("error", it) }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                fail("download failed: ${describeDownloadFailure(e)}")
            }
        }

        private suspend fun send(client: HttpClient, url: Url): HttpResponse = client.request(url) {
            method = HttpMethod.Get
            header(HttpHeaders.UserAgent, "Mozilla/5.0 (compatible; Pots/1.0)")
        }
    }

    private fun fail(error: String): Map<String, Any?> = mapOf("success" to false, "error" to error)

    private fun newClient(): HttpClient = httpClient {
        // Redirects are followed by hand so every hop's host is checked before connecting.
        followRedirects = false
        install(HttpTimeout) {
            requestTimeoutMillis = 30_000
            connectTimeoutMillis = 15_000
            socketTimeoutMillis = 30_000
        }
    }
}
