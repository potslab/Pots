package com.pusios.pots.speech.piper

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * tokens.txt generated for a real upstream voice (`ru_RU-denis-medium` json,
 * 166-symbol `phoneme_id_map` with the English vowel clusters `aɪ`, `aʊ`,
 * `ɔɪ`, `eɪ`, `oʊ`): sherpa-onnx's `ReadPiperTokens` calls `_Exit(-1)` on a
 * symbol longer than one code point, so those five are dropped and the other
 * 161 lines keep their order and ids.
 */
class PiperDenisTokensTest {

    private val json: String by lazy {
        assertNotNull(javaClass.getResourceAsStream("/piper/ru_RU-denis-medium.onnx.json"), "missing denis json fixture")
            .use { it.readBytes().decodeToString() }
    }

    @Test
    fun `denis fixture carries the 166 entry map including five multi-codepoint clusters`() {
        val map = Json.parseToJsonElement(json).jsonObject["phoneme_id_map"] as JsonObject
        val multi = map.keys.filter { symbol -> symbol.length != 1 }

        assertEquals(166, map.size)
        assertEquals(listOf("aɪ", "aʊ", "ɔɪ", "eɪ", "oʊ"), multi)
    }

    @Test
    fun `generated tokens drop multi-codepoint symbols and keep order and ids`() {
        val map = Json.parseToJsonElement(json).jsonObject["phoneme_id_map"] as JsonObject

        val tokens = assertNotNull(PiperVoiceCatalog.tokensFromPhonemeIdMap(json))
        val lines = tokens.trimEnd('\n').split('\n')

        assertEquals(161, lines.size)
        assertEquals(map.size - 5, lines.size)
        for (line in lines) {
            assertTrue(line.length >= 3, "short line: $line")
            assertFalse(line[0].isSurrogate(), "symbol must be one BMP code point: $line")
            assertEquals(' ', line[1], "separator must be one space: $line")
            assertNotNull(line.substring(2).toIntOrNull(), "id must be an integer: $line")
        }
        // Order follows phoneme_id_map; the skipped clusters sat at the very end.
        assertEquals("_ 0", lines.first())
        assertEquals("^ 1", lines[1])
        assertEquals("a 14", lines.first { it.startsWith("a ") })
        assertEquals("ʷ 160", lines.last())
        assertTrue(lines.none { it.startsWith("aɪ ") || it.startsWith("aʊ ") || it.startsWith("ɔɪ ") || it.startsWith("eɪ ") || it.startsWith("oʊ ") })
        assertFalse(tokens.contains('\t'))
    }
}
