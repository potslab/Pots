package com.pusios.pots.tools

import com.pusios.pots.data.AppSettings
import com.pusios.pots.data.Attachment
import com.pusios.pots.media.AudioFlow
import com.pusios.pots.media.MediaJobRequest
import com.pusios.pots.media.MediaJobState
import com.pusios.pots.media.MediaJobStatus
import com.pusios.pots.media.MediaKind
import com.pusios.pots.media.MediaLog
import com.pusios.pots.media.MediaMinimalDefaults
import com.pusios.pots.media.MediaModel
import com.pusios.pots.media.MediaProvider
import com.pusios.pots.media.MediaReference
import com.pusios.pots.media.PromptEnhancer
import com.pusios.pots.media.PromptTarget
import com.pusios.pots.media.audioFlow
import com.pusios.pots.media.defaultAudioModel
import com.pusios.pots.media.getInstanceMediaAudioModelId
import com.pusios.pots.media.getInstanceMediaAudioMusicModelId
import com.pusios.pots.media.getInstanceMediaAudioTtsModelId
import com.pusios.pots.media.getInstanceMediaImageModelId
import com.pusios.pots.media.getInstanceMediaVideoModelId
import com.pusios.pots.media.isLocalTtsId
import com.pusios.pots.network.tools.ParameterSchema
import com.pusios.pots.network.tools.Tool
import com.pusios.pots.network.tools.ToolInfo
import com.pusios.pots.network.tools.ToolSchema
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.tool_media_enhance_prompt_description
import pots.composeapp.generated.resources.tool_media_enhance_prompt_name
import pots.composeapp.generated.resources.tool_media_generate_image_description
import pots.composeapp.generated.resources.tool_media_generate_image_name
import pots.composeapp.generated.resources.tool_media_generate_music_description
import pots.composeapp.generated.resources.tool_media_generate_music_name
import pots.composeapp.generated.resources.tool_media_generate_speech_description
import pots.composeapp.generated.resources.tool_media_generate_speech_name
import pots.composeapp.generated.resources.tool_media_generate_video_description
import pots.composeapp.generated.resources.tool_media_generate_video_name
import pots.composeapp.generated.resources.tool_media_list_models_description
import pots.composeapp.generated.resources.tool_media_list_models_name
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Agent media tools. Gated by the per-tool toggles `generate_image`,
 * `generate_video`, `generate_music`, `generate_speech`, `list_media_models`,
 * `enhance_prompt` (see `tools.md`).
 *
 * The provider and the API key come from the *active media service*
 * (`activeMediaService`), not from the chat instance: the tool set passes
 * `ActiveMediaProvider` plus the key of that instance.
 *
 * The tools take an optional `model` override; when omitted they use the
 * per-instance image/video/audio model chosen in Settings → Services → Media.
 * Speech and music fall back to the legacy audio selection and then to the
 * catalog defaults of [defaultAudioModel].
 *
 * Every generation resolves the catalog model first and feeds the explicit
 * arguments through [MediaMinimalDefaults]: quality/price stay minimal unless
 * the user explicitly asked for more, and unknown or unsupported options are
 * rejected before any submit.
 *
 * `generate_image` accepts a `reference_image` for edit / image-to-image:
 * the literal `attachment` (the photo the user attached to the current chat
 * message), a public `https://` URL, or an app-storage path. The model the user
 * selected is always kept; if it cannot take a reference the call fails with a
 * clear error instead of switching models.
 */
object MediaTools {

    /** Submit then poll (3s → 30s) until terminal or budget exhausted. */
    private suspend fun pollUntilDone(
        apiKey: String,
        request: MediaJobRequest,
        provider: MediaProvider,
        maxWaits: Int,
    ): MediaJobState {
        var state = provider.submitJob(apiKey, request)
        var waitMs = 3_000L
        repeat(maxWaits) {
            if (state.isTerminal) return state
            kotlinx.coroutines.delay(waitMs)
            state = provider.pollJob(apiKey, state.jobId)
            waitMs = (waitMs * 2).coerceAtMost(30_000L)
        }
        return state
    }

