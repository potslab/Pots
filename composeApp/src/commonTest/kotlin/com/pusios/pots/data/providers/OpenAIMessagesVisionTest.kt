package com.pusios.pots.data.providers

import com.pusios.pots.data.Attachment
import com.pusios.pots.data.Service
import com.pusios.pots.network.dtos.openaicompatible.OpenAICompatibleChatRequestDto
import com.pusios.pots.ui.chat.History
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The outgoing OpenAI-compatible payload carries `image_url` parts exactly when the active
 * model sees images: the caller's resolved capability (`supportsImages`) is authoritative,
 * the id heuristic is the default when a caller does not pass one.
 */
class OpenAIMessagesVisionTest {

    private fun userWithImage() = History(
        role = History.Role.USER,
        content = "что на фото?",
        attachments = persistentListOf(
            Attachment(data = "BASE64IMAGEDATA", mimeType = "image/jpeg", fileName = "camera-frame-1.jpg"),
        ),
    )

    /** `supportsImages = null` calls the builder without the override (id heuristic path). */
    private fun messages(modelId: String, supportsImages: Boolean?): List<OpenAICompatibleChatRequestDto.Message> = if (supportsImages == null) {
        buildOpenAIMessages(Service.PlusVibe, listOf(userWithImage()), null, modelId)
    } else {
        buildOpenAIMessages(Service.PlusVibe, listOf(userWithImage()), null, modelId, supportsImages = supportsImages)
    }

    private fun imageParts(modelId: String, supportsImages: Boolean?): List<JsonObject> {
        val content = messages(modelId, supportsImages).single { it.role == "user" }.content
        // A text-only payload is a plain string, not a content-parts array.
        if (content !is JsonArray) return emptyList()
        return content.map { it.jsonObject }.filter { it["type"]?.jsonPrimitive?.content == "image_url" }
    }

    @Test
    fun `declared vision model serializes the camera frame as image_url`() {
        val content = messages("deepseek-v4.1-flash", supportsImages = true).single { it.role == "user" }.content
        assertTrue(content is JsonArray, "expected content-parts array, got $content")

        val images = imageParts("deepseek-v4.1-flash", supportsImages = true)
        assertEquals(1, images.size)
        val url = images.single()["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content
        assertEquals("data:image/jpeg;base64,BASE64IMAGEDATA", url)
        val text = content.map { it.jsonObject }.first { it["type"]?.jsonPrimitive?.content == "text" }
        assertEquals("что на фото?", text["text"]!!.jsonPrimitive.content)
    }

    @Test
    fun `text-only declaration strips the image and sends a plain string`() {
        val content = messages("deepseek/deepseek-v4-flash-0731", supportsImages = false).single { it.role == "user" }.content

        assertEquals(JsonPrimitive("что на фото?"), content)
    }

    @Test
    fun `callers that pass nothing fall back to the id heuristic`() {
        // V4.1 Flash is vision by family; the old V4 Flash is not.
        assertEquals(1, imageParts("deepseek-v4.1-flash", supportsImages = null).size)
        assertEquals(0, imageParts("deepseek/deepseek-v4-flash-0731", supportsImages = null).size)
    }

    @Test
    fun `explicit supportsImages=false wins even for a vision id`() {
        assertEquals(0, imageParts("deepseek-v4.1-flash", supportsImages = false).size)
    }
}
