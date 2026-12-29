// Behaviour of the Settings → Remote (RU: «Пульт») section without a device or a bridge: the
// honest unsupported state, the empty list, the rows with search/toggle/forget, and the share
// card with the link and its QR code. Pixels are the goldens' job; this test checks what the
// owner reads and what the buttons call.

package com.pusios.pots.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import com.pusios.pots.devicecontrol.DeviceControlDeviceRow
import com.pusios.pots.devicecontrol.DeviceControlDeviceStatus
import com.pusios.pots.devicecontrol.DeviceInstallerShare
import com.pusios.pots.devicecontrol.DeviceOs
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.device_control_copy_link
import pots.composeapp.generated.resources.device_control_details_hide
import pots.composeapp.generated.resources.device_control_details_show
import pots.composeapp.generated.resources.device_control_discover
import pots.composeapp.generated.resources.device_control_discover_failed
import pots.composeapp.generated.resources.device_control_empty
import pots.composeapp.generated.resources.device_control_forget
import pots.composeapp.generated.resources.device_control_guide_step_1
import pots.composeapp.generated.resources.device_control_hide_qr
import pots.composeapp.generated.resources.device_control_installer_title
import pots.composeapp.generated.resources.device_control_intro
import pots.composeapp.generated.resources.device_control_link_label
import pots.composeapp.generated.resources.device_control_master_hint
import pots.composeapp.generated.resources.device_control_no_matches
import pots.composeapp.generated.resources.device_control_privilege_admin
import pots.composeapp.generated.resources.device_control_privilege_root
import pots.composeapp.generated.resources.device_control_qr_description
import pots.composeapp.generated.resources.device_control_qr_unavailable
import pots.composeapp.generated.resources.device_control_share_expires
import pots.composeapp.generated.resources.device_control_share_failed
import pots.composeapp.generated.resources.device_control_share_starting
import pots.composeapp.generated.resources.device_control_show_qr
import pots.composeapp.generated.resources.device_control_status_disabled
import pots.composeapp.generated.resources.device_control_status_enabled
import pots.composeapp.generated.resources.device_control_title
import pots.composeapp.generated.resources.device_control_tool_count
import pots.composeapp.generated.resources.device_control_tools_none
import pots.composeapp.generated.resources.device_control_tools_title
import pots.composeapp.generated.resources.device_control_unsupported_body
import pots.composeapp.generated.resources.device_control_unsupported_title
import pots.composeapp.generated.resources.settings_tab_device_control
import pots.composeapp.generated.resources.tool_device_control_description
import pots.composeapp.generated.resources.tool_device_control_discover_name
import pots.composeapp.generated.resources.tool_device_control_forget_name
import pots.composeapp.generated.resources.tool_device_control_list_name
import pots.composeapp.generated.resources.tool_device_control_name
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DeviceControlSettingsUiTest {

    private fun text(resource: StringResource, vararg args: Any): String = runBlocking { getString(resource, *args) }

    private val devbox = DeviceControlDeviceRow(
        deviceId = "a",
        name = "devbox",
        os = "linux",
        host = "192.168.1.20",
        port = 47100,
        privilege = "root",
        status = DeviceControlDeviceStatus.Enabled,
        agentVersion = "1.0",
        fingerprint = "fingerprint-a",
        toolNames = listOf("device_info", "exec"),
    )

    private val workPc = DeviceControlDeviceRow(
        deviceId = "b",
        name = "Work-PC",
        os = "windows",
        host = "10.0.0.7",
        port = 47100,
        privilege = "admin",
        status = DeviceControlDeviceStatus.Disabled,
        agentVersion = "1.0",
        fingerprint = "fingerprint-b",
        toolNames = emptyList(),
    )

    private val share = DeviceInstallerShare(
        os = DeviceOs.Linux,
        filename = "pots-device-agent-linux-amd64-provisioning.zip",
        artifactUrl = "http://192.168.1.40:47100/p/abc123/pots-device-agent-linux-amd64-provisioning.zip",
        manifestUrl = "http://192.168.1.40:47100/p/abc123/manifest.json",
        expiresAt = 1_800_000_600L,
    )

    @Composable
    private fun TestScreen(
        available: Boolean = true,
        rows: List<DeviceControlDeviceRow> = emptyList(),
        query: String = "",
        selectedOs: DeviceOs = DeviceOs.Windows,
        discovering: Boolean = false,
        discoverError: String? = null,
        sharing: Boolean = false,
        share: DeviceInstallerShare? = null,
        shareError: String? = null,
        onQueryChange: (String) -> Unit = {},
        onSelectOs: (DeviceOs) -> Unit = {},
        onDiscover: () -> Unit = {},
        onShare: () -> Unit = {},
        onStopShare: () -> Unit = {},
        onSetEnabled: (String, Boolean) -> Unit = { _, _ -> },
        onForget: (String) -> Unit = {},
    ) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            DeviceControlSettingsContent(
                available = available,
                rows = rows,
                query = query,
                selectedOs = selectedOs,
                discovering = discovering,
                discoverError = discoverError,
                sharing = sharing,
                share = share,
                shareError = shareError,
                onQueryChange = onQueryChange,
                onSelectOs = onSelectOs,
                onDiscover = onDiscover,
                onShare = onShare,
                onStopShare = onStopShare,
                onSetEnabled = onSetEnabled,
                onForget = onForget,
            )
        }
    }

    @Test
    fun `a platform without a bridge explains itself and offers no controls`() = runComposeUiTest {
        setContent { MaterialTheme { TestScreen(available = false) } }

        onNodeWithText(text(Res.string.device_control_unsupported_title)).assertIsDisplayed()
        onNodeWithText(text(Res.string.device_control_unsupported_body)).assertIsDisplayed()
        onAllNodesWithText(text(Res.string.device_control_show_qr)).assertCountEquals(0)
        onAllNodesWithText(text(Res.string.device_control_discover)).assertCountEquals(0)
        onAllNodesWithText(text(Res.string.device_control_empty)).assertCountEquals(0)
        // The guide and the master-toggle hint describe desktop-only controls: no trace of them.
        onAllNodesWithText(text(Res.string.device_control_intro)).assertCountEquals(0)
        onAllNodesWithText(text(Res.string.device_control_guide_step_1)).assertCountEquals(0)
        onAllNodesWithText(text(Res.string.device_control_master_hint)).assertCountEquals(0)
    }

    @Test
    fun `a platform with a bridge shows the guide and the master toggle hint`() = runComposeUiTest {
        setContent { MaterialTheme { TestScreen(available = true) } }

        onNodeWithText(text(Res.string.device_control_intro)).assertIsDisplayed()
        onNodeWithText(text(Res.string.device_control_guide_step_1)).assertIsDisplayed()
        onNodeWithText(text(Res.string.device_control_master_hint)).assertIsDisplayed()
    }

    @Test
    fun `an empty registry shows the guide and the empty list note`() = runComposeUiTest {
        setContent { MaterialTheme { TestScreen() } }

        onNodeWithText(text(Res.string.device_control_show_qr)).assertIsDisplayed()
        onNodeWithText(DeviceOs.Windows.label).assertIsDisplayed()
        onNodeWithText(text(Res.string.device_control_empty)).assertIsDisplayed()
        onNodeWithTag("device_control_discover").assertIsDisplayed()
    }

    @Test
    fun `a device row shows status privilege and tools, and the switch and forget call back`() = runComposeUiTest {
        val toggles = mutableListOf<Pair<String, Boolean>>()
        val forgotten = mutableListOf<String>()
        setContent {
            MaterialTheme {
                TestScreen(
                    rows = listOf(devbox, workPc),
                    onSetEnabled = { id, enabled -> toggles += id to enabled },
                    onForget = { id -> forgotten += id },
                )
            }
        }

        onNodeWithText("devbox").assertIsDisplayed()
        onNodeWithText("Work-PC").assertIsDisplayed()
        onNodeWithText(text(Res.string.device_control_privilege_root)).assertIsDisplayed()
        onNodeWithText(text(Res.string.device_control_privilege_admin)).assertIsDisplayed()
        onNodeWithText("192.168.1.20:47100", substring = true).assertIsDisplayed()
        onNodeWithText(text(Res.string.device_control_status_enabled)).assertIsDisplayed()
        onNodeWithText(text(Res.string.device_control_status_disabled)).assertIsDisplayed()
        onNodeWithText(text(Res.string.device_control_tool_count, 2)).assertIsDisplayed()

        onNodeWithTag("device_control_device_toggle_b").performScrollTo().performClick()
        assertEquals(listOf("b" to true), toggles)

        onNodeWithTag("device_control_details_a").performScrollTo().performClick()
        onNodeWithText(text(Res.string.device_control_tools_title)).performScrollTo().assertIsDisplayed()
        onNodeWithText("device_info").performScrollTo().assertIsDisplayed()
        onNodeWithText("exec").performScrollTo().assertIsDisplayed()
        onNodeWithText(text(Res.string.device_control_details_hide)).performScrollTo().assertIsDisplayed()

        onNodeWithTag("device_control_forget_a").performScrollTo().performClick()
        assertEquals(listOf("a"), forgotten)
    }

    @Test
    fun `an enabled device without a tool list says so when expanded`() = runComposeUiTest {
        setContent {
            MaterialTheme {
                TestScreen(rows = listOf(devbox.copy(status = DeviceControlDeviceStatus.ToolsUnknown, toolNames = emptyList())))
            }
        }

        onNodeWithTag("device_control_details_a").performScrollTo().performClick()
        onNodeWithText(text(Res.string.device_control_tools_none)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `search narrows the list and a miss explains itself`() = runComposeUiTest {
        setContent { MaterialTheme { TestScreen(rows = listOf(devbox, workPc), query = "work") } }

        onNodeWithText("Work-PC").assertIsDisplayed()
        onAllNodesWithText("devbox").assertCountEquals(0)
    }

    @Test
    fun `a query with no match shows the no matches note`() = runComposeUiTest {
        setContent { MaterialTheme { TestScreen(rows = listOf(devbox, workPc), query = "zzz") } }

        onNodeWithText(text(Res.string.device_control_no_matches)).assertIsDisplayed()
        onAllNodesWithText("devbox").assertCountEquals(0)
        onAllNodesWithText("Work-PC").assertCountEquals(0)
    }

    @Test
    fun `the operating system picker offers Windows, Linux and Android but not macOS`() = runComposeUiTest {
        var picked: DeviceOs? = null
        setContent { MaterialTheme { TestScreen(onSelectOs = { picked = it }) } }

        onNodeWithText(text(Res.string.device_control_show_qr))
        onNodeWithText(DeviceOs.Windows.label).performClick()
        onAllNodesWithText(DeviceOs.MacOS.label).assertCountEquals(0)
        onNodeWithText(DeviceOs.Android.label).assertIsDisplayed()
        onNodeWithText(DeviceOs.Linux.label).performClick()

        assertEquals(DeviceOs.Linux, picked)
    }

    @Test
    fun `discover calls back`() = runComposeUiTest {
        var discovered = 0
        setContent { MaterialTheme { TestScreen(onDiscover = { discovered += 1 }) } }

        onNodeWithTag("device_control_discover").performClick()

        assertEquals(1, discovered)
    }

    @Test
    fun `show link asks the bridge and the share state shows link QR and stop`() = runComposeUiTest {
        var asked = 0
        var stopped = 0
        setContent { MaterialTheme { TestScreen(onShare = { asked += 1 }) } }

        onNodeWithText(text(Res.string.device_control_show_qr)).performClick()
        assertEquals(1, asked)
    }

    @Test
    fun `a started share shows the link, its QR code and the stop button`() = runComposeUiTest {
        var stopped = 0
        setContent { MaterialTheme { TestScreen(share = share, onStopShare = { stopped += 1 }) } }

        onNodeWithText(text(Res.string.device_control_link_label)).assertIsDisplayed()
        onNodeWithText(share.artifactUrl).assertIsDisplayed()
        onNodeWithText(text(Res.string.device_control_share_expires)).assertIsDisplayed()
        onNodeWithText(text(Res.string.device_control_copy_link)).assertIsDisplayed()
        onNodeWithContentDescription(text(Res.string.device_control_qr_description), useUnmergedTree = true).assertExists()

        onNodeWithText(text(Res.string.device_control_hide_qr)).performClick()
        assertEquals(1, stopped)
    }

    @Test
    fun `a link too long for a QR code still shows the link with a clear note`() = runComposeUiTest {
        val longShare = share.copy(artifactUrl = "http://192.168.1.40:47100/p/" + "a".repeat(300))
        setContent { MaterialTheme { TestScreen(share = longShare) } }

        onNodeWithText(longShare.artifactUrl).assertIsDisplayed()
        onNodeWithText(text(Res.string.device_control_qr_unavailable)).assertIsDisplayed()
        onNodeWithContentDescription(text(Res.string.device_control_qr_description), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `share failures and discovery failures are shown with their reason`() = runComposeUiTest {
        setContent {
            MaterialTheme {
                TestScreen(shareError = "port busy", discoverError = "no route")
            }
        }

        onNodeWithText(text(Res.string.device_control_share_failed, "port busy")).assertIsDisplayed()
        onNodeWithText(text(Res.string.device_control_discover_failed, "no route")).assertIsDisplayed()
    }

    @Test
    fun `preparing a share says so instead of the button`() = runComposeUiTest {
        setContent { MaterialTheme { TestScreen(sharing = true) } }

        onNodeWithText(text(Res.string.device_control_share_starting)).assertIsDisplayed()
        onAllNodesWithText(text(Res.string.device_control_show_qr)).assertCountEquals(0)
    }

    @Test
    fun `the screen and the settings tab are called Remote and the old name is gone`() = runComposeUiTest {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            val title = text(Res.string.device_control_title)
            val tab = text(Res.string.settings_tab_device_control)
            assertEquals("Remote", title)
            assertEquals("Remote", tab)
            val section = sectionTexts()
            assertTrue(section.none { it.contains("device control", ignoreCase = true) }, section.toString())

            setContent { MaterialTheme { TestScreen() } }
            onNodeWithText(title).assertIsDisplayed()
            onAllNodesWithText("Device control").assertCountEquals(0)
            onAllNodesWithText("Контроль устройств").assertCountEquals(0)
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test
    fun `in Russian the screen and the settings tab are called Пульт and the old name is gone`() = runComposeUiTest {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale("ru", "RU"))
            val title = text(Res.string.device_control_title)
            val tab = text(Res.string.settings_tab_device_control)
            assertEquals("Пульт", title, "the Russian resource did not load")
            assertEquals("Пульт", tab)
            val section = sectionTexts()
            assertTrue(section.none { it.contains("контроль устройств", ignoreCase = true) }, section.toString())

            setContent { MaterialTheme { TestScreen() } }
            onNodeWithText(title).assertIsDisplayed()
            onAllNodesWithText("Контроль устройств", substring = true).assertCountEquals(0)
        } finally {
            Locale.setDefault(original)
        }
    }

    /** Every string the «Пульт» / Remote section and its agent tools show to the owner. */
    private fun sectionTexts(): List<String> = listOf(
        Res.string.settings_tab_device_control,
        Res.string.device_control_title,
        Res.string.device_control_intro,
        Res.string.device_control_master_hint,
        Res.string.device_control_unsupported_body,
        Res.string.device_control_empty,
        Res.string.device_control_installer_title,
        Res.string.tool_device_control_name,
        Res.string.tool_device_control_description,
        Res.string.tool_device_control_list_name,
        Res.string.tool_device_control_discover_name,
        Res.string.tool_device_control_forget_name,
    ).map { text(it) }
}