    /** One key per submit: the provider replays the same job for 24 h instead of charging twice. */
    @OptIn(ExperimentalUuidApi::class)
    private fun newIdempotencyKey(): String = Uuid.random().toString()

    private const val CATALOG_UNAVAILABLE = "Media catalog unavailable. Check the media service in Settings -> Services -> Media and try again."
    private const val RESULTS_EXPIRE_HINT = "Results expire after 5 days; save them locally."

    private val IMAGE_OPTION_ARGS = listOf("aspect_ratio", "resolution", "quality", "mode", "tier")
    private val VIDEO_OPTION_ARGS = listOf("duration", "resolution", "quality", "mode", "tier", "version", "audio", "generate_audio", "image_url")
    private val MUSIC_OPTION_ARGS = listOf("style", "lyrics", "instrumental", "title", "version", "duration", "quality")
    private val SPEECH_OPTION_ARGS = listOf("voice", "quality", "engine")

    const val ID_GENERATE_IMAGE = "generate_image"
    const val ID_GENERATE_VIDEO = "generate_video"
    const val ID_GENERATE_MUSIC = "generate_music"
    const val ID_GENERATE_SPEECH = "generate_speech"
    const val ID_LIST_MODELS = "list_media_models"
    const val ID_ENHANCE_PROMPT = "enhance_prompt"

    fun toolInfos(): List<ToolInfo> = listOf(
        ToolInfo(
            id = ID_GENERATE_IMAGE,
            name = "Generate image",
            description = "Generate or edit an image with the configured media provider",
            nameRes = Res.string.tool_media_generate_image_name,
            descriptionRes = Res.string.tool_media_generate_image_description,
            isEnabled = true,
            userToggleable = true,
        ),
        ToolInfo(
            id = ID_GENERATE_VIDEO,
            name = "Generate video",
            description = "Generate a video with the configured media provider",
            nameRes = Res.string.tool_media_generate_video_name,
            descriptionRes = Res.string.tool_media_generate_video_description,
            isEnabled = true,
            userToggleable = true,
        ),
        ToolInfo(
            id = ID_GENERATE_MUSIC,
            name = "Generate music",
            description = "Generate music, a song or a sound effect with the configured media provider",
            nameRes = Res.string.tool_media_generate_music_name,
            descriptionRes = Res.string.tool_media_generate_music_description,
            isEnabled = true,
            userToggleable = true,
        ),
        ToolInfo(
            id = ID_GENERATE_SPEECH,
            name = "Generate speech",
            description = "Synthesize speech (TTS) from text with the configured media provider",
            nameRes = Res.string.tool_media_generate_speech_name,
            descriptionRes = Res.string.tool_media_generate_speech_description,
            isEnabled = true,
            userToggleable = true,
        ),
        ToolInfo(
            id = ID_LIST_MODELS,
            name = "List media models",
            description = "List image/video/audio/music models with prices from the media provider",
            nameRes = Res.string.tool_media_list_models_name,
            descriptionRes = Res.string.tool_media_list_models_description,
            isEnabled = true,
            userToggleable = true,
        ),
        ToolInfo(
            id = ID_ENHANCE_PROMPT,
            name = "Enhance prompt",
            description = "Build a target-specific prompt template the agent can rewrite",
            nameRes = Res.string.tool_media_enhance_prompt_name,
            descriptionRes = Res.string.tool_media_enhance_prompt_description,
            isEnabled = true,
            userToggleable = true,
        ),
    )

    private fun argString(args: Map<String, Any>, key: String): String? {
        val raw = args[key] ?: return null
        val text = when (raw) {
            is String -> raw

            is Boolean -> raw.toString()

            is Number -> {
                val d = raw.toDouble()
                if (d.isFinite() && d == d.toLong().toDouble()) d.toLong().toString() else d.toString()
            }

            else -> raw.toString()
        }.trim()
        return text.takeIf { it.isNotEmpty() }
    }

