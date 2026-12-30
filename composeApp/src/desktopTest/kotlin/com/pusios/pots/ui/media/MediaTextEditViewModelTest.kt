package com.pusios.pots.ui.media

import com.pusios.pots.media.MEDIA_PROJECT_SCHEMA_VERSION
import com.pusios.pots.media.MediaElementKind
import com.pusios.pots.media.MediaProjectElement
import com.pusios.pots.media.MediaProjectFile
import com.pusios.pots.media.decodeMediaProject
import com.pusios.pots.media.encodeMediaProject
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
 * Plan §6.3 / W3 / criterion 3: the text edit session. One undo record for the
 * whole session (written on commit and only when the text changed), «×»
 * restores every field from the snapshot and records nothing, and an empty
 * layer never survives a commit.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MediaTextEditViewModelTest {

    private val fixture = MediaStudioVmFixture()

    @BeforeTest
    fun setUp() = fixture.setUp()

    @AfterTest
    fun tearDown() = fixture.tearDown()

    /** Imports a one-text-layer project: the layer exists without undo records. */
    private fun MediaStudioViewModel.importTextLayer(id: String = "t1", text: String = "Старый") {
        val file = MediaProjectFile(
            schemaVersion = MEDIA_PROJECT_SCHEMA_VERSION,
            name = "Текст",
            createdAtMs = 1,
            updatedAtMs = 2,
            elements = listOf(
                MediaProjectElement(
                    id = id,
                    kind = MediaElementKind.Text.name,
                    text = text,
                    x = 100f,
                    y = 120f,
                    zIndex = 0,
                ),
            ),
        )
        assertTrue(importProject(encodeMediaProject(file).encodeToByteArray()))
    }

    private fun MediaStudioViewModel.textLayer(id: String = "t1"): TextLayer = elements.value.first { it.id == id } as TextLayer

    @Test
    fun `commit of an edited text writes one record and undo restores the text`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.importTextLayer()
        assertFalse(vm.canUndo.value)

        vm.beginTextEdit("t1")
        vm.editText("t1") { it.copy(text = "Нов") }
        vm.editText("t1") { it.copy(text = "Новый") }
        assertTrue(vm.finishTextEdit(true))
        assertEquals("Новый", vm.textLayer().text)

        assertTrue(vm.undo())
        assertEquals("Старый", vm.textLayer().text)
        assertFalse(vm.canUndo.value)
    }

    @Test
    fun `cancel puts every field back and leaves no record`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.importTextLayer()
        val before = vm.textLayer()

        vm.beginTextEdit("t1")
        vm.editText("t1") {
            it.copy(
                text = "Черновик",
                fontId = TEXT_FONT_SERIF,
                fontSizePx = 96f,
                colorArgb = 0xFFE53935.toInt(),
                align = TextAlignKind.Center,
                widthPx = 480f,
            )
        }
        assertTrue(vm.finishTextEdit(false))

        val after = vm.textLayer()
        assertEquals(before.text, after.text)
        assertEquals(before.fontId, after.fontId)
        assertEquals(before.fontSizePx, after.fontSizePx)
        assertEquals(before.colorArgb, after.colorArgb)
        assertEquals(before.align, after.align)
        assertEquals(before.widthPx, after.widthPx)
        assertEquals(before.transform.x, after.transform.x)
        assertEquals(before.transform.y, after.transform.y)
        assertFalse(vm.canUndo.value)
    }

    @Test
    fun `commit without changes leaves no record`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.importTextLayer()

        vm.beginTextEdit("t1")
        assertTrue(vm.finishTextEdit(true))
        assertEquals("Старый", vm.textLayer().text)
        assertFalse(vm.canUndo.value)
    }

    @Test
    fun `an empty new layer is dropped on commit and leaves no text record`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        val layer = vm.addTextLayer(10f, 20f)
        assertTrue(vm.textEditIsNew.value.not())
        vm.beginTextEdit(layer.id)
        assertTrue(vm.textEditIsNew.value)

        assertTrue(vm.finishTextEdit(true))
        assertTrue(vm.elements.value.isEmpty())
        // Only the add record; undoing it keeps the canvas empty.
        assertTrue(vm.canUndo.value)
        assertTrue(vm.undo())
        assertTrue(vm.elements.value.isEmpty())
        assertFalse(vm.canUndo.value)
    }

    @Test
    fun `a new layer typed into keeps its text under the add record`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        val layer = vm.addTextLayer(10f, 20f)
        vm.beginTextEdit(layer.id)
        vm.editText(layer.id) { it.copy(text = "Привет") }
        assertTrue(vm.finishTextEdit(true))

        assertEquals("Привет", vm.textLayer(layer.id).text)
        assertTrue(vm.undo())
        assertTrue(vm.elements.value.isEmpty())
        assertFalse(vm.canUndo.value)
    }

    @Test
    fun `cancelling a new layer typed into drops it`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        val layer = vm.addTextLayer(10f, 20f)
        vm.beginTextEdit(layer.id)
        vm.editText(layer.id) { it.copy(text = "Привет") }
        assertTrue(vm.finishTextEdit(false))
        assertTrue(vm.elements.value.isEmpty())
    }

    @Test
    fun `clearing an existing text on commit drops the layer`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.importTextLayer()
        vm.beginTextEdit("t1")
        vm.editText("t1") { it.copy(text = "") }
        assertTrue(vm.finishTextEdit(true))
        assertTrue(vm.elements.value.isEmpty())
    }

    @Test
    fun `editing outside a session records each change`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.importTextLayer()
        val before = vm.textLayer().widthPx

        vm.editText("t1") { it.copy(widthPx = 300f) }
        assertEquals(300f, vm.textLayer().widthPx)
        assertTrue(vm.canUndo.value)
        assertTrue(vm.undo())
        assertEquals(before, vm.textLayer().widthPx)
        assertFalse(vm.canUndo.value)
    }

    @Test
    fun `a text session never edits an unknown id`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.importTextLayer()
        vm.editText("no-such-id") { it.copy(text = "X") }
        assertFalse(vm.canUndo.value)
        assertEquals("Старый", vm.textLayer().text)
        assertFalse(vm.finishTextEdit(true))
    }

    @Test
    fun `the committed text survives an export`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.importTextLayer()
        vm.beginTextEdit("t1")
        vm.editText("t1") { it.copy(text = "Сохранённый") }
        vm.finishTextEdit(true)

        val (_, bytes) = vm.exportActiveProject()
        val exported = decodeMediaProject(bytes.decodeToString())
        assertEquals("Сохранённый", exported.elements.single().text)
        assertNotNull(exported.elements.single().kind)
    }
}
