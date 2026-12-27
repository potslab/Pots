// The in-app entry to the agent setup screen (Settings → General → «Device agent»): the card is
// reachable without the agent notification (Android TV shows no notification actions; Android 13+
// hides the notification when POST_NOTIFICATIONS is denied), it reads the live consent state and
// its button opens DeviceAgentSetupActivity.

package com.pusios.pots.devicecontrol

import com.pusios.pots.ui.settings.DeviceAgentAccessibilityStatus
import com.pusios.pots.ui.settings.toDeviceAgentSettingsSummary
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

class DeviceAgentSettingsEntryTest {
    private val state =
        DeviceAgentSetupState(
            enrolled = true,
            enabled = true,
            running = true,
            port = 47100,
            deviceName = "Pixel 9",
            fingerprint = "ab".repeat(32),
            controllerId = "cid-1",
            privilege = "user",
            lastError = null,
            accessibilityConnected = true,
            accessibilityEnabled = true,
            screenCaptureActive = false,
        )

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

    private fun source(path: String): String {
        val file = File(repoRoot(), path)
        assertTrue(file.isFile, "missing $path")
        return file.readText()
    }

    @Test
    fun `the accessibility status separates off, enabled-in-settings and connected`() {
        assertEquals(DeviceAgentAccessibilityStatus.Off, DeviceAgentAccessibilityStatus.of(enabled = false, connected = false))
        assertEquals(
            DeviceAgentAccessibilityStatus.EnabledNotConnected,
            DeviceAgentAccessibilityStatus.of(enabled = true, connected = false),
        )
        assertEquals(
            DeviceAgentAccessibilityStatus.Connected,
            DeviceAgentAccessibilityStatus.of(enabled = true, connected = true),
        )
    }

    @Test
    fun `the settings summary follows the live agent and consent state`() {
        val summary = state.toDeviceAgentSettingsSummary()
        assertEquals(true, summary.enrolled)
        assertEquals(true, summary.running)
        assertEquals(47100, summary.port)
        assertEquals(true, summary.accessibilityEnabled)
        assertEquals(true, summary.accessibilityConnected)
        assertEquals(false, summary.screenCaptureActive)

        val revoked =
            state.toDeviceAgentSettingsSummary().copy(
                running = false,
                port = null,
                accessibilityConnected = false,
                accessibilityEnabled = true,
                screenCaptureActive = true,
            )
        assertEquals(false, revoked.running)
        assertEquals(
            DeviceAgentAccessibilityStatus.EnabledNotConnected,
            DeviceAgentAccessibilityStatus.of(revoked.accessibilityEnabled, revoked.accessibilityConnected),
        )
        assertEquals(true, revoked.screenCaptureActive)
    }

    @Test
    fun `settings general renders the card and its button opens the agent setup screen`() {
        val general = source("composeApp/src/commonMain/kotlin/com/pusios/pots/ui/settings/GeneralSettings.kt")
        assertTrue(general.contains("DeviceAgentSettingsCard()"), "Settings → General must show the device agent card")

        val card = source("composeApp/src/commonMain/kotlin/com/pusios/pots/ui/settings/DeviceAgentSettings.kt")
        assertTrue(card.contains("deviceAgentSettingsSummary()"), "the card reads the live state through the expect seam")
        assertTrue(card.contains("openDeviceAgentSetup()"), "the button must go through the expect seam")
        assertTrue(card.contains("ON_RESUME"), "the card refreshes when the screen resumes after a consent")

        val android = source("composeApp/src/androidMain/kotlin/com/pusios/pots/ui/settings/DeviceAgentSettings.android.kt")
        assertTrue(android.contains("DeviceAgentSetupState.read(context)"), android)
        assertTrue(android.contains("deviceAgentSetupIntent(context)"), "the button must open DeviceAgentSetupActivity")
    }

    @Test
    fun `platforms without the Android agent hide the card`() {
        val expected = mapOf(
            "composeApp/src/desktopMain/kotlin/com/pusios/pots/ui/settings/DeviceAgentSettings.desktopMain.kt" to "null",
            "composeApp/src/iosMain/kotlin/com/pusios/pots/ui/settings/DeviceAgentSettings.iosMain.kt" to "null",
            "composeApp/src/wasmJsMain/kotlin/com/pusios/pots/ui/settings/DeviceAgentSettings.wasmJsMain.kt" to "null",
        )
        for ((path, value) in expected) {
            val actual = source(path)
            assertTrue(
                actual.contains("actual fun deviceAgentSettingsSummary(): DeviceAgentSettingsSummary? = $value"),
                "$path must hide the card: $actual",
            )
            assertTrue(actual.contains("actual fun openDeviceAgentSetup(): Boolean = false"), "$path must refuse to open it: $actual")
        }
    }

    @Test
    fun `the card strings exist in English and Russian`() {
        val ids = listOf(
            "device_agent_settings_title",
            "device_agent_settings_body",
            "device_agent_settings_agent_running",
            "device_agent_settings_agent_stopped",
            "device_agent_settings_accessibility_on",
            "device_agent_settings_accessibility_pending",
            "device_agent_settings_accessibility_off",
            "device_agent_settings_screen_on",
            "device_agent_settings_screen_off",
            "device_agent_settings_open",
        )
        val en = source("composeApp/src/commonMain/composeResources/values/strings.xml")
        val ru = source("composeApp/src/commonMain/composeResources/values-ru/strings.xml")
        for (id in ids) {
            assertTrue(en.contains("name=\"$id\""), "missing EN string $id")
            assertTrue(ru.contains("name=\"$id\""), "missing RU string $id")
        }
        val ruTitle = ru.substringAfter("name=\"device_agent_settings_title\"").substringBefore("</string>")
        assertTrue(Regex("[А-Яа-я]").containsMatchIn(ruTitle), "RU title must be Russian: $ruTitle")
    }
}