    private fun explicitOpts(args: Map<String, Any>, keys: List<String>): Map<String, String> {
        val result = linkedMapOf<String, String>()
        for (key in keys) argString(args, key)?.let { result[key] = it }
        return result
    }

    private fun errorResult(message: String): Map<String, Any> = mapOf("success" to false, "error" to message)

    private suspend fun loadCatalog(provider: MediaProvider, key: String, tool: String): List<MediaModel>? {
        val catalog = runCatching { provider.listModels(key) }.getOrNull()
        if (catalog == null) MediaLog.w("$tool: media catalog unavailable")
        return catalog
    }

    private fun jobResult(
        state: MediaJobState,
        model: String,
        markdown: (List<String>) -> String,
    ): Map<String, Any> = mapOf(
        "success" to true,
        "jobId" to state.jobId,
        "status" to state.status.name,
        "model" to model,
        "costRub" to state.priceRub,
        "resultUrls" to state.resultUrls,
        "failMsg" to (state.failMsg ?: ""),
        "markdown" to markdown(state.resultUrls),
        "hint" to RESULTS_EXPIRE_HINT,
    )

    private sealed interface ModelPick {
        data class Ok(val model: MediaModel) : ModelPick
        data class Fail(val message: String) : ModelPick
    }

    private fun flowLabel(flow: AudioFlow): String = when (flow) {
        AudioFlow.Music -> "music"
        AudioFlow.Tts -> "speech (TTS)"
    }

    /**
     * Resolves the per-flow audio model: explicit `model` arg, then the flow's
     * saved selection, then the legacy shared audio selection when it belongs to
     * this flow, then the catalog default ([defaultAudioModel]).
     */
    private fun pickAudioModel(
        catalog: List<MediaModel>,
        appSettings: AppSettings,
        instanceId: String,
        modelArg: String?,
        flow: AudioFlow,
    ): ModelPick {
        val saved = when (flow) {
            AudioFlow.Tts -> appSettings.getInstanceMediaAudioTtsModelId(instanceId)
            AudioFlow.Music -> appSettings.getInstanceMediaAudioMusicModelId(instanceId)
        }
        val requested = modelArg?.takeIf { it.isNotBlank() } ?: saved.takeIf { it.isNotBlank() }
        if (requested != null && requested.isLocalTtsId()) {
            return ModelPick.Fail(
                "Local TTS model '$requested' cannot be used by the media tool. Pick a cloud ${flowLabel(flow)} model in Settings -> Services -> Media.",
            )
        }
        val legacyId = appSettings.getInstanceMediaAudioModelId(instanceId).takeIf { it.isNotBlank() }
        val effectiveId = requested ?: legacyId?.takeIf { legacy ->
            catalog.firstOrNull { it.id == legacy }?.audioFlow() == flow
        }
        if (effectiveId != null) {
            val model = catalog.firstOrNull { it.id == effectiveId }
                ?: return ModelPick.Fail(
                    "${flowLabel(flow)} model '$effectiveId' is not in the provider catalog. Pick another model in Settings -> Services -> Media or use list_media_models.",
                )
            val actualFlow = model.audioFlow()
            if (actualFlow != flow) {
                val belongs = if (actualFlow != null) " (it belongs to the ${actualFlow.storageKey} flow)" else " (it is not a generative audio model)"
                return ModelPick.Fail(
                    "Model '${model.id}' is not a ${flowLabel(flow)} model$belongs. Pick a ${flowLabel(flow)} model in Settings -> Services -> Media.",
                )
            }
            return ModelPick.Ok(model)
        }
        val fallback = defaultAudioModel(catalog, flow)
            ?: return ModelPick.Fail(
                "No ${flowLabel(flow)} model selected and the provider catalog has none. Pick one in Settings -> Services -> Media.",
            )
        return ModelPick.Ok(fallback)
    }

