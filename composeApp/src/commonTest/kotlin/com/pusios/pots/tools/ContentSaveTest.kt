package com.pusios.pots.tools

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pure naming and validation rules behind `save_to_downloads`, `save_to_notes` and
 * `download_file_to_downloads`.
 *
 * They live in commonMain exactly so both platforms share one set of rules and the Android half
 * needs no instrumented test: the MediaStore plumbing is a thin shell over these functions.
 */
class ContentSaveTest {

    // --- file names -------------------------------------------------------

    @Test
    fun `a plain name is kept as is`() {
        assertEquals("landing.html", sanitizeSaveFileName("landing.html"))
        assertEquals("Моя_заметка.md", sanitizeSaveFileName("Моя_заметка.md"))
    }

    @Test
    fun `directories are stripped so the name can never escape the folder`() {
        assertEquals("passwd", sanitizeSaveFileName("../../etc/passwd"))
        assertEquals("report.pdf", sanitizeSaveFileName("C:\\Users\\al\\report.pdf"))
        assertEquals("a.html", sanitizeSaveFileName("/tmp/a.html"))
    }

    @Test
    fun `control and reserved characters become underscores`() {
        assertEquals("re_port_.html", sanitizeSaveFileName("re\u0000port\n.html"))
        assertEquals("a_b.csv", sanitizeSaveFileName("a:b.csv"))
        assertEquals("my_report.pdf", sanitizeSaveFileName("my report.pdf"))
    }

    @Test
    fun `parent references collapse instead of surviving`() {
        assertEquals("html", sanitizeSaveFileName("..html"))
        assertNull(sanitizeSaveFileName(".."))
        assertNull(sanitizeSaveFileName("."))
    }

    @Test
    fun `empty and blank names have no usable file name`() {
        assertNull(sanitizeSaveFileName(null))
        assertNull(sanitizeSaveFileName("   "))
        assertNull(sanitizeSaveFileName("trailing/"))
    }

    @Test
    fun `a taken name gets a numeric suffix instead of overwriting`() {
        val taken = mutableSetOf("report.html", "report-1.html")
        assertEquals("report-2.html", uniqueSaveFileName("report.html") { it in taken })
        assertEquals("notes-1", uniqueSaveFileName("notes") { it == "notes" })
        assertEquals("fresh.md", uniqueSaveFileName("fresh.md") { false })
    }

    @Test
    fun `empty or unsafe names fall back to a timestamped name`() {
        assertEquals("pots-1700000000.txt", fallbackSaveFileName(null, 1_700_000_000))
        assertEquals("pots-42.txt", fallbackSaveFileName("evil/", 42))
        assertEquals("pots-42.html", fallbackSaveFileName("..html", 42))
        assertEquals("pots-7.txt", fallbackSaveFileName("no/way/", 7))
    }

    @Test
    fun `planning a file name sanitizes falls back and uniquifies in one step`() {
        assertEquals("pots-42.txt", planSaveFileName(null, 42) { false })
        assertEquals("report-1.html", planSaveFileName("report.html", 42) { it == "report.html" })
        assertEquals("landing.html", planSaveFileName("../../landing.html", 42) { false })
    }

    // --- mime types -------------------------------------------------------

    @Test
    fun `mime type comes from the extension`() {
        assertEquals("text/html", mimeTypeForFileName("index.html"))
        assertEquals("text/html", mimeTypeForFileName("INDEX.HTM"))
        assertEquals("text/markdown", mimeTypeForFileName("note.md"))
        assertEquals("application/json", mimeTypeForFileName("data.json"))
        assertEquals("text/csv", mimeTypeForFileName("rows.csv"))
        assertEquals("image/svg+xml", mimeTypeForFileName("logo.svg"))
        assertEquals("application/xml", mimeTypeForFileName("feed.xml"))
        assertEquals("text/css", mimeTypeForFileName("theme.css"))
        assertEquals("text/javascript", mimeTypeForFileName("app.js"))
        assertEquals("text/x-kotlin", mimeTypeForFileName("Main.kt"))
        assertEquals("text/x-python", mimeTypeForFileName("script.py"))
    }

    @Test
    fun `unknown extensions fall back to octet-stream`() {
        assertEquals("application/octet-stream", mimeTypeForFileName("blob.xyz"))
        assertEquals("application/octet-stream", mimeTypeForFileName("noextension"))
    }

    @Test
    fun `extension can be derived from a content type`() {
        assertEquals("html", extensionForMimeType("text/html; charset=utf-8"))
        assertEquals("pdf", extensionForMimeType("application/pdf"))
        assertEquals("md", extensionForMimeType("text/markdown"))
        assertNull(extensionForMimeType("application/octet-stream"))
        assertNull(extensionForMimeType(null))
    }

    @Test
    fun `a download prefers the extension over a generic content type`() {
        assertEquals("application/pdf", mimeTypeForDownload("report.pdf", "application/octet-stream"))
        assertEquals("text/csv", mimeTypeForDownload("data", "text/csv"))
        assertEquals("application/octet-stream", mimeTypeForDownload("data", null))
    }

