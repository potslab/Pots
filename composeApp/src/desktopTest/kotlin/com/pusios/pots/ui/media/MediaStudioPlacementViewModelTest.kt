package com.pusios.pots.ui.media

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.pusios.pots.media.MEDIA_PROJECT_SCHEMA_VERSION
import com.pusios.pots.media.MediaElementKind
import com.pusios.pots.media.MediaHistoryEntry
import com.pusios.pots.media.MediaHistoryStatus
import com.pusios.pots.media.MediaJobState
import com.pusios.pots.media.MediaJobStatus
import com.pusios.pots.media.MediaKind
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
import kotlin.test.assertTrue

/**
 * Plan §6.3 / W11 / criterion 12: every way a layer arrives — a generated
 * result, a gallery import, a journal «Поставить на холст» — lands inside the
 * visible canvas, while an imported project keeps the coordinates its file
 * stored.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MediaStudioPlacementViewModelTest {

    private val fixture = MediaStudioVmFixture()
    private val viewport = IntSize(1000, 800)

    @BeforeTest
    fun setUp() = fixture.setUp()

    @AfterTest
    fun tearDown() = fixture.tearDown()

    @Test
    fun `addElement puts a generated result in the middle of the visible canvas`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.setCanvasViewport(viewport, Offset.Zero)
        vm.addElement(successJob("job-1", "https://example.invalid/a.png"))

        val layer = vm.elements.value.single()
        assertEquals(340f, layer.transform.x)
        assertEquals(240f, layer.transform.y)
    }

    @Test
    fun `importFromGallery uses the same placement`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.setCanvasViewport(viewport, Offset.Zero)
        vm.importFromGallery("media/imports/pic.png", isVideo = false)

        val layer = vm.elements.value.single()
        assertEquals(340f, layer.transform.x)
        assertEquals(240f, layer.transform.y)
    }

    @Test
    fun `placeOnCanvas places a journal result in the visible canvas`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.setCanvasViewport(viewport, Offset.Zero)
        fixture.history.upsert(
            MediaHistoryEntry(
                localId = "local-1",
                createdAtMs = 1,
                isVideo = false,
                model = "gpt-image-2",
                prompt = "кот",
                status = MediaHistoryStatus.Success,
                jobId = "job-9",
                resultUrl = "https://example.invalid/result.png",
            ),
        )
        runCurrent()

        vm.placeOnCanvas("local-1")
        val layer = vm.elements.value.single()
        assertEquals(340f, layer.transform.x)
        assertEquals(240f, layer.transform.y)
    }

    @Test
    fun `a second layer steps away from the first so they do not hide exactly`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.setCanvasViewport(viewport, Offset.Zero)
        vm.importFromGallery("media/imports/one.png", isVideo = false)
        vm.importFromGallery("media/imports/two.png", isVideo = false)

        val first = vm.elements.value[0].transform
        val second = vm.elements.value[1].transform
        assertEquals(340f, first.x)
        assertEquals(first.x + 24f, second.x)
        assertEquals(first.y + 24f, second.y)
    }

    @Test
    fun `an audio result uses its shorter card box for centring`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.setCanvasViewport(viewport, Offset.Zero)
        vm.addElement(
            MediaJobState(
                jobId = "job-audio",
                status = MediaJobStatus.Success,
                kind = MediaKind.Audio,
                resultUrls = listOf("https://example.invalid/song.mp3"),
            ),
        )
        val layer = vm.elements.value.single()
        assertTrue(layer is AudioLayer)
        // 800/2 − 120/2 = 340.
        assertEquals(340f, layer.transform.x)
        assertEquals(340f, layer.transform.y)
    }

    @Test
    fun `without a measured viewport the old diagonal cascade still places layers`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.importFromGallery("media/imports/pic.png", isVideo = false)
        val layer = vm.elements.value.single()
        assertEquals(0f, layer.transform.x)
        assertEquals(0f, layer.transform.y)
    }

    @Test
    fun `the pan shifts the landing spot into the visible rectangle`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.setCanvasViewport(viewport, Offset(100f, 50f))
        vm.importFromGallery("media/imports/pic.png", isVideo = false)

        val layer = vm.elements.value.single()
        assertEquals(240f, layer.transform.x)
        assertEquals(190f, layer.transform.y)
    }

    @Test
    fun `import keeps the coordinates stored in the file`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.setCanvasViewport(viewport, Offset.Zero)
        val file = MediaProjectFile(
            schemaVersion = MEDIA_PROJECT_SCHEMA_VERSION,
            name = "Импорт",
            createdAtMs = 1,
            updatedAtMs = 2,
            elements = listOf(
                MediaProjectElement(
                    id = "img-1",
                    kind = MediaElementKind.Image.name,
                    localPath = "media/imports/from-file.png",
                    x = 77f,
                    y = 88f,
                    zIndex = 0,
                ),
                MediaProjectElement(
                    id = "txt-1",
                    kind = MediaElementKind.Text.name,
                    text = "Заголовок",
                    x = 12f,
                    y = 34f,
                    zIndex = 1,
                ),
            ),
        )

        assertTrue(vm.importProject(encodeMediaProject(file).encodeToByteArray()))

        val image = vm.elements.value.first { it.id == "img-1" }
        val text = vm.elements.value.first { it.id == "txt-1" }
        assertEquals(77f, image.transform.x)
        assertEquals(88f, image.transform.y)
        assertEquals(12f, text.transform.x)
        assertEquals(34f, text.transform.y)
    }

    @Test
    fun `the viewport is not persisted and does not touch the project`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel()
        runCurrent()
        vm.importFromGallery("media/imports/pic.png", isVideo = false)
        vm.setCanvasViewport(viewport, Offset(50f, 60f))
        val before = decodeMediaProject(vm.exportActiveProject().second.decodeToString())

        vm.setCanvasViewport(IntSize(400, 300), Offset(200f, 10f))
        val after = decodeMediaProject(vm.exportActiveProject().second.decodeToString())

        // Timestamps tick on every snapshot; the payload must not.
        assertEquals(before.elements, after.elements)
        assertEquals(before.settings, after.settings)
        assertEquals(before.sequence, after.sequence)
    }

    private fun successJob(jobId: String, url: String) = MediaJobState(
        jobId = jobId,
        status = MediaJobStatus.Success,
        kind = MediaKind.Image,
        resultUrls = listOf(url),
    )
}