    fun generateImageTool(
        appSettings: AppSettings,
        apiKey: () -> String,
        instanceId: () -> String,
        provider: MediaProvider,
        attachmentProvider: () -> List<Attachment> = { emptyList() },
    ): Tool = object : Tool {
        override val timeout: Duration get() = 30.minutes

        override val schema = ToolSchema(
            name = ID_GENERATE_IMAGE,
            description = "Generate an image, or edit one using a reference. Returns jobId, resultUrls and cost in RUB. " +
                "Quality/price defaults are minimal (cheapest options); pass quality/resolution/mode/tier only when " +
                "the user explicitly asked for higher quality. reference_image accepts: \"attachment\" (the photo the " +
                "user attached to the chat message), a public https URL, or an app-storage path. Use list_media_models if you need a model id.",
            parameters = mapOf(
                "prompt" to ParameterSchema("string", "What the image should show", true),
                "model" to ParameterSchema("string", "Image model id (optional, uses Settings default)", false),
                "aspect_ratio" to ParameterSchema("string", "1:1, 16:9, 9:16, 4:3, 3:4 (optional)", false),
                "resolution" to ParameterSchema("string", "Resolution option (optional; only when the user explicitly asked)", false),
                "quality" to ParameterSchema("string", "Quality option, e.g. low/high (optional; only when the user explicitly asked)", false),
                "mode" to ParameterSchema("string", "Model mode option (optional)", false),
                "tier" to ParameterSchema("string", "Model tier/variant option (optional; only when the user explicitly asked)", false),
                "reference_image" to ParameterSchema(
                    "string",
                    "Source image to edit: \"attachment\", public https URL, or app-storage path (optional)",
                    false,
                ),
            ),
        )

        override suspend fun execute(args: Map<String, Any>): Any {
            val prompt = argString(args, "prompt").orEmpty()
            if (prompt.isBlank()) return errorResult("prompt is required")
            val referenceArg = argString(args, "reference_image").orEmpty()
            val reference = when {
                referenceArg.isEmpty() -> null

                else -> resolveReference(referenceArg, attachmentProvider)
                    ?: return errorResult(
                        "reference_image is not available. Use \"attachment\" for the user's photo, a public https URL, or an app-storage path.",
                    )
            }
            val model = argString(args, "model")
                ?: appSettings.getInstanceMediaImageModelId(instanceId()).takeIf { it.isNotBlank() }
                ?: return errorResult("No image model selected. Set one in Settings -> Services -> Media, or pass model.")
            val key = apiKey()
            val catalog = loadCatalog(provider, key, ID_GENERATE_IMAGE) ?: return errorResult(CATALOG_UNAVAILABLE)
            val chosen = catalog.firstOrNull { it.id == model }
                ?: return errorResult(
                    "Image model '$model' is not in the provider catalog. Pick another model in Settings -> Services -> Media or use list_media_models.",
                )
            if (chosen.kind != MediaKind.Image) {
                return errorResult(
                    "Model '${chosen.id}' is a ${chosen.kind.name.lowercase()} model, not an image model. Pick an image model in Settings -> Services -> Media.",
                )
            }
            if (reference != null && !chosen.acceptsImageReference) {
                MediaLog.w("generate_image: model $model does not accept a reference image")
                return errorResult(
                    "Model $model does not accept a reference image. Ask the user to pick a reference-capable model in the Media studio, or omit reference_image.",
                )
            }
            val explicit = explicitOpts(args, IMAGE_OPTION_ARGS)
            // With a reference the provider injects the model's own edit route into `mode`.
            val plan = MediaMinimalDefaults.resolve(
                chosen,
                explicit,
                skipAxes = if (reference != null) setOf("mode") else emptySet(),
                inputs = MediaMinimalDefaults.RequestInputs(hasImage = reference != null),
            )
            if (!plan.isValid) return errorResult(plan.errors.joinToString("; "))
            MediaLog.i("generate_image: model=$model ref=${reference != null} opts=${plan.opts.keys} promptLen=${prompt.length}")
            val state = pollUntilDone(
                apiKey = key,
                request = MediaJobRequest(
                    model = model,
                    prompt = prompt,
                    opts = plan.opts,
                    references = listOfNotNull(reference),
                    idempotencyKey = newIdempotencyKey(),
                ),
                provider = provider,
                maxWaits = 60,
            )
            if (state.status != MediaJobStatus.Success) {
                MediaLog.w("generate_image finished non-success: status=${state.status} fail=${state.failMsg}")
            }
            return jobResult(state, model) { urls ->
                urls.firstOrNull()?.let { "![Сгенерированное изображение]($it)" }.orEmpty()
            }
        }
    }

