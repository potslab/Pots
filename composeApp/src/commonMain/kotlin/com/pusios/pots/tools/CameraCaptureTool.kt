package com.pusios.pots.tools

import com.pusios.pots.camera.CameraCaptureResult
import com.pusios.pots.camera.CameraError
import com.pusios.pots.camera.CameraFrameInbox
import com.pusios.pots.camera.HandsFreeCameraController
import com.pusios.pots.network.tools.ParameterSchema
import com.pusios.pots.network.tools.Tool
import com.pusios.pots.network.tools.ToolInfo
import com.pusios.pots.network.tools.ToolSchema
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.tool_camera_capture_description
import pots.composeapp.generated.resources.tool_camera_capture_name
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * `camera_capture` — lets the agent ask for a fresh frame from the live camera while the
 * Hands-Free meeting is running («наведи камеру и сними ещё раз»).
 *
 * Works only while the user switched the camera on in active Hands-Free; otherwise the
 * call returns a structured `camera_unavailable` error. Rate limits (initial + up to two
 * retakes per user request, global cooldown/quota) are owned by
 * [HandsFreeCameraController] and surface as `camera_limit_reached`.
 *
 * A successful frame is pushed into [CameraFrameInbox]; the repository then attaches it
 * to the model context (image for a vision model, local description for a text-only one).
 */
object CameraCaptureTool {

    const val ID = "camera_capture"

    val toolInfo = ToolInfo(
        id = ID,
        name = "Capture camera frame",
        description = "Take a fresh frame from the live camera (works only while the camera is on in Hands-Free)",
        nameRes = Res.string.tool_camera_capture_name,
        descriptionRes = Res.string.tool_camera_capture_description,
        isEnabled = true,
        userToggleable = true,
    )

    fun create(
        controller: HandsFreeCameraController,
        inbox: CameraFrameInbox,
    ): Tool = object : Tool {
        override val schema = ToolSchema(
            name = ID,
            description = "Take a fresh frame from the live camera and deliver it to you as an observation. " +
                "Works only while the camera is switched on in active Hands-Free; otherwise returns " +
                "camera_unavailable. Limits: at most 2 retakes per user request, at most 3 images per " +
                "request context, a global cooldown and quota (6 frames per 10 minutes, pause >= 2.5 s); " +
                "over the limit it returns a structured camera_limit_reached error with retry_after_ms. " +
                "Use it when you need to see what the user is showing right now, or to re-shoot a blurry " +
                "or dark frame.",
            parameters = mapOf(
                "reason" to ParameterSchema(
                    type = "string",
                    description = "What you need to see and why (for example: read the label on the device).",
                    required = true,
                ),
                "note" to ParameterSchema(
                    type = "string",
                    description = "Optional instruction for the user shown while the frame is taken (what to point the camera at).",
                    required = false,
                ),
                "wait_ms" to ParameterSchema(
                    type = "number",
                    description = "Optional delay in milliseconds before the shutter so the user can point the camera (capped at 2000).",
                    required = false,
                ),
            ),
        )

        override val timeout: Duration = 15.seconds

        override suspend fun execute(args: Map<String, Any>): Any {
            val reason = (args["reason"] as? String)?.trim().orEmpty()
            if (reason.isEmpty()) {
                return failure("invalid_arguments", "Параметр reason обязателен: зачем нужен кадр.", retryAfterMs = null)
            }
            val note = (args["note"] as? String)?.trim().orEmpty()
            val waitMs = when (val raw = args["wait_ms"]) {
                is Number -> raw.toLong()
                is String -> raw.toLongOrNull() ?: 0L
                else -> 0L
            }
            val fullReason = if (note.isEmpty()) reason else "$reason ($note)"
            return when (val result = controller.captureByAgent(fullReason, waitMs)) {
                is CameraCaptureResult.Attached -> {
                    val frame = result.frame
                    inbox.add(frame)
                    mapOf(
                        "success" to true,
                        "frame_id" to frame.id,
                        "width" to frame.width,
                        "height" to frame.height,
                        "mime_type" to frame.mimeType,
                        "lens" to frame.lens.name.lowercase(),
                        "suspect" to frame.suspect,
                        "quality" to mapOf(
                            "sharpness" to frame.quality.sharpness,
                            "mean_brightness" to frame.quality.meanBrightness,
                            "clipping_fraction" to frame.quality.clippingFraction,
                            "duplicate" to frame.quality.duplicate,
                            "verdict" to frame.quality.verdict.name.lowercase(),
                        ),
                        "image_attached" to true,
                        "note" to "The frame is delivered to you as a [camera observation] message in the context.",
                    )
                }

                CameraCaptureResult.CameraOff -> cameraUnavailable()

                is CameraCaptureResult.Failed -> {
                    val limit = result.limit
                    if (limit != null) {
                        failure(
                            code = limit.code,
                            message = limit.message,
                            retryAfterMs = limit.retryAfterMs,
                            scope = limit.scope,
                        )
                    } else {
                        when (result.error) {
                            CameraError.NotAvailable -> cameraUnavailable()
                            CameraError.Timeout -> failure("camera_timeout", "Камера не успела сделать кадр.", null)
                            CameraError.CaptureFailed -> failure("camera_capture_failed", "Не удалось получить кадр с камеры.", null)
                            CameraError.PermissionDenied -> failure("camera_permission_denied", "Нет разрешения на камеру.", null)
                            CameraError.NoCamera -> failure("camera_unavailable", "На устройстве нет доступной камеры.", null)
                            CameraError.StartFailed -> failure("camera_unavailable", "Камера не запустилась.", null)
                        }
                    }
                }
            }
        }
    }

    private fun cameraUnavailable(): Map<String, Any> = failure(
        code = "camera_unavailable",
        message = "Камера выключена. Включи её кнопкой камеры в верхней панели активного Hands-Free, и повтори вызов.",
        retryAfterMs = null,
    )

    private fun failure(
        code: String,
        message: String,
        retryAfterMs: Long?,
        scope: String? = null,
    ): Map<String, Any> = buildMap {
        put("success", false)
        put(
            "error",
            buildMap {
                put("code", code)
                put("message", message)
                if (scope != null) put("scope", scope)
                if (retryAfterMs != null) put("retry_after_ms", retryAfterMs)
            },
        )
    }
}
