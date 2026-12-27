package com.pusios.pots.camera

import com.pusios.pots.data.Attachment
import com.pusios.pots.inference.EngineState
import com.pusios.pots.inference.InferenceMessage
import com.pusios.pots.inference.LocalInferenceEngine
import com.pusios.pots.inference.LocalModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.io.encoding.Base64

/**
 * Describes a camera frame locally when the active chat model is text-only.
 *
 * Runs on the already installed LiteRT engine and only with a vision model that is already
 * downloaded, loaded and READY — the reply path never starts a multi-GB model load, so a
 * cold engine degrades to `null` at once (the observation then says plainly that no picture
 * and no description reached the model). Calls are serialized by a mutex so two descriptions
 * never infer at the same time; the caller bounds the call with the shared send/drain
 * [CameraDeadline], which is already ticking when the shutter opens.
 */
interface CameraVisionDescriber {
    suspend fun describe(frame: CameraFrame): String?
}

class LocalLiteRTVisionDescriber(
    private val engine: LocalInferenceEngine,
    private val prompt: String = DEFAULT_PROMPT,
) : CameraVisionDescriber {

    private val mutex = Mutex()

    override suspend fun describe(frame: CameraFrame): String? {
        if (readyVisionModel(engine) == null) return null
        return mutex.withLock {
            // The engine can be released or switched by its owner between the check and the
            // lock; re-check so a description never runs against a model that is gone.
            if (readyVisionModel(engine) == null) return@withLock null
            val message = InferenceMessage(
                role = "user",
                content = prompt,
                attachments = listOf(
                    Attachment(
                        data = Base64.encode(frame.jpegBytes),
                        mimeType = frame.mimeType,
                        fileName = "camera-${frame.id}.jpg",
                    ),
                ),
            )
            try {
                engine.chat(messages = listOf(message), systemPrompt = null).text.trim().takeIf { it.isNotEmpty() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                println("LocalLiteRTVisionDescriber: chat failed: ${e.message?.take(200)}")
                null
            }
        }
    }

    companion object {
        const val DEFAULT_PROMPT =
            "Опиши коротко и по фактам, что видно на этом снимке с камеры пользователя (объекты, люди, текст, обстановка). " +
                "Если кадр размыт, тёмен или закрыт — скажи об этом прямо. Не выдумывай того, чего не видно."

        /**
         * The vision model that can describe a frame right now: downloaded, currently loaded
         * and the engine READY. Null otherwise — including a downloaded model that is not
         * loaded yet, because loading it inside the reply path would stall the answer.
         */
        fun readyVisionModel(engine: LocalInferenceEngine): LocalModel? {
            if (engine.engineState.value != EngineState.READY) return null
            val loadedId = engine.currentModelId ?: return null
            val downloadedIds = engine.getDownloadedModels().mapTo(mutableSetOf()) { it.id }
            if (loadedId !in downloadedIds) return null
            return engine.getAvailableModels().firstOrNull { it.id == loadedId && it.supportsImages }
        }
    }
}
