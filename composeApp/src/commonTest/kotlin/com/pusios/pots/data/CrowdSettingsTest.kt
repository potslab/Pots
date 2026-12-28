package com.pusios.pots.data

import com.pusios.pots.crowd.CrowdPriority
import com.pusios.pots.crowd.CrowdSettings
import com.pusios.pots.crowd.CrowdTask
import com.pusios.pots.crowd.CrowdTaskStatus
import com.pusios.pots.crowd.CrowdTuningOverride
import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CrowdSettingsTest {

    private val toolIds = listOf("web_search", "get_local_time")

    @Test
    fun `crowd mode is off by default and inert`() {
        val appSettings = AppSettings(MapSettings())

        val crowd = appSettings.getCrowdSettings()

        assertFalse(crowd.enabled)
        assertFalse(appSettings.isCrowdEnabled())
        assertEquals(2, crowd.maxConcurrent)
        assertEquals(600, crowd.timeoutSeconds)
        assertEquals(50, crowd.maxQueue)
        assertEquals(CrowdSettings.DEFAULT_SUB_PROMPT, crowd.subPrompt)
        assertTrue(crowd.useProfiles)
        assertEquals(CrowdTuningOverride(), crowd.tuning)
    }

    @Test
    fun `numeric knobs are clamped on save`() {
        val appSettings = AppSettings(MapSettings())

        appSettings.setCrowdSettings(
            CrowdSettings(
                enabled = true,
                maxConcurrent = 99,
                timeoutSeconds = 5,
                maxQueue = 999,
                tuning = CrowdTuningOverride(toolCallsPerMinute = -3, maxRepeatedToolCalls = 1, maxToolIterations = 500, maxParallelToolCalls = 99, maxApiRetries = 9),
            ),
        )

        val stored = appSettings.getCrowdSettings()
        assertEquals(CrowdSettings.MAX_MAX_CONCURRENT, stored.maxConcurrent)
        assertEquals(CrowdSettings.MIN_TIMEOUT_SECONDS, stored.timeoutSeconds)
        assertEquals(CrowdSettings.MAX_MAX_QUEUE, stored.maxQueue)
        assertEquals(0, stored.tuning.toolCallsPerMinute)
        assertEquals(2, stored.tuning.maxRepeatedToolCalls)
        assertEquals(100, stored.tuning.maxToolIterations)
        assertEquals(16, stored.tuning.maxParallelToolCalls)
        assertEquals(5, stored.tuning.maxApiRetries)
    }

    @Test
    fun `override resolves against the agent tuning when fields are absent`() {
        val base = AgentTuning.Default
        val tuning = base.copy(maxToolIterations = 12)

        val inherited = CrowdTuningOverride().resolve(tuning)
        assertEquals(tuning, inherited)

        val overridden = CrowdTuningOverride(maxToolIterations = 7).resolve(tuning)
        assertEquals(7, overridden.maxToolIterations)
        assertEquals(base.maxRepeatedToolCalls, overridden.maxRepeatedToolCalls)
    }

    @Test
    fun `blank sub prompt is saved as the built-in default and reset restores it`() {
        val appSettings = AppSettings(MapSettings())

        appSettings.setCrowdSettings(CrowdSettings(enabled = true, subPrompt = "  "))
        assertEquals(CrowdSettings.DEFAULT_SUB_PROMPT, appSettings.getCrowdSettings().subPrompt)

        appSettings.setCrowdSettings(appSettings.getCrowdSettings().copy(subPrompt = "Custom prompt"))
        assertEquals("Custom prompt", appSettings.getCrowdSettings().subPrompt)

        appSettings.resetCrowdSubPrompt()
        assertEquals(CrowdSettings.DEFAULT_SUB_PROMPT, appSettings.getCrowdSettings().subPrompt)
    }

    @Test
    fun `export skips crowd while the mode is off and includes it when on`() {
        val appSettings = AppSettings(MapSettings())
        val offJson = appSettings.exportToJson(toolIds)
        assertFalse(offJson.containsKey("crowd_enabled"))
        assertFalse(ImportSection.CROWD in detectExportableSections(offJson))

        appSettings.setCrowdSettings(
            CrowdSettings(enabled = true, maxConcurrent = 3, subPrompt = "Sub", maxQueue = 10, tuning = CrowdTuningOverride(maxToolIterations = 9)),
        )
        val onJson = appSettings.exportToJson(toolIds)
        assertEquals(true, onJson["crowd_enabled"]?.let { (it as kotlinx.serialization.json.JsonPrimitive).content.toBoolean() })
        assertTrue(ImportSection.CROWD in detectExportableSections(onJson))
        assertTrue(ImportSection.CROWD in detectImportSections(onJson))

        val target = AppSettings(MapSettings())
        val errors = target.importFromJson(onJson, toolIds, sections = setOf(ImportSection.CROWD))

        assertEquals(0, errors)
        val imported = target.getCrowdSettings()
        assertTrue(imported.enabled)
        assertEquals(3, imported.maxConcurrent)
        assertEquals("Sub", imported.subPrompt)
        assertEquals(10, imported.maxQueue)
        assertEquals(9, imported.tuning.maxToolIterations)
        assertEquals(null, imported.tuning.maxApiRetries, "absent override stays inherited")
    }

    @Test
    fun `import with crowd section absent leaves existing crowd settings untouched`() {
        val source = AppSettings(MapSettings())
        val json = source.exportToJson(toolIds)
        val target = AppSettings(MapSettings())
        target.setCrowdSettings(CrowdSettings(enabled = true, maxConcurrent = 5))

        val errors = target.importFromJson(json, toolIds)

        assertEquals(0, errors)
        assertTrue(target.getCrowdSettings().enabled)
        assertEquals(5, target.getCrowdSettings().maxConcurrent)
    }

    @Test
    fun `tasks json survives a settings round trip`() {
        val appSettings = AppSettings(MapSettings())
        val raw = """{"version":1,"tasks":[]}"""
        appSettings.setCrowdTasksJson(raw)
        assertEquals(raw, appSettings.getCrowdTasksJson())
    }

    @Test
    fun `task elapsed seconds freeze after finish`() {
        val running = CrowdTask(
            id = "1",
            title = "T",
            brief = "B",
            status = CrowdTaskStatus.RUNNING,
            createdAt = 1_000,
            queuedAt = 1_000,
            startedAt = 2_000,
        )
        assertEquals(5, running.elapsedSeconds(7_000))
        assertEquals(3, running.copy(status = CrowdTaskStatus.COMPLETED, finishedAt = 5_000).elapsedSeconds(99_000))
    }

    @Test
    fun `priority wire parsing is case insensitive and rejects junk`() {
        assertEquals(CrowdPriority.HIGH, CrowdPriority.fromWire("HIGH"))
        assertEquals(CrowdPriority.NORMAL, CrowdPriority.fromWire("normal"))
        assertEquals(CrowdPriority.LOW, CrowdPriority.fromWire(" low "))
        assertEquals(null, CrowdPriority.fromWire("urgent"))
        assertEquals(null, CrowdPriority.fromWire(null))
    }
}
