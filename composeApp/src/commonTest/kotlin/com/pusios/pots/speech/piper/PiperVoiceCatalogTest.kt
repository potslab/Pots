package com.pusios.pots.speech.piper

import com.pusios.pots.ui.tts.DEFAULT_PIPER_VOICE_ID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The voice catalog is the single source of truth for the five Russian Piper
 * voices: ids, pinned sizes/hashes, Hugging Face URLs, and the tokens.txt
 * generator that turns a downloaded `onnx.json` into the file sherpa-onnx
 * expects.
 */
class PiperVoiceCatalogTest {

    @Test
    fun `catalog carries all five Russian voices`() {
        val ids = PiperVoiceCatalog.all.map { it.id }
        assertEquals(
            listOf(
                "ru_RU-denis-medium",
                "ru_RU-dmitri-medium",
                "ru_RU-irina-medium",
                "ru_RU-natasha-medium",
                "ru_RU-ruslan-medium",
            ),
            ids,
        )
        assertEquals(5, PiperVoiceCatalog.all.size)
    }

    @Test
    fun `only irina is bundled and stays the default`() {
        val bundled = PiperVoiceCatalog.all.filter { it.bundled }
        assertEquals(listOf("ru_RU-irina-medium"), bundled.map { it.id })
        assertEquals("ru_RU-irina-medium", PiperVoiceCatalog.default.id)
        assertEquals(DEFAULT_PIPER_VOICE_ID, PiperVoiceCatalog.default.id)
        assertTrue(PiperVoiceCatalog.default.bundled)
    }

    @Test
    fun `every voice pins its size and both sha256 digests`() {
        val expectedJsonSizes = mapOf(
            "ru_RU-denis-medium" to 6196L,
            "ru_RU-dmitri-medium" to 6197L,
            "ru_RU-irina-medium" to 6142L,
            "ru_RU-natasha-medium" to 6205L,
            "ru_RU-ruslan-medium" to 6216L,
        )
        val expectedOnnxSha = mapOf(
            "ru_RU-denis-medium" to "879bc365cb14d1380e3f5ed6044162ccf54c99f6161871569b7f830aec3ce841",
            "ru_RU-dmitri-medium" to "9ed9941bac7373f2ec1be36627e0e71a349a59ca5522d4363fd50701db05193a",
            "ru_RU-irina-medium" to "4b728cb782e535c3042df35a7f29c08a720e72ceb3ad681d5bc786db4011fadd",
            "ru_RU-natasha-medium" to "e8b6fda373e043e0e45d806c92eb782aec3b92e7c04633f44eecde6cd9538b7e",
            "ru_RU-ruslan-medium" to "0e1ca670683224328d07a6b28d45295dd00de18f50d4b94b62882b8e39681ffa",
        )
        val expectedJsonSha = mapOf(
            "ru_RU-denis-medium" to "5891b94580ae739a8cdc5d17591db6800333f85164d13599aca893883d99b9eb",
            "ru_RU-dmitri-medium" to "c3741c9c1558fc38e902fd80d39155c32a7d019d7d17e3a43eac66b7bd3fbe09",
            "ru_RU-irina-medium" to "f525573fbc96f2f8c07cb4a1299496bd1aee3b807c81a27f408a6a282310491f",
            "ru_RU-natasha-medium" to "f3d579337ceba34873c7ef473c522eb83d00587e09863b7991afdc886846e64c",
            "ru_RU-ruslan-medium" to "430d08ebafe33b6d187a7d7918517b9ab410534230d426db94452b32ebb13de1",
        )
        val hex64 = Regex("[0-9a-f]{64}")
        for (voice in PiperVoiceCatalog.all) {
            assertEquals(63_221_984L, voice.sizeBytes, voice.id)
            assertEquals(expectedJsonSizes[voice.id], voice.jsonSizeBytes, voice.id)
            assertEquals(expectedOnnxSha[voice.id], voice.onnxSha256, voice.id)
            assertEquals(expectedJsonSha[voice.id], voice.onnxJsonSha256, voice.id)
            assertTrue(hex64.matches(voice.onnxSha256), "onnx sha is not sha256: ${voice.id}")
            assertTrue(hex64.matches(voice.onnxJsonSha256), "json sha is not sha256: ${voice.id}")
            assertEquals(60, voice.approxSizeMb, voice.id)
        }
    }

    @Test
    fun `onnx digests are content sha256 not the xet hashes that broke downloads`() {
        // The HF resolve response carries both the LFS content digest
        // (`x-linked-etag`) and a storage hash (`x-xet-hash`). Pinning the
        // latter made every 63 MB download fail checksum verification.
        val xetHashes = setOf(
            "a75aaa81894398a3ae26c74745572e1a6d2e00d596170c321228cab03feff877",
            "d992435ce5372b495d270a000fee6f824f3553b8a668503dc736eb7dfa0a4125",
            "18b3250b4f6efff0cee9210b3dc5262ae5b2acd3897646c1042569a226b1b122",
            "f00efd2c0e586f05d9b461d71d6395a0c6b94dc2b1b7ac0899d018cce9fe3732",
            "a4e99c788b679f3c804236d1f52da6bcd41d3c546feafca20e974e85cd727c4c",
        )
        for (voice in PiperVoiceCatalog.all) {
            assertFalse(voice.onnxSha256 in xetHashes, "xet storage hash pinned: ${voice.id}")
            assertFalse(voice.onnxSha256 == voice.onnxJsonSha256, voice.id)
        }
    }

