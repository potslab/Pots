package com.pusios.pots.tools

import com.pusios.pots.data.AppSettings
import com.pusios.pots.data.miniapp.MiniAppRepository
import com.pusios.pots.data.miniapp.SettingsMiniAppPersistence
import com.pusios.pots.network.tools.Tool
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MiniAppDbToolTest {

    private val screen = """{"type":"column","children":[{"type":"text","value":"Notes"}]}"""

    private fun repository(): MiniAppRepository {
        val settings = AppSettings(MapSettings())
        return MiniAppRepository(settings, SettingsMiniAppPersistence(settings))
    }

    private suspend fun run(tool: Tool, vararg args: Pair<String, Any>): Map<*, *> = tool.execute(mapOf(*args)) as Map<*, *>

    @Test
    fun savingFromTheChatPutsTheAppInTheMenu() = runTest {
        val repository = repository()
        val tool: Tool = MiniAppDbTool.create(repository)

        val result = run(
            tool,
            "action" to "save",
            "app_id" to "chat-app",
            "name" to "Notes",
            "description" to "Quick notes",
            "screen" to screen,
        )

        assertEquals(true, result["success"], result["error"]?.toString())
        val app = assertNotNull(repository.get("chat-app"))
        assertEquals("Notes", app.name)
        assertEquals(1, app.screens.size)
        assertEquals(1, repository.versionCount("chat-app"))
        // The menu lists every visible app, so the app shows up right away.
        assertEquals(listOf("chat-app"), repository.pinnedApps().map { it.id })
        assertEquals("Notes", repository.launchTarget("chat-app")?.name)
    }

    @Test
    fun aSecondSaveFromTheChatBecomesTheLatestVersion() = runTest {
        val repository = repository()
        val tool: Tool = MiniAppDbTool.create(repository)
        run(tool, "action" to "save", "app_id" to "chat-app", "name" to "Notes v1", "screen" to screen)

        val result = run(tool, "action" to "save", "app_id" to "chat-app", "name" to "Notes v2", "screen" to screen)

        assertEquals(true, result["success"], result["error"]?.toString())
        assertEquals("Notes v2", repository.launchTarget("chat-app")?.name)
        assertEquals(listOf(2, 1), repository.versions("chat-app").map { it.version })
    }

    @Test
    fun savingWithoutAScreenOrAWebEntryIsRefused() = runTest {
        val repository = repository()
        val tool: Tool = MiniAppDbTool.create(repository)

        val result = run(tool, "action" to "save", "app_id" to "chat-app", "name" to "Empty")

        assertEquals(false, result["success"])
        assertNull(repository.get("chat-app"))
    }

    @Test
    fun savingAnUnparseableScreenIsRefused() = runTest {
        val repository = repository()
        val tool: Tool = MiniAppDbTool.create(repository)

        val result = run(
            tool,
            "action" to "save",
            "app_id" to "chat-app",
            "name" to "Broken",
            "screen" to """{"type": """,
        )

        assertEquals(false, result["success"])
        assertTrue(repository.get("chat-app") == null)
    }
}
