package com.pusios.pots.devicecontrol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore

/** One HTTP request as the MCP endpoint sees it; headers are lower-cased. */
data class DeviceHttpRequest(
    val method: String,
    val headers: Map<String, String>,
    val body: String,
    val clientFingerprint: String? = null,
)

data class DeviceHttpResponse(
    val status: Int,
    val headers: Map<String, String> = emptyMap(),
    val body: String = "",
)

/**
 * The agent's MCP core: a dual-era Streamable HTTP endpoint.
 *
 * Modern requests (2026-07-28) are stateless: every request carries `_meta` with the protocol
 * version and client capabilities, the mirrored HTTP headers must match the body (a mismatch is
 * `400` + `HeaderMismatch`), and every result carries `resultType: "complete"`. Legacy clients
 * get the `initialize` handshake with an `Mcp-Session-Id` so the existing Pots MCP client keeps
 * working while it migrates.
 *
 * The endpoint is transport-agnostic on purpose: [DeviceAgentServer] adds mTLS around it, and
 * the tests drive it directly with crafted HTTP requests.
 */
class DeviceMcpEndpoint(
    private val announcement: DeviceAnnouncement,
    private val tools: DeviceToolRegistry,
    private val audit: DeviceAuditLog,
    private val clock: () -> Long = { System.currentTimeMillis() / 1000 },
    private val supportedVersions: List<String> = listOf(DeviceControlProtocol.VERSION),
    private val legacyVersions: List<String> = listOf("2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05"),
    /** Idle lifetime of a legacy `Mcp-Session-Id`; sessions are stateless state we can forget. */
    private val legacySessionTtlSeconds: Long = 30 * 60L,
    /** Inbound request budget: refuses bursts beyond the protocol defaults with `429`. */
    private val rateLimiter: DeviceRateLimiter = DeviceRateLimiter(
        DeviceControlProtocol.MAX_REQUESTS_PER_WINDOW,
        DeviceControlProtocol.RATE_LIMIT_WINDOW_SECONDS,
        clock,
    ),
    /** Concurrent `tools/call` executions; a fifth concurrent call gets `429` instead of a queue. */
    private val concurrentCalls: Semaphore = Semaphore(DeviceControlProtocol.MAX_CONCURRENT_CALLS),
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    /** Legacy `Mcp-Session-Id` → expiry in epoch seconds; written from the server's thread pool. */
    private val legacySessions = ConcurrentHashMap<String, Long>()

    fun handle(request: DeviceHttpRequest): DeviceHttpResponse {
        if (!rateLimiter.tryAcquire()) {
            return DeviceHttpResponse(
                status = 429,
                headers =
                mapOf(
                    "Content-Type" to "application/json",
                    "Retry-After" to rateLimiter.retryAfterSeconds().toString(),
                ),
                body =
                errorBody(
                    null,
                    RATE_LIMITED,
                    "Rate limit exceeded: at most ${DeviceControlProtocol.MAX_REQUESTS_PER_WINDOW} requests per " +
                        "${DeviceControlProtocol.RATE_LIMIT_WINDOW_SECONDS} seconds",
                ).toString(),
            )
        }
        val response = handleRequest(request)
        if (response.body.encodeToByteArray().size > DeviceControlProtocol.MAX_RESPONSE_BYTES) {
            return DeviceHttpResponse(
                status = 200,
                headers = mapOf("Content-Type" to "application/json"),
                body =
                errorBody(
                    null,
                    INTERNAL_ERROR,
                    "Response exceeds the agent limit of ${DeviceControlProtocol.MAX_RESPONSE_BYTES} bytes",
                ).toString(),
            )
        }
        return response
    }

    private fun handleRequest(request: DeviceHttpRequest): DeviceHttpResponse {
        if (request.method != "POST") {
            return DeviceHttpResponse(405, mapOf("Allow" to "POST"))
        }
        if (!request.headers["origin"].isNullOrBlank()) {
            // Native clients send no Origin; a browser page must never reach a LAN device.
            return DeviceHttpResponse(403, emptyMap(), "browser origins are not allowed")
        }
        if (request.body.encodeToByteArray().size > DeviceControlProtocol.MAX_REQUEST_BYTES) {
            return DeviceHttpResponse(413, emptyMap(), "request body too large")
        }
        val root =
            try {
                json.parseToJsonElement(request.body) as? JsonObject
            } catch (_: Exception) {
                null
            } ?: return rpcError(400, null, PARSE_ERROR, "Parse error")
        val id = root["id"]?.takeUnless { it is JsonNull }
        val method = (root["method"] as? JsonPrimitive)?.contentOrNull
            ?: return rpcError(400, id, INVALID_REQUEST, "Invalid request: missing method")
        val params = root["params"] as? JsonObject

        if (method == "initialize") return legacyInitialize(request, id, params)
        if (method == "notifications/initialized") return DeviceHttpResponse(202)

        // Route by the VALUE of MCP-Protocol-Version, not its presence. Legacy revisions
        // (2025-11-25 and older) oblige the client to send `MCP-Protocol-Version: <negotiated>`
        // on every request after `initialize`, and those requests carry no `_meta`: treating any
        // header as modern rejected spec-compliant legacy clients with `-32602`.
        val protocolHeader = request.headers["mcp-protocol-version"]
        val meta = params?.get("_meta") as? JsonObject
        val hasModernMeta = meta?.containsKey(META_PROTOCOL_VERSION) == true
        val isSupportedHeader = protocolHeader != null && protocolHeader in supportedVersions
        return when {
            hasModernMeta || isSupportedHeader -> handleModern(request, method, id, params, protocolHeader)

            protocolHeader == null || protocolHeader in legacyVersions -> handleLegacy(request, method, id, params)

            else ->
                rpcError(
                    status = 400,
                    id = id,
                    code = UNSUPPORTED_PROTOCOL_VERSION,
                    message = "Unsupported protocol version",
                    data =
                    buildJsonObject {
                        put("supported", JsonArray((supportedVersions + legacyVersions).map(::JsonPrimitive)))
                        put("requested", JsonPrimitive(protocolHeader))
                    },
                )
        }
    }

    private fun handleModern(
        request: DeviceHttpRequest,
        method: String,
        id: JsonElement?,
        params: JsonObject?,
        protocolHeader: String?,
    ): DeviceHttpResponse {
        val meta = params?.get("_meta") as? JsonObject
        val metaVersion = (meta?.get(META_PROTOCOL_VERSION) as? JsonPrimitive)?.contentOrNull
        if (metaVersion == null || meta?.containsKey(META_CLIENT_CAPABILITIES) != true) {
            return rpcError(
                400,
                id,
                INVALID_PARAMS,
                "Invalid params: _meta.${META_PROTOCOL_VERSION} and _meta.${META_CLIENT_CAPABILITIES} are required",
            )
        }
        if (protocolHeader != metaVersion) {
            return rpcError(
                400,
                id,
                HEADER_MISMATCH,
                "Header mismatch: MCP-Protocol-Version '$protocolHeader' does not match body value '$metaVersion'",
            )
        }
        val headerMethod = request.headers["mcp-method"]
        if (headerMethod != method) {
            return rpcError(
                400,
                id,
                HEADER_MISMATCH,
                "Header mismatch: Mcp-Method '${headerMethod.orEmpty()}' does not match body value '$method'",
            )
        }
        if (method == "tools/call") {
            val name = (params["name"] as? JsonPrimitive)?.contentOrNull
            val headerName = request.headers["mcp-name"]?.let(::decodeHeaderValue)
            if (name == null || headerName != name) {
                return rpcError(
                    400,
                    id,
                    HEADER_MISMATCH,
                    "Header mismatch: Mcp-Name '${headerName.orEmpty()}' does not match body value '${name.orEmpty()}'",
                )
            }
        }
        if (metaVersion !in supportedVersions) {
            return rpcError(
                status = 400,
                id = id,
                code = UNSUPPORTED_PROTOCOL_VERSION,
                message = "Unsupported protocol version",
                data =
                buildJsonObject {
                    put("supported", JsonArray(supportedVersions.map(::JsonPrimitive)))
                    put("requested", JsonPrimitive(metaVersion))
                },
            )
        }
        return dispatch(method, id, params, legacy = false)
    }

    private fun handleLegacy(
        request: DeviceHttpRequest,
        method: String,
        id: JsonElement?,
        params: JsonObject?,
    ): DeviceHttpResponse {
        val now = clock()
        evictExpiredSessions(now)
        val session = request.headers[SESSION_HEADER]
        if (legacySessions.isNotEmpty()) {
            if (session == null) {
                return rpcError(400, id, INVALID_REQUEST, "Invalid request: Mcp-Session-Id is required")
            }
            val expiresAt = legacySessions[session]
            if (expiresAt == null || now > expiresAt) {
                return rpcError(400, id, INVALID_REQUEST, "Invalid request: unknown Mcp-Session-Id")
            }
        }
        return dispatch(method, id, params, legacy = true)
    }

    private fun evictExpiredSessions(now: Long) {
        for (key in legacySessions.keys) {
            val expiresAt = legacySessions[key] ?: continue
            if (now > expiresAt) legacySessions.remove(key, expiresAt)
        }
    }

    private fun dispatch(
        method: String,
        id: JsonElement?,
        params: JsonObject?,
        legacy: Boolean,
    ): DeviceHttpResponse = when (method) {
        "server/discover" -> rpcResult(id, discoverResult())
        "tools/list" -> rpcResult(id, toolsListResult(legacy))
        "tools/call" -> callTool(id, params, legacy)
        else -> rpcError(404, id, METHOD_NOT_FOUND, "Method not found: $method")
    }

    private fun legacyInitialize(
        request: DeviceHttpRequest,
        id: JsonElement?,
        params: JsonObject?,
    ): DeviceHttpResponse {
        val requested = (params?.get("protocolVersion") as? JsonPrimitive)?.contentOrNull
        val negotiated = if (requested != null && requested in legacyVersions) requested else legacyVersions.first()
        val sessionId = DeviceCrypto.randomHex(24)
        legacySessions[sessionId] = clock() + legacySessionTtlSeconds
        val body =
            buildJsonObject {
                put("jsonrpc", JsonPrimitive("2.0"))
                put("id", id ?: JsonNull)
                put(
                    "result",
                    buildJsonObject {
                        put("protocolVersion", JsonPrimitive(negotiated))
                        put("capabilities", buildJsonObject { put("tools", buildJsonObject {}) })
                        put("serverInfo", serverInfo())
                        put("_meta", resultMeta())
                    },
                )
            }
        return DeviceHttpResponse(
            status = 200,
            headers = mapOf("Content-Type" to "application/json", RESPONSE_SESSION_HEADER to sessionId),
            body = body.toString(),
        )
    }

    private fun discoverResult(): JsonObject = buildJsonObject {
        put("resultType", JsonPrimitive("complete"))
        put("supportedVersions", JsonArray(supportedVersions.map(::JsonPrimitive)))
        put("capabilities", buildJsonObject { put("tools", buildJsonObject {}) })
        put("_meta", resultMeta())
        put(
            "instructions",
            JsonPrimitive(
                "Pots Device Agent for this ${announcement.os} device. Call device_info first. " +
                    "Tools with destructiveHint=true run with the agent user's privileges and need the " +
                    "owner's confirmation on the controller.",
            ),
        )
        put("ttlMs", JsonPrimitive(60_000))
        put("cacheScope", JsonPrimitive("private"))
    }

    private fun toolsListResult(legacy: Boolean): JsonObject = buildJsonObject {
        if (!legacy) put("resultType", JsonPrimitive("complete"))
        put(
            "tools",
            JsonArray(
                tools.list().map { tool ->
                    buildJsonObject {
                        put("name", JsonPrimitive(tool.name))
                        put("description", JsonPrimitive(tool.description))
                        put("inputSchema", tool.inputSchema)
                        put(
                            "annotations",
                            buildJsonObject {
                                put("readOnlyHint", JsonPrimitive(tool.readOnly))
                                put("destructiveHint", JsonPrimitive(tool.destructive))
                                put("idempotentHint", JsonPrimitive(false))
                                put("openWorldHint", JsonPrimitive(false))
                            },
                        )
                    }
                },
            ),
        )
        put("_meta", resultMeta())
        put("ttlMs", JsonPrimitive(60_000))
        put("cacheScope", JsonPrimitive("private"))
    }

    private fun callTool(
        id: JsonElement?,
        params: JsonObject?,
        legacy: Boolean,
    ): DeviceHttpResponse {
        val name = (params?.get("name") as? JsonPrimitive)?.contentOrNull
            ?: return rpcError(400, id, INVALID_PARAMS, "Invalid params: tools/call requires params.name")
        val tool =
            tools.find(name)
                ?: return rpcError(200, id, INVALID_PARAMS, "Invalid params: unknown tool '$name'")
        val arguments = params["arguments"] as? JsonObject ?: JsonObject(emptyMap())
        if (!concurrentCalls.tryAcquire()) {
            return rpcError(
                429,
                id,
                RATE_LIMITED,
                "Too many concurrent tool calls (limit ${DeviceControlProtocol.MAX_CONCURRENT_CALLS})",
            )
        }
        val startedAt = clock()
        val startedNanos = System.nanoTime()
        return try {
            val result = tool.handler(arguments)
            val durationMs = (System.nanoTime() - startedNanos) / 1_000_000
            audit.record(
                DeviceAuditEntry(
                    at = startedAt,
                    tool = name,
                    summary = summarize(arguments),
                    ok = true,
                    durationMs = durationMs,
                    destructive = tool.destructive,
                ),
            )
            rpcResult(id, toolResult(result.toString(), result, isError = false, legacy = legacy))
        } catch (e: Exception) {
            val durationMs = (System.nanoTime() - startedNanos) / 1_000_000
            audit.record(
                DeviceAuditEntry(
                    at = startedAt,
                    tool = name,
                    summary = summarize(arguments),
                    ok = false,
                    durationMs = durationMs,
                    error = e.message,
                    destructive = tool.destructive,
                ),
            )
            rpcResult(
                id,
                toolResult(e.message ?: "tool failed", null, isError = true, legacy = legacy),
            )
        } finally {
            concurrentCalls.release()
        }
    }

    private fun toolResult(
        text: String,
        structured: JsonObject?,
        isError: Boolean,
        legacy: Boolean,
    ): JsonObject = buildJsonObject {
        if (!legacy) put("resultType", JsonPrimitive("complete"))
        put(
            "content",
            JsonArray(
                listOf(
                    buildJsonObject {
                        put("type", JsonPrimitive("text"))
                        put("text", JsonPrimitive(text))
                    },
                ),
            ),
        )
        if (structured != null) put("structuredContent", structured)
        put("isError", JsonPrimitive(isError))
        put("_meta", resultMeta())
    }

    private fun resultMeta(): JsonObject = buildJsonObject {
        put("io.modelcontextprotocol/serverInfo", serverInfo())
        put(DeviceControlProtocol.META_DEVICE, json.encodeToJsonElement(DeviceAnnouncement.serializer(), announcement))
    }

    private fun serverInfo(): JsonObject = buildJsonObject {
        put("name", JsonPrimitive("Pots Device Agent"))
        put("version", JsonPrimitive(announcement.agent))
    }

    private fun rpcResult(
        id: JsonElement?,
        result: JsonObject,
    ): DeviceHttpResponse {
        val body =
            buildJsonObject {
                put("jsonrpc", JsonPrimitive("2.0"))
                put("id", id ?: JsonNull)
                put("result", result)
            }
        return DeviceHttpResponse(200, mapOf("Content-Type" to "application/json"), body.toString())
    }

    private fun rpcError(
        status: Int,
        id: JsonElement?,
        code: Int,
        message: String,
        data: JsonElement? = null,
    ): DeviceHttpResponse = DeviceHttpResponse(
        status,
        mapOf("Content-Type" to "application/json"),
        errorBody(id, code, message, data).toString(),
    )

    private fun errorBody(
        id: JsonElement?,
        code: Int,
        message: String,
        data: JsonElement? = null,
    ): JsonObject = buildJsonObject {
        put("jsonrpc", JsonPrimitive("2.0"))
        put("id", id ?: JsonNull)
        put(
            "error",
            buildJsonObject {
                put("code", JsonPrimitive(code))
                put("message", JsonPrimitive(message))
                if (data != null) put("data", data)
            },
        )
    }

    private fun summarize(arguments: JsonObject): String {
        val text = arguments.toString()
        return if (text.length <= 200) text else text.take(197) + "..."
    }

    companion object {
        const val META_PROTOCOL_VERSION = "io.modelcontextprotocol/protocolVersion"
        const val META_CLIENT_CAPABILITIES = "io.modelcontextprotocol/clientCapabilities"

        /** Request header names are lower-cased in [DeviceHttpRequest.headers]. */
        const val SESSION_HEADER = "mcp-session-id"
        const val RESPONSE_SESSION_HEADER = "Mcp-Session-Id"

        const val INVALID_REQUEST = -32600
        const val METHOD_NOT_FOUND = -32601
        const val INVALID_PARAMS = -32602
        const val PARSE_ERROR = -32700
        const val HEADER_MISMATCH = -32020
        const val UNSUPPORTED_PROTOCOL_VERSION = -32022
        const val RATE_LIMITED = -32029
        const val INTERNAL_ERROR = -32603

        private const val BASE64_PREFIX = "=?base64?"
        private const val BASE64_SUFFIX = "?="

        /** Decodes an `Mcp-Name` / `Mcp-Param-*` header value encoded with the base64 sentinel. */
        fun decodeHeaderValue(value: String): String = if (value.startsWith(BASE64_PREFIX) && value.endsWith(BASE64_SUFFIX)) {
            val payload = value.removePrefix(BASE64_PREFIX).removeSuffix(BASE64_SUFFIX)
            try {
                Base64.getDecoder().decode(payload).decodeToString()
            } catch (_: Exception) {
                value
            }
        } else {
            value
        }
    }
}