    // --- notes ------------------------------------------------------------

    @Test
    fun `a note name defaults to markdown and keeps a given extension`() {
        assertEquals(
            NoteTarget.Valid("note.md", NoteWriteMode.CREATE),
            planNoteTarget("note", null, null),
        )
        assertEquals(
            NoteTarget.Valid("note.md", NoteWriteMode.APPEND),
            planNoteTarget("note.md", null, "append"),
        )
        assertEquals(
            NoteTarget.Valid("table.csv", NoteWriteMode.OVERWRITE),
            planNoteTarget("table.csv", null, "overwrite"),
        )
    }

    @Test
    fun `a folder becomes a relative path`() {
        assertEquals(
            NoteTarget.Valid("Inbox/Sub/note.md", NoteWriteMode.CREATE),
            planNoteTarget("note", "Inbox/Sub", "create"),
        )
        assertEquals(
            NoteTarget.Valid("note.md", NoteWriteMode.CREATE),
            planNoteTarget("note", "/", null),
        )
    }

    @Test
    fun `path traversal is refused on both halves`() {
        assertTrue(planNoteTarget("../evil.md", null, null) is NoteTarget.Invalid)
        assertTrue(planNoteTarget("a/b.md", null, null) is NoteTarget.Invalid)
        assertTrue(planNoteTarget("note.md", "../out", null) is NoteTarget.Invalid)
        assertTrue(planNoteTarget("note.md", "Inbox/../..", null) is NoteTarget.Invalid)
        assertTrue(planNoteTarget(null, null, null) is NoteTarget.Invalid)
        assertTrue(planNoteTarget("note.md", null, "bogus") is NoteTarget.Invalid)
    }

    @Test
    fun `folder segments are sanitized like file names`() {
        assertEquals(
            NoteTarget.Valid("My_Notes/note.md", NoteWriteMode.CREATE),
            planNoteTarget("note", "My Notes", null),
        )
    }

    // --- download urls ----------------------------------------------------

    @Test
    fun `only http and https urls are downloadable`() {
        assertNull(downloadUrlError("https://example.com/file.zip"))
        assertNull(downloadUrlError("http://example.com/file.zip"))
        assertNotNull(downloadUrlError("ftp://example.com/file.zip"))
        assertNotNull(downloadUrlError("file:///etc/passwd"))
        assertNotNull(downloadUrlError(""))
        assertNotNull(downloadUrlError("not a url"))
        assertNotNull(downloadUrlError("http://127.0.0.1/secret"))
        assertNotNull(downloadUrlError("http://192.168.1.10/secret"))
    }

    @Test
    fun `the download name comes from content disposition then the url`() {
        assertEquals("My Report.pdf", fileNameFromContentDisposition("attachment; filename=\"My Report.pdf\""))
        assertEquals("report.pdf", fileNameFromContentDisposition("attachment; filename=report.pdf"))
        assertEquals("отчёт.pdf", fileNameFromContentDisposition("attachment; filename*=UTF-8''%D0%BE%D1%82%D1%87%D1%91%D1%82.pdf"))
        assertNull(fileNameFromContentDisposition(null))
        assertNull(fileNameFromContentDisposition("inline"))

        assertEquals("report final.pdf", fileNameFromUrl("https://example.com/files/report%20final.pdf?token=abc"))
        assertEquals("archive.tar.gz", fileNameFromUrl("https://example.com/a/archive.tar.gz"))
        assertNull(fileNameFromUrl("https://example.com/"))
        assertNull(fileNameFromUrl("https://example.com"))
    }

    @Test
    fun `a given download name keeps its extension or gains one from the content type`() {
        assertEquals("report.pdf", ensureDownloadExtension("report", "application/pdf"))
        assertEquals("report.html", ensureDownloadExtension("report.html", "application/pdf"))
        assertEquals("archive", ensureDownloadExtension("archive", null))
    }

    @Test
    fun `a download name is sanitized and given an extension from the content type`() {
        assertEquals(
            "b.html",
            downloadFileName(null, "https://example.com/a/b.html", "text/html", 42),
        )
        assertEquals(
            "report.pdf",
            downloadFileName("attachment; filename=\"report\"", "https://example.com/x", "application/pdf", 42),
        )
        assertEquals(
            "pots-42.txt",
            downloadFileName(null, "https://example.com/", null, 42),
        )
        assertEquals(
            "evil.txt",
            downloadFileName("attachment; filename=\"../../evil.txt\"", "https://example.com/x", "text/plain", 42),
        )
    }

    // --- the tool over a mocked transport ---------------------------------

