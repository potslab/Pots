// The QR code of the download link: structure (finder/timing/dark module), the auto-selected
// version and mask, and an exact module-for-module match against the reference encoder
// (python `qrcode`, byte mode, ECC M) for versions 1, 4, 7 and 10.

package com.pusios.pots.ui.qr

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QrCodeTest {

    private data class ReferenceCase(
        val text: String,
        val mask: Int,
        val version: Int,
        val rows: List<String>,
    )

    private fun referenceCases(): List<ReferenceCase> {
        val stream = javaClass.getResourceAsStream("/devicecontrol/qr_reference.txt")
        assertNotNull(stream, "qr_reference.txt must be on the test classpath")
        val blocks = stream.bufferedReader().readText().trim().split(Regex("\\n\\s*\\n"))
        return blocks.map { block ->
            val lines = block.trim().lines()
            val text = lines.first().removePrefix("TEXT ")
            val mask = lines[1].removePrefix("MASK ").toInt()
            val sizeParts = lines[2].removePrefix("SIZE ").split(" ")
            assertEquals(sizeParts[0].toInt() * 4 + 17, sizeParts[1].toInt(), "fixture version/size mismatch")
            ReferenceCase(text, mask, sizeParts[0].toInt(), lines.drop(3))
        }
    }

    @Test
    fun `matches the reference encoder module for module`() {
        val cases = referenceCases()
        assertEquals(4, cases.size)
        for (case in cases) {
            val code = assertNotNull(QrCode.encode(case.text, mask = case.mask), "encode failed for ${case.text}")
            assertEquals(case.version, code.version, "version for ${case.text}")
            assertEquals(case.rows.size, code.size, "size for ${case.text}")
            for (y in 0 until code.size) {
                val row = (0 until code.size).joinToString("") { x -> if (code.isDark(x, y)) "1" else "0" }
                assertEquals(case.rows[y], row, "row $y of ${case.text} (mask ${case.mask})")
            }
        }
    }

    @Test
    fun `a short link is version 1 with the standard finder patterns and timing lines`() {
        val code = assertNotNull(QrCode.encode("Привет"))

        assertEquals(1, code.version)
        assertEquals(21, code.size)
        // Three finder patterns: 7x7 dark border, white ring, 3x3 dark centre.
        assertTrue(code.isDark(0, 0) && code.isDark(6, 0) && code.isDark(0, 6))
        assertFalse(code.isDark(1, 1))
        assertTrue(code.isDark(3, 3))
        assertTrue(code.isDark(14, 0) && code.isDark(20, 6))
        assertTrue(code.isDark(0, 14) && code.isDark(6, 20))
        // Timing row and column alternate starting dark at even coordinates.
        for (i in 8 until 13) {
            assertEquals(i % 2 == 0, code.isDark(i, 6), "timing row at $i")
            assertEquals(i % 2 == 0, code.isDark(6, i), "timing column at $i")
        }
        // The fixed dark module sits just above the bottom-left finder.
        assertTrue(code.isDark(8, 21 - 8))
    }

    @Test
    fun `the chosen mask is deterministic and reproduced by a fixed-mask encode`() {
        val text = "http://192.168.1.40:47100/p/0123456789abcdef/agent.zip"
        val auto = assertNotNull(QrCode.encode(text))
        assertTrue(auto.mask in 0..7)
        val fixed = assertNotNull(QrCode.encode(text, mask = auto.mask))
        assertEquals(auto.size, fixed.size)
        for (y in 0 until auto.size) {
            for (x in 0 until auto.size) {
                assertEquals(auto.isDark(x, y), fixed.isDark(x, y))
            }
        }
        val again = assertNotNull(QrCode.encode(text))
        assertEquals(auto.mask, again.mask)
    }

    @Test
    fun `the version grows with the link length`() {
        val short = assertNotNull(QrCode.encode("http://a.b/c"))
        val medium = assertNotNull(QrCode.encode("http://192.168.1.40:47100/p/" + "0123456789abcdef" + "/agent.zip"))
        val long = assertNotNull(QrCode.encode("http://192.168.1.40:47100/p/" + "a".repeat(110) + "/agent.zip"))

        assertTrue(short.size <= medium.size)
        assertTrue(medium.size < long.size)
    }

    @Test
    fun `a link that does not fit the supported versions is rejected`() {
        assertNull(QrCode.encode("x".repeat(300)))
    }
}
