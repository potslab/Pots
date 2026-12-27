package com.pusios.pots.devicecontrol

/**
 * Sliding-window rate limiter: at most [maxRequests] permits in any [windowSeconds] span.
 *
 * Used on both ends of device control: the agent caps inbound requests per window so a noisy or
 * compromised controller cannot hammer the phone, and the controller caps outbound tool calls so
 * an agent loop cannot flood a device. The clock is injected so the limits are tested without
 * waiting real time.
 */
class DeviceRateLimiter(
    private val maxRequests: Int,
    private val windowSeconds: Long,
    private val clock: () -> Long,
) {
    private val permits = ArrayDeque<Long>()

    init {
        require(maxRequests > 0) { "maxRequests must be positive" }
        require(windowSeconds > 0) { "windowSeconds must be positive" }
    }

    /** Consumes one permit when available; returns false when the window is full. */
    @Synchronized
    fun tryAcquire(): Boolean {
        val now = clock()
        evict(now)
        if (permits.size >= maxRequests) return false
        permits.addLast(now)
        return true
    }

    /** Seconds until the oldest permit leaves the window; zero while the window still has room. */
    @Synchronized
    fun retryAfterSeconds(): Long {
        val now = clock()
        evict(now)
        if (permits.size < maxRequests) return 0
        val oldest = permits.firstOrNull() ?: return 0
        return (oldest + windowSeconds - now).coerceAtLeast(1)
    }

    @Synchronized
    fun reset() {
        permits.clear()
    }

    private fun evict(now: Long) {
        while (permits.isNotEmpty() && now - permits.first() >= windowSeconds) {
            permits.removeFirst()
        }
    }
}
