package com.pusios.pots.media

import com.pusios.pots.data.AppSettings
import com.pusios.pots.data.DataRepository
import com.pusios.pots.data.Service
import com.pusios.pots.data.ServiceInstance
import com.pusios.pots.data.getConfiguredServiceInstances
import com.pusios.pots.data.getInstanceApiKey

/**
 * Cloud TTS catalog rules: which provider models can read text aloud with a
 * user-picked voice, and what goes into `opts` for a synthesis request.
 *
 * The provider catalog is the only source (PlusVibe `task=tts`, GPTunnel
 * `type=AUDIO`): a model qualifies only when it is an audio TTS model and has
 * at least one select parameter with options to pick a voice from. Clone
 * models whose `voice` / `voice_id` is free text are not offered — there is no
 * list to pick from.
 */
fun cloudTtsModels(catalog: List<MediaModel>): List<MediaModel> = catalog.filter { model ->
    model.kind == MediaKind.Audio &&
        model.task.equals("tts", ignoreCase = true) &&
        model.generationAvailable &&
        model.cloudTtsVoiceParameter() != null
}

/**
 * The voice parameter of a TTS model: `voice` when the catalog has it, else
 * the first key that names a voice (`gemini_voice`, `qwen3_voice`, `голос`).
 * Text parameters (voice cloning) and select parameters without options never
 * qualify.
 */
fun MediaModel.cloudTtsVoiceParameter(): MediaParamDef? {
    val candidates = params.filter { it.isSelectWithOptions() && it.isVoiceKey() }
    return candidates.firstOrNull { it.key.equals(VOICE_KEY, ignoreCase = true) } ?: candidates.firstOrNull()
}

/** Pickable voice values of [this] model, in catalog order. */
fun MediaModel.cloudTtsVoiceOptions(): List<String> = cloudTtsVoiceParameter()?.options?.map { it.value }?.filter { it.isNotBlank() }?.distinct().orEmpty()

/** The default Cloud TTS model: the cheapest OpenAI GPT-4o TTS in the PlusVibe catalog (`gpt-4o-mini-tts`). */
const val DEFAULT_CLOUD_TTS_MODEL = "gpt-4o-mini-tts"

/** The saved model when the fresh catalog still lists it, else [DEFAULT_CLOUD_TTS_MODEL] when offered, else the first offer. */
fun resolveCloudTtsModel(models: List<MediaModel>, saved: String): String? {
    val listed = saved.takeIf { it.isNotBlank() }?.let { id -> models.firstOrNull { it.id == id }?.id }
    return listed ?: models.firstOrNull { it.id == DEFAULT_CLOUD_TTS_MODEL }?.id ?: models.firstOrNull()?.id
}

/** The saved voice when the model still offers it, otherwise the parameter default, otherwise the first. */
fun resolveCloudTtsVoice(model: MediaModel, saved: String): String? {
    val param = model.cloudTtsVoiceParameter() ?: return null
    val values = model.cloudTtsVoiceOptions()
    return values.firstOrNull { it == saved }
        ?: param.defaultValue?.takeIf { it in values }
        ?: values.firstOrNull()
}

/**
 * Synthesis `opts`: the chosen voice under the model's own voice key (provider
 * values are passed through verbatim, case included) plus `mp3` when the model
 * documents a `response_format` select with an mp3 option. The model and the
 * voice are never substituted.
 */
fun buildCloudTtsOpts(model: MediaModel, voiceKey: String, voice: String): Map<String, String> {
    val opts = mutableMapOf<String, String>(voiceKey to voice)
    val formatParam = model.params.firstOrNull { it.key.equals(RESPONSE_FORMAT_KEY, ignoreCase = true) && it.isSelectWithOptions() }
    val mp3 = formatParam?.options?.firstOrNull { it.value.equals("mp3", ignoreCase = true) }
    if (mp3 != null) opts[formatParam.key] = mp3.value
    return opts
}

/** The saved Cloud TTS target, resolved against the configured services. */
data class CloudTtsSettings(
    val instanceId: String,
    val service: Service,
    val apiKey: String,
    val model: String,
    val voice: String,
)

/**
 * Resolves the settings into a usable target. The provider instance is the
 * saved one when it is still configured and TTS-capable, otherwise the first
 * suitable instance; null when there is no such service, no provider, or the
 * model/voice were never chosen.
 */
fun resolveCloudTtsSettings(
    instances: List<ServiceInstance>,
    apiKeyFor: (String) -> String,
    instanceId: String,
    model: String,
    voice: String,
): CloudTtsSettings? {
    val choice = pickTtsService(ttsServiceChoices(instances, apiKeyFor), instanceId) ?: return null
    if (model.isBlank() || voice.isBlank()) return null
    val provider = mediaProviderFor(choice.service) ?: return null
    if (!provider.supportsTts) return null
    return CloudTtsSettings(
        instanceId = choice.instanceId,
        service = choice.service,
        apiKey = choice.apiKey,
        model = model,
        voice = voice,
    )
}

fun AppSettings.cloudTtsSettings(): CloudTtsSettings? = resolveCloudTtsSettings(
    instances = getConfiguredServiceInstances(),
    apiKeyFor = { getInstanceApiKey(it) },
    instanceId = getTtsCloudServiceInstanceId(),
    model = getTtsCloudModel(),
    voice = getTtsCloudVoice(),
)

fun DataRepository.cloudTtsSettings(): CloudTtsSettings? = resolveCloudTtsSettings(
    instances = getConfiguredServiceInstances(),
    apiKeyFor = { getInstanceApiKey(it) },
    instanceId = getTtsCloudServiceInstanceId(),
    model = getTtsCloudModel(),
    voice = getTtsCloudVoice(),
)

private const val VOICE_KEY = "voice"
private const val RESPONSE_FORMAT_KEY = "response_format"

private fun MediaParamDef.isSelectWithOptions(): Boolean = type.equals("select", ignoreCase = true) && options.isNotEmpty()

private fun MediaParamDef.isVoiceKey(): Boolean {
    val lower = key.lowercase()
    return "voice" in lower || "голос" in lower
}
