// The file mirror keeps the last session's ADB steps across a process restart: the ring buffer
// alone is gone when Android kills the app, which is exactly the session the owner wants to read.

package com.pusios.pots.adb

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AdbLogMirrorTest {

    private fun tempDir(): File = Files.createTempDirectory("pots-adb-log").toFile()

    @Test
    fun `the mirror keeps only the ring capacity and leaves no temp file`() {
        val file = File(tempDir(), "adb/adb-log.txt")
        val mirror = FileAdbLogMirror(file)
        val lines = (0 until PotsAdbLog.CAPACITY + 25).map { index -> "probe: line $index" }
        mirror.write(lines)

        val read = mirror.read()
        assertEquals(PotsAdbLog.CAPACITY, read.size)
        assertEquals("probe: line 25", read.first())
        assertEquals("probe: line ${PotsAdbLog.CAPACITY + 24}", read.last())
        assertFalse(File(file.parentFile, "${file.name}.tmp").exists())
    }

    @Test
    fun `a previous session is restored and new steps are mirrored`() {
        val file = File(tempDir(), "adb/adb-log.txt")
        file.parentFile.mkdirs()
        file.writeText(
            "connect: 192.168.1.50:5555 authorized\n" +
                "connect: 192.168.1.50:5555 authorized; trusted=true",
        )

        PotsAdbLog.attachMirror(FileAdbLogMirror(file))
        val restored = PotsAdbLog.snapshot()
        assertEquals(2, restored.size)
        assertEquals("connect", restored.first().step)
        assertEquals("192.168.1.50:5555 authorized", restored.first().message)
        assertEquals("192.168.1.50:5555 authorized; trusted=true", restored.last().message)

        PotsAdbLog.step("gate", "confirm denied: adb_shell")
        val mirrored = FileAdbLogMirror(file).read()
        assertEquals(3, mirrored.size)
        assertTrue(mirrored.last().contains("gate: confirm denied: adb_shell"))

        PotsAdbLog.clear()
        assertTrue(FileAdbLogMirror(file).read().isEmpty())
    }

    @Test
    fun `a missing mirror file reads as an empty log`() {
        val file = File(tempDir(), "adb/adb-log.txt")
        assertTrue(FileAdbLogMirror(file).read().isEmpty())
    }
}
