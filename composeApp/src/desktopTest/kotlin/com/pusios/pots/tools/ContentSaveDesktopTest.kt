package com.pusios.pots.tools

import com.pusios.pots.data.AppSettings
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The desktop half of 3.24: `save_to_downloads` and `save_to_notes` write real files, so the
 * behaviour is proven against a temporary directory rather than mocked away.
 */
class ContentSaveDesktopTest {

    private fun tempDir(prefix: String): File = Files.createTempDirectory(prefix).toFile()

    private suspend fun save(tool: com.pusios.pots.network.tools.Tool, args: Map<String, Any>): Map<*, *> = tool.execute(args) as Map<*, *>

    // --- save_to_downloads -------------------------------------------------

    @Test
    fun `content is written with the requested name and format`() = runTest {
        val dir = tempDir("pots-downloads")
        val tool = SaveToDownloadsTool.create(dir)

        val result = save(tool, mapOf("content" to "<h1>Привет</h1>", "filename" to "landing.html"))

        assertEquals(true, result["success"])
        assertEquals("landing.html", result["filename"])
        assertEquals(File(dir, "landing.html").readText(), "<h1>Привет</h1>")
        assertEquals("<h1>Привет</h1>".toByteArray().size.toLong(), result["bytes"])
        assertEquals(File(dir, "landing.html").absolutePath, result["path"])
    }

    @Test
    fun `the folder is created on demand`() = runTest {
        val dir = File(tempDir("pots-downloads"), "nested/Pots")

        val result = save(SaveToDownloadsTool.create(dir), mapOf("content" to "x", "filename" to "a.md"))

        assertEquals(true, result["success"])
        assertTrue(dir.isDirectory)
        assertEquals("x", File(dir, "a.md").readText())
    }

    @Test
    fun `a second save with the same name gets a suffix instead of overwriting`() = runTest {
        val dir = tempDir("pots-downloads")
        val tool = SaveToDownloadsTool.create(dir)

        save(tool, mapOf("content" to "first", "filename" to "report.html"))
        val second = save(tool, mapOf("content" to "second", "filename" to "report.html"))

        assertEquals("report-1.html", second["filename"])
        assertEquals("first", File(dir, "report.html").readText())
        assertEquals("second", File(dir, "report-1.html").readText())
    }

    @Test
    fun `an unsafe name is replaced with a timestamped one`() = runTest {
        val dir = tempDir("pots-downloads")

        val result = save(SaveToDownloadsTool.create(dir), mapOf("content" to "x", "filename" to "../.."))

        assertEquals(true, result["success"])
        val name = result["filename"].toString()
        assertTrue(name.startsWith("pots-") && name.endsWith(".txt"), "unexpected name $name")
        assertTrue(File(dir, name).exists())
        assertFalse(File(dir.parentFile, name).exists())
    }

    @Test
    fun `content above the limit is refused with a readable error`() = runTest {
        val dir = tempDir("pots-downloads")
        val oversize = "x".repeat(MAX_SAVED_CONTENT_BYTES + 1)

        val result = save(SaveToDownloadsTool.create(dir), mapOf("content" to oversize, "filename" to "big.txt"))

        assertEquals(false, result["success"])
        assertTrue(result["error"].toString().contains("8"))
        assertEquals(emptyList<String>(), dir.list()!!.toList())
    }

    @Test
    fun `a copied file is not limited by the text cap`() = runTest {
        val dir = tempDir("pots-downloads")
        val source = File(tempDir("pots-source"), "big.bin").apply { writeBytes(ByteArray(MAX_SAVED_CONTENT_BYTES + 1)) }

        val result = save(SaveToDownloadsTool.create(dir), mapOf("path" to source.absolutePath))

        assertEquals(true, result["success"])
        assertEquals("big.bin", result["filename"])
        assertEquals((MAX_SAVED_CONTENT_BYTES + 1).toLong(), result["bytes"])
    }

    @Test
    fun `a path argument copies an existing file`() = runTest {
        val dir = tempDir("pots-downloads")
        val source = File(tempDir("pots-source"), "sandbox-report.txt").apply { writeText("sandbox body") }

        val result = save(SaveToDownloadsTool.create(dir), mapOf("path" to source.absolutePath))

        assertEquals(true, result["success"])
        assertEquals("sandbox-report.txt", result["filename"])
        assertEquals("sandbox body", File(dir, "sandbox-report.txt").readText())
    }

    @Test
    fun `neither content nor path is an error`() = runTest {
        val dir = tempDir("pots-downloads")

        val result = save(SaveToDownloadsTool.create(dir), emptyMap<String, Any>())

        assertEquals(false, result["success"])
        assertTrue(result["error"].toString().contains("content"))
    }

    @Test
    fun `a missing path is reported instead of silently succeeding`() = runTest {
        val dir = tempDir("pots-downloads")

        val result = save(SaveToDownloadsTool.create(dir), mapOf("path" to "/nonexistent/pots-file.txt"))

        assertEquals(false, result["success"])
    }