    @Test
    fun `the download tool writes the body under the content disposition name`() = runTest {
        val sink = RecordingSink()
        val client = mockClient(
            status = HttpStatusCode.OK,
            body = "hello",
            headers = headersOf(
                HttpHeaders.ContentDisposition to listOf("attachment; filename=\"report.txt\""),
                HttpHeaders.ContentType to listOf("text/plain"),
            ),
        )
        val tool = DownloadFileToDownloadsTool.create(sink, client)

        val result = tool.execute(mapOf("url" to "https://example.com/download")) as Map<*, *>

        assertEquals(true, result["success"])
        assertEquals("report.txt", result["filename"])
        assertEquals(5L, result["bytes"])
        assertEquals("hello", sink.contentOf("report.txt"))
        assertEquals("text/plain", sink.mimeOf("report.txt"))
    }

    @Test
    fun `a refused url never reaches the network`() = runTest {
        var requests = 0
        val engine = MockEngine {
            requests++
            respond("x", HttpStatusCode.OK)
        }
        val tool = DownloadFileToDownloadsTool.create(RecordingSink(), HttpClient(engine))

        val result = tool.execute(mapOf("url" to "file:///etc/passwd")) as Map<*, *>

        assertEquals(false, result["success"])
        assertEquals(0, requests)
    }

    @Test
    fun `a body over the size cap is refused before anything is written`() = runTest {
        val sink = RecordingSink()
        val oversize = ByteArray((MAX_DOWNLOAD_BYTES + 1).toInt())
        val engine = MockEngine {
            respond(ByteReadChannel(oversize), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/octet-stream"))
        }
        val tool = DownloadFileToDownloadsTool.create(sink, HttpClient(engine))

        val result = tool.execute(mapOf("url" to "https://example.com/big.bin")) as Map<*, *>

        assertEquals(false, result["success"])
        assertTrue(result["error"].toString().contains("25"))
        assertEquals(emptyList(), sink.saved)
    }

    @Test
    fun `a failing status is reported as an error`() = runTest {
        val sink = RecordingSink()
        val client = mockClient(HttpStatusCode.NotFound, "missing", headersOf(HttpHeaders.ContentType, "text/plain"))
        val tool = DownloadFileToDownloadsTool.create(sink, client)

        val result = tool.execute(mapOf("url" to "https://example.com/gone.zip")) as Map<*, *>

        assertEquals(false, result["success"])
        assertEquals(emptyList(), sink.saved)
    }

    // --- failure text never carries the signed url ------------------------

    private val signedUrl = "https://cdn.example.com/file.zip?token=SEKRET123&sig=abc"

    @Test
    fun `a timeout keeps the signed url out of the tool result`() = runTest {
        // Ktor's own exception repeats the request url in its message: see HttpTimeout.kt.
        val engine = MockEngine { throw HttpRequestTimeoutException(signedUrl, 30_000) }
        val tool = DownloadFileToDownloadsTool.create(RecordingSink(), HttpClient(engine))

        val result = tool.execute(mapOf("url" to signedUrl)) as Map<*, *>

        val error = result["error"].toString()
        assertEquals(false, result["success"])
        assertFalse(error.contains("SEKRET123"), error)
        assertFalse(error.contains("cdn.example.com"), error)
        assertTrue(error.contains("timed out"), error)
    }

    @Test
    fun `any other failure drops the url from its message but keeps the diagnosis`() = runTest {
        val engine = MockEngine {
            throw IllegalStateException("Request timeout has expired [url=$signedUrl, request_timeout=30000 ms]")
        }
        val tool = DownloadFileToDownloadsTool.create(RecordingSink(), HttpClient(engine))

        val result = tool.execute(mapOf("url" to signedUrl)) as Map<*, *>

        val error = result["error"].toString()
        assertFalse(error.contains("SEKRET123"), error)
        assertFalse(error.contains("https://"), error)
        assertTrue(error.contains("request_timeout=30000"), error)
    }

    @Test
    fun `bare query credentials are redacted even without a url`() {
        val text = describeDownloadFailure(RuntimeException("connection reset while reading ?token=SEKRET123&sig=abc"))

        assertFalse(text.contains("SEKRET123"), text)
        assertFalse(text.contains("sig=abc"), text)
        assertTrue(text.contains("connection reset"), text)
    }

    @Test
    fun `a message-less failure still names the error class`() {
        assertEquals("network error (IllegalStateException)", describeDownloadFailure(IllegalStateException()))
    }

    private fun mockClient(status: HttpStatusCode, body: String, headers: io.ktor.http.Headers): HttpClient = HttpClient(
        MockEngine { respond(body, status, headers) },
    )

    private class RecordingSink : DownloadsSink {
        val saved = mutableListOf<Triple<String, String, String>>()

        override suspend fun save(bytes: ByteArray, filename: String, mimeType: String): SavedDownload {
            saved += Triple(filename, mimeType, bytes.decodeToString())
            return SavedDownload(success = true, filename = filename, bytes = bytes.size.toLong(), path = "/tmp/$filename")
        }

        fun contentOf(name: String): String? = saved.firstOrNull { it.first == name }?.third

        fun mimeOf(name: String): String? = saved.firstOrNull { it.first == name }?.second
    }
}
