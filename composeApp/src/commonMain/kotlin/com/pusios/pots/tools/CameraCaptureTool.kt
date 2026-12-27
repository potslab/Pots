package com.pusios.pots.tools

import com.pusios.pots.camera.CameraCaptureResult
import com.pusios.pots.camera.CameraDeliveryInfo
import com.pusios.pots.camera.CameraError
import com.pusios.pots.camera.CameraFrameInbox
import com.pusios.pots.camera.CameraVisionRoute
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
 *
 * [delivery] answers how a frame taken right now reaches the active chat model. The tool
 * result carries that real route ([image_attached] is true only for a vision model) — it
 * must never promise the model a picture it will not receive.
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
        delivery: () -> CameraDeliveryInfo,
    ): Tool = object : Tool {
        override val schema = ToolSchema(
            name = ID,
            description = "Take a fresh frame from the live camera and add it to the conversation context " +
                "as a [camera observation] message (the image itself when the active model sees images; a " +
                "local vision description or an honest text note otherwise — see image_attached in the result). " +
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
                    description = "Optional detail stored with the frame (what the user should point the camera at). " +
                        "The user is not shown it, so tell them the instruction in your reply as well.",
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
                    val plan = delivery()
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
                        "delivery" to plan.route.name.lowercase(),
                        "image_attached" to (plan.route == CameraVisionRoute.DIRECT_IMAGE),
                        "visible_in_current_turn" to plan.inCurrentTurn,
                        "note" to deliveryNote(plan),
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

    private fun deliveryNote(plan: CameraDeliveryInfo): String = when (plan.route) {
        CameraVisionRoute.DIRECT_IMAGE -> if (plan.inCurrentTurn) {
            "The frame is attached to a [camera observation] message in the context; you see the picture in your next round."
        } else {
            "The frame is attached to a [camera observation] message that joins the conversation after this turn; " +
                "on the on-device chat you see the picture in your next turn."
        }

        CameraVisionRoute.LOCAL_DESCRIPTION ->
            "The active chat model is text-only, so the picture itself is not attached. A [camera observation] " +
                "message carries a local vision description of the frame (or states plainly that no description was available)."

        CameraVisionRoute.TEXT_ONLY ->
            "The active model cannot see images and no local vision model is loaded, so the picture itself is not " +
                "attached. A [camera observation] message records the frame as text only."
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
