// AdbGate's own behaviour, without a chat UI: a headless run is refused before any dialog, an
// unanswered request is refused when the window closes, and the dialog's answer reaches the call
// that is waiting for it.

package com.pusios.pots.adb

import com.pusios.pots.data.HeadlessRunElement
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class AdbGateTest {

    @Test
    fun headlessRunIsRefusedWithoutAsking() = runTest {
        val gate = AdbGate()
        // No chat surface to confirm in, so the refusal is immediate, not a timeout wait.
        val allowed = withTimeout(1.seconds) {
            withContext(HeadlessRunElement()) { gate.confirm("adb_install", "Install an APK") }
        }
        assertFalse(allowed)
        assertNull(gate.pending.value)
    }

    @Test
    fun noAnswerWithinTheWindowIsRefused() = runTest {
        val gate = AdbGate(confirmTimeout = 2.seconds)
        assertFalse(gate.confirm("adb_uninstall", "Uninstall com.example.app"))
        assertNull(gate.pending.value)
    }

    @Test
    fun theDialogsAnswerIsDeliveredToTheWaitingCall() = runTest {
        val gate = AdbGate()
        val call = async { gate.confirm("adb_shell", "Run: settings put global x 1") }
        runCurrent()
        val request = assertNotNull(gate.pending.value, "the call must publish a confirmation request")
        gate.respond(request.id, allowed = true)
        assertEquals(true, call.await())
        assertNull(gate.pending.value)
    }

    @Test
    fun anAnswerToAnotherRequestIsIgnored() = runTest {
        val gate = AdbGate()
        val call = async { gate.confirm("adb_uninstall", "Uninstall com.example.app") }
        runCurrent()
        gate.respond("not-the-request-id", allowed = true)
        assertNotNull(gate.pending.value, "a stale answer must not clear the pending request")
        gate.respond(assertNotNull(gate.pending.value).id, allowed = false)
        assertEquals(false, call.await())
    }

    @Test
    fun theGateLogsTheRequestAndTheAllowForTheLastSession() = runTest {
        PotsAdbLog.clear()
        val gate = AdbGate()
        val call = async { gate.confirm("adb_shell", "Run on TV: settings put global x 1") }
        runCurrent()
        assertTrue(
            PotsAdbLog.snapshot().any { line ->
                line.step == "gate" && line.message.contains("confirm requested") && line.message.contains("adb_shell")
            },
            "the request must be in the step log: ${PotsAdbLog.snapshot()}",
        )
        gate.respond(assertNotNull(gate.pending.value).id, allowed = true)
        assertEquals(true, call.await())
        assertTrue(PotsAdbLog.snapshot().any { line -> line.message.contains("confirm allowed: adb_shell") })
        PotsAdbLog.clear()
    }

    @Test
    fun theGateLogsDenialTimeoutAndHeadlessRefusals() = runTest {
        PotsAdbLog.clear()
        val deniedGate = AdbGate()
        val denied = async { deniedGate.confirm("adb_uninstall", "Uninstall com.example.app") }
        runCurrent()
        deniedGate.respond(assertNotNull(deniedGate.pending.value).id, allowed = false)
        assertEquals(false, denied.await())
        assertTrue(PotsAdbLog.snapshot().any { line -> line.message.contains("confirm denied: adb_uninstall") })

        PotsAdbLog.clear()
        val headless = AdbGate()
        withTimeout(2.seconds) {
            withContext(HeadlessRunElement()) { headless.confirm("adb_install", "Install an APK") }
        }
        assertTrue(PotsAdbLog.snapshot().any { line -> line.message.contains("confirm headless: adb_install") })

        PotsAdbLog.clear()
        val timeoutGate = AdbGate(confirmTimeout = 1.seconds)
        assertEquals(false, timeoutGate.confirm("adb_shell", "Run: id"))
        assertTrue(PotsAdbLog.snapshot().any { line -> line.message.contains("confirm timeout: adb_shell") })
        PotsAdbLog.clear()
    }

    @Test
    fun aFailingLogMirrorDoesNotBreakTheConfirmation() = runTest {
        val failing = object : AdbLogMirror {
            override fun write(lines: List<String>) = error("mirror write failed")

            override fun read(): List<String> = error("mirror read failed")
        }
        PotsAdbLog.attachMirror(failing)
        try {
            val gate = AdbGate()
            val call = async { gate.confirm("adb_shell", "Run: settings put global x 1") }
            runCurrent()
            val request = assertNotNull(gate.pending.value, "a failing mirror must not swallow the request")
            gate.respond(request.id, allowed = true)
            assertEquals(true, call.await(), "the answer must still reach the waiting tool")
            assertNull(gate.pending.value, "a failing mirror must not leave the dialog pending")
        } finally {
            PotsAdbLog.attachMirror(SilentMirror)
            PotsAdbLog.clear()
        }
    }

    @Test
    fun anAnswerArrivingWhileTheRequestIsLoggedIsStillDelivered() = runTest {
        val gate = AdbGate(confirmTimeout = 5.seconds)
        val answering = object : AdbLogMirror {
            var target: AdbGate? = null
            override fun write(lines: List<String>) {
                val gate = target ?: return
                val pending = gate.pending.value ?: return
                gate.respond(pending.id, allowed = true)
            }

            override fun read(): List<String> = emptyList()
        }
        answering.target = gate
        PotsAdbLog.attachMirror(answering)
        try {
            // The dialog can answer the moment the request is published — even while the gate is
            // still writing its own "confirm requested" line. That answer must not be dropped.
            assertTrue(gate.confirm("adb_shell", "Run: id"), "an early answer must be honoured")
            assertNull(gate.pending.value)
        } finally {
            PotsAdbLog.attachMirror(SilentMirror)
            PotsAdbLog.clear()
        }
    }

    @Test
    fun theGateMasksSecretsInTheLoggedSummary() = runTest {
        PotsAdbLog.clear()
        val gate = AdbGate(confirmTimeout = 1.seconds)
        gate.confirm("adb_shell", "Run: curl token=SECRET-VALUE http://x")
        val logged = PotsAdbLog.snapshot().joinToString("\n") { line -> line.toString() }
        assertFalse(logged.contains("SECRET-VALUE"))
        assertTrue(logged.contains("***"))
        PotsAdbLog.clear()
    }
}

/** Drops a test mirror without touching the disk. */
private object SilentMirror : AdbLogMirror {
    override fun write(lines: List<String>) = Unit

    override fun read(): List<String> = emptyList()
}
