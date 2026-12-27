// Android packaging facts of the device agent, checked against the manifest and string resources
// on disk so a dropped service / permission / TV entry / RU string fails the build instead of
// shipping silently.

package com.pusios.pots.devicecontrol

import java.io.File
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

class DeviceAgentManifestTest {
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

    private fun manifest(): String = File(repoRoot(), "androidApp/src/main/AndroidManifest.xml").readText()

    private fun strings(path: String): String {
        val file = File(repoRoot(), path)
        assertTrue(file.isFile, "missing $path")
        return file.readText()
    }

    @Test
    fun `the manifest declares the device agent service as an exported-false special use foreground service`() {
        val xml = manifest()
        val serviceStart = xml.indexOf("com.pusios.pots.devicecontrol.DeviceAgentService")
        assertTrue(serviceStart > 0, "DeviceAgentService must be declared in the manifest")
        val serviceBlock = xml.substring(serviceStart, minOf(xml.length, serviceStart + 600))
        assertTrue(serviceBlock.contains("android:exported=\"false\""), serviceBlock)
        assertTrue(serviceBlock.contains("android:foregroundServiceType=\"specialUse\""), serviceBlock)
        assertTrue(serviceBlock.contains("PROPERTY_SPECIAL_USE_FGS_SUBTYPE"), serviceBlock)
    }

    @Test
    fun `the manifest keeps the boot receiver and its permission for agent restore`() {
        val xml = manifest()
        assertTrue(xml.contains("android.permission.RECEIVE_BOOT_COMPLETED"), "boot restore needs RECEIVE_BOOT_COMPLETED")
        val receiver = xml.indexOf("com.pusios.pots.devicecontrol.DeviceAgentBootReceiver")
        assertTrue(receiver > 0, "DeviceAgentBootReceiver must be declared")
        val block = xml.substring(receiver, minOf(xml.length, receiver + 500))
        assertTrue(block.contains("android.intent.action.BOOT_COMPLETED"), block)
    }

    @Test
    fun `the manifest accepts provisioning deep links from a QR code`() {
        val xml = manifest()
        val scheme = xml.indexOf("android:scheme=\"potsdevice\"")
        assertTrue(scheme > 0, "potsdevice:// provision link must be routed to MainActivity")
        val block = xml.substring((scheme - 700).coerceAtLeast(0), scheme + 200)
        assertTrue(block.contains("android.intent.action.VIEW"), block)
        assertTrue(block.contains("BROWSABLE"), block)
        assertTrue(block.contains("android:host=\"provision\""), block)
    }

    private fun usesFeature(
        xml: String,
        name: String,
    ): String {
        val block = Regex("""<uses-feature[^>]*android:name="${Regex.escape(name)}"[^>]*/>""").find(xml)
        return assertNotNull(block, "uses-feature $name must be declared").value
    }

    @Test
    fun `the app launches on Android TV and does not require a touchscreen or leanback`() {
        val xml = manifest()
        assertTrue(xml.contains("android.intent.category.LEANBACK_LAUNCHER"), "TV home screen entry is missing")
        val leanback = usesFeature(xml, "android.software.leanback")
        assertTrue(leanback.contains("android:required=\"false\""), "leanback feature must be optional: $leanback")
        val touchscreen = usesFeature(xml, "android.hardware.touchscreen")
        assertTrue(touchscreen.contains("android:required=\"false\""), "TV boxes have no touchscreen: $touchscreen")
    }

    @Test
    fun `device agent notification strings exist in English and Russian`() {
        val ids = listOf("device_agent_channel_name", "device_agent_channel_description", "device_agent_notification_text")
        val en = strings("composeApp/src/androidMain/res/values/strings.xml")
        val ru = strings("composeApp/src/androidMain/res/values-ru/strings.xml")
        for (id in ids) {
            assertTrue(en.contains("name=\"$id\""), "missing EN string $id")
            assertTrue(ru.contains("name=\"$id\""), "missing RU string $id")
        }
        val ruChannel = ru.substringAfter("name=\"device_agent_channel_name\"").substringBefore("</string>")
        assertNotNull(ruChannel, "RU channel name must have a value")
        assertTrue(Regex("[А-Яа-я]").containsMatchIn(ruChannel), "RU channel name must be Russian: $ruChannel")
    }
}
