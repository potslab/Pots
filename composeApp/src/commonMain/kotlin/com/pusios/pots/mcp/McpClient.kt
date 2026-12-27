package com.pusios.pots.mcp

import io.ktor.http.HttpHeaders
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** Protocol constants of the 2026-07-28 revision and the era detector that sits around them. */
object McpProtocol {
    /** Stateless revision: per-request `_meta`, no `initialize`, no `Mcp-Session-Id`. */
    const val VERSION_MODERN = "2026-07-28"

    /** Legacy handshake revision the client still speaks to servers that predate 2026-07-28. */
    const val VERSION_LEGACY = "2024-11-05"

    const val META_PROTOCOL_VERSION = "io.modelcontextprotocol/protocolVersion"
    const val META_CLIENT_INFO = "io.modelcontextprotocol/clientInfo"
    const val META_CLIENT_CAPABILITIES = "io.modelcontextprotocol/clientCapabilities"
    const val META_SERVER_INFO = "io.modelcontextprotocol/serverInfo"

    const val HEADER_PROTOCOL_VERSION = "MCP-Protocol-Version"
    const val HEADER_METHOD = "Mcp-Method"
    const val HEADER_NAME = "Mcp-Name"

    const val ERROR_HEADER_MISMATCH = -32020
    const val ERROR_MISSING_CLIENT_CAPABILITY = -32021
    const val ERROR_UNSUPPORTED_PROTOCOL_VERSION = -32022
    const val ERROR_METHOD_NOT_FOUND = -32601
    const val ERROR_INVALID_PARAMS = -32602

    /**
     * JSON-RPC errors only a 2026-07-28 server can mean: header mismatch, a missing client
     * capability and an unsupported protocol version. Everything else — `-32602` included — is
     * what a legacy server answers to an unknown `server/discover` on HTTP 400, so it must stay a
     * legacy signal rather than a dead end.
     */
    val MODERN_ERROR_CODES =
        setOf(
            ERROR_HEADER_MISMATCH,
            ERROR_MISSING_CLIENT_CAPABILITY,
            ERROR_UNSUPPORTED_PROTOCOL_VERSION,
        )

    private const val BASE64_PREFIX = "=?base64?"
    private const val BASE64_SUFFIX = "?="

    /**
     * Encodes a value for the mirrored HTTP headers (`Mcp-Name`, `Mcp-Param-*`): plain ASCII
     * passes through, anything else becomes `=?base64?{utf8}?=`.
     */
    @OptIn(ExperimentalEncodingApi::class)
    fun encodeHeaderValue(value: String): String {
        val plainAscii =
            value.isNotEmpty() &&
                value == value.trim() &&
                value.all { it.code in 0x21..0x7E || it == ' ' || it == '\t' } &&
                !(value.startsWith(BASE64_PREFIX) && value.endsWith(BASE64_SUFFIX))
        return if (plainAscii) value else BASE64_PREFIX + Base64.encode(value.encodeToByteArray()) + BASE64_SUFFIX
    }

    /** The newest modern version the server lists, or null when it only speaks legacy revisions. */
    fun chooseModernVersion(supported: List<String>): String? = supported.filter { it >= VERSION_MODERN }.maxOrNull()

    /** A modern JSON-RPC error carried by a non-2xx answer, if the body is one. */
    internal fun parseErrorBody(
        json: Json,
        body: String,
    ): JsonRpcError? = try {
        json.decodeFromString(JsonRpcResponse.serializer(), body).error
    } catch (_: Exception) {
        null
    }
}

/**
 * The headers of one request: `Accept`, the session id (legacy only), the server's configured
 * static headers, the 2026-07-28 mirrored request headers, and the OAuth token last.
 *
 * A configured `Authorization` header (the API key typed into the server card) is dropped when a
 * token is present: `header()` appends rather than replaces, so keeping both would send two
 * `Authorization` headers and the server would take the stale first one.
 */
