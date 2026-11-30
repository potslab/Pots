// Throwaway live probe (not shipped): drives the real HermesApiServerBackend — the same class, the
// same Ktor SSE client the app uses — against a running api_server, and prints every event with the
// gap since the previous one. It exists to answer one question the fake-engine tests cannot: does a
// tool-heavy turn stay alive under the adapter's read-idle rule?

package com.pusios.pots.data

import com.pusios.pots.httpClient
import io.ktor.client.plugins.sse.SSE
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlin.system.exitProcess
import kotlin.test.Test
import kotlin.time.TimeSource

class HermesLiveProbe {

    @Test
    fun live() {
        val base = System.getenv("POTS_LIVE_URL") ?: return
        val key = System.getenv("POTS_LIVE_KEY") ?: return
        val prompt = System.getenv("POTS_LIVE_PROMPT")
            ?: "Выполни три команды по очереди: uptime, free -h, df -h. Потом ответь одной строкой."
        val client = httpClient { install(SSE) { maxReconnectionAttempts = 0 } }
        val backend = HermesApiServerBackend(
            connection = BackendConnection(baseUrl = base, auth = BackendAuth.BEARER),
            secret = key,
            sessionId = null,
            onSessionId = { println("SESSION=$it") },
            client = client,
        )
        val mark = TimeSource.Monotonic.markNow()
        var last = 0L
        runBlocking {
            val events = backend.send(prompt).toList()
            events.forEach { e ->
                val now = mark.elapsedNow().inWholeMilliseconds
                val label = when (e) {
                    is BackendEvent.Text -> "text(${e.delta.length})"
                    is BackendEvent.Reasoning -> "reasoning(${e.delta.length})"
                    is BackendEvent.ToolCall -> "tool(${e.phase}:${e.name})"
                    is BackendEvent.ApprovalRequest -> "approval"
                    is BackendEvent.Finished -> "finished(${e.status}, ${e.content.length} chars)"
                    is BackendEvent.Failed -> "FAILED(${e.error})"
                }
                println("+${now - last}ms  total=${now}ms  $label")
                last = now
            }
            val failed = events.filterIsInstance<BackendEvent.Failed>().firstOrNull()
            if (failed != null) {
                println("RESULT=FAILED ${failed.error}")
                exitProcess(0)
            }
            println("RESULT=OK events=${events.size}")
        }
    }
}
