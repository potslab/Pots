package com.pusios.pots.tools

import java.io.File
import java.io.RandomAccessFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * JVM file primitives behind `file_reputation`: the size guard must trip on `File.length()`
 * before any bytes are allocated, so a 65 MB file is refused without being read into the heap.
 */
class SecurityNetJvmTest {

    private fun tempDir(): File = File(System.getProperty("java.io.tmpdir"), "pots-security-net-${System.nanoTime()}").apply { mkdirs() }

    @Test
    fun `readLocalFilePath refuses files above maxBytes and reads exactly at the boundary`() {
        val dir = tempDir()
        try {
            val file = File(dir, "sample.bin")
            file.writeBytes(ByteArray(16) { it.toByte() })

            assertNull(readLocalFilePath(file.absolutePath, 15), "16 bytes must not fit a 15-byte budget")
            val bytes = readLocalFilePath(file.absolutePath, 16)
            assertTrue(bytes != null, "16 bytes must fit a 16-byte budget")
            assertEquals(16, bytes.size)
            assertEquals(16L, localFilePathSize(file.absolutePath))
            assertNull(readLocalFilePath(File(dir, "missing.bin").absolutePath, 1024))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `local file above the 64 MB hash limit is refused without reading it into memory`() {
        val dir = tempDir()
        try {
            val big = File(dir, "large.bin")
            // Sparse file: length is set without writing 64 MB of data.
            RandomAccessFile(big, "rw").use { it.setLength(FileReputationLimits.MAX_HASH_BYTES + 1) }

            assertEquals(FileReputationLimits.MAX_HASH_BYTES + 1, localFilePathSize(big.absolutePath))
            assertNull(readLocalFilePath(big.absolutePath, FileReputationLimits.MAX_HASH_BYTES))
        } finally {
            dir.deleteRecursively()
        }
    }
}
