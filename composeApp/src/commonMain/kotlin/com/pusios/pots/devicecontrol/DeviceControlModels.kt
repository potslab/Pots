package com.pusios.pots.devicecontrol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Constants shared by the controller (the Pots app) and the Pots Device Agent.
 *
 * The agent is an MCP server speaking the stateless 2026-07-28 revision over Streamable HTTP.
 * LAN only in 3.26: the identity model (controller key pair, controller-signed client
 * certificates, pinned server certificates) is the relay-ready part and must not change when a
 * relay is added later.
 */
object DeviceControlProtocol {
    const val VERSION = "2026-07-28"
    const val MCP_PATH = "/mcp"
    const val DEFAULT_PORT = 47100
    const val SERVICE_TYPE = "_pots-agent._tcp.local"

    /** Vendor `_meta` key carrying [DeviceAnnouncement] on every agent result. */
    const val META_DEVICE = "io.pots/device"

    const val PROVISIONING_VERSION = 1
    const val PROVISIONING_TTL_SECONDS = 30 * 60L

    const val MAX_REQUEST_BYTES = 1_048_576

    /** Cap on one agent response body; a tool that would exceed it gets a clear error instead. */
    const val MAX_RESPONSE_BYTES = 524_288

    /** Requests accepted from one client in [RATE_LIMIT_WINDOW_SECONDS] before `429`. */
    const val MAX_REQUESTS_PER_WINDOW = 60
    const val RATE_LIMIT_WINDOW_SECONDS = 10L

    /** Concurrent `tools/call` executions an agent runs at once. */
    const val MAX_CONCURRENT_CALLS = 4
}

/** Operating systems the owner can pick an installer for. */
enum class DeviceOs(
    val wire: String,
    val label: String,
) {
    Windows("windows", "Windows"),
    Linux("linux", "Linux"),
    MacOS("macos", "macOS"),
    Android("android", "Android"),
    ;

    companion object {
        fun fromWire(value: String): DeviceOs? = entries.firstOrNull { it.wire == value }

        /**
         * The systems the Settings picker offers a provisioned agent package for. macOS is
         * deferred: the protocol knows the wire value, the picker and the UI copy do not offer it.
         */
        val selectable: List<DeviceOs> = listOf(Windows, Linux, Android)
    }
}

/** What the agent actually runs as; the UI and the tools report it honestly. */
enum class PrivilegeLevel(val wire: String) {
    User("user"),
    Admin("admin"),
    Root("root"),
    ;

    companion object {
        fun fromWire(value: String): PrivilegeLevel? = entries.firstOrNull { it.wire == value }
    }
}

/**
 * The provisioning block baked into an installer downloaded from one specific Pots installation.
 *
 * It carries only public material: the controller's public key and its self-signed controller
 * certificate (the trust anchor every provisioned agent checks client certificates against), a
 * one-time nonce and an expiry, signed by the controller's private key. The private key never
 * leaves the phone, so an installer copied to another phone still only works with the Pots
 * installation that issued it.
 */
@Serializable
data class DeviceProvisioning(
    val version: Int = DeviceControlProtocol.PROVISIONING_VERSION,
    @SerialName("installation_id") val installationId: String,
    @SerialName("controller_id") val controllerId: String,
    @SerialName("controller_public_key") val controllerPublicKey: String,
    @SerialName("controller_certificate") val controllerCertificate: String,
    @SerialName("issued_at") val issuedAt: Long,
    @SerialName("expires_at") val expiresAt: Long,
    val nonce: String,
    val signature: String = "",
) {
    /** The exact string the controller signs: canonical JSON without the signature field. */
    fun signingInput(): String = CanonicalJson.encode(JsonObject(DeviceControlJson.encode(this) - "signature"))
}

/** What a provisioned agent announces in mDNS TXT and in `_meta["io.pots/device"]`. No secrets. */
@Serializable
data class DeviceAnnouncement(
    /** Controller id (`cid`): the irreversible tag of the Pots installation that provisioned the agent. */
    val cid: String,
    /** Device id (`did`). */
    val did: String,
    /** SHA-256 of the agent's server certificate DER. */
    val fp: String,
    val os: String,
    val name: String,
    val privilege: String,
    val agent: String = "1.0",
    val proto: String = DeviceControlProtocol.VERSION,
) {
    fun toTxt(): Map<String, String> = mapOf(
        "cid" to cid,
        "did" to did,
        "fp" to fp,
        "os" to os,
        "name" to name,
        "privilege" to privilege,
        "agent" to agent,
        "proto" to proto,
    )

    companion object {
        fun fromTxt(txt: Map<String, String>): DeviceAnnouncement? {
            val cid = txt["cid"] ?: return null
            val did = txt["did"] ?: return null
            val fp = txt["fp"] ?: return null
            return DeviceAnnouncement(
                cid = cid,
                did = did,
                fp = fp,
                os = txt["os"].orEmpty(),
                name = txt["name"].orEmpty(),
                privilege = txt["privilege"].orEmpty(),
                agent = txt["agent"].orEmpty(),
                proto = txt["proto"].orEmpty(),
            )
        }
    }
}

/** A device as the controller knows it: discovered over LAN and verified by cid + pinned TLS. */
@Serializable
data class DeviceRecord(
    val host: String,
    val port: Int,
    val deviceId: String,
    val controllerId: String,
    val fingerprint: String,
    val name: String,
    val os: String,
    val privilege: String,
    val agentVersion: String = "",
    val lastSeenAt: Long = 0,
)

/** One entry of the agent's local audit log. */
@Serializable
data class DeviceAuditEntry(
    val at: Long,
    val tool: String,
    val summary: String,
    val ok: Boolean,
    val durationMs: Long,
    val error: String? = null,
    /** True when the tool was annotated destructive/shell: the audit log flags dangerous calls. */
    val destructive: Boolean = false,
)

/** Signed manifest of a downloadable installer: the signature covers the artifact hash. */
@Serializable
data class DeviceArtifactManifest(
    val os: String,
    val arch: String,
    val filename: String,
    val size: Long,
    val sha256: String,
    val provisioning: DeviceProvisioning,
    val signature: String = "",
) {
    fun signingInput(): String = CanonicalJson.encode(JsonObject(DeviceControlJson.encode(this) - "signature"))
}

/** Deterministic JSON: object keys sorted, no whitespace. Signatures cover exactly this text. */
object CanonicalJson {
    fun encode(element: JsonElement): String = when (element) {
        is JsonObject ->
            element.entries.sortedBy { it.key }.joinToString(",", "{", "}") { (key, value) ->
                JsonPrimitive(key).toString() + ":" + encode(value)
            }

        is JsonArray -> element.joinToString(",", "[", "]") { encode(it) }

        else -> element.toString()
    }
}

/** The one JSON configuration used for provisioning and manifests. */
object DeviceControlJson {
    val json =
        kotlinx.serialization.json.Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
            prettyPrint = false
        }

    fun encode(provisioning: DeviceProvisioning): JsonObject = json.encodeToJsonElement(DeviceProvisioning.serializer(), provisioning) as JsonObject

    fun encode(manifest: DeviceArtifactManifest): JsonObject = json.encodeToJsonElement(DeviceArtifactManifest.serializer(), manifest) as JsonObject
}