internal fun mcpRequestHeaders(
    sessionId: String?,
    staticHeaders: Map<String, String>,
    token: String?,
    protocolVersion: String? = null,
    method: String? = null,
    name: String? = null,
): List<Pair<String, String>> = buildList {
    add("Accept" to "application/json, text/event-stream")
    if (sessionId != null) add("Mcp-Session-Id" to sessionId)
    staticHeaders.forEach { (key, value) ->
        if (token == null || !key.equals(HttpHeaders.Authorization, ignoreCase = true)) {
            add(key to value)
        }
    }
    if (protocolVersion != null) add(McpProtocol.HEADER_PROTOCOL_VERSION to protocolVersion)
    if (method != null) add(McpProtocol.HEADER_METHOD to method)
    if (name != null) add(McpProtocol.HEADER_NAME to McpProtocol.encodeHeaderValue(name))
    if (token != null) add(HttpHeaders.Authorization to "Bearer $token")
}

/** What the manager needs from a live connection; tests fake it, production uses [McpClient]. */
interface McpSession {
    suspend fun initialize()

    suspend fun listTools(): List<McpToolDefinition>

    suspend fun callTool(name: String, arguments: JsonObject): String

    fun close()
}

/** Which revision the server turned out to speak; decided on the first request and then fixed. */
enum class McpEra {
    /** 2026-07-28: stateless, per-request `_meta`, mirrored headers, `resultType`. */
    Modern,

    /** `initialize` handshake + `Mcp-Session-Id`. */
    Legacy,
}

/**
 * Streamable-HTTP JSON-RPC client for both protocol eras: one POST per request, JSON or
 * request-scoped SSE back.
 *
 * The client probes the server with `server/discover` (2026-07-28) and falls back to the
 * `initialize` handshake when the server answers like a legacy one — a `4xx` without a
 * recognized modern JSON-RPC error, or HTTP 200 with `-32601` for `server/discover`.
 * [McpEra] is cached for the lifetime of the client.
 *
 * [tokenProvider] is read on every request, so a token refreshed in the background applies to the
 * next call without rebuilding the client. A non-2xx answer throws [McpHttpException] carrying
 * the status and the `WWW-Authenticate` challenge — that pair is the only way to tell "log in"
 * apart from "the server is down".
 */
