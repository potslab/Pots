package com.pusios.pots.data

import com.pusios.pots.httpClient
import io.ktor.client.HttpClient
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.basicAuth
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException

/** Outcome of the one network call Settings → Профили makes: `GET /v1/capabilities`. */
sealed interface BackendProbeResult {
    /** The address answered and the key was accepted. */
    data object Connected : BackendProbeResult

    /** 401/403: the address is right, the key is not. */
    data object Rejected : BackendProbeResult

    data class Failed(val reason: BackendProbeFailure) : BackendProbeResult
}

enum class BackendProbeFailure {
    UNREACHABLE,
    TIMEOUT,

    /** The address answered, but not with a 2xx/401 — a proxy page, a wrong port, a non-Hermes service. */
    SERVER,
}

/**
 * Checks a Hermes `api_server` with the same request the chat adapter feature-detects with, so the
 * settings screen can say "connected" or "wrong key" instead of leaving the user to discover it on
 * the first message.
 *
 * Secret safety: nothing here logs, and [BackendProbeResult] carries no URL, no status text and no
 * exception message — the only strings the UI can show come from its own resources.
 */
class BackendProbe(clientOverride: HttpClient? = null) {

    private val client = clientOverride ?: httpClient {
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            requestTimeoutMillis = 15_000
        }
    }

    suspend fun probe(connection: BackendConnection, secret: String): BackendProbeResult {
        val url = connection.baseUrl.trim().trimEnd('/') + CAPABILITIES_PATH
        return try {
            val response = client.get(url) {
                when (connection.auth) {
                    BackendAuth.BEARER -> bearerAuth(secret)
                    BackendAuth.BASIC -> basicAuth(connection.username, secret)
                }
            }
            when {
                response.status.value in 200..299 -> BackendProbeResult.Connected

                response.status == HttpStatusCode.Unauthorized || response.status == HttpStatusCode.Forbidden ->
                    BackendProbeResult.Rejected

                else -> BackendProbeResult.Failed(BackendProbeFailure.SERVER)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The exception text is dropped on purpose: a transport error message can quote the
            // request, and the request carries the key.
            val timedOut = e is HttpRequestTimeoutException || e is ConnectTimeoutException
            BackendProbeResult.Failed(if (timedOut) BackendProbeFailure.TIMEOUT else BackendProbeFailure.UNREACHABLE)
        }
    }

    private companion object {
        const val CAPABILITIES_PATH = "/v1/capabilities"
    }
}
