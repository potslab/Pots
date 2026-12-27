package com.pusios.pots.camera

import com.pusios.pots.data.Attachment
import kotlin.io.encoding.Base64

/**
 * One camera frame turned into a context entry.
 *
 * A provider that accepts image content gets the JPEG attached so the model really sees
 * the frame. A text-only provider cannot receive `image_url` content, so the frame is
 * described locally (when a local vision model is available) or the observation says
 * plainly that the image could not be shown — never pretending it was seen.
 */
class CameraObservation(
    val text: String,
    val attachment: Attachment?,
    val visionSupported: Boolean,
)

object CameraObservationBuilder {

    const val HEADER = "[camera observation]"

    fun build(
        frame: CameraFrame,
        visionSupported: Boolean,
        description: String? = null,
    ): CameraObservation {
        val qualityNote = if (frame.suspect) {
            "; quality flagged suspect (blur, poor exposure or duplicate)"
        } else {
            ""
        }
        val lens = frame.lens.name.lowercase()
        val head = "$HEADER Live camera frame ${frame.id} (${frame.width}x${frame.height}, $lens)$qualityNote."
        val reason = frame.reason?.takeIf { it.isNotBlank() }?.let { " Requested: $it." }.orEmpty()
        val body = when {
            visionSupported -> " The image is attached below."
            !description.isNullOrBlank() -> " Local vision description: $description"
            else -> " The active model cannot see images and no local vision description is available; the picture itself is not attached."
        }
        val attachment = if (visionSupported) frame.asAttachment() else null
        return CameraObservation(
            text = head + reason + body,
            attachment = attachment,
            visionSupported = visionSupported,
        )
    }
}

/** The frame as a provider attachment: oriented JPEG built by the controller, no EXIF. */
fun CameraFrame.asAttachment(): Attachment = Attachment(
    data = Base64.encode(jpegBytes),
    mimeType = mimeType,
    fileName = "camera-$id.jpg",
)

/**
 * Which route a captured frame takes to the active chat model.
 *
 * - the active model itself is multimodal → attach the image directly (cloud vision and
 *   on-device LiteRT vision both accept `Attachment` content);
 * - the active chat is a cloud text-only model and a local vision model is loaded and READY
 *   and local analysis is enabled → describe the frame locally, serialized with any local
 *   engine use, and add the description to the observation; the reply path never loads a
 *   vision model, so an unloaded one falls through to TEXT_ONLY;
 * - otherwise → text-only note, so the agent knows no picture reached it.
 *
 * The local analyzer never runs while the chat itself is on-device: it would have to
 * reload/switch the same LiteRT engine mid-turn, which conflicts with the chat engine and
 * its memory headroom.
 */
enum class CameraVisionRoute {
    DIRECT_IMAGE,
    LOCAL_DESCRIPTION,
    TEXT_ONLY,
}

/**
 * How a frame captured right now reaches the active chat model, decided before the tool
 * result is built so `camera_capture` reports the real route instead of a hopeful one.
 */
data class CameraDeliveryInfo(
    val route: CameraVisionRoute,
    /**
     * True when the observation joins the context before the next model round of this turn
     * (the cloud tool loop drains the inbox between rounds). On the on-device engine the tool
     * loop lives inside one `chat()` call, so the frame is seen on the next turn instead.
     */
    val inCurrentTurn: Boolean = true,
)

object CameraVisionRouter {
    fun decide(
        activeChatIsLocal: Boolean,
        activeModelSupportsVision: Boolean,
        localVisionModelAvailable: Boolean,
        localAnalysisEnabled: Boolean,
    ): CameraVisionRoute = when {
        activeModelSupportsVision -> CameraVisionRoute.DIRECT_IMAGE
        !activeChatIsLocal && localVisionModelAvailable && localAnalysisEnabled -> CameraVisionRoute.LOCAL_DESCRIPTION
        else -> CameraVisionRoute.TEXT_ONLY
    }
}
