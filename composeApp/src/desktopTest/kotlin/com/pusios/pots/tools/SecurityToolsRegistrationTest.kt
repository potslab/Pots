package com.pusios.pots.tools

import com.pusios.pots.data.AppSettings
import com.pusios.pots.data.MemoryStore
import com.pusios.pots.data.TaskStore
import com.pusios.pots.getPlatformToolDefinitions
import com.pusios.pots.mcp.McpServerManager
import com.pusios.pots.network.tools.Tool
import com.pusios.pots.ui.potsik.PotsikStage
import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The 3.25 network/security tools must be reachable out of the box on every platform: enabled by
 * default, filed under NETWORK in the tool index, and exposed as per-tool switches in the Tools
 * tab with display names (a missing ToolInfo shows the raw id in chat).
 */
class SecurityToolsRegistrationTest {

    private val securityToolNames = listOf(
        NetworkScanTool.ID,
        NetworkProbeTool.ID,
        FileReputationTool.ID,
    )

    private fun buildTools(appSettings: AppSettings): List<Tool> = buildAgentToolSet(
        appSettings = appSettings,
        memoryStore = MemoryStore(appSettings),
        taskStore = TaskStore(appSettings),
        mcpServerManager = McpServerManager(appSettings),
        potsikStage = PotsikStage(),
    )

    @Test
    fun `the security tools are registered with default settings`() {
        val names = buildTools(AppSettings(MapSettings())).map { it.schema.name }.toSet()
        val missing = securityToolNames.filterNot { it in names }
        assertTrue(missing.isEmpty(), "security tools must be enabled by default: $missing")
    }

    @Test
    fun `turning one security tool off removes only that tool`() {
        val appSettings = AppSettings(MapSettings())
        appSettings.setToolEnabled(NetworkScanTool.ID, false)

        val names = buildTools(appSettings).map { it.schema.name }.toSet()

        assertTrue(NetworkScanTool.ID !in names)
        assertTrue(NetworkProbeTool.ID in names)
        assertTrue(FileReputationTool.ID in names)
    }

    @Test
    fun `the security tools are filed under NETWORK in the tool index`() {
        val catalog = ToolCatalog(buildTools(AppSettings(MapSettings())))
        val network = catalog.groups().first { it.category == ToolCategory.NETWORK }
        val names = network.tools.map { it.schema.name }
        assertEquals(securityToolNames.toSet(), names.toSet())
    }

    @Test
    fun `every security tool has a toggleable display definition and ships enabled`() {
        val definitions = getPlatformToolDefinitions().filter { it.id in securityToolNames }
        assertEquals(securityToolNames.toSet(), definitions.map { it.id }.toSet())
        assertTrue(definitions.all { it.userToggleable })
        assertTrue(definitions.all { it.isEnabled })
        assertTrue(definitions.all { it.nameRes != null && it.descriptionRes != null })
    }

    @Test
    fun `file_reputation reads the key from app settings and network_scan stays local by schema`() {
        val appSettings = AppSettings(MapSettings())
        appSettings.setVirusTotalApiKey("  secret-key  ")
        assertEquals("secret-key", appSettings.getVirusTotalApiKey())
        appSettings.setVirusTotalApiKey("")
        assertEquals("", appSettings.getVirusTotalApiKey())

        val tools = buildTools(appSettings).filter { it.schema.name in securityToolNames }
        val probe = tools.first { it.schema.name == NetworkProbeTool.ID }
        assertTrue("TLS" in probe.schema.description && "security headers" in probe.schema.description)
        val scan = tools.first { it.schema.name == NetworkScanTool.ID }
        assertTrue("LOCAL network" in scan.schema.description && "public" in scan.schema.description)
        val reputation = tools.first { it.schema.name == FileReputationTool.ID }
        assertTrue("confirm_upload" in reputation.schema.parameters.keys)
        assertTrue("public VirusTotal dataset" in reputation.schema.description, "the privacy warning must be in the tool description")
    }
}