class McpClient(
    private val url: String,
    private val headers: Map<String, String>,
    private val tokenProvider: () -> String? = { null },
    private val transport: McpTransport = KtorMcpTransport(),
    private val clientName: String = "Pots",
    private val clientVersion: String = "1.0",
) : McpSession {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
        explicitNulls = false
    }

    private var sessionId: String? = null
    private var requestId = 0

    /** Null until the first round trip; fixed afterwards. */
    var era: McpEra? = null
        private set

    /** Version chosen for modern requests; [McpProtocol.VERSION_MODERN] unless the server listed another. */
    var protocolVersion: String = McpProtocol.VERSION_MODERN
        private set

    private fun nextId(): Int = ++requestId

    private sealed interface Outcome {
        class Ok(val response: JsonRpcResponse) : Outcome

        class ProtocolError(val error: JsonRpcError) : Outcome

        /** The server answered like a pre-2026-07-28 implementation; switch to the handshake. */
        data object LegacySignalled : Outcome

        class HttpFailure(val status: Int, val challenge: String?, val body: String) : Outcome
    }

    override suspend fun initialize() {
        if (era != null) return
        when (val outcome = runModern("server/discover", null, null)) {
            is Outcome.Ok -> {
                val error = outcome.response.error
                if (error != null) {
                    // A legacy server answers an unknown method with HTTP 200 and -32601.
                    if (error.code == McpProtocol.ERROR_METHOD_NOT_FOUND) {
                        era = McpEra.Legacy
                        legacyInitialize()
                    } else {
                        throw McpProtocolException("server/discover failed: ${error.message}")
                    }
                } else {
                    era = McpEra.Modern
                    negotiateFromDiscover(outcome.response.result)
                }
            }

            is Outcome.ProtocolError -> {
                if (outcome.error.code == McpProtocol.ERROR_UNSUPPORTED_PROTOCOL_VERSION) {
                    val chosen = McpProtocol.chooseModernVersion(supportedVersions(outcome.error))
                    if (chosen == null) {
                        era = McpEra.Legacy
                        legacyInitialize()
                    } else {
                        // Follow the server's list and confirm with a second discover.
                        protocolVersion = chosen
                        val retry = runModern("server/discover", null, null)
                        if (retry !is Outcome.Ok || retry.response.error != null) {
                            val detail =
                                when (retry) {
                                    is Outcome.Ok -> retry.response.error?.message
                                    is Outcome.ProtocolError -> retry.error.message
                                    is Outcome.HttpFailure -> "HTTP ${retry.status}"
                                    Outcome.LegacySignalled -> "legacy answer"
                                }
                            throw McpProtocolException("server/discover failed on $chosen: $detail")
                        }
                        era = McpEra.Modern
                        negotiateFromDiscover(retry.response.result)
                    }
                } else {
                    throw McpProtocolException("server/discover failed: ${outcome.error.message}")
                }
            }

            Outcome.LegacySignalled -> {
                era = McpEra.Legacy
                legacyInitialize()
            }

            is Outcome.HttpFailure -> {
                throw McpHttpException(outcome.status, outcome.challenge, outcome.body)
            }
        }
    }

    /** The server listed versions other than the one we asked with: follow its list. */
    private fun negotiateFromDiscover(result: JsonElement?) {
        val supported =
            try {
                result?.jsonObject?.get("supportedVersions")?.jsonArray?.map { it.jsonPrimitive.content }
            } catch (_: Exception) {
                null
            } ?: return
        val chosen = McpProtocol.chooseModernVersion(supported) ?: return
        // Only ever move forward: after an explicit negotiation the server's discover list must not
        // drag the chosen version back down.
        if (chosen > protocolVersion) protocolVersion = chosen
    }

    private fun supportedVersions(error: JsonRpcError): List<String> = try {
        error.data?.jsonObject?.get("supported")?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList()
    } catch (_: Exception) {
        emptyList()
    }

    private suspend fun legacyInitialize() {
        val params = buildJsonObject {
            put("protocolVersion", JsonPrimitive(McpProtocol.VERSION_LEGACY))
            put("capabilities", buildJsonObject {})
            put(
                "clientInfo",
                buildJsonObject {
                    put("name", JsonPrimitive(clientName))
                    put("version", JsonPrimitive(clientVersion))
                },
            )
        }
        val response = sendLegacy("initialize", params)
        if (response.error != null) {
            throw McpProtocolException("Initialize failed: ${response.error.message}")
        }
        // Send initialized notification (no id, no response expected)
        sendLegacyNotification("notifications/initialized")
    }

    private fun modernParams(
        params: JsonObject?,
        version: String,
    ): JsonObject = buildJsonObject {
        params?.forEach { (key, value) -> if (key != "_meta") put(key, value) }
        put(
            "_meta",
            buildJsonObject {
                put(McpProtocol.META_PROTOCOL_VERSION, JsonPrimitive(version))
                put(
                    McpProtocol.META_CLIENT_INFO,
                    buildJsonObject {
                        put("name", JsonPrimitive(clientName))
                        put("version", JsonPrimitive(clientVersion))
                    },
                )
                put(McpProtocol.META_CLIENT_CAPABILITIES, buildJsonObject {})
            },
        )
    }

    /** One modern POST; never throws for an HTTP status or a JSON-RPC error — it classifies them. */
    private suspend fun runModern(
        method: String,
        params: JsonObject?,
        name: String?,
    ): Outcome {
        val request =
            JsonRpcRequest(
                id = nextId(),
                method = method,
                params = modernParams(params, protocolVersion),
            )
        val requestHeaders =
            buildList {
                add("Content-Type" to "application/json")
                addAll(
                    mcpRequestHeaders(
                        sessionId = null,
                        staticHeaders = headers,
                        token = tokenProvider(),
                        protocolVersion = protocolVersion,
                        method = method,
                        name = name,
                    ),
                )
            }
        val response =
            transport.post(url, requestHeaders, json.encodeToString(JsonRpcRequest.serializer(), request))
        return classify(response)
    }

    private fun classify(response: McpHttpResponse): Outcome {
        if (response.status in 200..299) {
            val parsed =
                try {
                    if (response.header("content-type")?.contains("text/event-stream") == true) {
                        parseSseResponse(response.body)
                    } else {
                        json.decodeFromString(JsonRpcResponse.serializer(), response.body)
                    }
                } catch (e: McpProtocolException) {
                    throw e
                } catch (e: Exception) {
                    throw McpProtocolException("Unparsable JSON-RPC response: ${e.message ?: "decode error"}")
                }
            return Outcome.Ok(parsed)
        }
        val rpcError = McpProtocol.parseErrorBody(json, response.body)
        return when {
            rpcError != null && rpcError.code in McpProtocol.MODERN_ERROR_CODES -> Outcome.ProtocolError(rpcError)
            response.status == 400 || response.status == 404 || response.status == 405 -> Outcome.LegacySignalled
            else -> Outcome.HttpFailure(response.status, response.header("www-authenticate"), response.body.take(300))
        }
    }

    private fun parseSseResponse(sseText: String): JsonRpcResponse {
        // Parse SSE format: look for "data: " lines and find the JSON-RPC response
        val lines = sseText.lines()
        val dataLines = lines.filter { it.startsWith("data: ") }
        for (line in dataLines) {
            val data = line.removePrefix("data: ").trim()
            if (data.isEmpty()) continue
            try {
                return json.decodeFromString(JsonRpcResponse.serializer(), data)
            } catch (_: Exception) {
                // Not a valid JSON-RPC response, continue
            }
        }
        throw McpProtocolException("No valid JSON-RPC response found in SSE stream")
    }

    private suspend fun sendLegacy(
        method: String,
        params: JsonElement? = null,
    ): JsonRpcResponse {
        val request = JsonRpcRequest(id = nextId(), method = method, params = params)
        val requestBody = json.encodeToString(JsonRpcRequest.serializer(), request)
        val requestHeaders =
            buildList {
                add("Content-Type" to "application/json")
                addAll(mcpRequestHeaders(sessionId, headers, tokenProvider()))
            }

        val response = transport.post(url, requestHeaders, requestBody)
        if (response.status !in 200..299) {
            throw McpHttpException(
                status = response.status,
                wwwAuthenticate = response.header("www-authenticate"),
                body = response.body.take(300),
            )
        }

        // Track session ID from response
        response.header("mcp-session-id")?.let { sessionId = it }

        if (response.header("content-type")?.contains("text/event-stream") == true) {
            return parseSseResponse(response.body)
        }
        return try {
            json.decodeFromString(JsonRpcResponse.serializer(), response.body)
        } catch (e: Exception) {
            throw McpProtocolException("Unparsable JSON-RPC response: ${e.message ?: "decode error"}")
        }
    }

    private suspend fun sendLegacyNotification(method: String) {
        val body = buildJsonObject {
            put("jsonrpc", JsonPrimitive("2.0"))
            put("method", JsonPrimitive(method))
        }
        val requestHeaders =
            buildList {
                add("Content-Type" to "application/json")
                addAll(mcpRequestHeaders(sessionId, headers, tokenProvider()))
            }
        val response = transport.post(url, requestHeaders, json.encodeToString(JsonObject.serializer(), body))
        if (response.status !in 200..299) {
            throw McpHttpException(
                status = response.status,
                wwwAuthenticate = response.header("www-authenticate"),
                body = "",
            )
        }
    }

    /** Any request in the era the client has settled on, with one negotiation retry. */
    private suspend fun request(
        method: String,
        params: JsonObject? = null,
        name: String? = null,
    ): JsonRpcResponse {
        if (era == null) initialize()
        if (era == McpEra.Legacy) return sendLegacy(method, params)

        var outcome = runModern(method, params, name)
        if (outcome is Outcome.ProtocolError && outcome.error.code == McpProtocol.ERROR_UNSUPPORTED_PROTOCOL_VERSION) {
            val chosen = McpProtocol.chooseModernVersion(supportedVersions(outcome.error))
            if (chosen != null && chosen != protocolVersion) {
                protocolVersion = chosen
                outcome = runModern(method, params, name)
            }
        }
        return when (outcome) {
            is Outcome.Ok -> outcome.response

            is Outcome.ProtocolError -> throw McpProtocolException("$method failed: ${outcome.error.message}")

            Outcome.LegacySignalled -> {
                // The server turned out to be legacy after a modern call got through: handshake.
                era = McpEra.Legacy
                legacyInitialize()
                sendLegacy(method, params)
            }

            is Outcome.HttpFailure -> throw McpHttpException(outcome.status, outcome.challenge, outcome.body)
        }
    }

    /**
     * Reads `server/discover` on the current connection. Only meaningful for modern servers; a
     * legacy connection throws [McpProtocolException].
     */
    suspend fun discover(): ServerDiscoverResult {
        if (era == null) initialize()
        val response = request("server/discover")
        if (response.error != null) throw McpProtocolException("server/discover failed: ${response.error.message}")
        val result = requireCompleteResult("server/discover", response.result) ?: return ServerDiscoverResult()
        return try {
            json.decodeFromJsonElement<ServerDiscoverResult>(result)
        } catch (e: Exception) {
            throw McpProtocolException("server/discover returned an unexpected shape: ${e.message ?: "decode error"}")
        }
    }

    /**
     * Guards the 2026-07-28 `resultType` contract: absent means `complete` (legacy servers),
     * `complete` passes, `input_required` and anything unknown fail with a clear message.
     */
    private fun requireCompleteResult(
        method: String,
        result: JsonElement?,
    ): JsonElement? {
        if (result == null) return null
        val resultType =
            try {
                (result as? JsonObject)?.get("resultType")?.jsonPrimitive?.content
            } catch (_: Exception) {
                null
            }
        return when (resultType) {
            null, "complete" -> result

            "input_required" -> throw McpProtocolException(
                "$method asked for input (input_required), which Pots does not answer yet",
            )

            else -> throw McpProtocolException("$method returned an unknown resultType '$resultType'")
        }
    }

    override suspend fun listTools(): List<McpToolDefinition> {
        val response = request("tools/list")
        if (response.error != null) {
            throw McpProtocolException("tools/list failed: ${response.error.message}")
        }
        val result = requireCompleteResult("tools/list", response.result) ?: return emptyList()
        val toolsResult =
            try {
                json.decodeFromJsonElement<McpToolsResult>(result)
            } catch (e: Exception) {
                throw McpProtocolException("tools/list returned an unexpected shape: ${e.message ?: "decode error"}")
            }
        return toolsResult.tools
    }

    override suspend fun callTool(
        name: String,
        arguments: JsonObject,
    ): String {
        val params = buildJsonObject {
            put("name", JsonPrimitive(name))
            put("arguments", arguments)
        }
        val response = request("tools/call", params, name)
        if (response.error != null) {
            throw McpProtocolException("tools/call failed: ${response.error.message}")
        }
        val result = requireCompleteResult("tools/call", response.result) ?: return ""
        val callResult =
            try {
                json.decodeFromJsonElement<McpCallToolResult>(result)
            } catch (e: Exception) {
                throw McpProtocolException("tools/call returned an unexpected shape: ${e.message ?: "decode error"}")
            }
        if (callResult.isError) {
            val errorText = callResult.content.mapNotNull { it.text }.joinToString("\n")
            throw McpException("Tool error: $errorText")
        }
        return callResult.content.mapNotNull { it.text }.joinToString("\n")
    }

    override fun close() {
        transport.close()
    }
}

class McpException(message: String) : Exception(message)

/** The transport answered and said no. [wwwAuthenticate] is the 401/403 challenge, if any. */
class McpHttpException(
    val status: Int,
    val wwwAuthenticate: String?,
    body: String,
) : Exception("HTTP $status${if (body.isBlank()) "" else ": $body"}")

/** A 2xx that is not a usable JSON-RPC answer — a wrong endpoint, or a broken server. */
class McpProtocolException(message: String) : Exception(message)
