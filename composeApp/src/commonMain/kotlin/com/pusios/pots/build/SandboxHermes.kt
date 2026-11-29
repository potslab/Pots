package com.pusios.pots.build

import com.pusios.pots.data.BackendAuth
import com.pusios.pots.data.BackendConnection
import kotlin.random.Random

/**
 * The Hermes Pots itself runs in the sandbox, as something a chat profile can dial.
 *
 * Port 9119 is *not* this: that is `hermes dashboard`, which serves a WebSocket behind a cookie
 * login and has no HTTP chat. The chat contract lives on Hermes' `api_server` platform (default
 * 8642, off unless enabled), which Pots enables here — see `docs/features/sandbox.md`.
 */
object SandboxHermes {

    /** `api_server`'s own default. Pots tries it first and moves on when it is taken. */
    const val PREFERRED_API_PORT = 8642

    /** Hermes reads the bearer key from this variable in `~/.hermes/.env`, never from its YAML. */
    const val KEY_ENV = "API_SERVER_KEY"

    /**
     * 32 hex characters. `api_server` refuses anything shorter than 16 and a placeholder by name,
     * so the key has to look like one a person could have generated.
     */
    const val KEY_LENGTH = 32

    private const val HEX = "0123456789abcdef"

    /** A key Pots generates on first need; the caller stores it, the app never shows it. */
    fun generateKey(random: Random = Random.Default): String = buildString(KEY_LENGTH) {
        repeat(KEY_LENGTH) { append(HEX[random.nextInt(HEX.length)]) }
    }

    /**
     * The connection a profile stores for the sandbox's Hermes: loopback and bearer.
     *
     * Bearer over plain `http://` is acceptable only on loopback — the sandbox shares the phone's
     * network namespace, so `127.0.0.1` is the phone itself and the key never crosses a wire. Any
     * other address would put the key on the network in clear text.
     */
    fun connection(port: Int): BackendConnection = BackendConnection(
        baseUrl = "http://127.0.0.1:$port",
        auth = BackendAuth.BEARER,
    )
}

/**
 * Where the sandbox's `api_server` listens and the key its `.env` carries.
 *
 * Deliberately not a data class: `toString()` is what reaches a log line, a crash report or a
 * debug print, and the key has no business in any of them. Equality is by port and key because
 * the runtime compares a stored value with the one it just picked.
 */
class SandboxHermesApi(val port: Int, val key: String) {
    override fun toString(): String = "SandboxHermesApi(port=$port)"

    override fun equals(other: Any?): Boolean = other is SandboxHermesApi && other.port == port && other.key == key

    override fun hashCode(): Int = 31 * port + key.hashCode()
}

/**
 * What the backend sheet says about the sandbox's Hermes.
 *
 * These are states, not errors: a sandbox that is not up or an agent that is not installed is a
 * thing to do next (start it, install it), and showing it as a connection failure would send the
 * owner looking for a network problem that does not exist.
 */
sealed interface SandboxHermesState {

    /** This platform has no sandbox at all (desktop, iOS, wasm) — the sheet shows nothing. */
    data object Unavailable : SandboxHermesState

    /** The Debian the agents live in is not installed yet, or is being installed. */
    data object SandboxNotReady : SandboxHermesState

    /** Debian is up; Hermes is not installed in it. The existing agent-install flow is the answer. */
    data object NotInstalled : SandboxHermesState

    /** Hermes is installed; its gateway is not running, so there is nothing to dial yet. */
    data object NotRunning : SandboxHermesState

    /** The gateway is up and the `api_server` port is known: this is the address to fill in. */
    data class Ready(val connection: BackendConnection) : SandboxHermesState
}

/**
 * The sandbox's Hermes as [state] and the stored [api] describe it.
 *
 * A panel that failed to start is [SandboxHermesState.NotRunning], never a network error: the
 * panel's own row is where the reason is read, and the backend sheet only needs to know that
 * there is nothing to dial.
 */
fun sandboxHermesState(
    state: PotsBuildState,
    api: SandboxHermesApi?,
    available: Boolean = true,
): SandboxHermesState {
    if (!available) return SandboxHermesState.Unavailable
    if (!state.isReady) return SandboxHermesState.SandboxNotReady
    if (BuildAgents.HERMES !in state.installedAgents) return SandboxHermesState.NotInstalled
    val running = state.webPanels[WebPanels.HERMES]?.status is WebPanelStatus.Running
    if (!running || api == null) return SandboxHermesState.NotRunning
    return SandboxHermesState.Ready(SandboxHermes.connection(api.port))
}
