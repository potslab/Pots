package com.pusios.pots.camera

import androidx.compose.runtime.Stable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/**
 * Owns the live camera of the chat.
 *
 * The camera is a user-controlled switch in the top bar, available in the plain chat and in
 * hands-free alike: it belongs to the chat screen, not to a voice mode. While it is on, every
 * sent request takes a fresh frame (within [requestTimeoutMs], never blocking the request
 * longer) and the agent may re-shoot through the `camera_capture` tool under [limits].
 * Leaving the chat screen ([setChatActive] with false) switches the camera off and releases
 * it; toggling hands-free never touches it.
 *
 * All captures are serialized: the camera has one shutter and the quota is one counter, so
 * a send-time capture and an agent re-shoot cannot race each other.
 */
@OptIn(ExperimentalTime::class)
@Stable
class HandsFreeCameraController(
    private val scope: CoroutineScope,
    initialLens: CameraLens = CameraLens.Back,
    private val persistLens: (CameraLens) -> Unit = {},
    private val limits: CameraLimits = CameraLimits(),
    private val qualityPolicy: CameraQualityPolicy = CameraQualityPolicy(),
    private val requestTimeoutMs: Long = DEFAULT_REQUEST_TIMEOUT_MS,
    private val maxToolWaitMs: Long = MAX_TOOL_WAIT_MS,
    private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val _state = MutableStateFlow(
        HandsFreeCameraState(
            lens = initialLens.takeIf { it == CameraLens.Back || it == CameraLens.Front } ?: CameraLens.Back,
        ),
    )
    val state: StateFlow<HandsFreeCameraState> = _state.asStateFlow()

    private var gateway: CameraGateway = UnsupportedCameraGateway
    private val quota = CameraQuota(limits)
    private val captureMutex = Mutex()
    private var chatActive: Boolean = false
    private var enablingJob: Job? = null
    private var requestCounter = 0L
    private var frameCounter = 0L
    private var lastDeliveredLuma: LumaPlane? = null

    companion object {
        /**
         * How long a send waits for its frame before sending the text anyway. It is the
         * shared send budget of the camera prologue (capture plus local description).
         */
        const val DEFAULT_REQUEST_TIMEOUT_MS = CameraFramePolicy.SEND_BUDGET_MS

        /** Agent-supplied `wait_ms` is capped so a tool call cannot stall the turn. */
        const val MAX_TOOL_WAIT_MS = 2_000L
    }

    /** Binds the platform gateway; called by the screen that owns the lifecycle. */
    fun bindGateway(newGateway: CameraGateway) {
        if (gateway === newGateway && _state.value.supported == newGateway.isSupported) return
        runCatching { gateway.stop() }
        gateway = newGateway
        _state.update { it.copy(supported = newGateway.isSupported, enabled = false, capturing = false, agentCapturing = false) }
    }

    /** Detaches the gateway (screen disposed): the camera is released. */
    fun unbindGateway() {
        enablingJob?.cancel()
        enablingJob = null
        runCatching { gateway.stop() }
        gateway = UnsupportedCameraGateway
        _state.update { it.copy(supported = false, enabled = false, capturing = false, agentCapturing = false) }
    }

    /**
     * Follows the chat screen's lifetime. The camera exists only while the chat is on screen —
     * never in the background and never in another mode (interactive, Pots Build, mini-app).
     * Leaving releases the camera; entering never turns it on, only a user tap does that.
     */
    fun setChatActive(active: Boolean) {
        chatActive = active
        if (!active) {
            enablingJob?.cancel()
            enablingJob = null
            if (_state.value.enabled) {
                runCatching { gateway.stop() }
                _state.update { it.copy(enabled = false, capturing = false, agentCapturing = false, error = null) }
            }
            quota.endRequest()
        }
    }

    /** Tap on the camera button: switches the camera on or off. */
    fun toggle() {
        if (_state.value.enabled) disable() else enable()
    }

    private fun enable() {
        val current = _state.value
        if (current.enabled || !current.supported || !chatActive) return
        enablingJob?.cancel()
        enablingJob = scope.launch {
            if (!runCatching { gateway.requestPermission() }.getOrDefault(false)) {
                _state.update { it.copy(enabled = false, error = CameraError.PermissionDenied) }
                return@launch
            }
            val lenses = runCatching { gateway.availableLenses() }.getOrDefault(emptyList())
            if (lenses.isEmpty()) {
                _state.update { it.copy(enabled = false, error = CameraError.NoCamera) }
                return@launch
            }
            val preferred = current.lens.takeIf { it in lenses }
                ?: lenses.firstOrNull { it == CameraLens.Back }
                ?: lenses.first()
            val started = runCatching { gateway.start(preferred) }.isSuccess
            if (!started) {
                _state.update { it.copy(enabled = false, error = CameraError.StartFailed) }
                return@launch
            }
            _state.update {
                it.copy(
                    enabled = true,
                    lens = preferred,
                    availableLenses = lenses,
                    error = null,
                )
            }
        }
    }

    /** Switches the camera off and releases it, keeping the chosen lens. */
    fun disable() {
        enablingJob?.cancel()
        enablingJob = null
        runCatching { gateway.stop() }
        _state.update { it.copy(enabled = false, capturing = false, agentCapturing = false, error = null) }
    }

    /**
     * Chooses [lens] from the lens menu. Only an available lens on an enabled camera restarts
     * the gateway: an unknown lens, a camera that is off or the lens already in use is a no-op
     * (the picker is the guard; the controller never switches to a lens it cannot start).
     * The choice is persisted through [persistLens] and reused on the next enable; a failed
     * restart reports [CameraError.StartFailed] and keeps the previous lens.
     */
    fun selectLens(lens: CameraLens) {
        val current = _state.value
        if (!current.enabled || lens !in current.availableLenses || lens == current.lens) return
        scope.launch {
            val started = runCatching { gateway.start(lens) }.isSuccess
            if (started) {
                persistLens(lens)
                _state.update { it.copy(lens = lens, error = null) }
            } else {
                _state.update { it.copy(error = CameraError.StartFailed) }
            }
        }
    }

    /**
     * Next lens, only when more than one camera exists. Kept for callers that cycle the lens;
     * the UI opens the lens menu and calls [selectLens] instead so the choice is explicit.
     */
    fun switchLens() {
        val current = _state.value
        if (!current.enabled || current.availableLenses.size <= 1) return
        val index = current.availableLenses.indexOf(current.lens)
        selectLens(current.availableLenses[(index + 1) % current.availableLenses.size])
    }

    /** Soft notice from the UI that the error was shown. */
    fun clearError() {
        _state.update { it.copy(error = null) }
    }

    /**
     * Captures the initial frame for a user request. Never throws and never outlives
     * [requestTimeoutMs]: on failure the result carries the reason and the caller sends the
     * text without a photo.
     *
     * The whole capture — quota bookkeeping, burst and pick-best — runs under [captureMutex]:
     * the camera has one shutter and the quota counters are not thread-safe, so parallel tool
     * calls wait their turn instead of racing the send path.
     */
    suspend fun captureForRequest(): CameraCaptureResult {
        if (!_state.value.enabled) return CameraCaptureResult.CameraOff
        return captureMutex.withLock {
            quota.beginRequest("request-${++requestCounter}")
            captureSerialized(CameraCaptureKind.INITIAL, agent = false, waitMs = 0L)
        }
    }

    /**
     * Captures a frame requested by the agent's `camera_capture` tool. Limits are enforced
     * here and reported as structured errors the agent can read.
     */
    suspend fun captureByAgent(reason: String, waitMs: Long = 0L): CameraCaptureResult {
        val current = _state.value
        if (!current.supported) {
            return CameraCaptureResult.Failed(CameraError.NotAvailable)
        }
        if (!current.enabled || !chatActive) {
            return CameraCaptureResult.Failed(CameraError.NotAvailable)
        }
        val cappedWait = waitMs.coerceIn(0L, maxToolWaitMs)
        return captureMutex.withLock {
            if (quota.activeRequestId == null) {
                quota.beginRequest("agent-${++requestCounter}")
            }
            captureSerialized(CameraCaptureKind.RETAKE, agent = true, waitMs = cappedWait, reason = reason)
        }
    }

    private suspend fun captureSerialized(
        kind: CameraCaptureKind,
        agent: Boolean,
        waitMs: Long,
        reason: String? = null,
    ): CameraCaptureResult {
        if (!_state.value.enabled) return CameraCaptureResult.CameraOff
        if (waitMs > 0L) delay(waitMs)
        _state.update { it.copy(capturing = true, agentCapturing = agent, error = null) }
        try {
            // Every shot the burst got lands here before the next shutter, so a timeout that
            // fires mid-burst still has the best frame already taken to fall back on.
            val shots = mutableListOf<CapturedShot>()
            // The quota timestamp is the moment the shutter opened, not the moment the
            // frame was delivered: a slow burst must not stretch the cooldown its caller sees.
            val startedAtMs = nowMs()
            val timed = withTimeoutOrNull(requestTimeoutMs) {
                captureBest(kind, _state.value.lens, reason, shots, startedAtMs, agent)
            }
            val result = timed ?: timeoutResult(kind, startedAtMs, shots, agent)
            if (result is CameraCaptureResult.Failed && result.limit == null && result.error != CameraError.NotAvailable) {
                _state.update { it.copy(error = result.error) }
            }
            return result
        } finally {
            _state.update { it.copy(capturing = false, agentCapturing = false) }
        }
    }

    /**
     * The send budget ran out mid-burst: deliver the best shot already taken, flagged suspect
     * instead of dropping it, so the request still carries whatever the camera managed to see.
     */
    private fun timeoutResult(
        kind: CameraCaptureKind,
        startedAtMs: Long,
        shots: List<CapturedShot>,
        agent: Boolean,
    ): CameraCaptureResult {
        val winner = CameraQualityAnalyzer.best(shots.map { it.frame })
            ?: return CameraCaptureResult.Failed(CameraError.Timeout)
        return deliver(kind, startedAtMs, winner.asSuspect(), lumaOf(winner.id, shots), agent)
    }

    /** Runs the quota check, the burst (up to `1 + maxRetries` shots) and the pick-best. */
    private suspend fun captureBest(
        kind: CameraCaptureKind,
        lens: CameraLens,
        reason: String?,
        shots: MutableList<CapturedShot>,
        startedAtMs: Long,
        agent: Boolean,
    ): CameraCaptureResult {
        when (val check = quota.check(kind, startedAtMs)) {
            is CameraQuotaCheck.Denied -> return CameraCaptureResult.Failed(CameraError.NotAvailable, check.error)
            CameraQuotaCheck.Allowed -> Unit
        }
        val attempts = 1 + qualityPolicy.maxRetries.coerceAtLeast(0)
        for (attempt in 0 until attempts) {
            val image = try {
                gateway.capture(lens)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } ?: continue
            val metrics = CameraQualityAnalyzer.evaluate(image.luma, lastDeliveredLuma, qualityPolicy)
            val frame = CameraFrame(
                id = "frame-${++frameCounter}",
                jpegBytes = image.jpeg,
                width = image.width,
                height = image.height,
                lens = lens,
                quality = metrics,
                suspect = metrics.verdict != FrameQualityVerdict.GOOD,
                reason = reason,
            )
            shots += CapturedShot(frame, image.luma)
            if (metrics.verdict == FrameQualityVerdict.GOOD) break
        }
        val winner = CameraQualityAnalyzer.best(shots.map { it.frame })
            ?: return CameraCaptureResult.Failed(CameraError.CaptureFailed)
        return deliver(kind, startedAtMs, winner, lumaOf(winner.id, shots), agent)
    }

    private fun lumaOf(frameId: String, shots: List<CapturedShot>): LumaPlane? = shots.firstOrNull { it.frame.id == frameId }?.luma

    private fun deliver(
        kind: CameraCaptureKind,
        startedAtMs: Long,
        winner: CameraFrame,
        luma: LumaPlane?,
        agent: Boolean,
    ): CameraCaptureResult {
        // Quota is spent here, on a frame that really exists: a failed shutter or an empty
        // burst must not burn the request slot, the cooldown or the global window.
        quota.record(kind, startedAtMs)
        // Duplicate detection compares the next frame with the last one actually delivered,
        // so a static scene is flagged once instead of never.
        lastDeliveredLuma = luma
        _state.update {
            it.copy(
                framesCaptured = it.framesCaptured + 1,
                // The delivery stamp is the signal the camera button's dot keys its afterglow
                // off: the shutter flicker ends before the next frame renders.
                lastFrameDeliveredAtMs = nowMs(),
                lastFrameDeliveredByAgent = agent,
                lastFrameSuspect = winner.suspect,
                error = null,
            )
        }
        return CameraCaptureResult.Attached(winner)
    }
}

/** One shot of a burst: the frame handed to the model and the luma plane used by the next check. */
private class CapturedShot(val frame: CameraFrame, val luma: LumaPlane)
