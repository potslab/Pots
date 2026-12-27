// The Android agent compiles with `minSdk = 26` and runs from Android 10 (API 29), while plain
// JVM unit tests run on JDK 21 where every Java 9+ stream helper exists. A call that only landed
// in API 33 (InputStream.readNBytes/readAllBytes, transferTo) therefore passes here and fails on a
// real Android 10–12 phone, so the sources are checked directly against that deny-list.

package com.pusios.pots.devicecontrol

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

class AndroidAgentApiLevelTest {
    private fun repoRoot(): File {
        var current: File? = File("").absoluteFile
        repeat(8) {
            val candidate = current ?: return@repeat
            if (File(candidate, "androidApp/src/main/AndroidManifest.xml").isFile) return candidate
            current = candidate.parentFile
        }
        fail("cannot locate the repository root from ${File("").absolutePath}")
        error("unreachable")
    }

    @Test
    fun `android agent sources avoid stream helpers that need API 33 or newer`() {
        val dir = File(repoRoot(), "composeApp/src/androidMain/kotlin/com/pusios/pots/devicecontrol")
        val sources = dir.listFiles { file -> file.extension == "kt" }?.sortedBy { it.name }.orEmpty()
        assertTrue(sources.isNotEmpty(), "no androidMain device-control sources found in ${dir.absolutePath}")
        // From platforms/android-37.0/data/api-versions.xml: readNBytes/readAllBytes/transferTo are
        // since="33" (Files.readString/writeString since="36.1"); the agent's floor is 29.
        val forbidden = listOf("readNBytes(", "readAllBytes(", "transferTo(", "Files.readString", "Files.writeString")
        val hits = ArrayList<String>()
        for (source in sources) {
            val lines = source.readLines()
            for ((index, line) in lines.withIndex()) {
                if (line.trimStart().startsWith("//") || line.trimStart().startsWith("*")) continue
                for (token in forbidden) {
                    if (line.contains(token)) hits += "${source.name}:${index + 1}: $token"
                }
            }
        }
        assertTrue(hits.isEmpty(), "API 33+ helpers in androidMain: ${hits.joinToString("; ")}")
    }
}
