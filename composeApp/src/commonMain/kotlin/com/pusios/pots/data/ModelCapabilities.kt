package com.pusios.pots.data

/**
 * Model IDs (by prefix, lower-cased) that can't drive tool/function-calling loops
 * reliably. Add new small/weak models here when they prove unable to emit well-formed
 * tool_use JSON or to parse tool schemas.
 */
internal val LIMITED_MODELS = listOf(
    "llama3.2:1b",
    "llama3.2:3b",
    "llama3.1:8b",
    "gemma2",
    "gemma:2b",
    "gemma:7b",
    "gemma3",
    "gemma-3",
    "gemma-4-e2b",
    "gemma-4-e4b",
    "phi3:mini",
    "tinyllama",
    "stablelm",
    "codellama",
    "deepseek-coder:1.3b",
    "deepseek-coder:6.7b",
    // Perplexity Sonar models use built-in web search, not OpenAI tool/function calling.
    // Sending a tools[] array is rejected (or silently ignored), so treat them as text-only.
    "sonar",
)

/** True if the model can handle tool_use / tool_result round-trips. */
internal fun supportsTools(modelId: String): Boolean {
    val lower = modelId.lowercase()
    return LIMITED_MODELS.none { lower.startsWith(it) }
}

/**
 * GLM / Zhipu text model ids (normalized: any `provider/` prefix stripped, lower-cased) that
 * DON'T accept image input even though Z.AI's service does — Z.AI serves these text models next
 * to the multimodal GLM-V variants. Sending image content-parts to them returns a hard 400 that
 * then poisons every later turn in the chat (the image stays in history), so we strip images.
 *
 * Exact match only: the vision variants (glm-4.6v, glm-4v-plus, …) share a prefix with the text
 * ones (glm-4.6, glm-4), so prefix matching would wrongly flag them as text-only. DeepSeek is
 * matched by family prefix in [modelSupportsImages] instead: V4.1+ and `-vl` are vision, older
 * chat ids are text-only.
 */
internal val TEXT_ONLY_IMAGE_MODELS: Set<String> = setOf(
    // GLM / Zhipu text models. The -v / v-plus variants are multimodal and are
    // deliberately left out so images still reach them.
    "glm-4.6",
    "glm-4.6-air",
    "glm-4.5",
    "glm-4.5-air",
    "glm-4.5-air:free",
    "glm-4.5-x",
    "glm-4-plus",
    "glm-4-plus-0111",
    "glm-4-air",
    "glm-4-airx",
    "glm-4-long",
    "glm-4-flash",
    "glm-4-32b",
    "glm-z1-airx",
    "glm-z1-air",
    "glm-z1-flash",
    "glm-5",
    "glm5",
    "glm-5.1",
    "glm-5.2",
    "glm5.2",
    "glm-5.2-max",
    "glm-5-turbo",
    "glm-4.7",
    "glm4.7",
    "zai-glm-4.7",
    "glm-4.7-flash",
    "chatglm3-6b",
)

/** `deepseek-v<major>[.<minor>]…` — the version part that decides image input for DeepSeek chat ids. */
private val DEEPSEEK_VERSION = Regex("""^deepseek-v(\d+)(?:\.(\d+))?""")

/**
 * DeepSeek image input by id alone: the `-vl` family has always been multimodal, and from
 * V4.1 on the chat family ships vision too (V4.1 Flash is multimodal on PlusVibe). Older chat
 * ids (V3, V4 Flash, coder, reasoner) stay text-only.
 */
private fun deepSeekSupportsImages(key: String): Boolean {
    if (key.contains("vl")) return true
    val match = DEEPSEEK_VERSION.find(key) ?: return false
    val major = match.groupValues[1].toIntOrNull() ?: return false
    val minor = match.groupValues[2].toIntOrNull() ?: 0
    return major > 4 || (major == 4 && minor >= 1)
}

