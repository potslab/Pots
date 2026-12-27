package com.pusios.pots.camera

/**
 * How often the camera may be used.
 *
 * Two independent budgets, both enforced before the shutter:
 * - per user request: one initial frame plus at most two agent retakes (`camera_capture`)
 *   and never more than three images in one request's context;
 * - globally: at most [maxFramesPerWindow] capture calls per [windowMs] with a
 *   [minIntervalMs] pause between calls, so an agent stuck in a loop cannot keep the
 *   camera busy.
 *
 * The burst used internally to avoid a blurry frame counts as ONE capture call: it is a
 * quality measure inside one request, not extra pictures for the model.
 */
data class CameraLimits(
    val maxInitialPerRequest: Int = 1,
    val maxRetakesPerRequest: Int = 2,
    val maxImagesInContextPerRequest: Int = 3,
    val minIntervalMs: Long = 2_500L,
    val windowMs: Long = 10 * 60_000L,
    val maxFramesPerWindow: Int = 6,
)

enum class CameraCaptureKind { INITIAL, RETAKE }

/**
 * Per-request and global counters. Not thread-safe by itself — [HandsFreeCameraController]
 * calls it under its capture mutex.
 */
class CameraQuota(private val limits: CameraLimits) {

    private var requestId: String? = null
    private var initialUsed = 0
    private var retakesUsed = 0
    private val captureTimesMs = mutableListOf<Long>()

    val activeRequestId: String? get() = requestId

    fun beginRequest(id: String) {
        requestId = id
        initialUsed = 0
        retakesUsed = 0
    }

    fun endRequest() {
        requestId = null
        initialUsed = 0
        retakesUsed = 0
    }

    fun check(kind: CameraCaptureKind, nowMs: Long): CameraQuotaCheck {
        // Per-kind request limit first: it names the exact budget the agent ran out of,
        // even when the context cap would also be reached by the same call.
        if (kind == CameraCaptureKind.INITIAL && initialUsed >= limits.maxInitialPerRequest) {
            return CameraQuotaCheck.Denied(
                CameraLimitError(
                    scope = "request",
                    message = "На запрос можно сделать только один начальный кадр.",
                ),
            )
        }
        if (kind == CameraCaptureKind.RETAKE && retakesUsed >= limits.maxRetakesPerRequest) {
            return CameraQuotaCheck.Denied(
                CameraLimitError(
                    scope = "request",
                    message = "Лимит пересъёмок на запрос исчерпан (${limits.maxRetakesPerRequest}).",
                ),
            )
        }
        val usedInRequest = initialUsed + retakesUsed
        if (usedInRequest >= limits.maxImagesInContextPerRequest) {
            return CameraQuotaCheck.Denied(
                CameraLimitError(
                    scope = "context",
                    message = "В контексте одного запроса уже ${limits.maxImagesInContextPerRequest} изображения — новых кадров больше не будет.",
                ),
            )
        }
        captureTimesMs.removeAll { nowMs - it >= limits.windowMs }
        if (captureTimesMs.size >= limits.maxFramesPerWindow) {
            val retryAfter = (limits.windowMs - (nowMs - captureTimesMs.first())).coerceAtLeast(0L)
            return CameraQuotaCheck.Denied(
                CameraLimitError(
                    scope = "quota",
                    message = "Лимит камеры: не более ${limits.maxFramesPerWindow} снимков за ${limits.windowMs / 60_000} минут.",
                    retryAfterMs = retryAfter,
                ),
            )
        }
        val last = captureTimesMs.maxOrNull()
        if (last != null && nowMs - last < limits.minIntervalMs) {
            val retryAfter = limits.minIntervalMs - (nowMs - last)
            return CameraQuotaCheck.Denied(
                CameraLimitError(
                    scope = "cooldown",
                    message = "Слишком частые снимки: подожди ${(retryAfter + 999) / 1000} с.",
                    retryAfterMs = retryAfter,
                ),
            )
        }
        return CameraQuotaCheck.Allowed
    }

    /** Checks the budgets and records the capture in one step. */
    fun consume(kind: CameraCaptureKind, nowMs: Long): CameraQuotaCheck {
        val result = check(kind, nowMs)
        if (result is CameraQuotaCheck.Allowed) record(kind, nowMs)
        return result
    }

    /**
     * Records a capture that actually produced a frame. Split from [check] so a shutter that
     * yields nothing (failure, empty burst) never burns the request slot or the global quota.
     */
    fun record(kind: CameraCaptureKind, nowMs: Long) {
        if (kind == CameraCaptureKind.INITIAL) initialUsed++ else retakesUsed++
        captureTimesMs += nowMs
    }
}

sealed interface CameraQuotaCheck {
    data object Allowed : CameraQuotaCheck
    data class Denied(val error: CameraLimitError) : CameraQuotaCheck
}
