// Sliding-window rate limiter: the agent and the controller both rely on it, so the window
// semantics are pinned down with an injected clock (no real waiting).

package com.pusios.pots.devicecontrol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DeviceRateLimiterTest {
    private var now = 1_000L
    private val limiter = DeviceRateLimiter(maxRequests = 3, windowSeconds = 10, clock = { now })

    @Test
    fun `permits are granted up to the limit and refused afterwards`() {
        assertTrue(limiter.tryAcquire())
        assertTrue(limiter.tryAcquire())
        assertTrue(limiter.tryAcquire())
        assertFalse(limiter.tryAcquire(), "the fourth request in the window is refused")
        assertEquals(10L, limiter.retryAfterSeconds())
    }

    @Test
    fun `each permit leaves the window when its own span elapses`() {
        assertTrue(limiter.tryAcquire()) // 1000
        now += 2
        assertTrue(limiter.tryAcquire()) // 1002
        now += 2
        assertTrue(limiter.tryAcquire()) // 1004
        now += 1 // 1005
        assertFalse(limiter.tryAcquire())
        assertEquals(5L, limiter.retryAfterSeconds(), "the 1000 permit frees in five seconds")

        now += 5 // 1010
        assertTrue(limiter.tryAcquire(), "the first permit is ten seconds old and frees one slot")
        assertFalse(limiter.tryAcquire(), "two permits from 1002 and 1004 are still inside the window")
        assertEquals(2L, limiter.retryAfterSeconds(), "the next slot frees when the 1002 permit expires")
    }

    @Test
    fun `retryAfter is zero while the window has room and reset clears it`() {
        assertEquals(0L, limiter.retryAfterSeconds())
        repeat(3) { assertTrue(limiter.tryAcquire()) }
        assertEquals(10L, limiter.retryAfterSeconds())
        limiter.reset()
        assertTrue(limiter.tryAcquire())
        assertEquals(0L, limiter.retryAfterSeconds(), "after reset the window has room again")
    }

    @Test
    fun `invalid limits are rejected at construction`() {
        assertFailsWith<IllegalArgumentException> { DeviceRateLimiter(0, 10) { now } }
        assertFailsWith<IllegalArgumentException> { DeviceRateLimiter(1, 0) { now } }
    }
}