    /** Turns the `reference_image` argument into a provider-ready reference. */
    private fun resolveReference(raw: String, attachmentProvider: () -> List<Attachment>): MediaReference? = when {
        raw.equals("attachment", ignoreCase = true) || raw.equals("вложение", ignoreCase = true) -> {
            val image = attachmentProvider().lastOrNull { it.mimeType.startsWith("image/") && it.data.isNotBlank() }
            image?.let { MediaReference(base64DataUri = "data:${it.mimeType};base64,${it.data}") }
        }

        raw.startsWith("https://") -> MediaReference(url = raw)

        raw.startsWith("data:") -> MediaReference(base64DataUri = raw)

        else -> MediaReference(localPath = raw)
    }

    fun generateVideoTool(
        appSettings: AppSettings,
        apiKey: () -> String,
        instanceId: () -> String,
        provider: MediaProvider,
    ): Tool = object : Tool {
        override val timeout: Duration get() = 30.minutes

        override val schema = ToolSchema(
            name = ID_GENERATE_VIDEO,
            description = "Generate a video from a text prompt. Returns jobId, resultUrls and cost in RUB. " +
                "Quality/resolution/duration defaults are minimal; pass them only when the user explicitly asked for a " +
                "better/longer video. Use list_media_models if you need a model id.",
            parameters = mapOf(
                "prompt" to ParameterSchema("string", "What the video should show", true),
                "model" to ParameterSchema("string", "Video model id (optional, uses Settings default)", false),
                "duration" to ParameterSchema("string", "Duration in seconds, e.g. 5, 10 (optional; longer only when explicitly asked)", false),
                "resolution" to ParameterSchema("string", "480p, 720p, 1080p (optional; only when the user explicitly asked)", false),
                "quality" to ParameterSchema("string", "Quality option (optional; only when the user explicitly asked)", false),
                "mode" to ParameterSchema("string", "Model mode option, e.g. std/pro/4K (optional; only when the user explicitly asked)", false),
                "tier" to ParameterSchema("string", "Model tier option, e.g. lite/fast/quality (optional; only when explicitly asked)", false),
                "version" to ParameterSchema("string", "Model version option (optional; only when the user explicitly asked)", false),
                "audio" to ParameterSchema("string", "Sound toggle true/false (optional; only when the user explicitly asked for sound)", false),
                "generate_audio" to ParameterSchema("string", "Sound toggle true/false (optional; only when the user explicitly asked for sound)", false),
                "image_url" to ParameterSchema("string", "Public https first-frame image URL (optional)", false),
            ),
        )

        override suspend fun execute(args: Map<String, Any>): Any {
            val prompt = argString(args, "prompt").orEmpty()
            if (prompt.isBlank()) return errorResult("prompt is required")
            val model = argString(args, "model")
                ?: appSettings.getInstanceMediaVideoModelId(instanceId()).takeIf { it.isNotBlank() }
                ?: return errorResult("No video model selected. Set one in Settings -> Services -> Media, or pass model.")
            val key = apiKey()
            val catalog = loadCatalog(provider, key, ID_GENERATE_VIDEO) ?: return errorResult(CATALOG_UNAVAILABLE)
            val chosen = catalog.firstOrNull { it.id == model }
                ?: return errorResult(
                    "Video model '$model' is not in the provider catalog. Pick another model in Settings -> Services -> Media or use list_media_models.",
                )
            if (chosen.kind != MediaKind.Video) {
                return errorResult(
                    "Model '${chosen.id}' is a ${chosen.kind.name.lowercase()} model, not a video model. Pick a video model in Settings -> Services -> Media.",
                )
            }
            val explicit = explicitOpts(args, VIDEO_OPTION_ARGS)
            val plan = MediaMinimalDefaults.resolve(chosen, explicit)
            if (!plan.isValid) return errorResult(plan.errors.joinToString("; "))
            MediaLog.i("generate_video: model=$model opts=${plan.opts.keys} promptLen=${prompt.length}")
            val state = pollUntilDone(
                apiKey = key,
                request = MediaJobRequest(model = model, prompt = prompt, opts = plan.opts, idempotencyKey = newIdempotencyKey()),
                provider = provider,
                maxWaits = 120,
            )
            if (state.status != MediaJobStatus.Success) {
                MediaLog.w("generate_video finished non-success: status=${state.status} fail=${state.failMsg}")
            }
            return jobResult(state, model) { urls ->
                urls.firstOrNull()?.let { "![Сгенерированное видео]($it)" }.orEmpty()
            }
        }
    }

