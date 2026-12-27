package com.pusios.pots.camera

import com.pusios.pots.inference.DownloadedModel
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
    fun `describer describes with an already loaded READY vision model`() = runTest {
        val vision = visionModel()
        val engine = FakeLocalInferenceEngine(
            available = listOf(vision),
            downloaded = listOf(downloaded(vision)),
        ).apply { markReady(vision.id) }
        val describer = LocalLiteRTVisionDescriber(engine)

        val description = describer.describe(testFrame())

        assertEquals(engine.replyText, description)
        assertTrue(engine.initialized.isEmpty(), "describe must never load a model in the reply path")
        val sent = engine.chatCalls.single().single()
        assertEquals(1, sent.attachments?.size)
        assertEquals("image/jpeg", sent.attachments?.single()?.mimeType)
    }

    @Test
    fun `describer never loads a downloaded vision model into the reply path`() = runTest {
        val vision = visionModel()
        val engine = FakeLocalInferenceEngine(
            available = listOf(vision),
            downloaded = listOf(downloaded(vision)),
            currentModelId = vision.id,
        )
        val describer = LocalLiteRTVisionDescriber(engine)

        // Downloaded and selected, but the engine is not READY: describing now would mean a
        // multi-GB model load inside the send path, so it degrades immediately.
        assertNull(describer.describe(testFrame()))
        assertTrue(engine.initialized.isEmpty())
        assertTrue(engine.chatCalls.isEmpty())
    }

    @Test
    fun `describer degrades to null when the loaded model is text-only`() = runTest {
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
        val engine = FakeLocalInferenceEngine(
            available = listOf(text),
            downloaded = listOf(downloaded(text)),
        ).apply { markReady(text.id) }
        val describer = LocalLiteRTVisionDescriber(engine)

        assertNull(describer.describe(testFrame()))
        assertTrue(engine.chatCalls.isEmpty())
    }

    @Test
    fun `describer degrades to null with no downloaded vision model`() = runTest {
        val vision = visionModel()
        val engine = FakeLocalInferenceEngine(available = listOf(vision), downloaded = emptyList()).apply { markReady(vision.id) }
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
        ).apply {
            markReady(vision.id)
            failChat = true
        }
        val describer = LocalLiteRTVisionDescriber(engine)

        assertNull(describer.describe(testFrame()))
    }

    @Test
    fun `ready vision model requires the READY engine and the loaded vision model`() {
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
        )

        // Not READY yet: nothing can describe a frame without loading a model.
        assertNull(LocalLiteRTVisionDescriber.readyVisionModel(engine))

        engine.markReady(visionB.id)
        assertEquals(visionB.id, LocalLiteRTVisionDescriber.readyVisionModel(engine)?.id)

        engine.markReady(text.id)
        assertNull(LocalLiteRTVisionDescriber.readyVisionModel(engine), "a text-only model cannot describe a frame")
    }
}
