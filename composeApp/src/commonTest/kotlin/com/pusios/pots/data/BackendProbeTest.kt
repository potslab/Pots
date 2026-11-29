package com.pusios.pots.data

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The connection check is the only network call Settings makes for a backend, so every branch is
 * pinned here against a mock engine: a 200, a wrong key, a wrong service, a dead host and a
 * timeout. No test touches the network and no assertion depends on an exception's text.
 */
class BackendProbeTest {

    private val requestedUrls = mutableListOf<String>()
    private val authHeaders = mutableListOf<String?>()

    private fun probeFor(status: HttpStatusCode, body: String = "{}"): BackendProbe = BackendProbe(
        HttpClient(
            MockEngine { request ->
                requestedUrls += request.url.toString()
                authHeaders += request.headers[HttpHeaders.Authorization]
                respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
            },
        ),
    )

    @Test
    fun `a 200 means the address answers and the key is accepted`() = runTest {
        val result = probeFor(HttpStatusCode.OK).probe(CONNECTION, PLACEHOLDER_SECRET)

        assertEquals(BackendProbeResult.Connected, result)
        assertEquals("http://127.0.0.1:8642/v1/capabilities", requestedUrls.single())
        assertEquals(listOf<String?>("Bearer $PLACEHOLDER_SECRET"), authHeaders)
    }

    @Test
    fun `a 401 is a wrong key and not an unreachable host`() = runTest {
        assertEquals(BackendProbeResult.Rejected, probeFor(HttpStatusCode.Unauthorized).probe(CONNECTION, PLACEHOLDER_SECRET))
    }

    @Test
    fun `basic authorization sends the login with the password`() = runTest {
        probeFor(HttpStatusCode.OK).probe(CONNECTION.copy(auth = BackendAuth.BASIC, username = "pots"), PLACEHOLDER_SECRET)

        assertTrue(authHeaders.single().orEmpty().startsWith("Basic "))
    }

    @Test
    fun `a transport failure is unreachable and its text never reaches the result`() = runTest {
        val failing = BackendProbe(
            HttpClient(MockEngine { throw IllegalStateException("connect failed for $PLACEHOLDER_SECRET") }),
        )

        val result = failing.probe(CONNECTION, PLACEHOLDER_SECRET)

        assertEquals(BackendProbeResult.Failed(BackendProbeFailure.UNREACHABLE), result)
        assertFalse(PLACEHOLDER_SECRET in result.toString())
    }

    @Test
    fun `a request timeout is reported as a timeout`() = runTest {
        val timingOut = BackendProbe(
            HttpClient(MockEngine { throw HttpRequestTimeoutException("http://127.0.0.1:8642/v1/capabilities", 15_000L) }),
        )

        assertEquals(BackendProbeResult.Failed(BackendProbeFailure.TIMEOUT), timingOut.probe(CONNECTION, PLACEHOLDER_SECRET))
    }

    @Test
    fun `an answer that is neither 2xx nor 401 is a server mismatch`() = runTest {
        assertEquals(
            BackendProbeResult.Failed(BackendProbeFailure.SERVER),
            probeFor(HttpStatusCode.NotFound).probe(CONNECTION, PLACEHOLDER_SECRET),
        )
    }

    private companion object {
        val CONNECTION = BackendConnection(baseUrl = "http://127.0.0.1:8642")

        /** A placeholder, not a credential. */
        const val PLACEHOLDER_SECRET = "test-key-placeholder-0001"
    }
}
