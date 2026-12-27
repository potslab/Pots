// Controller-side rate limit: an agent loop must not be able to flood a device with connection
// attempts; the shared manager caps connect/call attempts per window and reports the wait.

package com.pusios.pots.devicecontrol

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DeviceControlManagerRateLimitTest {
    private var now = 1_800_000_000L
    private val directory = Files.createTempDirectory("pots-dc-ratelimit").toFile()

    @AfterTest
    fun tearDown() {
        directory.deleteRecursively()
    }

    private fun manager(): DeviceControlManager = DeviceControlManager(
        directory = directory,
        clock = { now },
        port = 1,
        probeTimeoutMillis = 100,
        callTimeoutMillis = 200,
        mdnsQueryMillis = 100,
        callLimiter = DeviceRateLimiter(maxRequests = 1, windowSeconds = 10, clock = { now }),
    )

    private fun DeviceControlManager.withDevice() {
        remember(
            listOf(
                DeviceRecord(
                    host = "127.0.0.1",
                    port = 1,
                    deviceId = "dev-1",
                    controllerId = controllerIdentity.controllerId,
                    fingerprint = "00".repeat(32),
                    name = "pixel",
                    os = "android",
                    privilege = "user",
                ),
            ),
        )
    }

    @Test
    fun `connect and callTool are capped per window and recover after it`() {
        val manager = manager()
        manager.withDevice()

        // First attempt consumes the single permit; the connection itself fails (nothing listens).
        val first = runBlocking { manager.connect("dev-1") }
        assertTrue(first.isFailure)
        assertTrue(first.exceptionOrNull() !is DeviceControlRateLimitedException)

        val second = runBlocking { manager.connect("dev-1") }
        val limited = second.exceptionOrNull()
        assertNotNull(limited)
        assertTrue(limited is DeviceControlRateLimitedException, "second connect in the window must be rate limited: $limited")
        assertTrue(limited.message!!.contains("rate limit"), limited.message)

        val callError =
            assertFailsWith<DeviceControlRateLimitedException> {
                runBlocking { manager.callTool("dev-1", "device_info", JsonObject(emptyMap())) }
            }
        assertTrue(callError.message!!.contains("retry in"), callError.message)

        now += 10
        val afterWindow =
            assertFailsWith<DeviceTlsException> {
                runBlocking { manager.callTool("dev-1", "device_info", JsonObject(emptyMap())) }
            }
        assertTrue(afterWindow.message!!.isNotBlank())
    }

    @Test
    fun `the default controller budget is thirty calls per ten seconds`() {
        assertEquals(30, DeviceControlManager.MAX_CALLS_PER_WINDOW)
        assertEquals(10L, DeviceControlManager.CALL_WINDOW_SECONDS)
    }
}
