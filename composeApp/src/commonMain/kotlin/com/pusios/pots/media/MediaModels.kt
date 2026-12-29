package com.pusios.pots.media

import androidx.compose.runtime.Immutable

/** Media kinds exposed by cloud media providers. Studio v1 drives image + video. */
enum class MediaKind {
    Image,
    Video,
    Audio,
    Music,
    Other3d,
}

fun MediaKind.fromProviderId(raw: String): MediaKind = when (raw.lowercase()) {
    "image" -> MediaKind.Image
    "video" -> MediaKind.Video
    "audio" -> MediaKind.Audio
    "music" -> MediaKind.Music
    "3d", "model", "mesh" -> MediaKind.Other3d
    else -> MediaKind.Image
}

/** Acronym parts of model ids that stay uppercase in the human label. */
private val MODEL_NAME_ACRONYMS = mapOf(
    "gpt" to "GPT",
    "tts" to "TTS",
    "stt" to "STT",
    "hd" to "HD",
    "api" to "API",
    "ai" to "AI",
)

/**
 * Human-readable name of a provider model id (plan §6.2): `gpt-image-2` →
 * «GPT Image 2», `sora_2` → «Sora 2», `eleven-tts-v3` → «Eleven TTS V3».
 * [MediaModel] has no name field, so the label is derived from the id; an
 * empty id has no label.
 */
internal fun modelDisplayName(id: String): String {
    if (id.isBlank()) return ""
    return id.split('-', '_', ' ')
        .filter { it.isNotBlank() }
        .joinToString(" ") { part ->
            MODEL_NAME_ACRONYMS[part.lowercase()] ?: part.replaceFirstChar { it.uppercaseChar() }
        }
}

@Immutable
data class MediaCapValue(
    val value: String,
    val label: String = value,
    /** The catalog's option price in RUB («от» at the default axes); null when unpublished. */
    val priceRub: Double? = null,
    /**
     * Axes this option is only available under (`{"mode": {"image-to-image"}}`,
     * from `params[].optionAvailability[]` / `axes[].options[].availableWhen`);
     * empty when the option is always available.
     */
    val availableWhen: Map<String, Set<String>> = emptyMap(),
)

@Immutable
data class MediaParamDef(
    /** Key inside `opts`, e.g. `aspect_ratio`, `duration`, `resolution`. */
    val key: String,
    val label: String,
    /** Provider type hint: `select`, `text`, `number`, `boolean`. */
    val type: String = "select",
    val defaultValue: String? = null,
    val options: List<MediaCapValue> = emptyList(),
    val required: Boolean = false,
    /** Axes of `opts` this parameter is only available under (`{"input": {"image-to-video"}}`). */
    val availableWhen: Map<String, Set<String>> = emptyMap(),
    /** How many items an array parameter accepts; null when the catalog is silent. */
    val maxItems: Int? = null,
)

/**
 * One route of a video model from `requiredInputs.operations[]`:
 * `{id, when: {axis: value}, allOf, anyOf, exactlyOneOf}`. [whenConditions]
 * holds the opts that select the route (`input=image-to-video`), [anyOf] lists
 * groups of input fields at least one of which the operation needs
 * (`opts.image_url`, `opts.first_frame_file_id`, …).
 */
@Immutable
data class MediaModelOperation(
    val id: String = "",
    val whenConditions: Map<String, Set<String>> = emptyMap(),
    val allOf: Set<String> = emptySet(),
    val anyOf: List<List<String>> = emptyList(),
    val exactlyOneOf: Set<String> = emptySet(),
)

@Immutable
data class MediaVariantPrice(
    /** Routable id (`gpt-image-2:network`, `flux-2:flow`, …). */
    val addressAs: String,
    val label: String? = null,
    /** Price for one full job in RUB, null when unavailable or per-unit. */
    val priceRub: Double? = null,
    val priceUnavailable: Boolean = false,
    val priceStatus: String? = null,
)

/**
 * One price tier of a variable-price model: the price applies when every
 * [whenConditions] entry matches the selected opts — the chosen value is one
 * of the allowed ones (`{"engine": {"minimax-hd"}}`). The provider may list
 * several (`{"quality": ["basic", "high"]}` — live since 2026-11-14).
 * An empty condition map matches any selection (the default tier).
 */
@Immutable
data class MediaTierPrice(
    val label: String?,
    val priceRub: Double?,
    val whenConditions: Map<String, Set<String>>,
)

