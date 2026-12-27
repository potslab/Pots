package com.pusios.pots.camera

import com.pusios.pots.inference.DownloadedModel
import com.pusios.pots.inference.EngineState
import com.pusios.pots.inference.LocalModel
import com.pusios.pots.testutil.FakeLocalInferenceEngine
import kotlinx.coroutines.test.runTest
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CameraObservationTest {

    @Test
    fun `vision model gets the jpeg attached under the observation header`() {
        val frame = testFrame(id = "frame-7", reason = "прочитать этикетку")

        val observation = CameraObservationBuilder.build(frame, visionSupported = true)

        assertTrue(observation.text.startsWith(CameraObservationBuilder.HEADER))
        assertTrue("frame-7" in observation.text)
        assertTrue("прочитать этикетку" in observation.text)
        assertTrue("attached" in observation.text)
        val attachment = assertNotNull(observation.attachment)
        assertEquals("image/jpeg", attachment.mimeType)
        assertEquals("camera-frame-7.jpg", attachment.fileName)
        assertEquals(Base64.encode(frame.jpegBytes), attachment.data)
    }

    @Test
    fun `text only model with local description gets text and no attachment`() {
        val observation = CameraObservationBuilder.build(
            testFrame(),
            visionSupported = false,
            description = "На столе стоит чашка.",
        )

        assertNull(observation.attachment)
        assertTrue("Local vision description: На столе стоит чашка." in observation.text)
    }

    @Test
    fun `text only model without description is told the picture was not attached`() {
        val observation = CameraObservationBuilder.build(testFrame(), visionSupported = false)

        assertNull(observation.attachment)
        assertTrue("not attached" in observation.text)
    }

    @Test
    fun `suspect frame is flagged in the observation`() {
        val observation = CameraObservationBuilder.build(testFrame(suspect = true), visionSupported = true)
        assertTrue("suspect" in observation.text)
    }

    @Test
    fun `vision router prefers the image when the active model sees images`() {
        assertEquals(
            CameraVisionRoute.DIRECT_IMAGE,
            CameraVisionRouter.decide(
                activeChatIsLocal = true,
                activeModelSupportsVision = true,
                localVisionModelAvailable = true,
                localAnalysisEnabled = true,
            ),
        )
    }

    @Test
    fun `vision router uses local description for cloud text models only when enabled and available`() {
        assertEquals(
            CameraVisionRoute.LOCAL_DESCRIPTION,
            CameraVisionRouter.decide(
                activeChatIsLocal = false,
                activeModelSupportsVision = false,
                localVisionModelAvailable = true,
                localAnalysisEnabled = true,
            ),
        )
        assertEquals(
            CameraVisionRoute.TEXT_ONLY,
            CameraVisionRouter.decide(false, false, true, localAnalysisEnabled = false),
        )
        assertEquals(
            CameraVisionRoute.TEXT_ONLY,
            CameraVisionRouter.decide(false, false, localVisionModelAvailable = false, localAnalysisEnabled = true),
        )
        assertEquals(
            CameraVisionRoute.TEXT_ONLY,
            CameraVisionRouter.decide(activeChatIsLocal = true, false, true, true),
        )
    }

    // ---- LocalLiteRTVisionDescriber ----

    private fun visionModel(id: String = "gemma-4-e4b-it") = LocalModel(
        id = id,
        displayName = "Gemma 4 E4B IT",
        fileName = "$id.litertlm",
        sizeBytes = 3_000_000_000L,
        downloadUrl = "https://example.invalid/$id.litertlm",
        gpuMemoryMb = 2048,
        defaultContextTokens = 4096,
        maxContextTokens = 8192,
        kvPerTokenBytes = 1024,
        supportsImages = true,
    )

    private fun downloaded(model: LocalModel) = DownloadedModel(
        id = model.id,
        displayName = model.displayName,
        filePath = "/models/${model.fileName}",
        sizeBytes = model.sizeBytes,
    )

    @Test
    fun `describer picks the downloaded vision model and returns its answer`() = runTest {
        val vision = visionModel()
        val engine = FakeLocalInferenceEngine(
            available = listOf(vision),
            downloaded = listOf(downloaded(vision)),
        )
        val describer = LocalLiteRTVisionDescriber(engine)

        val description = describer.describe(testFrame())

        assertEquals(engine.replyText, description)
        assertEquals(listOf(vision.id), engine.initialized)
        assertEquals(EngineState.READY, engine.engineState.value)
        val sent = engine.chatCalls.single().single()
        assertEquals(1, sent.attachments?.size)
        assertEquals("image/jpeg", sent.attachments?.single()?.mimeType)
    }

    @Test
    fun `describer does not reload an already loaded vision model`() = runTest {
        val vision = visionModel()
        val engine = FakeLocalInferenceEngine(
            available = listOf(vision),
            downloaded = listOf(downloaded(vision)),
            currentModelId = vision.id,
        )
        val describer = LocalLiteRTVisionDescriber(engine)

        describer.describe(testFrame())

        // currentModelId already pointed at the vision model but the engine was not READY,
        // so one initialize happens; a second describe must reuse the ready engine.
        val initializes = engine.initialized.size
        describer.describe(testFrame())
        assertEquals(initializes, engine.initialized.size)
        assertEquals(2, engine.chatCalls.size)
    }

    @Test
    fun `describer degrades to null with no downloaded vision model`() = runTest {
        val vision = visionModel()
        val engine = FakeLocalInferenceEngine(available = listOf(vision), downloaded = emptyList())
        val describer = LocalLiteRTVisionDescriber(engine)

        assertNull(describer.describe(testFrame()))
        assertTrue(engine.chatCalls.isEmpty())
    }

    @Test
    fun `describer degrades to null when the engine fails`() = runTest {
        val vision = visionModel()
        val engine = FakeLocalInferenceEngine(
            available = listOf(vision),
            downloaded = listOf(downloaded(vision)),
        ).apply { failChat = true }
        val describer = LocalLiteRTVisionDescriber(engine)

        assertNull(describer.describe(testFrame()))
    }

    @Test
    fun `pickVisionModel prefers the loaded vision model and skips text-only ones`() {
        val text = LocalModel(
            id = "text-only",
            displayName = "Text",
            fileName = "text.litertlm",
            sizeBytes = 1L,
            downloadUrl = "https://example.invalid/text.litertlm",
            gpuMemoryMb = 1024,
            defaultContextTokens = 4096,
            maxContextTokens = 8192,
            kvPerTokenBytes = 512,
            supportsImages = false,
        )
        val visionA = visionModel("vision-a")
        val visionB = visionModel("vision-b")
        val engine = FakeLocalInferenceEngine(
            available = listOf(text, visionA, visionB),
            downloaded = listOf(downloaded(text), downloaded(visionA), downloaded(visionB)),
            currentModelId = visionB.id,
        )

        assertEquals(visionB.id, LocalLiteRTVisionDescriber.pickVisionModel(engine)?.id)

        engine.currentModelId = text.id
        assertEquals(visionA.id, LocalLiteRTVisionDescriber.pickVisionModel(engine)?.id)
    }
}
