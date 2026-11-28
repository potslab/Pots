package com.pusios.pots.ui.potsik

import com.pusios.pots.data.FileCategory
import com.pusios.pots.data.MAX_RAW_IMAGE_BYTES
import com.pusios.pots.data.classifyFile
import com.pusios.pots.ui.chat.History
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The rules of «снял → сразу отправил» that need no device: which caption a
 * frame carries, whether the model can be shown one at all, and whether the
 * file the cloud writes is an image to the chat's own pipeline.
 *
 * The caption is the difference between a screenshot that gets answered and a
 * paid picture nobody sees: the chat's send path adds no message for a question
 * with no text, so the choice here is not cosmetic.
 */
class PotsikScreenshotTurnTest {

    private fun user(text: String = "что тут на экране") = History(role = History.Role.USER, content = text)

    private fun assistant(text: String = "ответ") = History(role = History.Role.ASSISTANT, content = text)

    private fun tool() = History(role = History.Role.TOOL, content = "tool output")

    @Test
    fun `an empty conversation starts with the first-turn caption`() {
        // A fresh chat, or one whose process was restarted before the restore
        // landed: the agent has to be told what it is looking at.
        assertEquals(PotsikScreenshotTurn.First, potsikScreenshotTurn(emptyList()))
    }

    @Test
    fun `a conversation that has been spoken in continues`() {
        assertEquals(PotsikScreenshotTurn.Continue, potsikScreenshotTurn(listOf(user())))
        assertEquals(PotsikScreenshotTurn.Continue, potsikScreenshotTurn(listOf(user(), assistant(), user("ещё"))))
    }

    @Test
    fun `answers and tool output alone still count as a first turn`() {
        // Nothing was asked yet, so nothing can be continued: the caption that
        // explains the picture is the right one.
        assertEquals(PotsikScreenshotTurn.First, potsikScreenshotTurn(listOf(assistant(), tool())))
    }

    @Test
    fun `a model without images is refused before the frame is taken`() {
        assertFalse(potsikScreenshotVisionSupported(emptyList()), "nothing configured yet")
        assertFalse(potsikScreenshotVisionSupported(listOf("txt", "md", "pdf")))
        assertTrue(potsikScreenshotVisionSupported(listOf("txt", "png")))
        assertTrue(potsikScreenshotVisionSupported(listOf("JPG")), "the set is compared case-insensitively")
        assertTrue(potsikScreenshotVisionSupported(listOf("webp")))
    }

    @Test
    fun `the frame the cloud writes is an image to the chat's own pipeline`() {
        // `potsikShotFile` writes `screenshot-<w>x<h>.png`; the chat classifies
        // it either by the MIME type the platform reports or by that extension,
        // and both roads have to lead to the image branch — a text or an
        // unsupported classification would attach the picture as a broken file.
        assertEquals(FileCategory.IMAGE, classifyFile("image/png", "screenshot-1080x2400.png"))
        assertEquals(FileCategory.IMAGE, classifyFile(null, "screenshot-1080x2400.png"))
    }

    @Test
    fun `a full-screen frame fits the image limits with room to spare`() {
        // The raw cap is checked before the bytes are read, so it has to hold
        // an uncompressed frame of the biggest phone the app runs on: RGBA at
        // 1440×3200 is ~18 MB, well under the 50 MB the pipeline accepts, and
        // the compressed attachment is capped at 15 MB after the downscale.
        assertTrue(1440L * 3200L * 4L < MAX_RAW_IMAGE_BYTES)
    }
}
