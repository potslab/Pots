package com.pusios.pots.ui.media

import com.pusios.pots.media.MediaHistoryEntry
import com.pusios.pots.media.MediaHistoryStatus
import com.pusios.pots.media.decodeMediaProject
import com.pusios.pots.writeAppStorageBytes
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Plan §6.4 / W12 / criterion 13: the file operations of the studio through
 * the `fileSaver` seam of the view model. A write that happens bumps
 * `fileOpDone` exactly once; a write the studio refuses reports a §8 error
 * and never also shows «Файл сохранён»; the busy flag is only on while the
 * device write runs.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MediaProjectFileOpsUiTest {

    private val fixture = MediaStudioVmFixture()

    @BeforeTest
    fun setUp() = fixture.setUp()

    @AfterTest
    fun tearDown() = fixture.tearDown()

    /** The save reads the file on `Dispatchers.Default`: wait for it, then drain the test dispatcher. */
    private fun kotlinx.coroutines.test.TestScope.awaitSaved(expected: Int = 1) {
        val deadline = System.currentTimeMillis() + 3_000
        while (fixture.savedFiles.size < expected && System.currentTimeMillis() < deadline) {
            runCurrent()
            Thread.sleep(5)
        }
        runCurrent()
    }

    @Test
    fun `exporting the active project writes a potsproj file`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.importFromGallery("media/imports/pic.png", isVideo = false)

        vm.exportActiveProjectToDevice()
        runCurrent()

        val saved = fixture.savedFiles.single()
        assertEquals("potsproj", saved.extension)
        assertTrue(saved.name.isNotBlank())
        assertEquals(1, decodeMediaProject(saved.bytes.decodeToString()).elements.size)
        assertEquals(1, vm.fileOpDone.value)
        assertFalse(vm.isFileOpRunning.value)
        assertEquals(null, vm.fileOpError.value)
    }

    @Test
    fun `the busy flag is on only while the device write runs`() = runTest(fixture.testDispatcher) {
        fixture.beforeSave = { delay(1_000) }
        val vm = fixture.newViewModel()
        runCurrent()

        vm.exportActiveProjectToDevice()
        runCurrent()
        assertTrue(vm.isFileOpRunning.value, "the write is still running")
        assertEquals(0, vm.fileOpDone.value)

        advanceTimeBy(1_001)
        runCurrent()
        assertFalse(vm.isFileOpRunning.value)
        assertEquals(1, vm.fileOpDone.value)
        assertEquals(1, fixture.savedFiles.size)
    }

    @Test
    fun `a refused device write reports the error and does not claim success`() = runTest(fixture.testDispatcher) {
        fixture.fileSaverFails = true
        val vm = fixture.newViewModel()
        runCurrent()

        vm.exportActiveProjectToDevice()
        runCurrent()

        val error = vm.fileOpError.value
        assertNotNull(error)
        assertTrue(error.title.isNotBlank())
        assertEquals(0, vm.fileOpDone.value, "no «Файл сохранён» next to the error")
        assertTrue(fixture.savedFiles.isEmpty())
        assertFalse(vm.isFileOpRunning.value)
    }

    @Test
    fun `exporting a saved project writes that project`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.importFromGallery("media/imports/pic.png", isVideo = false)
        assertTrue(vm.saveProjectNow())
        val id = vm.activeProjectId.value

        vm.exportProjectToDevice(id)
        runCurrent()

        val saved = fixture.savedFiles.single()
        assertEquals("potsproj", saved.extension)
        assertEquals(1, decodeMediaProject(saved.bytes.decodeToString()).elements.size)
        assertEquals(1, vm.fileOpDone.value)
    }

    @Test
    fun `exporting an unknown project reports a storage error without a success bump`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()

        vm.exportProjectToDevice("no-such-project")
        runCurrent()

        val error = vm.fileOpError.value
        assertNotNull(error)
        assertEquals("Не удалось сохранить файл", error.title)
        assertEquals(0, vm.fileOpDone.value)
        assertTrue(fixture.savedFiles.isEmpty())
    }

    @Test
    fun `saving a journal result without a downloaded file reports and does not claim success`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        fixture.history.upsert(
            MediaHistoryEntry(
                localId = "local-missing",
                createdAtMs = 1,
                isVideo = false,
                model = "gpt-image-2",
                prompt = "кот",
                status = MediaHistoryStatus.Success,
                jobId = "job-x",
                resultUrl = "https://example.invalid/result.png",
            ),
        )
        runCurrent()

        vm.saveToGallery("local-missing")
        runCurrent()

        val error = vm.fileOpError.value
        assertNotNull(error)
        assertEquals("Файл ещё не скачан", error.title)
        assertEquals(0, vm.fileOpDone.value)
        assertTrue(fixture.savedFiles.isEmpty())
    }

    @Test
    fun `saving a journal result with a local file writes it through the seam`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        val path = "media/jobs/job-y/0.png"
        assertTrue(writeAppStorageBytes(path, byteArrayOf(1, 2, 3, 4)))
        fixture.history.upsert(
            MediaHistoryEntry(
                localId = "local-ok-12345678",
                createdAtMs = 1,
                isVideo = false,
                model = "gpt-image-2",
                prompt = "кот",
                status = MediaHistoryStatus.Success,
                jobId = "job-y",
                localPath = path,
            ),
        )
        runCurrent()

        vm.saveToGallery("local-ok-12345678")
        awaitSaved()

        val saved = fixture.savedFiles.single()
        assertEquals("png", saved.extension)
        assertTrue(saved.name.startsWith("pots-"), "name: ${saved.name}")
        assertEquals(4, saved.bytes.size)
        assertEquals(1, vm.fileOpDone.value)
    }

    @Test
    fun `synchronous project store calls never touch the file-op flags`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.importFromGallery("media/imports/pic.png", isVideo = false)

        assertTrue(vm.saveProjectNow())
        val id = vm.activeProjectId.value
        assertTrue(vm.renameProject(id, "Дом"))

        assertFalse(vm.isFileOpRunning.value)
        assertEquals(0, vm.fileOpDone.value)
        assertTrue(fixture.savedFiles.isEmpty(), "the store writes its own file, not through the seam")
    }

    @Test
    fun `clearing the file error lets the next operation report cleanly`() = runTest(fixture.testDispatcher) {
        fixture.fileSaverFails = true
        val vm = fixture.newViewModel()
        runCurrent()
        vm.exportActiveProjectToDevice()
        runCurrent()
        assertNotNull(vm.fileOpError.value)

        vm.clearFileOpError()
        assertEquals(null, vm.fileOpError.value)

        fixture.fileSaverFails = false
        vm.exportActiveProjectToDevice()
        runCurrent()
        assertEquals(1, vm.fileOpDone.value)
        assertEquals(null, vm.fileOpError.value)
    }
}
