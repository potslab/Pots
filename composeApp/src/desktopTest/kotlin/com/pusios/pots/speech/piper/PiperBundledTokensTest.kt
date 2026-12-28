package com.pusios.pots.speech.piper

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * The bundled irina voice ships a hand-made tokens.txt. Generating tokens from
 * its own `onnx.json` with the code that serves downloaded voices must
 * reproduce that file byte for byte — proof the format and ordering match what
 * the runtime already accepts.
 */
class PiperBundledTokensTest {

    @Test
    fun `generated tokens txt matches the bundled irina tokens byte for byte`() {
        val assetDir = findAssetDir("androidApp/src/main/assets/piper/ru_RU-irina-medium")
        val json = File(assetDir, "ru_RU-irina-medium.onnx.json").readText()
        val expected = File(assetDir, "tokens.txt").readText()

        val generated = assertNotNull(PiperVoiceCatalog.tokensFromPhonemeIdMap(json))

        assertEquals(expected, generated)
        assertEquals(151, generated.trimEnd().lines().size)
        assertEquals(63_149_192L, File(assetDir, "ru_RU-irina-medium.onnx").length())
    }

    private fun findAssetDir(relative: String): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            val candidate = File(dir, relative)
            if (candidate.isDirectory) return candidate
            dir = dir.parentFile
        }
        error("bundled piper assets not found from ${System.getProperty("user.dir")}")
    }
}
