package com.pusios.pots.ui.media

import com.pusios.pots.media.MEDIA_PROJECT_SCHEMA_VERSION
import com.pusios.pots.media.MediaProjectStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Plan §6.5 / W7 / criterion 7: projects as files — «Сохранить копию» becomes
 * the active project, duplicate keeps the active one, rename trims and caps
 * the name, deleting the open project starts a fresh canvas, and autosave
 * writes into the file of the project that is actually open.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MediaStudioProjectsViewModelTest {

    private val fixture = MediaStudioVmFixture()

    @BeforeTest
    fun setUp() = fixture.setUp()

    @AfterTest
    fun tearDown() = fixture.tearDown()

    @Test
    fun `each save copy is a new project and becomes the open one`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.importFromGallery("media/imports/pic.png", isVideo = false)

        assertTrue(vm.saveProjectNow())
        val first = vm.activeProjectId.value
        assertNotEquals(ACTIVE, first)
        assertTrue(vm.projects.value.any { it.id == first })
        assertTrue(vm.projectSaved.value)

        vm.acknowledgeProjectSaved()
        assertFalse(vm.projectSaved.value)

        assertTrue(vm.saveProjectNow())
        val second = vm.activeProjectId.value
        assertNotEquals(first, second)
        assertEquals(2, vm.projects.value.size)
        // Both copies carry the canvas.
        assertEquals(setOf(1, 1), vm.projects.value.map { it.elementCount }.toSet())
    }

    @Test
    fun `duplicate keeps the open project and names the copy`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        assertTrue(vm.saveProjectNow())
        val original = vm.activeProjectId.value
        val originalName = vm.projects.value.first { it.id == original }.name

        val copyId = vm.duplicateProject(original)
        assertNotNull(copyId)
        assertNotEquals(original, copyId)
        assertEquals(original, vm.activeProjectId.value, "duplicate must not switch the open project")
        assertEquals("$originalName (копия)", vm.projects.value.first { it.id == copyId }.name)

        val secondCopy = vm.duplicateProject(original)
        assertNotNull(secondCopy)
        assertEquals("$originalName (копия 2)", vm.projects.value.first { it.id == secondCopy }.name)
    }

    @Test
    fun `duplicate of an unknown project is refused`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        assertNull(vm.duplicateProject("no-such-project"))
    }

    @Test
    fun `rename trims the name and refuses blanks and overlong names`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        assertTrue(vm.saveProjectNow())
        val id = vm.activeProjectId.value

        assertTrue(vm.renameProject(id, "  Дом у моря  "))
        assertEquals("Дом у моря", vm.projects.value.first { it.id == id }.name)

        assertFalse(vm.renameProject(id, "   "))
        assertFalse(vm.renameProject(id, "я".repeat(MAX_PROJECT_NAME_LENGTH + 1)))
        assertEquals("Дом у моря", vm.projects.value.first { it.id == id }.name)

        assertTrue(vm.renameProject(id, "я".repeat(MAX_PROJECT_NAME_LENGTH)))
        assertEquals(MAX_PROJECT_NAME_LENGTH, vm.projects.value.first { it.id == id }.name.length)

        assertFalse(vm.renameProject("no-such-project", "Имя"))
    }

    @Test
    fun `deleting the open project clears the canvas and returns to the anonymous snapshot`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.importFromGallery("media/imports/pic.png", isVideo = false)
        assertTrue(vm.saveProjectNow())
        val id = vm.activeProjectId.value

        vm.deleteProject(id)
        runCurrent()

        assertEquals(ACTIVE, vm.activeProjectId.value)
        assertTrue(vm.elements.value.isEmpty())
        assertTrue(vm.projects.value.none { it.id == id })
    }

    @Test
    fun `deleting another project leaves the canvas alone`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.importFromGallery("media/imports/pic.png", isVideo = false)
        assertTrue(vm.saveProjectNow())
        val first = vm.activeProjectId.value
        vm.importFromGallery("media/imports/other.png", isVideo = false)
        assertTrue(vm.saveProjectNow())
        val second = vm.activeProjectId.value

        vm.deleteProject(first)
        runCurrent()

        assertEquals(second, vm.activeProjectId.value)
        assertEquals(2, vm.elements.value.size)
        assertTrue(vm.projects.value.none { it.id == first })
    }

    @Test
    fun `new project overwrites the file of the open named project and starts clean`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.importFromGallery("media/imports/one.png", isVideo = false)
        assertTrue(vm.saveProjectNow())
        val named = vm.activeProjectId.value
        // The project is open; a later edit must be in its file after «+».
        vm.importFromGallery("media/imports/two.png", isVideo = false)

        vm.newProject()
        runCurrent()

        assertEquals(ACTIVE, vm.activeProjectId.value)
        assertTrue(vm.elements.value.isEmpty())
        // No new project appeared: the open one was overwritten, not copied.
        assertEquals(listOf(named), vm.projects.value.map { it.id })
        assertEquals(2, vm.projects.value.single().elementCount)

        vm.openProject(named)
        assertEquals(2, vm.elements.value.size)
    }

    @Test
    fun `new project on the anonymous snapshot saves a named copy first`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.importFromGallery("media/imports/pic.png", isVideo = false)
        assertEquals(ACTIVE, vm.activeProjectId.value)

        vm.newProject()
        runCurrent()

        assertEquals(ACTIVE, vm.activeProjectId.value)
        assertTrue(vm.elements.value.isEmpty())
        assertEquals(1, vm.projects.value.size)
        assertEquals(1, vm.projects.value.single().elementCount)
    }

    @Test
    fun `autosave writes into the open named project`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.importFromGallery("media/imports/one.png", isVideo = false)
        assertTrue(vm.saveProjectNow())
        val named = vm.activeProjectId.value

        vm.importFromGallery("media/imports/two.png", isVideo = false)
        advanceTimeBy(2_500)
        runCurrent()

        // Drift the canvas, then reopen the file: the autosaved edit is there.
        vm.newProject()
        runCurrent()
        assertTrue(vm.elements.value.isEmpty())
        vm.openProject(named)
        assertEquals(2, vm.elements.value.size, "the autosave must land in the open project's file")
    }

    @Test
    fun `project covers point at the first media element`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.importFromGallery("media/imports/cover.png", isVideo = false)
        assertTrue(vm.saveProjectNow())
        val id = vm.activeProjectId.value
        assertEquals("media/imports/cover.png", vm.projectCovers.value[id])
    }

    @Test
    fun `a project without media has no cover`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.setDraft(MediaMode.Image, com.pusios.pots.media.AudioFlow.Tts, "просто текст")
        assertTrue(vm.saveProjectNow())
        val id = vm.activeProjectId.value
        assertNull(vm.projectCovers.value[id])
    }

    @Test
    fun `projects are listed newest first`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        assertTrue(vm.saveProjectNow())
        val first = vm.activeProjectId.value
        Thread.sleep(5)
        assertTrue(vm.saveProjectNow())
        val second = vm.activeProjectId.value

        assertEquals(listOf(second, first), vm.projects.value.map { it.id }.take(2))
    }

    @Test
    fun `importing a newer schema raises the unsupported format error`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        val json = """{"schemaVersion":${MEDIA_PROJECT_SCHEMA_VERSION + 1},"app":"pots-media-studio","name":"x","createdAtMs":1,"updatedAtMs":2}"""
        assertFalse(vm.importProject(json.encodeToByteArray()))
        val error = vm.error.value
        assertNotNull(error)
        assertEquals("Формат не поддерживается", error.title)
    }

    // -- helpers ---------------------------------------------------------------

    private companion object {
        const val ACTIVE = MediaProjectStore.ACTIVE_ID
    }
}
