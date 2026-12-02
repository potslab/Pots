package com.pusios.pots.data

import com.russhwolf.settings.MapSettings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 3.22.0 backend model. Three things must hold and are pinned here: a profile written before this
 * release reads as Pots, the key never appears in anything a user can see or export, and the
 * address rule is the only thing that stops a save.
 */
class AgentBackendTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    /**
     * 3.21.x wrote the current profile shape without `backend`/`connection`/`hermesSessionId`, so
     * removing exactly those keys from a serialized profile reproduces an old `profile.json`
     * byte-for-byte in everything the decoder can see.
     */
    @Test
    fun `a profile written before the backend field reads as Pots`() {
        val raw = MapSettings()
        raw.putString(KEY_AGENT_PROFILES, legacyProfilesJson())
        val settings = AppSettings(raw)

        val profile = settings.getActiveAgentProfile()
        assertEquals(AgentBackend.POTS, profile.backend)
        assertNull(profile.connection)
        assertNull(profile.hermesSessionId)
        assertEquals("Потсик", profile.name)
    }

    @Test
    fun `the next save writes Pots explicitly and keeps the profile`() {
        val raw = MapSettings()
        raw.putString(KEY_AGENT_PROFILES, legacyProfilesJson())
        val settings = AppSettings(raw)
        val id = settings.getActiveAgentProfile().id

        settings.setAgentProfileSkillIds(id, setOf("notes"))

        val written = raw.getString(KEY_AGENT_PROFILES, "")
        assertTrue("\"backend\":\"POTS\"" in written, written)
        assertEquals(1, settings.getAgentProfiles().size)
        assertEquals(setOf("notes"), settings.getActiveAgentProfile().enabledSkillIds.toSet())
    }

    @Test
    fun `Pots needs no address and any other backend does`() {
        assertNull(validateBackend(AgentBackend.POTS, null))
        assertEquals(BackendValidationError.MISSING_BASE_URL, validateBackend(AgentBackend.HERMES, null))
        assertEquals(
            BackendValidationError.MISSING_BASE_URL,
            validateBackend(AgentBackend.HERMES, BackendConnection(baseUrl = "   ")),
        )
        assertEquals(
            BackendValidationError.INVALID_BASE_URL,
            validateBackend(AgentBackend.HERMES, BackendConnection(baseUrl = "127.0.0.1:8642")),
        )
        assertEquals(
            BackendValidationError.INVALID_BASE_URL,
            validateBackend(AgentBackend.HERMES, BackendConnection(baseUrl = "ftp://host")),
        )
        assertEquals(
            BackendValidationError.INVALID_BASE_URL,
            validateBackend(AgentBackend.HERMES, BackendConnection(baseUrl = "http://")),
        )
        assertNull(validateBackend(AgentBackend.HERMES, BackendConnection(baseUrl = "http://127.0.0.1:8642")))
        assertNull(validateBackend(AgentBackend.OPENCODE, BackendConnection(baseUrl = "https://hermes.lan:8443")))
    }

    @Test
    fun `basic authorization without a login is refused`() {
        assertEquals(
            BackendValidationError.MISSING_USERNAME,
            validateBackend(
                AgentBackend.HERMES,
                BackendConnection(baseUrl = "http://127.0.0.1:8642", auth = BackendAuth.BASIC),
            ),
        )
        assertNull(
            validateBackend(
                AgentBackend.HERMES,
                BackendConnection(baseUrl = "http://127.0.0.1:8642", username = "pots", auth = BackendAuth.BASIC),
            ),
        )
    }

    @Test
    fun `plaintext is only a warning outside loopback`() {
        assertFalse(BackendConnection(baseUrl = "http://127.0.0.1:8642").isPlaintextOverNetwork())
        assertFalse(BackendConnection(baseUrl = "http://localhost:8642").isPlaintextOverNetwork())
        assertFalse(BackendConnection(baseUrl = "http://[::1]:8642").isPlaintextOverNetwork())
        assertFalse(BackendConnection(baseUrl = "https://hermes.lan:8443").isPlaintextOverNetwork())
        assertTrue(BackendConnection(baseUrl = "http://192.168.1.10:8642").isPlaintextOverNetwork())
    }

    @Test
    fun `the key never reaches the profile json or a settings export`() {
        val raw = MapSettings()
        val settings = AppSettings(raw)
        val id = settings.getActiveAgentProfile().id

        assertTrue(settings.setAgentProfileBackend(id, AgentBackend.HERMES, BackendConnection(baseUrl = "http://127.0.0.1:8642")))
        settings.setAgentBackendSecret(id, PLACEHOLDER_SECRET)

        assertEquals(PLACEHOLDER_SECRET, settings.getAgentBackendSecret(id))
        val stored = raw.getString(KEY_AGENT_PROFILES, "")
        assertTrue("http://127.0.0.1:8642" in stored, stored)
        assertFalse(PLACEHOLDER_SECRET in stored)

        val exported = settings.exportToJson(toolIds = emptyList()).toString()
        assertFalse(PLACEHOLDER_SECRET in exported)
        assertFalse("backend_secret" in exported)
    }

    @Test
    fun `switching the backend keeps the profile identity and its history pointers`() {
        val raw = MapSettings()
        val settings = AppSettings(raw)
        val before = settings.getActiveAgentProfile()

        settings.setAgentProfileBackend(
            before.id,
            AgentBackend.HERMES,
            BackendConnection(baseUrl = "http://127.0.0.1:8642"),
        )

        val after = settings.getActiveAgentProfile()
        assertEquals(before.id, after.id)
        assertEquals(before.name, after.name)
        assertEquals(AgentBackend.HERMES, after.backend)
        assertEquals("http://127.0.0.1:8642", after.connection?.baseUrl)
    }

    @Test
    fun `a cloned profile carries the key and a deleted profile drops it`() {
        val raw = MapSettings()
        val settings = AppSettings(raw)
        val source = settings.getActiveAgentProfile()
        settings.setAgentProfileBackend(source.id, AgentBackend.HERMES, BackendConnection(baseUrl = "http://127.0.0.1:8642"))
        settings.setAgentBackendSecret(source.id, PLACEHOLDER_SECRET)

        val clone = assertNotNull(settings.createAgentProfile("Копия"))
        assertNotEquals(source.id, clone.id)
        assertEquals(PLACEHOLDER_SECRET, settings.getAgentBackendSecret(clone.id))

        assertTrue(settings.deleteAgentProfile(clone.id))
        assertEquals("", settings.getAgentBackendSecret(clone.id))
        assertEquals(PLACEHOLDER_SECRET, settings.getAgentBackendSecret(source.id))
    }

    @Test
    fun `a blank key clears the stored one instead of storing an empty string`() {
        val settings = AppSettings(MapSettings())
        val id = settings.getActiveAgentProfile().id
        settings.setAgentBackendSecret(id, PLACEHOLDER_SECRET)
        settings.setAgentBackendSecret(id, "  ")
        assertEquals("", settings.getAgentBackendSecret(id))
    }

    /**
     * Switching to Pots keeps the key: it is the owner's credential for a Hermes they already
     * configured, and a silent wipe would make switching back ask for it again. Deleting the
     * profile is the one action that removes it.
     */
    @Test
    fun `switching back to Pots keeps the stored key until the profile is deleted`() {
        val settings = AppSettings(MapSettings())
        val id = settings.getActiveAgentProfile().id
        settings.setAgentProfileBackend(id, AgentBackend.HERMES, BackendConnection(baseUrl = "http://127.0.0.1:8642"))
        settings.setAgentBackendSecret(id, PLACEHOLDER_SECRET)

        assertTrue(settings.setAgentProfileBackend(id, AgentBackend.POTS, null))

        assertEquals(AgentBackend.POTS, settings.getActiveAgentProfile().backend)
        assertEquals(PLACEHOLDER_SECRET, settings.getAgentBackendSecret(id))
    }

    @Test
    fun `this build serves the native engine and Hermes`() {
        assertEquals(setOf(AgentBackend.POTS, AgentBackend.HERMES), SUPPORTED_AGENT_BACKENDS)
        assertTrue(AgentBackend.POTS.isSupported)
        assertTrue(AgentBackend.HERMES.isSupported)
        assertFalse(AgentBackend.PI.isSupported)
        assertFalse(AgentBackend.OPENCODE.isSupported)
    }

    /** The current profile shape with the three 3.22.0 keys removed — what 3.21.x wrote. */
    private fun legacyProfilesJson(): String {
        val profile = AgentProfile(id = "default", name = "Потсик")
        val full = json.parseToJsonElement(json.encodeToString(AgentProfile.serializer(), profile)).jsonObject
        val legacy = full.filterKeys { it != "backend" && it != "connection" && it != "hermesSessionId" }
        return JsonArray(listOf(JsonObject(legacy))).toString()
    }

    private companion object {
        const val KEY_AGENT_PROFILES = "agent_profiles_json"

        /** A placeholder, not a credential: 16+ characters because a real key must be at least that. */
        const val PLACEHOLDER_SECRET = "test-key-placeholder-0001"
    }
}
