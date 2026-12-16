package com.pusios.pots.media

import kotlin.test.Test
import kotlin.test.assertEquals

class MediaParameterCompatibilityTest {
    @Test
    fun removesValuesNotAcceptedByNewModelAndUnknownKeys() {
        val defs = listOf(
            MediaParamDef("resolution", "Resolution", options = listOf(MediaCapValue("1024"), MediaCapValue("2048"))),
            MediaParamDef("prompt_hint", "Hint", type = "text"),
        )
        assertEquals(mapOf("prompt_hint" to "keep"), compatibleMediaOptions(mapOf("resolution" to "720p", "prompt_hint" to "keep", "duration" to "5"), defs))
        assertEquals(mapOf("resolution" to "1024"), compatibleMediaOptions(mapOf("resolution" to "1024"), defs))
    }
}
