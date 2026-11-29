package com.pusios.pots.ui.settings

import com.pusios.pots.data.AgentBackend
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
    fun `only the native engine is offered without the not-supported warning`() {
        assertFalse(AgentBackendDraft(profileId = "p", backend = AgentBackend.POTS).unsupportedBackend)
        assertTrue(AgentBackendDraft(profileId = "p", backend = AgentBackend.HERMES).unsupportedBackend)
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
}