    fun generateMusicTool(
        appSettings: AppSettings,
        apiKey: () -> String,
        instanceId: () -> String,
        provider: MediaProvider,
    ): Tool = object : Tool {
        override val timeout: Duration get() = 30.minutes

        override val schema = ToolSchema(
            name = ID_GENERATE_MUSIC,
            description = "Generate music, a song or a sound effect with the configured media provider. Uses the music model " +
                "chosen in Settings -> Services -> Media unless model is passed. Returns jobId, resultUrls, model and costRub. " +
                "Quality/version/duration defaults are minimal; pass style/lyrics/instrumental/title/version/duration only " +
                "when the user explicitly asked and the model supports them — otherwise put the full song description and " +
                "lyrics into prompt.",
            parameters = mapOf(
                "prompt" to ParameterSchema("string", "Full musical prompt: style, mood, tempo, instruments, structure, vocal; include full lyrics for a song", true),
                "model" to ParameterSchema("string", "Music model id (optional, uses Settings default)", false),
                "style" to ParameterSchema("string", "Style/genre text (optional, only when the model supports style)", false),
                "lyrics" to ParameterSchema("string", "Full song lyrics (optional, only when the model supports lyrics)", false),
                "instrumental" to ParameterSchema("boolean", "true for instrumental only (optional, only when explicitly requested)", false),
                "title" to ParameterSchema("string", "Track title (optional)", false),
                "version" to ParameterSchema("string", "Model version (optional, only when the user explicitly asked for a newer/better version)", false),
                "duration" to ParameterSchema("string", "Duration in seconds (optional, only when the user explicitly asked for a longer track)", false),
                "quality" to ParameterSchema("string", "Quality option (optional, only when the user explicitly asked)", false),
            ),
        )

        override suspend fun execute(args: Map<String, Any>): Any {
            val prompt = argString(args, "prompt").orEmpty()
            if (prompt.isBlank()) return errorResult("prompt is required")
            val key = apiKey()
            val catalog = loadCatalog(provider, key, ID_GENERATE_MUSIC) ?: return errorResult(CATALOG_UNAVAILABLE)
            val chosen = when (val pick = pickAudioModel(catalog, appSettings, instanceId(), argString(args, "model"), AudioFlow.Music)) {
                is ModelPick.Ok -> pick.model
                is ModelPick.Fail -> return errorResult(pick.message)
            }
            val explicit = explicitOpts(args, MUSIC_OPTION_ARGS)
            val plan = MediaMinimalDefaults.resolve(chosen, explicit)
            if (!plan.isValid) return errorResult(plan.errors.joinToString("; "))
            MediaLog.i("generate_music: model=${chosen.id} opts=${plan.opts.keys} promptLen=${prompt.length}")
            val state = pollUntilDone(
                apiKey = key,
                request = MediaJobRequest(model = chosen.id, prompt = prompt, opts = plan.opts, idempotencyKey = newIdempotencyKey()),
                provider = provider,
                maxWaits = 120,
            )
            if (state.status != MediaJobStatus.Success) {
                MediaLog.w("generate_music finished non-success: status=${state.status} fail=${state.failMsg}")
            }
            return jobResult(state, chosen.id) { urls ->
                urls.mapIndexed { index, url ->
                    val label = if (urls.size > 1) "Сгенерированная музыка ${index + 1}" else "Сгенерированная музыка"
                    "[$label]($url)"
                }.joinToString("\n")
            }
        }
    }

