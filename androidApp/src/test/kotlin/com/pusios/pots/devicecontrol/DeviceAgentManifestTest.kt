// Android packaging facts of the device agent, checked against the manifest and string resources
// on disk so a dropped service / permission / TV entry / RU string fails the build instead of
// shipping silently.

package com.pusios.pots.devicecontrol

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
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

    @Test
    fun `the manifest declares the agent screen capture service and its consent activity`() {
        val xml = manifest()
        val service = xml.indexOf("com.pusios.pots.devicecontrol.DeviceAgentScreenService")
        assertTrue(service > 0, "DeviceAgentScreenService must be declared")
        val block = xml.substring(service, minOf(xml.length, service + 400))
        assertTrue(block.contains("android:exported=\"false\""), block)
        assertTrue(block.contains("android:foregroundServiceType=\"mediaProjection\""), block)
        assertTrue(
            xml.contains("android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION"),
            "a mediaProjection foreground service needs FOREGROUND_SERVICE_MEDIA_PROJECTION",
        )
        val consent = xml.indexOf("com.pusios.pots.devicecontrol.DeviceAgentScreenConsentActivity")
        assertTrue(consent > 0, "the consent activity must be declared: only an activity can raise MediaProjection consent")
        val consentBlock = xml.substring(consent, minOf(xml.length, consent + 400))
        assertTrue(consentBlock.contains("android:exported=\"false\""), consentBlock)
    }

    @Test
    fun `the manifest declares the accessibility service bound only by the system`() {
        val xml = manifest()
        val start = xml.indexOf("com.pusios.pots.devicecontrol.PotsAccessibilityService")
        assertTrue(start > 0, "PotsAccessibilityService must be declared")
        val block = xml.substring(start, minOf(xml.length, start + 900))
        assertTrue(block.contains("android:permission=\"android.permission.BIND_ACCESSIBILITY_SERVICE\""), block)
        assertTrue(block.contains("android.accessibilityservice.AccessibilityService"), block)
        assertTrue(block.contains("android:resource=\"@xml/accessibility_service_config\""), block)
        assertTrue(block.contains("android:label=\"@string/device_agent_accessibility_label\""), block)

        val config = File(repoRoot(), "androidApp/src/main/res/xml/accessibility_service_config.xml")
        assertTrue(config.isFile, "accessibility_service_config.xml is missing")
        val text = config.readText()
        assertTrue(text.contains("android:canPerformGestures=\"true\""), "gestures need canPerformGestures: $text")
        assertTrue(text.contains("android:canRetrieveWindowContent=\"true\""), "text input needs the focused field: $text")
        assertTrue(text.contains("@string/device_agent_accessibility_description"), text)
    }

    @Test
    fun `the manifest asks package visibility only for launcher apps and declares the setup screen`() {
        val xml = manifest()
        assertFalse(xml.contains("QUERY_ALL_PACKAGES"), "package visibility must stay scoped to the launcher query")
        val queriesStart = xml.indexOf("<queries>")
        val queriesEnd = xml.indexOf("</queries>")
        assertTrue(queriesStart in 0 until queriesEnd, "a <queries> block is required for app_list on Android 11+")
        val queries = xml.substring(queriesStart, queriesEnd)
        assertTrue(queries.contains("android.intent.action.MAIN"), queries)
        assertTrue(queries.contains("android.intent.category.LAUNCHER"), queries)

        val setup = xml.indexOf("com.pusios.pots.devicecontrol.DeviceAgentSetupActivity")
        assertTrue(setup > 0, "DeviceAgentSetupActivity must be declared")
        val setupBlock = xml.substring(setup, minOf(xml.length, setup + 300))
        assertTrue(setupBlock.contains("android:exported=\"false\""), setupBlock)
    }

    @Test
    fun `device agent consent screens and capture strings exist in English and Russian`() {
        val ids = listOf(
            "device_agent_open_setup",
            "device_agent_setup_title",
            "device_agent_setup_status_title",
            "device_agent_setup_running",
            "device_agent_setup_not_running",
            "device_agent_setup_not_enrolled",
            "device_agent_setup_accessibility_title",
            "device_agent_setup_accessibility_on",
            "device_agent_setup_accessibility_off",
            "device_agent_setup_accessibility_pending",
            "device_agent_setup_accessibility_body",
            "device_agent_setup_accessibility_open",
            "device_agent_setup_screen_title",
            "device_agent_setup_screen_on",
            "device_agent_setup_screen_off",
            "device_agent_setup_screen_body",
            "device_agent_setup_screen_grant",
            "device_agent_setup_screen_stop",
            "device_agent_setup_clipboard_note",
            "device_agent_screen_channel_name",
            "device_agent_screen_channel_description",
            "device_agent_screen_notification_text",
            "device_agent_screen_notification_active",
            "device_agent_screen_notification_stop",
            "device_agent_accessibility_label",
            "device_agent_accessibility_description",
        )
        val en = strings("composeApp/src/androidMain/res/values/strings.xml")
        val ru = strings("composeApp/src/androidMain/res/values-ru/strings.xml")
        for (id in ids) {
            assertTrue(en.contains("name=\"$id\""), "missing EN string $id")
            assertTrue(ru.contains("name=\"$id\""), "missing RU string $id")
        }
        val ruGrant = ru.substringAfter("name=\"device_agent_setup_screen_grant\"").substringBefore("</string>")
        assertTrue(Regex("[А-Яа-я]").containsMatchIn(ruGrant), "RU consent action must be Russian: $ruGrant")
    }
}
