package com.pusios.pots.ui.media

import androidx.compose.ui.geometry.Offset
import com.pusios.pots.media.MediaJobState
import com.pusios.pots.media.MediaJobStatus
import com.pusios.pots.media.MediaKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Plan §6.3 / W2 / criterion 2: undo and redo of the canvas driven through the
 * view model — one record per gesture transaction, one per stroke, one per
 * eraser gesture, deletion restorable with its index and selection, and
 * switching projects starts a clean history.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MediaStudioUndoViewModelTest {

    private val fixture = MediaStudioVmFixture()

    @BeforeTest
    fun setUp() = fixture.setUp()

    @AfterTest
    fun tearDown() = fixture.tearDown()

    private fun MediaStudioViewModel.addImage(path: String = "media/imports/pic.png") = importFromGallery(path, isVideo = false)

    @Test
    fun `one drag gesture is one undo record`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.addImage()
        vm.beginTransform(vm.elements.value.single().id)
        vm.move(vm.elements.value.single().id, 10f, 0f)
        vm.move(vm.elements.value.single().id, 10f, 0f)
        vm.move(vm.elements.value.single().id, 10f, 0f)
        vm.endTransform()

        val moved = vm.elements.value.single().transform
        assertEquals(30f, moved.x, 0.001f)

        assertTrue(vm.undo())
        val restored = vm.elements.value.single().transform
        assertEquals(0f, restored.x, 0.001f)
        // The add is the record under it: a second undo clears the canvas.
        assertTrue(vm.undo())
        assertTrue(vm.elements.value.isEmpty())
        assertFalse(vm.canUndo.value)
    }

    @Test
    fun `scale and rotate of the same gesture share the move record`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.addImage()
        val id = vm.elements.value.single().id
        vm.beginTransform(id)
        vm.move(id, 25f, 5f)
        vm.scale(id, 1.5f)
        vm.rotate(id, 30f)
        vm.endTransform()

        assertTrue(vm.undo())
        val restored = vm.elements.value.single().transform
        assertEquals(0f, restored.x, 0.001f)
        assertEquals(0f, restored.y, 0.001f)
        assertEquals(1f, restored.scale, 0.001f)
        assertEquals(0f, restored.rotation, 0.001f)
    }

    @Test
    fun `separate gestures are separate records`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.addImage()
        val id = vm.elements.value.single().id
        vm.beginTransform(id)
        vm.move(id, 10f, 0f)
        vm.endTransform()
        vm.beginTransform(id)
        vm.move(id, 10f, 0f)
        vm.endTransform()

        assertTrue(vm.undo())
        assertEquals(10f, vm.elements.value.single().transform.x, 0.001f)
        assertTrue(vm.undo())
        assertEquals(0f, vm.elements.value.single().transform.x, 0.001f)
    }

    @Test
    fun `a stroke is one record`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.beginDrawSession()
        vm.addStroke(listOf(Offset(1f, 1f), Offset(30f, 30f)), colorArgb = 0xFF000000.toInt(), widthPx = 6f)
        assertEquals(1, vm.elements.value.size)
        assertTrue(vm.undo())
        assertTrue(vm.elements.value.isEmpty())
    }

    @Test
    fun `an eraser gesture is one record for everything it removes`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.beginDrawSession()
        vm.addStroke(listOf(Offset(10f, 10f), Offset(10f, 60f)), colorArgb = 0xFF000000.toInt(), widthPx = 20f)
        vm.addStroke(listOf(Offset(200f, 10f), Offset(200f, 60f)), colorArgb = 0xFF000000.toInt(), widthPx = 20f)
        assertEquals(2, vm.elements.value.size)

        vm.beginErase()
        vm.eraseStrokesAt(Offset(10f, 30f))
        vm.eraseStrokesAt(Offset(200f, 30f))
        vm.endErase()
        assertTrue(vm.elements.value.isEmpty())

        assertTrue(vm.undo())
        assertEquals(2, vm.elements.value.size)
    }

    @Test
    fun `undo of a deletion restores the layer at its index and its selection`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.addImage("media/imports/first.png")
        vm.addImage("media/imports/second.png")
        val second = vm.elements.value[1].id
        vm.select(second)

        vm.applyAction(second, CanvasAction.Delete)
        assertEquals(1, vm.elements.value.size)
        assertEquals(second, vm.lastDeleted.value?.layerId)

        assertTrue(vm.undo())
        assertEquals(listOf("media/imports/first.png", "media/imports/second.png"), vm.elements.value.map { (it as ImageLayer).localPath })
        assertEquals(second, vm.selectedId.value)
        assertNull(vm.lastDeleted.value)
    }

    @Test
    fun `redo repeats the undone action`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.addImage()
        val id = vm.elements.value.single().id
        vm.beginTransform(id)
        vm.move(id, 40f, 0f)
        vm.endTransform()

        assertTrue(vm.undo())
        assertEquals(0f, vm.elements.value.single().transform.x, 0.001f)
        assertTrue(vm.canRedo.value)
        assertTrue(vm.redo())
        assertEquals(40f, vm.elements.value.single().transform.x, 0.001f)
        assertFalse(vm.canRedo.value)
    }

    @Test
    fun `a result landed on the canvas is one record`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.addElement(
            MediaJobState(
                jobId = "job-1",
                status = MediaJobStatus.Success,
                kind = MediaKind.Image,
                resultUrls = listOf("https://example.invalid/result.png"),
            ),
        )
        assertEquals(1, vm.elements.value.size)
        assertTrue(vm.canUndo.value)
        assertTrue(vm.undo())
        assertTrue(vm.elements.value.isEmpty())
    }

    @Test
    fun `a refused generation creates no record`() = runTest(fixture.testDispatcher) {
        // No API key: the request is refused before it leaves the device.
        val vm = fixture.newViewModel(apiKey = "")
        runCurrent()
        vm.generateImage("кот", emptyMap())
        runCurrent()
        assertNotNull(vm.error.value)
        assertFalse(vm.canUndo.value)
        assertTrue(fixture.submitted.isEmpty())
    }

    @Test
    fun `undoLastDeletion is a no-op once another action happened`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.addImage("media/imports/first.png")
        vm.addImage("media/imports/second.png")
        val first = vm.elements.value[0].id
        vm.applyAction(first, CanvasAction.Delete)
        val token = vm.lastDeleted.value!!.token

        // Something else happened after the deletion: the token is stale.
        val survivor = vm.elements.value.single().id
        val before = vm.elements.value.single().transform.x
        vm.move(survivor, 15f, 0f)

        vm.undoLastDeletion(token)
        // The layer stays deleted; the move's own record is untouched.
        assertEquals(1, vm.elements.value.size)
        assertEquals(before + 15f, vm.elements.value.single().transform.x, 0.001f)
    }

    @Test
    fun `undoLastDeletion undoes the exact delete while it is on top`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.addImage()
        val id = vm.elements.value.single().id
        vm.applyAction(id, CanvasAction.Delete)
        val token = vm.lastDeleted.value!!.token

        vm.undoLastDeletion(token)
        assertEquals(listOf(id), vm.elements.value.map { it.id })
    }

    @Test
    fun `switching projects clears the undo history`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.addImage()
        assertTrue(vm.canUndo.value)

        assertTrue(vm.saveProjectNow())
        val saved = vm.projects.value.first()
        vm.openProject(saved.id)
        assertFalse(vm.canUndo.value)
        assertFalse(vm.canRedo.value)

        vm.addImage("media/imports/next.png")
        vm.newProject()
        runCurrent()
        assertFalse(vm.canUndo.value)
    }

    @Test
    fun `a mutation that changes nothing leaves no record`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.addImage()
        val id = vm.elements.value.single().id
        // Consume the add record first, so only no-op mutations could add one.
        assertTrue(vm.undo())
        assertTrue(vm.elements.value.isEmpty())

        vm.importFromGallery("media/imports/again.png", isVideo = false)
        assertTrue(vm.undo()) // the add
        assertFalse(vm.canUndo.value)
        // Unknown ids and clamped values must not write a record.
        vm.move("no-such-layer", 10f, 10f)
        vm.scale("no-such-layer", 2f)
        vm.rotate("no-such-layer", 15f)
        vm.setLayerVisible("no-such-layer", false)
        vm.setLayerOpacity("no-such-layer", 0.5f)
        assertFalse(vm.canUndo.value)
    }
}
