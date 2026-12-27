package com.pusios.pots.camera

import com.pusios.pots.data.Attachment
import com.pusios.pots.inference.InferenceMessage
import com.pusios.pots.inference.LocalInferenceEngine
import com.pusios.pots.inference.LocalModel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.io.encoding.Base64

/**
 * Describes a camera frame locally when the active chat model is text-only.
 *
 * Runs on the already installed LiteRT engine and only with a vision model whose weights
 * are on disk (no downloads, no new pins). Calls are serialized by a mutex so two
 * descriptions never load/infer at the same time, and the whole task is bounded by
 * [timeoutMs]; any failure — no vision model, insufficient memory, timeout — degrades to
 * `null`, which the observation turns into an honest text-only note.
 */
interface CameraVisionDescriber {
    suspend fun describe(frame: CameraFrame): String?
}

class LocalLiteRTVisionDescriber(
    private val engine: LocalInferenceEngine,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    private val prompt: String = DEFAULT_PROMPT,
) : CameraVisionDescriber {

    private val mutex = Mutex()

    override suspend fun describe(frame: CameraFrame): String? = withTimeoutOrNull(timeoutMs) {
        mutex.withLock {
            val model = pickVisionModel(engine) ?: return@withLock null
            val downloaded = engine.getDownloadedModels().firstOrNull { it.id == model.id } ?: return@withLock null
            if (engine.currentModelId != downloaded.id || engine.engineState.value != com.pusios.pots.inference.EngineState.READY) {
                val switched = runCatching {
                    engine.initialize(downloaded, model.defaultContextTokens)
                }.isSuccess
                if (!switched) return@withLock null
            }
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
            runCatching {
                engine.chat(messages = listOf(message), systemPrompt = null)
            }.getOrNull()?.text?.trim()?.takeIf { it.isNotEmpty() }
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 25_000L
        const val DEFAULT_PROMPT =
            "Опиши коротко и по фактам, что видно на этом снимке с камеры пользователя (объекты, люди, текст, обстановка). " +
                "Если кадр размыт, тёмен или закрыт — скажи об этом прямо. Не выдумывай того, чего не видно."

        /** First downloaded vision model, preferring the one already loaded. */
        fun pickVisionModel(engine: LocalInferenceEngine): LocalModel? {
            val downloadedIds = engine.getDownloadedModels().mapTo(mutableSetOf()) { it.id }
            val vision = engine.getAvailableModels().filter { it.supportsImages && it.id in downloadedIds }
            if (vision.isEmpty()) return null
            val current = engine.currentModelId
            return vision.firstOrNull { it.id == current } ?: vision.first()
        }
    }
}