/**
 * True if the model accepts image input.
 *
 * [declaredVision] is what the provider or its public catalog said about this exact model
 * (`SettingsModel.supportsVision` from `/v1/models` modalities or the PlusVibe/AiTunnel
 * catalog): an explicit `true` or `false` always wins, because the provider knows its own
 * variants better than any id heuristic. `null` — no metadata (manual id, an endpoint without
 * modalities, a stale list) — falls back to the heuristic below.
 *
 * The heuristic defaults to `true` for unknown models: most modern flagship models are
 * multimodal, and stripping images from a model that supports them is a worse failure than
 * leaving the rare unknown text-only model to reject them. DeepSeek is matched by family
 * prefix (V4.1+ and `-vl` are vision, older chat ids are text-only), so it also covers
 * DeepSeek reached through an aggregator. GLM is matched exactly via [TEXT_ONLY_IMAGE_MODELS]
 * because its vision variants share a prefix with the text ones.
 */
internal fun modelSupportsImages(modelId: String, declaredVision: Boolean? = null): Boolean {
    if (declaredVision != null) return declaredVision
    val key = modelId.substringAfterLast('/').lowercase()
    if (key.startsWith("deepseek")) return deepSeekSupportsImages(key)
    return key !in TEXT_ONLY_IMAGE_MODELS
}

/**
 * True if a service+model combo is suitable for autonomous/agentic flows —
 * heartbeat, interactive mode, and any future background feature that runs a
 * tool-calling loop without the user present to course-correct.
 *
 * Two gates, both must hold:
 *  - **Service** must be remote: this describes flows that cannot use the on-device tool loop.
 *  - **Model** must support tools: some small open-weight models don't
 *    (see [LIMITED_MODELS]).
 *
 * Pulse uses [supportsPulseModel] instead, because the on-device engine owns its tool loop.
 */
internal fun supportsAgenticFlows(serviceId: String, modelId: String): Boolean = Service.fromId(serviceId)?.isOnDevice == false && supportsTools(modelId)

/**
 * Whether a service/model can run a background agent such as Pulse.
 *
 * Remote models still need tool support, but the on-device engine now owns its tool loop and has a
 * user-selected tool/MCP subset, so a local model is eligible even though its id may not appear in
 * the remote tool-capability table. The screen supplies only local models that are fully downloaded.
 */
internal fun supportsPulseModel(serviceId: String, modelId: String): Boolean = Service.fromId(serviceId)?.isOnDevice == true || supportsAgenticFlows(serviceId, modelId)

/**
 * OpenAI GPT families from 5.6 on only support function calling on the Responses API
 * (`/v1/responses`). Chat completions answers them with
 * `400 Function tools with reasoning_effort are not supported for gpt-5.6-terra in
 * /v1/chat/completions. To use function tools, use /v1/responses or set reasoning_effort to
 * 'none'.`
 *
 * These families reason by default, so the rejection lands even though Pots never sends
 * `reasoning_effort` — and the documented chat-completions escape hatch (`reasoning_effort:
 * "none"`) would trade away the reasoning these models are chosen for.
 *
 * Matching on the version rather than a list of prefixes means newer families (GPT-6, …) are
 * routed without a code change. Covers the tier ids (`-sol`, `-terra`, `-luna`), bare aliases
 * (`gpt-5.6`, `gpt-6`), and effort-suffixed variants (`gpt-5.6-luna-xhigh`).
 */
private val GPT_VERSION = Regex("""^gpt-(\d+)(?:\.(\d+))?(?:-|$)""")

internal fun isResponsesApiGptFamily(modelId: String): Boolean {
    val match = GPT_VERSION.find(modelId.substringAfterLast('/').lowercase()) ?: return false
    val major = match.groupValues[1].toInt()
    val minor = match.groupValues[2].toIntOrNull() ?: 0
    return major > 5 || (major == 5 && minor >= 6)
}

/**
 * True when this service+model must talk to OpenAI's Responses API instead of chat completions.
 *
 * Gated on reaching OpenAI directly: aggregators that resell the same models (OpenRouter, AI
 * HubMix, …) translate to the Responses API themselves and only accept chat completions, so
 * routing their ids to `/responses` would break them. The OpenAI-Compatible service qualifies when
 * its base URL points at OpenAI, which is what a user reaching for that service as a workaround
 * would configure.
 */
internal fun requiresResponsesApi(service: Service, modelId: String, baseUrl: String = ""): Boolean {
    if (service.responsesUrl == null) return false
    val isOpenAiEndpoint = baseUrl.contains("api.openai.com", ignoreCase = true)
    if (!isOpenAiEndpoint) return false
    return isResponsesApiGptFamily(modelId)
}
