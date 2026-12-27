package com.pusios.pots.mcp

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

@Serializable
data class JsonRpcRequest(
    val jsonrpc: String = "2.0",
    val id: Int,
    val method: String,
    val params: JsonElement? = null,
)

@Serializable
data class JsonRpcResponse(
    val jsonrpc: String = "2.0",
    val id: Int? = null,
    val result: JsonElement? = null,
    val error: JsonRpcError? = null,
)

@Serializable
data class JsonRpcError(
    val code: Int,
    val message: String,
    val data: JsonElement? = null,
)

@Serializable
data class McpToolDefinition(
    val name: String,
    val description: String? = null,
    val inputSchema: JsonObject? = null,
    val title: String? = null,
    val outputSchema: JsonObject? = null,
    /** 2026-07-28 tool behaviour hints; untrusted unless they come from a trusted server. */
    val annotations: McpToolAnnotations? = null,
)

@Serializable
data class McpToolAnnotations(
    val readOnlyHint: Boolean? = null,
    val destructiveHint: Boolean? = null,
    val idempotentHint: Boolean? = null,
    val openWorldHint: Boolean? = null,
)

@Serializable
data class McpImplementation(
    val name: String = "",
    val version: String = "",
)

@Serializable
data class McpToolsResult(
    val tools: List<McpToolDefinition> = emptyList(),
    val nextCursor: String? = null,
    val ttlMs: Long? = null,
    val cacheScope: String? = null,
)

@Serializable
data class McpCallToolResult(
    val content: List<McpContent> = emptyList(),
    @SerialName("isError")
    val isError: Boolean = false,
    val structuredContent: JsonElement? = null,
)

/** `server/discover` result of the stateless 2026-07-28 revision. */
@Serializable
data class ServerDiscoverResult(
    val supportedVersions: List<String> = emptyList(),
    val capabilities: JsonObject? = null,
    val instructions: String? = null,
    val ttlMs: Long? = null,
    val cacheScope: String? = null,
    /** Per-response protocol metadata; vendor keys (e.g. `io.pots/device`) live here too. */
    @SerialName("_meta") val meta: JsonObject? = null,
)

@Serializable
data class McpContent(
    val type: String,
    val text: String? = null,
)

data class McpToolMetadata(
    val serverId: String,
    val name: String,
    val description: String,
    val inputSchema: JsonObject?,
)
