package com.pusios.pots.tools

import com.pusios.pots.crowd.CrowdController
import com.pusios.pots.crowd.CrowdSettings
import com.pusios.pots.data.AppSettings
import com.pusios.pots.data.MemoryStore
import com.pusios.pots.data.TaskStore
import com.pusios.pots.data.setCrowdSettings
import com.pusios.pots.mcp.McpServerManager
import com.pusios.pots.testutil.StubCrowdController
import com.pusios.pots.ui.potsik.PotsikStage
import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * «Толпа»: while the mode is on the main chat agent carries ONLY the four orchestration tools;
 * a crowd sub-agent keeps the ordinary set without the orchestration names; with the mode off
 * the set is exactly what it was before the mode existed.
 */
class CrowdAgentToolSetTest {

    private fun AppSettings.names(crowd: CrowdController?, forSubagent: Boolean = false): List<String> = buildAgentToolSet(
        appSettings = this,
        memoryStore = MemoryStore(this),
        taskStore = TaskStore(this),
        mcpServerManager = McpServerManager(this),
        profile = null,
        potsikStage = PotsikStage(),
        crowd = crowd,
        forSubagent = forSubagent,
    ).map { it.schema.name }

    @Test
    fun `crowd on - the main agent gets exactly the four orchestration tools`() {
        val settings = AppSettings(MapSettings()).apply { setCrowdSettings(CrowdSettings(enabled = true)) }

        val names = settings.names(StubCrowdController())

        assertEquals(CrowdTools.TOOL_NAMES, names.toSet())
        assertEquals(4, names.size, "only the crowd tools: $names")
    }

    @Test
    fun `crowd on - no ordinary tool reaches the main agent`() {
        val settings = AppSettings(MapSettings()).apply { setCrowdSettings(CrowdSettings(enabled = true)) }
        val controller = StubCrowdController()

        val main = settings.names(controller)
        val subagent = settings.names(controller, forSubagent = true)

        assertTrue(subagent.isNotEmpty(), "the sub-agent set must not be empty")
        assertTrue("get_local_time" in subagent, "ordinary tools stay with sub-agents: $subagent")
        assertTrue(main.none { it in subagent }, "the main agent must not keep any ordinary tool: $main")
    }

    @Test
    fun `crowd on - a sub-agent keeps the ordinary tools and never the crowd ones`() {
        val settings = AppSettings(MapSettings()).apply { setCrowdSettings(CrowdSettings(enabled = true)) }

        val names = settings.names(StubCrowdController(), forSubagent = true)

        assertTrue("get_local_time" in names, "ordinary tool missing: $names")
        assertTrue(CrowdTools.TOOL_NAMES.none { it in names }, "crowd tools leaked to a sub-agent: $names")
    }

    @Test
    fun `crowd off - the main agent keeps the full set exactly as before`() {
        val settings = AppSettings(MapSettings())

        val main = settings.names(StubCrowdController(enabled = false))
        val subagent = settings.names(StubCrowdController(enabled = false), forSubagent = true)

        assertEquals(subagent, main, "with the mode off the mode must not change the set at all")
        assertTrue("get_local_time" in main)
        assertFalse(CrowdTools.TOOL_NAMES.any { it in main }, "no crowd tool while disabled: $main")
    }

    @Test
    fun `switching the mode changes the very next tool set without rebuilding anything`() {
        val settings = AppSettings(MapSettings())
        val controller = StubCrowdController(enabled = false)
        val off = settings.names(controller)
        assertTrue("get_local_time" in off)

        settings.setCrowdSettings(CrowdSettings(enabled = true))
        val on = settings.names(controller)
        assertEquals(CrowdTools.TOOL_NAMES, on.toSet())

        settings.setCrowdSettings(CrowdSettings(enabled = false))
        assertEquals(off, settings.names(controller), "switching back restores the pre-crowd set")
    }
}
