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
 * The 3.24 save tools must be reachable without any settings dance: on by default, filed under the
 * FILES category (that is what the lazy-delivery index and `find_tools` show) and — the point of
 * the feature — registered even though the desktop never has a sandbox.
 */
class ContentSaveToolsRegistrationTest {

    private val saveToolNames = listOf(
        SaveToDownloadsTool.ID,
        SaveToNotesTool.ID,
        DownloadFileToDownloadsTool.ID,
    )

    private fun buildTools(appSettings: AppSettings): List<Tool> = buildAgentToolSet(
        appSettings = appSettings,
        memoryStore = MemoryStore(appSettings),
        taskStore = TaskStore(appSettings),
        mcpServerManager = McpServerManager(appSettings),
        potsikStage = PotsikStage(),
    ) {
        // Mirrors Platform.getAvailableTools: no sandbox state is consulted for the save tools.
        if (appSettings.isToolEnabled(SaveToDownloadsTool.ID)) add(SaveToDownloadsTool.create())
        if (appSettings.isToolEnabled(SaveToNotesTool.ID)) add(SaveToNotesTool.create(appSettings))
        if (appSettings.isToolEnabled(DownloadFileToDownloadsTool.ID)) {
            add(DownloadFileToDownloadsTool.create(DownloadsDirSink(defaultDownloadsDirectory())))
        }
    }

    @Test
    fun `the save tools are enabled by default`() {
        val names = buildTools(AppSettings(MapSettings())).map { it.schema.name }.toSet()

        val missing = saveToolNames.filterNot { it in names }
        assertTrue(missing.isEmpty(), "save tools must be registered with default settings: $missing")
    }

    @Test
    fun `turning a save tool off removes only that tool`() {
        val appSettings = AppSettings(MapSettings())
        appSettings.setToolEnabled(SaveToNotesTool.ID, false)

        val names = buildTools(appSettings).map { it.schema.name }.toSet()

        assertTrue(SaveToNotesTool.ID !in names)
        assertTrue(SaveToDownloadsTool.ID in names)
        assertTrue(DownloadFileToDownloadsTool.ID in names)
    }

    @Test
    fun `the save tools are filed under FILES in the tool index`() {
        val catalog = ToolCatalog(buildTools(AppSettings(MapSettings())))
        val filesGroup = catalog.groups().first { it.category == ToolCategory.FILES }
        val filedNames = filesGroup.tools.map { it.schema.name }

        val missing = saveToolNames.filterNot { it in filedNames }
        assertTrue(missing.isEmpty(), "save tools missing from the FILES category: $missing")
    }

    @Test
    fun `every save tool has a display definition and no per-tool switch is required off`() {
        val definitions = getPlatformToolDefinitions().filter { it.id in saveToolNames }

        assertEquals(saveToolNames.toSet(), definitions.map { it.id }.toSet(), "missing ToolInfo: chat would show a raw id")
        assertTrue(definitions.all { it.userToggleable }, "the Tools tab should offer a switch for each save tool")
        assertTrue(definitions.all { it.isEnabled }, "save tools ship enabled")
    }

    @Test
    fun `the download tool description tells the model to save instead of pasting`() {
        val tool = DownloadFileToDownloadsTool.create(DownloadsDirSink(defaultDownloadsDirectory()))
        val descriptions = buildTools(AppSettings(MapSettings()))
            .filter { it.schema.name in saveToolNames }
            .joinToString(" ") { it.schema.description }
            .lowercase()

        assertTrue(tool.schema.name == DownloadFileToDownloadsTool.ID)
        assertTrue("save" in descriptions, "save tools must mention saving: $descriptions")
        assertTrue(
            descriptions.contains("chat"),
            "the model must be told not to paste whole files into the chat: $descriptions",
        )
    }
}
