package com.pusios.pots.build

import com.pusios.pots.data.BackendAuth
import com.pusios.pots.data.isPlaintextOverNetwork
import kotlinx.collections.immutable.toPersistentMap
import kotlinx.collections.immutable.toPersistentSet
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The sandbox's Hermes as a value the backend sheet can trust: a key that looks like a key, a
 * loopback-only address, and a state that says "install it" or "start it" instead of dressing a
 * missing agent up as a network failure.
 */
class SandboxHermesTest {

    private val api = SandboxHermesApi(port = 8642, key = "0123456789abcdef0123456789abcdef")

    @Test
    fun `the generated key is 32 lowercase hex characters`() {
        val key = SandboxHermes.generateKey(Random(7))

        assertEquals(SandboxHermes.KEY_LENGTH, key.length)
        assertTrue(key.all { it in "0123456789abcdef" }, key)
        assertNotEquals(key, SandboxHermes.generateKey(Random(8)))
    }

    @Test
    fun `the connection is loopback and bearer`() {
        val connection = SandboxHermes.connection(8642)

        assertEquals("http://127.0.0.1:8642", connection.baseUrl)
        assertEquals(BackendAuth.BEARER, connection.auth)
        // Loopback is the one place a bearer key over plain http is not a leak.
        assertFalse(connection.isPlaintextOverNetwork())
    }

    @Test
    fun `the key never reaches a log line`() {
        assertFalse(api.toString().contains(api.key))
        assertTrue(api.toString().contains("8642"))
    }

    // --- states -----------------------------------------------------------

    private fun buildState(
        environment: BuildEnvironmentState = BuildEnvironmentState.Ready,
        agents: Set<String> = setOf(BuildAgents.HERMES),
        panel: WebPanelStatus? = null,
    ): PotsBuildState = PotsBuildState(
        environment = environment,
        installedAgents = agents.toPersistentSet(),
        webPanels = if (panel == null) {
            emptyMap<String, WebPanelState>().toPersistentMap()
        } else {
            mapOf(WebPanels.HERMES to WebPanelState(WebPanels.HERMES, panel)).toPersistentMap()
        },
    )

    @Test
    fun `a sandbox that is not up is a state, not a connection error`() {
        val state = sandboxHermesState(
            buildState(environment = BuildEnvironmentState.NotInstalled),
            api,
        )

        assertEquals(SandboxHermesState.SandboxNotReady, state)
    }

    @Test
    fun `an installed sandbox without Hermes says it is not installed`() {
        assertEquals(SandboxHermesState.NotInstalled, sandboxHermesState(buildState(agents = emptySet()), api))
    }

    @Test
    fun `an installed Hermes that is not running says so`() {
        val state = sandboxHermesState(
            buildState(panel = WebPanelStatus.Failed("Hermes is not listening on 9120")),
            api,
        )

        assertEquals(SandboxHermesState.NotRunning, state)
    }

    @Test
    fun `a running Hermes is the address the sheet fills in`() {
        val state = sandboxHermesState(
            buildState(panel = WebPanelStatus.Running("http://127.0.0.1:9120")),
            api,
        )

        assertEquals(SandboxHermesState.Ready(SandboxHermes.connection(8642)), state)
    }

    @Test
    fun `a running gateway with no api port is not dialable`() {
        val state = sandboxHermesState(
            buildState(panel = WebPanelStatus.Running("http://127.0.0.1:9120")),
            api = null,
        )

        assertEquals(SandboxHermesState.NotRunning, state)
    }

    @Test
    fun `a platform without a sandbox shows nothing`() {
        assertEquals(SandboxHermesState.Unavailable, sandboxHermesState(buildState(), api, available = false))
    }
}
