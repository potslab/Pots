package com.pusios.pots.ui.settings

import com.pusios.pots.build.SandboxHermesApi
import com.pusios.pots.build.SandboxHermesState
import com.pusios.pots.data.AgentBackend
import com.pusios.pots.data.BackendAuth
import com.pusios.pots.data.BackendConnection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The sheet must never let a chosen engine pass as working when this build answers with Pots. The
 * rule lives in the data layer (`SUPPORTED_AGENT_BACKENDS`); this pins what the user sees.
 */
class AgentBackendDraftTest {

    @Test
    fun `only the engines this build serves skip the not-supported warning`() {
        assertFalse(AgentBackendDraft(profileId = "p", backend = AgentBackend.POTS).unsupportedBackend)
        assertFalse(AgentBackendDraft(profileId = "p", backend = AgentBackend.HERMES).unsupportedBackend)
        assertTrue(AgentBackendDraft(profileId = "p", backend = AgentBackend.PI).unsupportedBackend)
        assertTrue(AgentBackendDraft(profileId = "p", backend = AgentBackend.OPENCODE).unsupportedBackend)
    }

    @Test
    fun `Pots stores no connection and any other engine keeps what was typed`() {
        assertNull(AgentBackendDraft(profileId = "p", backend = AgentBackend.POTS, baseUrl = "http://x:1").connection)

        val hermes = AgentBackendDraft(
            profileId = "p",
            backend = AgentBackend.HERMES,
            baseUrl = " http://127.0.0.1:8642 ",
            username = " pots ",
        )

        assertEquals("http://127.0.0.1:8642", hermes.connection?.baseUrl)
        assertEquals("pots", hermes.connection?.username)
    }

    // --- the sandbox fills the fields --------------------------------------

    private val ready = SandboxHermesState.Ready(BackendConnection(baseUrl = "http://127.0.0.1:8642"))

    @Test
    fun `choosing Hermes fills the sandbox address while the field is empty`() {
        val draft = AgentBackendDraft(profileId = "p", backend = AgentBackend.HERMES).withSandboxDefaults(ready)

        assertEquals("http://127.0.0.1:8642", draft.baseUrl)
        assertEquals(BackendAuth.BEARER, draft.auth)
    }

    @Test
    fun `an address typed by hand is never rewritten`() {
        val manual = AgentBackendDraft(
            profileId = "p",
            backend = AgentBackend.HERMES,
            baseUrl = "https://hermes.example",
            auth = BackendAuth.BASIC,
            username = "me",
        )

        assertEquals(manual, manual.withSandboxDefaults(ready))
    }

    @Test
    fun `Pots and a sandbox that is not ready keep the draft as it is`() {
        val pots = AgentBackendDraft(profileId = "p", baseUrl = "http://x:1")
        assertEquals(pots, pots.withSandboxDefaults(ready))

        val blank = AgentBackendDraft(profileId = "p", backend = AgentBackend.HERMES)
        assertEquals(blank, blank.withSandboxDefaults(SandboxHermesState.NotRunning))
    }

    // --- the sandbox key is handed over, never typed ------------------------

    private val api = SandboxHermesApi(port = 8642, key = "0123456789abcdef0123456789abcdef")

    @Test
    fun `the sandbox address gets the key Pots generated`() {
        val draft = AgentBackendDraft(profileId = "p", backend = AgentBackend.HERMES, baseUrl = "http://127.0.0.1:8642")

        assertEquals(api.key, sandboxSecretFor(draft, ready, api))
    }

    @Test
    fun `an external Hermes keeps the key its owner entered`() {
        val external = AgentBackendDraft(profileId = "p", backend = AgentBackend.HERMES, baseUrl = "https://hermes.example")

        assertNull(sandboxSecretFor(external, ready, api))
    }

    @Test
    fun `nothing is handed over without a running sandbox endpoint`() {
        val draft = AgentBackendDraft(profileId = "p", backend = AgentBackend.HERMES, baseUrl = "http://127.0.0.1:8642")

        assertNull(sandboxSecretFor(draft, SandboxHermesState.NotRunning, api))
        assertNull(sandboxSecretFor(draft, ready, api = null))
    }
}
