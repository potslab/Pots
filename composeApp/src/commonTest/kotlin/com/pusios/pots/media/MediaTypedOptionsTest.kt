package com.pusios.pots.media

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class MediaTypedOptionsTest {
    @Test
    fun sunoBooleansAreJsonBooleansRatherThanStrings() {
        val provider = PlusVibeMediaProvider()
        provider.parseCatalog("""{"models":[{"model":"suno","kind":"music","params":[{"key":"instrumental","type":"boolean"},{"key":"max_mode","type":"boolean"}]}]}""")
        val opts = provider.buildGenerateBody(MediaJobRequest("suno", "music", mapOf("instrumental" to "false", "max_mode" to "true")))["opts"]!!.jsonObject
        assertFalse(opts.getValue("instrumental").jsonPrimitive.isString)
        assertEquals("false", opts.getValue("instrumental").jsonPrimitive.content)
        assertFalse(opts.getValue("max_mode").jsonPrimitive.isString)
    }
}
