package com.pusios.pots.ui.potsik

import com.pusios.pots.ui.chat.History
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.potsik_cloud_shot_caption_first
import pots.composeapp.generated.resources.potsik_cloud_shot_caption_next
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The caption as the chat actually receives it — the resource string, not the
 * key.
 *
 * The rule under test is the wiring: the first turn of a dialogue gets the
 * caption that asks what to do, every later turn the one that continues the
 * conversation. A mis-wired pair (both keys pointing at one text) still sends
 * a picture, but the agent then either re-introduces itself on every frame or
 * never explains what the picture is — which is exactly the bug this feature
 * exists to remove.
 */
class PotsikScreenshotCaptionTest {

    private fun user() = History(role = History.Role.USER, content = "что тут на экране")

    private fun assistant() = History(role = History.Role.ASSISTANT, content = "ответ")

    @Test
    fun `the first turn carries the resource caption and not an empty string`() = runBlocking {
        val caption = potsikScreenshotCaption(emptyList())

        assertEquals(getString(Res.string.potsik_cloud_shot_caption_first), caption)
        assertTrue(caption.isNotBlank(), "the chat drops a question with no text: the picture would be lost")
    }

    @Test
    fun `a later turn carries the continuation caption`() = runBlocking {
        val caption = potsikScreenshotCaption(listOf(user(), assistant()))

        assertEquals(getString(Res.string.potsik_cloud_shot_caption_next), caption)
        assertTrue(caption.isNotBlank())
    }

    @Test
    fun `the two captions are not the same text`() = runBlocking {
        val first = potsikScreenshotCaption(emptyList())
        val next = potsikScreenshotCaption(listOf(user(), assistant()))

        assertNotEquals(first, next, "a continuation that reads like a first turn makes the agent start over")
    }
}