@Immutable
data class MediaModel(
    /** Public id sent as `model` (`gpt-image-2`, `veo-3.1`, …). */
    val id: String,
    val kind: MediaKind,
    val unit: String? = null,
    val note: String? = null,
    /** Minimal “from” price in RUB; exact only when `priceStatus == "exact"`. */
    val fromRub: Double? = null,
    val priceStatus: String? = null,
    val priceUnavailable: Boolean = false,
    val generationAvailable: Boolean = true,
    val variants: List<MediaVariantPrice> = emptyList(),
    /** Price tiers: the price depends on selected opts (chips). */
    val tiers: List<MediaTierPrice> = emptyList(),
    val params: List<MediaParamDef> = emptyList(),
    /** Max prompt characters documented in the catalog note; null when unknown. */
    val promptLimit: Int? = null,
    /** Provider task hint (`tts`, `asr`, `sfx`, `utility`, …); null when absent. */
    val task: String? = null,
    /** Model accepts a source image (edit / image-to-image / I2V). */
    val acceptsImageReference: Boolean = false,
    /** Model accepts a source video. */
    val acceptsVideoReference: Boolean = false,
    /** Model consumes audio input (STT / transforms) — excluded from the audio sheet. */
    val acceptsAudioReference: Boolean = false,
    /**
     * Modes the catalog documents with a mandatory image input:
     * `requiredInputs.operations[]` whose `when.mode` is this value and whose
     * `anyOf` offers `opts.image_url` / `opts.image_file_id` /
     * `opts.image_base64`. Feeds the `edit` image-route alias in
     * [modeForReferences]; empty when the shape is absent or drifts.
     */
    val imageInputModes: Set<String> = emptySet(),
    /** Video route operations from `requiredInputs.operations[]`; empty on drifted catalogs. */
    val operations: List<MediaModelOperation> = emptyList(),
)

@Immutable
data class MediaPriceQuote(
    /** Quoted price for one job in RUB. */
    val priceRub: Double,
    /** `mq_…` — pass back as `quoteId` on submit. Null for providers without quotes. */
    val quoteId: String? = null,
    val expiresAt: String? = null,
)

/**
 * One user-supplied reference asset for image/video generation.
 * Exactly one of [url] / [base64DataUri] / [localPath] is set:
 * - [url] — public `https://` address the provider downloads itself;
 * - [base64DataUri] — full `data:<mime>;base64,…` string (URL fields reject `data:`);
 * - [localPath] — app-storage path; resolved to a data URI by the provider.
 */
@Immutable
data class MediaReference(
    val url: String? = null,
    val base64DataUri: String? = null,
    val localPath: String? = null,
    val isVideo: Boolean = false,
)

@Immutable
data class MediaJobRequest(
    val model: String,
    val prompt: String,
    val opts: Map<String, String> = emptyMap(),
    val quoteId: String? = null,
    val maxPriceRub: Double? = null,
    /** Idempotency key; provider replays the same job for 24 h. */
    val idempotencyKey: String? = null,
    /** Source assets (edit / image-to-image / first frame). Mapped into `opts` per model. */
    val references: List<MediaReference> = emptyList(),
)

enum class MediaJobStatus {
    Submitting,
    Processing,
    Success,
    Fail,
}

@Immutable
data class MediaJobState(
    val jobId: String,
    val status: MediaJobStatus,
    val model: String? = null,
    val kind: MediaKind? = null,
    val resultUrls: List<String> = emptyList(),
    /** Final charge in RUB (0 until success). */
    val priceRub: Double = 0.0,
    val failMsg: String? = null,
    val errorCode: String? = null,
    /** Money for the failed job came back (GPTunnel `refunded`). */
    val refunded: Boolean = false,
    /** Provider advice (`retry_later`, `fix_input`, …). */
    val advice: String? = null,
    /** True when the job is finally decided and will not start later. */
    val definitive: Boolean = false,
    /** Local copy path in app storage, set after download completes. */
    val localPath: String? = null,
    /** Local copies aligned with [resultUrls]; a `null` entry is a track not downloaded (yet). */
    val localPaths: List<String?> = emptyList(),
    /** Estimated progress 0..1 while processing, null when unknown. */
    val progress: Float? = null,
) {
    val isTerminal: Boolean get() = status == MediaJobStatus.Success || status == MediaJobStatus.Fail
    val isUncertainSubmission: Boolean get() = status == MediaJobStatus.Submitting

    /** Indices of [resultUrls] that still have no local copy (legacy [localPath] counts for index 0). */
    fun pendingTrackIndices(): List<Int> = resultUrls.indices.filter { index ->
        cachedLocalPath(index) == null
    }

    fun cachedLocalPath(index: Int): String? {
        if (index < localPaths.size) return localPaths[index]
        // Legacy states carried a single `localPath` for the first result only.
        if (index == 0 && localPaths.isEmpty()) return localPath
        return null
    }
}

/** Typed media errors mapped from provider HTTP codes; none of these imply a charge. */
sealed class MediaException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    data class BadRequest(val detail: String? = null) : MediaException(detail ?: "Bad media request")
    data class InvalidKey(val detail: String? = null) : MediaException(detail ?: "Invalid media API key")
    data class InsufficientBalance(val detail: String? = null) : MediaException(detail ?: "Insufficient balance")
    data class ModelNotFound(val detail: String? = null) : MediaException(detail ?: "Media model not found")
    data class RateLimited(val retryAfterSeconds: Long? = null, val detail: String? = null) : MediaException(detail ?: "Media rate limited")
    data class UpstreamFailed(val detail: String? = null) : MediaException(detail ?: "Media upstream failed")
    data class Unavailable(val detail: String? = null) : MediaException(detail ?: "Media model unavailable")
    data class Expired(val detail: String? = null) : MediaException(detail ?: "Media result expired")

    /** No configured service can drive media — the app-side answer, never an HTTP one. */
    data class NoMediaService(val detail: String? = null) : MediaException(detail ?: "No media service configured")
    data class Unknown(val detail: String? = null) : MediaException(detail ?: "Unknown media error")
}
