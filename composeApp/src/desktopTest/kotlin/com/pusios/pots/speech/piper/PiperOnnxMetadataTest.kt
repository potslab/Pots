package com.pusios.pots.speech.piper

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The ONNX metadata helper that repairs upstream Piper exports: sherpa-onnx
 * calls `_Exit(-1)` when `sample_rate`/`n_speakers` are missing from the
 * model's `metadata_props`, so the exact protobuf bytes and the idempotency of
 * the append matter.
 */
class PiperOnnxMetadataTest {

    private val dirs = mutableListOf<File>()

    @AfterTest
    fun tearDown() {
        dirs.forEach { it.deleteRecursively() }
    }

    private fun tempDir(): File = Files.createTempDirectory("piper-meta-test").toFile().also { dirs += it }

    @Test
    fun `varint encodes LEB128 across byte boundaries`() {
        assertContentEquals(byteArrayOf(0x00), PiperOnnxMetadata.varint(0))
        assertContentEquals(byteArrayOf(0x7F), PiperOnnxMetadata.varint(127))
        assertContentEquals(byteArrayOf(0x80.toByte(), 0x01), PiperOnnxMetadata.varint(128))
        assertContentEquals(byteArrayOf(0xAC.toByte(), 0x02), PiperOnnxMetadata.varint(300))
    }

    @Test
    fun `metadata entry is field 14 with key field 1 and value field 2`() {
        val bytes = PiperOnnxMetadata.entry("sample_rate", "22050")

        // tag 0x72 (field 14, wire type 2), inner length 20 = 0x14,
        // key: tag 0x0A, len 11, "sample_rate"; value: tag 0x12, len 5, "22050".
        val expected = byteArrayOf(0x72, 0x14, 0x0A, 0x0B) +
            "sample_rate".toByteArray() +
            byteArrayOf(0x12, 0x05) +
            "22050".toByteArray()
        assertContentEquals(expected, bytes)
    }

    @Test
    fun `lengths longer than 127 bytes use a multi-byte varint`() {
        val longValue = "я".repeat(100) // 200 UTF-8 bytes
        val bytes = PiperOnnxMetadata.entry("language", longValue)

        val parsed = parseEntries(bytes)
        assertEquals(1, parsed.size)
        assertEquals("language" to longValue, parsed.single())
        // inner = 0x0A 0x08 "language" (10) + 0x12 varint(200) value (203) = 213 = 0xD5 0x01
        assertEquals(0x72.toByte(), bytes[0])
        assertEquals(listOf(0xD5.toByte(), 0x01.toByte()), bytes.slice(1..2))
        assertEquals(0x0A.toByte(), bytes[3])
        assertEquals(0x08.toByte(), bytes[4])
        // value length 200 = 0xC8 0x01, not a single byte
        val valueTag = 3 + 1 + 1 + "language".toByteArray().size
        assertEquals(0x12.toByte(), bytes[valueTag])
        assertEquals(listOf(0xC8.toByte(), 0x01.toByte()), bytes.slice(valueTag + 1..valueTag + 2))
        assertEquals(200, longValue.toByteArray().size)
    }

    @Test
    fun `entries come from the voice json`() {
        val json = """
            {"audio":{"sample_rate":22050},"num_speakers":1,"language":{"name_english":"Russian"}}
        """.trimIndent()

        assertEquals(
            listOf(
                "sample_rate" to "22050",
                "n_speakers" to "1",
                "language" to "Russian",
                "comment" to "piper",
            ),
            PiperOnnxMetadata.entriesFromJson(json),
        )
        assertEquals(null, PiperOnnxMetadata.entriesFromJson("""{"phoneme_id_map":{"_":[0]}}"""))
        assertEquals(null, PiperOnnxMetadata.entriesFromJson("not json"))
    }