    fun generateSpeechTool(
        appSettings: AppSettings,
        apiKey: () -> String,
        instanceId: () -> String,
        provider: MediaProvider,
    ): Tool = object : Tool {
        override val timeout: Duration get() = 30.minutes

        override val schema = ToolSchema(
            name = ID_GENERATE_SPEECH,
            description = "Synthesize speech (TTS) from text with the configured media provider. Uses the TTS model chosen in " +
                "Settings -> Services -> Media unless model is passed. Returns jobId, resultUrls, model and costRub. Pass " +
                "voice/quality/engine only when the user explicitly asked and the model supports them.",
            parameters = mapOf(
                "text" to ParameterSchema("string", "Text to voice (alias: prompt)", false),
                "prompt" to ParameterSchema("string", "Text to voice (alias: text)", false),
                "model" to ParameterSchema("string", "TTS model id (optional, uses Settings default)", false),
                "voice" to ParameterSchema("string", "Voice option (optional, only when the user explicitly asked for a voice)", false),
                "quality" to ParameterSchema("string", "Quality option (optional, only when the user explicitly asked)", false),
                "engine" to ParameterSchema("string", "Engine option, e.g. turbo (optional, only when the user explicitly asked)", false),
            ),
        )

        override suspend fun execute(args: Map<String, Any>): Any {
            val text = argString(args, "text") ?: argString(args, "prompt").orEmpty()
            if (text.isBlank()) return errorResult("text (or prompt) is required")
            val key = apiKey()
            val catalog = loadCatalog(provider, key, ID_GENERATE_SPEECH) ?: return errorResult(CATALOG_UNAVAILABLE)
            val chosen = when (val pick = pickAudioModel(catalog, appSettings, instanceId(), argString(args, "model"), AudioFlow.Tts)) {
                is ModelPick.Ok -> pick.model
                is ModelPick.Fail -> return errorResult(pick.message)
            }
            val explicit = explicitOpts(args, SPEECH_OPTION_ARGS)
            val plan = MediaMinimalDefaults.resolve(chosen, explicit)
            if (!plan.isValid) return errorResult(plan.errors.joinToString("; "))
            MediaLog.i("generate_speech: model=${chosen.id} opts=${plan.opts.keys} textLen=${text.length}")
            val state = pollUntilDone(
                apiKey = key,
                request = MediaJobRequest(model = chosen.id, prompt = text, opts = plan.opts, idempotencyKey = newIdempotencyKey()),
                provider = provider,
                maxWaits = 60,
            )
            if (state.status != MediaJobStatus.Success) {
                MediaLog.w("generate_speech finished non-success: status=${state.status} fail=${state.failMsg}")
            }
            return jobResult(state, chosen.id) { urls ->
                urls.mapIndexed { index, url ->
                    val label = if (urls.size > 1) "Озвучка ${index + 1}" else "Озвучка"
                    "[$label]($url)"
                }.joinToString("\n")
            }
        }
    }