    // --- download through the real sink ------------------------------------

    @Test
    fun `the download tool writes into the downloads folder`() = runTest {
        val dir = tempDir("pots-downloads")
        val engine = MockEngine {
            respond(
                "pdf-bytes",
                HttpStatusCode.OK,
                headersOf(
                    HttpHeaders.ContentType to listOf("application/pdf"),
                    HttpHeaders.ContentDisposition to listOf("attachment; filename=\"invoice.pdf\""),
                ),
            )
        }

        val result = save(
            DownloadFileToDownloadsTool.create(DownloadsDirSink(dir), HttpClient(engine)),
            mapOf("url" to "https://example.com/invoice"),
        )

        assertEquals(true, result["success"])
        assertEquals("invoice.pdf", result["filename"])
        assertEquals("pdf-bytes", File(dir, "invoice.pdf").readText())
        assertEquals(File(dir, "invoice.pdf").absolutePath, result["path"])
    }

    @Test
    fun `repeated tool registration reuses one client instead of leaking threads`() = runTest {
        val dir = tempDir("pots-downloads")
        fun dispatcherThreads() = Thread.getAllStackTraces().keys.count { it.name.startsWith("DefaultDispatcher") }

        // The first registrations construct the one shared client; the rest must reuse it.
        repeat(5) { DownloadFileToDownloadsTool.create(DownloadsDirSink(dir)) }
        val settled = dispatcherThreads()
        repeat(50) { DownloadFileToDownloadsTool.create(DownloadsDirSink(dir)) }

        assertTrue(dispatcherThreads() - settled <= 2, "threads grew from $settled to ${dispatcherThreads()}")
    }

    // --- save_to_notes -----------------------------------------------------

    private fun settingsWithVault(vault: File?): AppSettings = AppSettings(MapSettings()).apply {
        setObsidianVaultUri(vault?.absolutePath.orEmpty())
    }

    @Test
    fun `an unconfigured vault returns notes_not_configured with a downloads hint`() = runTest {
        val tool = SaveToNotesTool.create(settingsWithVault(null))

        val result = save(tool, mapOf("filename" to "note", "content" to "x"))

        assertEquals(false, result["success"])
        assertEquals("notes_not_configured", result["error_code"])
        assertTrue(result["error"].toString().contains("save_to_downloads"))
    }

    @Test
    fun `a note is created with the markdown extension`() = runTest {
        val vault = tempDir("pots-vault")
        val tool = SaveToNotesTool.create(settingsWithVault(vault))

        val result = save(tool, mapOf("filename" to "summary", "content" to "# Итог"))

        assertEquals(true, result["success"])
        assertEquals("summary.md", result["path"])
        assertEquals(File(vault, "summary.md").absolutePath, result["absolute_path"])
        assertEquals("# Итог", File(vault, "summary.md").readText())
    }

    @Test
    fun `create refuses to clobber an existing note`() = runTest {
        val vault = tempDir("pots-vault")
        val tool = SaveToNotesTool.create(settingsWithVault(vault))
        save(tool, mapOf("filename" to "note.md", "content" to "first"))

        val again = save(tool, mapOf("filename" to "note.md", "content" to "second", "mode" to "create"))

        assertEquals(false, again["success"])
        assertEquals("note_exists", again["error_code"])
        assertEquals("first", File(vault, "note.md").readText())
    }

    @Test
    fun `overwrite replaces and append keeps the old body`() = runTest {
        val vault = tempDir("pots-vault")
        val tool = SaveToNotesTool.create(settingsWithVault(vault))
        save(tool, mapOf("filename" to "log.md", "content" to "one"))

        save(tool, mapOf("filename" to "log.md", "content" to "two", "mode" to "overwrite"))
        assertEquals("two", File(vault, "log.md").readText())

        save(tool, mapOf("filename" to "log.md", "content" to "three", "mode" to "append"))
        assertEquals("two\nthree\n", File(vault, "log.md").readText().replace("\r\n", "\n"))
    }

    @Test
    fun `a folder inside the vault is created`() = runTest {
        val vault = tempDir("pots-vault")
        val tool = SaveToNotesTool.create(settingsWithVault(vault))

        val result = save(tool, mapOf("filename" to "note", "content" to "x", "folder" to "Pots/2026"))

        assertEquals(true, result["success"])
        assertEquals("Pots/2026/note.md", result["path"])
        assertTrue(File(vault, "Pots/2026/note.md").isFile)
    }

    @Test
    fun `path traversal out of the vault is refused`() = runTest {
        val vault = tempDir("pots-vault")
        val tool = SaveToNotesTool.create(settingsWithVault(vault))

        val result = save(tool, mapOf("filename" to "../escape.md", "content" to "x"))

        assertEquals(false, result["success"])
        assertFalse(File(vault.parentFile, "escape.md").exists())
        assertEquals(emptyList<String>(), vault.list()!!.toList())
    }
}