    @Test
    fun `denis json fixture yields the four metadata entries`() {
        val json = resourceText("/piper/ru_RU-denis-medium.onnx.json")

        val entries = assertNotNull(PiperOnnxMetadata.entriesFromJson(json))

        assertEquals(
            listOf(
                "sample_rate" to "22050",
                "n_speakers" to "1",
                "language" to "Russian",
                "comment" to "piper",
            ),
            entries,
        )
    }

    @Test
    fun `injectMetadata appends the entries once and is idempotent`() {
        val model = File(tempDir(), "ru_RU-test-medium.onnx")
        val raw = ByteArray(2048) { (it % 251).toByte() }
        model.writeBytes(raw)
        val entries = listOf("sample_rate" to "22050", "n_speakers" to "1")
        val patch = PiperOnnxMetadata.patchBytes(entries)

        assertFalse(PiperOnnxMetadata.hasMetadata(model))
        assertTrue(PiperOnnxMetadata.injectMetadata(model, entries))

        val patched = model.readBytes()
        assertContentEquals(raw + patch, patched)
        assertTrue(PiperOnnxMetadata.hasMetadata(model, "sample_rate"))
        assertTrue(PiperOnnxMetadata.hasMetadata(model, "n_speakers"))
        assertTrue(PiperOnnxMetadata.endsWithPatch(model, patch))
        assertEquals(listOf("sample_rate" to "22050", "n_speakers" to "1"), parseEntries(patch))

        val again = PiperOnnxMetadata.injectMetadata(model, entries)
        assertTrue(again)
        assertContentEquals(patched, model.readBytes(), "second call must not append a second copy")
        assertFalse(File(model.parentFile, "${model.name}.meta.part").exists())
    }

    @Test
    fun `a model that already has metadata is left untouched`() {
        val model = File(tempDir(), "ru_RU-old.onnx")
        val raw = "existing-bytes".toByteArray()
        val existingPatch = PiperOnnxMetadata.patchBytes(listOf("sample_rate" to "16000"))
        model.writeBytes(raw + existingPatch)

        assertTrue(PiperOnnxMetadata.injectMetadata(model, listOf("sample_rate" to "22050")))

        assertContentEquals(raw + existingPatch, model.readBytes())
    }

    @Test
    fun `injectMetadata on a missing file fails without creating it`() {
        val model = File(tempDir(), "absent.onnx")

        assertFalse(PiperOnnxMetadata.injectMetadata(model, listOf("sample_rate" to "22050")))
        assertFalse(model.exists())
    }

    /** Minimal protobuf reader for the appended `metadata_props` entries. */
    private fun parseEntries(bytes: ByteArray): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        var pos = 0
        while (pos < bytes.size) {
            val (tag, afterTag) = readVarint(bytes, pos)
            assertEquals(0x72, tag, "outer tag must be field 14 wire type 2")
            val (innerLen, afterLen) = readVarint(bytes, afterTag)
            val innerStart = afterLen
            val innerEnd = innerStart + innerLen
            var p = innerStart
            var key: String? = null
            var value: String? = null
            while (p < innerEnd) {
                val (innerTag, after) = readVarint(bytes, p)
                val (len, afterLen2) = readVarint(bytes, after)
                val text = String(bytes, afterLen2, len, Charsets.UTF_8)
                when (innerTag) {
                    0x0A -> key = text
                    0x12 -> value = text
                    else -> error("unexpected inner tag $innerTag")
                }
                p = afterLen2 + len
            }
            assertEquals(innerEnd, p)
            out += (assertNotNull(key) to assertNotNull(value))
            pos = innerEnd
        }
        return out
    }

    private fun readVarint(bytes: ByteArray, start: Int): Pair<Int, Int> {
        var result = 0
        var shift = 0
        var pos = start
        while (true) {
            val b = bytes[pos].toInt() and 0xFF
            pos++
            result = result or ((b and 0x7F) shl shift)
            if (b and 0x80 == 0) return result to pos
            shift += 7
        }
    }

    private fun resourceText(path: String): String = assertNotNull(javaClass.getResourceAsStream(path), "missing test resource $path").use { it.readBytes().decodeToString() }
}