    fun listModelsTool(apiKey: () -> String, provider: MediaProvider): Tool = object : Tool {
        override val schema = ToolSchema(
            name = ID_LIST_MODELS,
            description = "List media models with prices. Pass kind=image|video|audio|music|tts|sfx and/or query to filter.",
            parameters = mapOf(
                "kind" to ParameterSchema("string", "Optional filter: image, video, audio, music, tts, sfx, 3d", false),
                "query" to ParameterSchema("string", "Optional substring to match model id or description", false),
            ),
        )

        override suspend fun execute(args: Map<String, Any>): Any {
            val kindArg = argString(args, "kind")?.lowercase()
            val query = argString(args, "query")?.lowercase()
            val models = provider.listModels(apiKey())
            val filtered = models.filter { m ->
                val matchesKind = when (kindArg) {
                    null, "", "all" -> true
                    "image" -> m.kind == MediaKind.Image
                    "video" -> m.kind == MediaKind.Video
                    "audio" -> m.kind == MediaKind.Audio
                    "music", "mue" -> m.kind == MediaKind.Music
                    "tts" -> m.kind == MediaKind.Audio && m.task == "tts"
                    "sfx" -> m.kind == MediaKind.Audio && m.task == "sfx"
                    "3d", "other3d" -> m.kind == MediaKind.Other3d
                    else -> true
                }
                val matchesQuery = query.isNullOrEmpty() ||
                    m.id.contains(query, ignoreCase = true) ||
                    m.note.orEmpty().contains(query, ignoreCase = true)
                matchesKind && matchesQuery
            }
            return filtered.take(120).map {
                mapOf(
                    "model" to it.id,
                    "kind" to it.kind.name.lowercase(),
                    "task" to (it.task ?: ""),
                    "unit" to (it.unit ?: ""),
                    "fromRub" to (it.fromRub ?: -1.0),
                    "priceStatus" to (it.priceStatus ?: ""),
                    "note" to (it.note ?: ""),
                    "acceptsImageReference" to it.acceptsImageReference,
                    "acceptsVideoReference" to it.acceptsVideoReference,
                    "params" to it.params.map { param -> param.key },
                )
            }
        }
    }

    /**
     * Deterministic, network-free template builder: the agent/chat model performs
     * the final rewrite. The template depends on `target` so music, TTS and video
     * prompts are never rewritten as images; it adds no invented quality words.
     */
    fun enhancePromptTool(): Tool = object : Tool {
        override val schema = ToolSchema(
            name = ID_ENHANCE_PROMPT,
            description = "Build a target-specific prompt template for image, video, music or TTS. Deterministic and offline: " +
                "the final rewrite is done by you (the agent/chat model). Does not add quality/price upgrades.",
            parameters = mapOf(
                "prompt" to ParameterSchema("string", "Raw user prompt or text to rewrite", true),
                "target" to ParameterSchema("string", "Rewrite target: image, video, music or tts (default: image)", false),
            ),
        )

        override suspend fun execute(args: Map<String, Any>): Any {
            val prompt = argString(args, "prompt") ?: return errorResult("prompt is required")
            val targetArg = argString(args, "target")?.lowercase().orEmpty()
            val target = when (targetArg) {
                "", "image" -> PromptTarget.Image
                "video" -> PromptTarget.Video
                "music" -> PromptTarget.Music
                "tts", "speech", "voice" -> PromptTarget.Tts
                else -> return errorResult("Unknown target '$targetArg'. Use image, video, music or tts.")
            }
            val built = PromptEnhancer.clean(PromptEnhancer.buildPrompt(prompt, target))
            return mapOf(
                "success" to true,
                "target" to target.name.lowercase(),
                "prompt" to built,
                "note" to "Deterministic template only — final enhancement is done by the agent/chat model. " +
                    "Do not add quality/price upgrades (high, 4K, pro) unless the user explicitly asked.",
            )
        }
    }
}
