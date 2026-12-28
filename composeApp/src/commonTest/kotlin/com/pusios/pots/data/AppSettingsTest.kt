package com.pusios.pots.data

import com.pusios.pots.build.SandboxHermes
import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppSettingsTest {

    @Test
    fun `migration only runs once so deleted services stay deleted`() {
        val settings = MapSettings()
        val appSettings = AppSettings(settings)

        // Set up a legacy API key for OpenAI
        appSettings.setApiKey(Service.Gptunnel, "sk-test-key")

        // First run — migrates and adds the service
        appSettings.migrateConfiguredServicesIfNeeded()
        assertEquals(1, appSettings.getConfiguredServiceInstances().size)
        assertEquals(Service.Gptunnel.id, appSettings.getConfiguredServiceInstances()[0].serviceId)

        // User deletes the service
        appSettings.setConfiguredServiceInstances(emptyList())
        appSettings.removeInstanceSettings(Service.Gptunnel.id)
        assertTrue(appSettings.getConfiguredServiceInstances().isEmpty())

        // Second run — flag prevents re-migration, deleted service stays deleted
        appSettings.migrateConfiguredServicesIfNeeded()
        assertTrue(appSettings.getConfiguredServiceInstances().isEmpty())
    }

    @Test
    fun `Gptunnel credential persistence via instance settings`() {
        val settings = MapSettings()
        val appSettings = AppSettings(settings)

        val instanceId = appSettings.generateInstanceId(Service.Gptunnel.id)
        assertEquals("gptunnel", instanceId)

        appSettings.setInstanceApiKey(instanceId, "sk-ant-test-key")
        assertEquals("sk-ant-test-key", appSettings.getInstanceApiKey(instanceId))

        appSettings.setInstanceModelId(instanceId, "claude-sonnet-4-20250514")
        assertEquals("claude-sonnet-4-20250514", appSettings.getInstanceModelId(instanceId))
    }

    // --- sandbox Hermes api_server ----------------------------------------

    @Test
    fun `the sandbox api key is generated once and the port follows the pick`() {
        val appSettings = AppSettings(MapSettings())

        assertNull(appSettings.getSandboxHermesApi())

        val first = appSettings.ensureSandboxHermesApi()
        assertEquals(SandboxHermes.PREFERRED_API_PORT, first.port)
        assertEquals(SandboxHermes.KEY_LENGTH, first.key.length)
        // A second read keeps the key: rotating it would lock out every profile that stored it.
        assertEquals(first, appSettings.ensureSandboxHermesApi())
        assertEquals(first, appSettings.getSandboxHermesApi())

        val moved = appSettings.ensureSandboxHermesApi(port = 8643)
        assertEquals(8643, moved.port)
        assertEquals(first.key, moved.key)
        assertEquals(moved, appSettings.getSandboxHermesApi())
    }

    @Test
    fun `the sandbox api key never reaches a settings export`() {
        val appSettings = AppSettings(MapSettings())
        val api = appSettings.ensureSandboxHermesApi()

        val exported = appSettings.exportToJson(toolIds = emptyList()).toString()

        assertFalse(exported.contains("sandbox_hermes_api_key"))
        assertFalse(exported.contains(api.key))
    }

    // region Base URL v1 migration

    @Test
    fun `base URL migration appends v1 to plain host URL`() {
        val settings = MapSettings()
        val appSettings = AppSettings(settings)

        appSettings.setConfiguredServiceInstances(
            listOf(ServiceInstance("compat1", "openai-compatible")),
        )
        appSettings.setInstanceBaseUrl("compat1", "http://localhost:11434")

        appSettings.migrateBaseUrlsToV1PathIfNeeded()

        assertEquals("http://localhost:11434/v1", appSettings.getInstanceBaseUrl("compat1"))
    }

    @Test
    fun `base URL migration does not double-append v1`() {
        val settings = MapSettings()
        val appSettings = AppSettings(settings)

        appSettings.setConfiguredServiceInstances(
            listOf(ServiceInstance("compat1", "openai-compatible")),
        )
        appSettings.setInstanceBaseUrl("compat1", "http://localhost:11434/v1")

        appSettings.migrateBaseUrlsToV1PathIfNeeded()

        assertEquals("http://localhost:11434/v1", appSettings.getInstanceBaseUrl("compat1"))
    }

    // region Custom model

    @Test
    fun `effective model id uses custom when flag is on`() {
        val appSettings = AppSettings(MapSettings())
        val id = "compat1"
        appSettings.setInstanceModelId(id, "listed-model")
        appSettings.setInstanceCustomModelId(id, "glm-4.7-flash")
        assertEquals("listed-model", appSettings.getInstanceEffectiveModelId(id))
        appSettings.setInstanceUseCustomModel(id, true)
        assertEquals("glm-4.7-flash", appSettings.getInstanceEffectiveModelId(id))
        appSettings.setInstanceUseCustomModel(id, false)
        assertEquals("listed-model", appSettings.getInstanceEffectiveModelId(id))
    }

    @Test
    fun `custom model migration prefills custom id from list model without enabling flag`() {
        val appSettings = AppSettings(MapSettings())
        appSettings.setConfiguredServiceInstances(
            listOf(ServiceInstance("compat1", "openai-compatible")),
        )
        appSettings.setInstanceModelId("compat1", "my-local-model")

        appSettings.migrateCustomModelSettingsIfNeeded()

        assertFalse(appSettings.getInstanceUseCustomModel("compat1"))
        assertEquals("my-local-model", appSettings.getInstanceCustomModelId("compat1"))
        assertEquals("my-local-model", appSettings.getInstanceModelId("compat1"))
        assertEquals("my-local-model", appSettings.getInstanceEffectiveModelId("compat1"))

        // Second run is a no-op
        appSettings.setInstanceCustomModelId("compat1", "other")
        appSettings.migrateCustomModelSettingsIfNeeded()
        assertEquals("other", appSettings.getInstanceCustomModelId("compat1"))
    }

    @Test
    fun `removeInstanceSettings clears custom model keys`() {
        val appSettings = AppSettings(MapSettings())
        val id = "compat1"
        appSettings.setInstanceUseCustomModel(id, true)
        appSettings.setInstanceCustomModelId(id, "custom")
        appSettings.setInstanceModelId(id, "listed")
        appSettings.removeInstanceSettings(id)
        assertFalse(appSettings.getInstanceUseCustomModel(id))
        assertEquals("", appSettings.getInstanceCustomModelId(id))
        assertEquals("", appSettings.getInstanceModelId(id))
    }

    @Test
    fun `base URL migration handles trailing slash`() {
        val settings = MapSettings()
        val appSettings = AppSettings(settings)

        appSettings.setConfiguredServiceInstances(
            listOf(ServiceInstance("compat1", "openai-compatible")),
        )
        appSettings.setInstanceBaseUrl("compat1", "http://localhost:11434/")

        appSettings.migrateBaseUrlsToV1PathIfNeeded()

        assertEquals("http://localhost:11434/v1", appSettings.getInstanceBaseUrl("compat1"))
    }

    @Test
    fun `base URL migration preserves custom version path`() {
        val settings = MapSettings()
        val appSettings = AppSettings(settings)

        appSettings.setConfiguredServiceInstances(
            listOf(ServiceInstance("compat1", "openai-compatible")),
        )
        appSettings.setInstanceBaseUrl("compat1", "https://my-provider.com/api/v1")

        appSettings.migrateBaseUrlsToV1PathIfNeeded()

        assertEquals("https://my-provider.com/api/v1", appSettings.getInstanceBaseUrl("compat1"))
    }

    @Test
    fun `base URL migration skips non-OpenAI-compatible instances`() {
        val settings = MapSettings()
        val appSettings = AppSettings(settings)

        appSettings.setConfiguredServiceInstances(
            listOf(ServiceInstance("gptunnel", "gptunnel")),
        )
        appSettings.setInstanceBaseUrl("gptunnel", "https://api.openai.com")

        appSettings.migrateBaseUrlsToV1PathIfNeeded()

        // Should not be modified
        assertEquals("https://api.openai.com", appSettings.getInstanceBaseUrl("gptunnel"))
    }

    @Test
    fun `base URL migration only runs once`() {
        val settings = MapSettings()
        val appSettings = AppSettings(settings)

        appSettings.setConfiguredServiceInstances(
            listOf(ServiceInstance("compat1", "openai-compatible")),
        )
        appSettings.setInstanceBaseUrl("compat1", "http://localhost:11434")

        appSettings.migrateBaseUrlsToV1PathIfNeeded()
        assertEquals("http://localhost:11434/v1", appSettings.getInstanceBaseUrl("compat1"))

        // Reset to a plain URL — second run should NOT migrate
        appSettings.setInstanceBaseUrl("compat1", "http://other-host:8080")
        appSettings.migrateBaseUrlsToV1PathIfNeeded()
        assertEquals("http://other-host:8080", appSettings.getInstanceBaseUrl("compat1"))
    }

    @Test
    fun `base URL migration also migrates legacy per-service key`() {
        val settings = MapSettings()
        val appSettings = AppSettings(settings)

        appSettings.setConfiguredServiceInstances(emptyList())
        appSettings.setBaseUrl(Service.OpenAICompatible, "http://localhost:11434")

        appSettings.migrateBaseUrlsToV1PathIfNeeded()

        assertEquals("http://localhost:11434/v1", appSettings.getBaseUrl(Service.OpenAICompatible))
    }

    @Test
    fun `base URL migration skips blank base URLs`() {
        val settings = MapSettings()
        val appSettings = AppSettings(settings)

        appSettings.setConfiguredServiceInstances(
            listOf(ServiceInstance("compat1", "openai-compatible")),
        )
        // Don't set a base URL — it should remain blank
        assertFalse(settings.getBoolean("base_url_v1_migration_complete", false))

        appSettings.migrateBaseUrlsToV1PathIfNeeded()

        assertEquals("", appSettings.getInstanceBaseUrl("compat1"))
        assertTrue(settings.getBoolean("base_url_v1_migration_complete", false))
    }

    // endregion

    @Test
    fun `migration adds services with legacy API keys`() {
        val settings = MapSettings()
        val appSettings = AppSettings(settings)

        appSettings.setApiKey(Service.Gptunnel, "sk-test-key")
        appSettings.setApiKey(Service.Polza, "gemini-key")

        appSettings.migrateConfiguredServicesIfNeeded()

        val instances = appSettings.getConfiguredServiceInstances()
        assertEquals(2, instances.size)
        assertTrue(instances.any { it.serviceId == Service.Gptunnel.id })
        assertTrue(instances.any { it.serviceId == Service.Polza.id })
    }

    @Test
    fun `agent tuning defaults and persists`() {
        val appSettings = AppSettings(MapSettings())

        assertEquals(AgentTuning.Default, appSettings.getAgentTuning())

        val tuning = AgentTuning(
            maxToolIterations = 60,
            maxRepeatedToolCalls = 5,
            maxParallelToolCalls = 8,
            toolCallsPerMinute = 120,
            maxApiRetries = 4,
            autoCompact = false,
            compactThresholdPercent = 85,
            compactTargetPercent = 40,
            compactKeepRecentTurns = 6,
            reasoningEffort = ReasoningEffort.HIGH,
        )
        appSettings.setAgentTuning(tuning)

        assertEquals(tuning, appSettings.getAgentTuning())
    }

    @Test
    fun `agent tuning clamps unsafe values`() {
        val appSettings = AppSettings(MapSettings())

        appSettings.setAgentTuning(
            AgentTuning(
                maxToolIterations = 999,
                maxRepeatedToolCalls = 0,
                maxParallelToolCalls = 99,
                toolCallsPerMinute = 10_000,
                maxApiRetries = 99,
                compactThresholdPercent = 5,
                compactTargetPercent = 99,
                compactKeepRecentTurns = 0,
            ),
        )

        val tuning = appSettings.getAgentTuning()
        assertEquals(100, tuning.maxToolIterations)
        assertEquals(2, tuning.maxRepeatedToolCalls)
        assertEquals(16, tuning.maxParallelToolCalls)
        assertEquals(600, tuning.toolCallsPerMinute)
        assertEquals(5, tuning.maxApiRetries)
        assertEquals(30, tuning.compactThresholdPercent)
        assertEquals(30, tuning.compactTargetPercent)
        assertEquals(1, tuning.compactKeepRecentTurns)
    }

    // --- TTS engine defaults ---------------------------------------------

    @Test
    fun `tts engine defaults to Piper when nothing is saved`() {
        val appSettings = AppSettings(MapSettings())

        assertEquals(TtsEngine.Piper, appSettings.getTtsEngine())
        assertEquals(TtsEngine.Piper, appSettings.ttsEngineFlow.value)
    }

    @Test
    fun `a saved tts engine choice survives a restart`() {
        for (engine in TtsEngine.entries) {
            val storage = MapSettings()
            AppSettings(storage).setTtsEngine(engine)

            val restarted = AppSettings(storage)

            assertEquals(engine, restarted.getTtsEngine(), "a saved $engine must win over the default")
            assertEquals(engine, restarted.ttsEngineFlow.value)
        }
    }

    @Test
    fun `an unknown saved tts engine falls back to Piper`() {
        val storage = MapSettings()
        storage.putString(AppSettings.KEY_TTS_ENGINE, "SomeFutureEngine")

        assertEquals(TtsEngine.Piper, AppSettings(storage).getTtsEngine())
    }
}
