package com.pusios.pots.mcp

import com.pusios.pots.httpClient
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText

/**
 * One HTTP answer of an MCP endpoint. Header names are lower-cased so protocol lookups are
 * case-insensitive, as HTTP requires.
 */
class McpHttpResponse(
    val status: Int,
    val headers: Map<String, String>,
    val body: String,
) {
    fun header(name: String): String? = headers[name.lowercase()]
}

/**
 * How the JSON-RPC messages reach the server: one POST per message.
 *
 * The client speaks protocol, not transport: tests swap in a fake transport, and the device
 * control connector plugs in the pinned mTLS transport so the same client code serves remote
 * LAN agents.
 */
fun interface McpTransport {
    suspend fun post(
        url: String,
        headers: List<Pair<String, String>>,
        body: String,
    ): McpHttpResponse

    fun close() {}
}

/** The default transport: Ktor HTTP client, JSON or request-scoped SSE back. */
class KtorMcpTransport(
    private val client: HttpClient = httpClient {
        install(HttpTimeout) {
            requestTimeoutMillis = 60_000
            connectTimeoutMillis = 10_000
            socketTimeoutMillis = 60_000
        }
    },
) : McpTransport {

    override suspend fun post(
        url: String,
        headers: List<Pair<String, String>>,
        body: String,
    ): McpHttpResponse {
        val response = client.post(url) {
            headers.forEach { (key, value) -> header(key, value) }
            setBody(body)
        }
        return McpHttpResponse(
            status = response.status.value,
            headers = response.headers.entries().associate { entry -> entry.key.lowercase() to entry.value.joinToString(", ") },
            body = response.bodyAsText(),
        )
    }

    override fun close() {
        client.close()
    }
}
