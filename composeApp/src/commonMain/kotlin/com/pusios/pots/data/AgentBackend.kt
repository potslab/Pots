package com.pusios.pots.data

import kotlinx.serialization.Serializable

/**
 * Which engine answers a profile's chat.
 *
 * POTS is the native Pots engine and the default, so a `profile.json` written before 3.22.0 (it
 * has no `backend` key) decodes as POTS — that absence IS the migration, no rewrite of stored
 * profiles is needed.
 */
@Serializable
enum class AgentBackend {
    POTS,
    HERMES,
    PI,
    OPENCODE,
}

/**
 * The engines this build can actually answer a chat with. Everything else is offered in the sheet
 * but served by Pots, and the sheet says so — a silent fallback would be exactly the lie the
 * profile invariant forbids. Hermes joined when its adapter landed: `HermesApiServerBackend`.
 */
val SUPPORTED_AGENT_BACKENDS: Set<AgentBackend> = setOf(AgentBackend.POTS, AgentBackend.HERMES)

/** True when choosing this engine would still be answered by Pots in this build. */
val AgentBackend.isSupported: Boolean get() = this in SUPPORTED_AGENT_BACKENDS

/** How the secret travels. The secret itself never lives in the profile: see [BackendConnection]. */
@Serializable
enum class BackendAuth {
    BEARER,
    BASIC,
}

/**
 * Where a non-native backend listens. Deliberately has no secret field: the key/password is stored
 * by `AppSettings` under `backend_secret_<profileId>`, so it cannot reach `profile.json`,
 * `profile.md`, a settings export or a log through this object.
 */
@Serializable
data class BackendConnection(
    /** `scheme://host:port`, no path. The sandbox is `http://127.0.0.1:<port api_server>`. */
    val baseUrl: String = "",
    /** BASIC needs a login and a login is not a secret, so it rides with the connection. */
    val username: String = "",
    /**
     * Kept for the connection model the sheet and the sandbox share. The 3.22.0 Hermes adapter
     * does not apply it: the sheet shows no switch, so no user can turn verification off, and the
     * client always verifies certificates. An imported profile that carries `false` is not
     * silently trusted — it is verified anyway.
     */
    val verifyTls: Boolean = true,
    val auth: BackendAuth = BackendAuth.BEARER,
)

/** What stops the UI from saving a backend. A null [validateBackend] means "may save". */
enum class BackendValidationError {
    MISSING_BASE_URL,
    INVALID_BASE_URL,
    MISSING_USERNAME,
}

/**
 * The single rule for every backend: a non-Pots profile must name an `http(s)://` address. BASIC
 * additionally needs a login, because a Basic header built from an empty user is not a connection
 * attempt — it is a 401 the user cannot explain.
 */
fun validateBackend(backend: AgentBackend, connection: BackendConnection?): BackendValidationError? {
    if (backend == AgentBackend.POTS) return null
    val baseUrl = connection?.baseUrl?.trim().orEmpty()
    if (baseUrl.isEmpty()) return BackendValidationError.MISSING_BASE_URL
    if (backendHostOf(baseUrl) == null) return BackendValidationError.INVALID_BASE_URL
    if (connection?.auth == BackendAuth.BASIC && connection.username.isBlank()) {
        return BackendValidationError.MISSING_USERNAME
    }
    return null
}

/**
 * True when the key would cross the network in clear text: `http://` to something that is not
 * loopback. The sandbox listens on loopback, so its plaintext address is not a risk; a LAN address
 * is the owner's deliberate choice and the UI warns instead of blocking it.
 */
fun BackendConnection.isPlaintextOverNetwork(): Boolean {
    val lower = baseUrl.trim().lowercase()
    if (!lower.startsWith("http://")) return false
    return backendHostOf(lower) !in LOOPBACK_HOSTS
}

private val LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost", "[::1]", "::1")

/** Host part of an `http(s)://host:port` address; null when the address is not one. */
private fun backendHostOf(baseUrl: String): String? {
    val lower = baseUrl.trim().lowercase()
    val afterScheme = when {
        lower.startsWith("https://") -> lower.removePrefix("https://")
        lower.startsWith("http://") -> lower.removePrefix("http://")
        else -> return null
    }
    val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
    val host = if (authority.startsWith("[")) {
        authority.substringBefore(']') + "]"
    } else {
        authority.substringBefore(':')
    }
    return host.takeIf { it.isNotBlank() && it.any { char -> char.isLetterOrDigit() } }
}