    @Test
    fun `urls point at the voice folder and carry the voice id`() {
        val slugById = mapOf(
            "ru_RU-denis-medium" to "denis",
            "ru_RU-dmitri-medium" to "dmitri",
            "ru_RU-irina-medium" to "irina",
            "ru_RU-natasha-medium" to "natasha",
            "ru_RU-ruslan-medium" to "ruslan",
        )
        for (voice in PiperVoiceCatalog.all) {
            val slug = assertNotNull(slugById[voice.id])
            val base = "https://huggingface.co/rhasspy/piper-voices/resolve/main/ru/ru_RU/$slug/medium"
            assertEquals("$base/${voice.id}.onnx", voice.onnxUrl)
            assertEquals("$base/${voice.id}.onnx.json", voice.onnxJsonUrl)
            assertTrue(voice.onnxUrl.contains(voice.id))
            assertTrue(voice.onnxJsonUrl.contains(voice.id))
        }
    }

    @Test
    fun `unknown voice id is not found`() {
        assertNull(PiperVoiceCatalog.find("ru_RU-unknown-medium"))
        assertNull(PiperVoiceCatalog.find(""))
        assertNotNull(PiperVoiceCatalog.find("ru_RU-denis-medium"))
    }

    @Test
    fun `tokens txt follows the bundled format and phoneme_id_map order`() {
        val json = """
            {
              "audio": {"sample_rate": 22050},
              "phoneme_id_map": {
                "_": [0],
                "^": [1],
                " ": [3],
                "ц": [150],
                "ʲ": [164]
              }
            }
        """.trimIndent()

        val tokens = assertNotNull(PiperVoiceCatalog.tokensFromPhonemeIdMap(json))

        // A symbol separator is one space, exactly as in the bundled irina tokens.txt
        // (the space symbol itself therefore starts a line with two spaces).
        assertEquals("_ 0\n^ 1\n  3\nц 150\nʲ 164\n", tokens)
        assertFalse(tokens.contains('\t'), "separator must be a space, not a tab")
    }

    @Test
    fun `tokens generation drops symbols longer than one code point`() {
        val json = """
            {
              "phoneme_id_map": {
                "_": [0],
                "a": [14],
                "aɪ": [161],
                "oʊ": [165],
                "ц": [150]
              }
            }
        """.trimIndent()

        val tokens = assertNotNull(PiperVoiceCatalog.tokensFromPhonemeIdMap(json))

        assertEquals("_ 0\na 14\nц 150\n", tokens)
    }

    @Test
    fun `a map with only multi-codepoint symbols yields no tokens`() {
        assertNull(PiperVoiceCatalog.tokensFromPhonemeIdMap("""{"phoneme_id_map":{"aɪ":[161],"oʊ":[165]}}"""))
    }

    @Test
    fun `tokens generation rejects json without a usable phoneme_id_map`() {
        assertNull(PiperVoiceCatalog.tokensFromPhonemeIdMap("not json"))
        assertNull(PiperVoiceCatalog.tokensFromPhonemeIdMap("{}"))
        assertNull(PiperVoiceCatalog.tokensFromPhonemeIdMap("""{"phoneme_id_map":{}}"""))
        assertNull(PiperVoiceCatalog.tokensFromPhonemeIdMap("""{"phoneme_id_map":{"a":[]}}"""))
        assertNull(PiperVoiceCatalog.tokensFromPhonemeIdMap("""{"phoneme_id_map":{"a":["x"]}}"""))
    }

    @Test
    fun `effective voice falls back to the built-in irina when the choice is missing`() {
        val installed = setOf("ru_RU-irina-medium", "ru_RU-denis-medium")

        assertEquals(
            "ru_RU-denis-medium",
            PiperVoiceCatalog.effectiveVoiceId("ru_RU-denis-medium") { it in installed },
        )
        assertEquals(
            "ru_RU-irina-medium",
            PiperVoiceCatalog.effectiveVoiceId("ru_RU-natasha-medium") { it in installed },
        )
        assertEquals(
            "ru_RU-irina-medium",
            PiperVoiceCatalog.effectiveVoiceId("") { it in installed },
        )
        assertEquals(
            "ru_RU-irina-medium",
            PiperVoiceCatalog.effectiveVoiceId("ru_RU-future-medium") { it in installed },
        )
    }

    @Test
    fun `no installed voice means nothing to speak with`() {
        assertNull(PiperVoiceCatalog.effectiveVoiceId("ru_RU-denis-medium") { false })
    }
}
