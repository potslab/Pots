package com.pusios.pots.media

import com.pusios.pots.httpClient
import com.pusios.pots.readAppStorageBytes
import com.pusios.pots.update.sha256Hex
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.delete
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * PlusVibeAPI adapter. Docs snapshot: `docs/knowledge/media-providers/plusvibe.md`.
 *
 * Base URLs: `https://plusvibeapi.ru` (primary), `https://gw.plusvibeapi.ru` (reserve).
 * Auth: `Authorization: Bearer sk-pv-…` (the chat instance key).
 */
class PlusVibeMediaProvider(
    private val baseUrl: String = "https://plusvibeapi.ru",
    clientOverride: HttpClient? = null,
) : MediaProvider {

    /** Exposes `task=tts` audio models with voice options in `params`. */
    override val supportsTts: Boolean = true

    private val client: HttpClient = clientOverride ?: httpClient {
        install(HttpTimeout) {
            requestTimeoutMillis = 180_000
            socketTimeoutMillis = 180_000
            connectTimeoutMillis = 30_000
        }
    }

    private val json = JsonTolerant

    /** Catalog cache for reference mapping: which opts keys each model accepts. */
    private val modelsById = mutableMapOf<String, MediaModel>()

    /** Files API ids of already uploaded bytes, keyed by `mime:sha256`; shared by quote and submit. */
    private val uploadedFileIds = mutableMapOf<String, String>()
    private val uploadedFilesMutex = Mutex()

    override suspend fun listModels(apiKey: String): List<MediaModel> {
        val body = client.get("$baseUrl/api/media-catalog") { authed(apiKey) }.bodyAsText()
        val parsed = parseCatalog(body)
        MediaLog.i(
            "Catalog loaded: ${parsed.size} usable models (" +
                "${parsed.count { it.kind == MediaKind.Image }} image, " +
                "${parsed.count { it.kind == MediaKind.Video }} video, " +
                "${parsed.count { it.kind == MediaKind.Audio }} audio, " +
                "${parsed.count { it.kind == MediaKind.Music }} music)",
        )
        return parsed
    }

    /**
     * Parses the catalog payload and keeps only models usable for generation.
     * The result is also cached by id for reference mapping ([buildGenerateBody]).
     */
    internal fun parseCatalog(body: String): List<MediaModel> {
        val root = json.parseToJsonElement(body).jsonObject
        val models = root["models"]?.jsonArray ?: return emptyList()
        return models
            .mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                // The provider evolves the payload (2026-11-14: array values in
                // `tiers[].when`); one unrecognised shape must drop its model,
                // never the whole list.
                runCatching { parseModel(obj) }
                    .onFailure { MediaLog.w("Catalog model ${obj["model"]} skipped: ${it.message}") }
                    .getOrNull()
            }
            .filter { it.id.isNotBlank() && it.generationAvailable && !it.priceUnavailable }
            .also { usable -> usable.forEach { modelsById[it.id] = it } }
    }

    /** Public per-model price table (spec §19.1); null on any HTTP/parse failure. */
    override suspend fun priceTable(apiKey: String, modelId: String): MediaPriceTable? {
        val response = client.get("$baseUrl/api/media/price-table") {
            parameter("model", modelId)
            authed(apiKey)
        }
        if (response.status.value !in 200..299) {
            MediaLog.w("Price table unavailable: model=$modelId HTTP ${response.status.value}")
            return null
        }
        return parsePriceTable(response.bodyAsText())
    }

    override suspend fun quotePrice(apiKey: String, request: MediaJobRequest): MediaPriceQuote {
        MediaLog.d("Quote request: model=${request.model} refs=${request.references.size}")
        val body = client.post("$baseUrl/api/media/price") {
            authed(apiKey)
            contentType(ContentType.Application.Json)
            setBody(prepareGenerateBody(apiKey, request).toString())
        }.bodyAsText()
        val root = json.parseToJsonElement(body).jsonObject
        val price = root["priceRub"]?.jsonPrimitive?.doubleOrNull
            ?: root["price"]?.jsonPrimitive?.doubleOrNull
            ?: 0.0
        val quote = MediaPriceQuote(
            priceRub = price,
            quoteId = root["quoteId"]?.jsonPrimitive?.contentOrNull,
            expiresAt = root["expiresAt"]?.jsonPrimitive?.contentOrNull,
        )
        MediaLog.d("Quote result: model=${request.model} priceRub=${quote.priceRub} quoteId=${quote.quoteId ?: "-"}")
        return quote
    }

    override suspend fun submitJob(apiKey: String, request: MediaJobRequest): MediaJobState {
        MediaLog.i("Submit: model=${request.model} opts=${request.opts.keys} refs=${request.references.size} keyPresent=${apiKey.isNotBlank()}")
        val response = client.post("$baseUrl/api/media/generate") {
            authed(apiKey)
            contentType(ContentType.Application.Json)
            request.idempotencyKey?.takeIf { it.isNotBlank() }?.let { header("Idempotency-Key", it) }
            setBody(prepareGenerateBody(apiKey, request).toString())
        }
        val body = response.bodyAsText()
        if (response.status.value == 202) {
            val root = json.parseToJsonElement(body).jsonObject
            val jobId = root["jobId"]?.jsonPrimitive?.contentOrNull
            if (jobId.isNullOrBlank()) throw MediaException.Unknown("Empty jobId from provider")
            MediaLog.i("Submitted: jobId=$jobId model=${request.model}")
            return MediaJobState(jobId = jobId, status = MediaJobStatus.Processing, model = request.model)
        }
        MediaLog.e("Submit failed: HTTP ${response.status.value} body=${body.take(500)}")
        throw mapError(response.status.value, body)
    }

    override suspend fun pollJob(apiKey: String, jobId: String): MediaJobState {
        val response = client.get("$baseUrl/api/media/jobs/$jobId") { authed(apiKey) }
        val body = response.bodyAsText()
        if (response.status.value == 404) throw MediaException.ModelNotFound("Job not found")
        if (response.status.value !in 200..299) {
            MediaLog.e("Poll failed: jobId=$jobId HTTP ${response.status.value} body=${body.take(500)}")
            throw mapError(response.status.value, body)
        }
        val root = json.parseToJsonElement(body).jsonObject
        val statusRaw = root["status"]?.jsonPrimitive?.contentOrNull.orEmpty().lowercase()
        val status = when (statusRaw) {
            "success" -> MediaJobStatus.Success
            "fail", "failed", "error" -> MediaJobStatus.Fail
            "submitting" -> MediaJobStatus.Submitting
            else -> MediaJobStatus.Processing
        }
        val failure = root["failure"] as? JsonObject
        val resultUrls = root["resultUrls"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
        return MediaJobState(
            jobId = jobId,
            status = status,
            model = root["model"]?.jsonPrimitive?.contentOrNull,
            kind = root["kind"]?.jsonPrimitive?.contentOrNull?.let { MediaKind.Image.fromProviderId(it) },
            resultUrls = resultUrls,
            priceRub = root["priceRub"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
            failMsg = root["failMsg"]?.jsonPrimitive?.contentOrNull,
            errorCode = root["errorCode"]?.jsonPrimitive?.contentOrNull,
            advice = root["retryGuidance"]?.jsonPrimitive?.contentOrNull
                ?: failure?.get("advice")?.jsonPrimitive?.contentOrNull,
            definitive = failure?.get("definitive")?.jsonPrimitive?.booleanOrNull ?: (status == MediaJobStatus.Fail),
        ).also {
            if (it.status != MediaJobStatus.Processing || it.progress != null) {
                MediaLog.d("Poll: jobId=$jobId status=${it.status} priceRub=${it.priceRub} urls=${it.resultUrls.size} fail=${it.failMsg ?: "-"}")
            }
        }
    }

    override suspend fun downloadResult(apiKey: String, url: String): ByteArray {
        // Signed file URLs need no key; public https uploads also ignore it.
        val bytes = client.get(url).body<ByteArray>()
        MediaLog.i("Downloaded result: ${bytes.size} bytes from ${url.take(80)}")
        return bytes
    }

    // ── Voice cloning «Мой голос» (spec §16, contract «Клонирование голоса») ──

    /** Cloned voices of the account; errors map to the §8 cards. */
    suspend fun listVoices(apiKey: String): List<MediaVoice> {
        val response = client.get("$baseUrl/api/media/voices") { authed(apiKey) }
        val body = response.bodyAsText()
        if (response.status.value !in 200..299) {
            MediaLog.w("List voices failed: HTTP ${response.status.value}")
            val (code, message) = parseVoiceErrorPayload(body)
            throw mapVoiceHttpError(response.status.value, code, message)
        }
        return parseVoicesPayload(body)
    }

    /**
     * Creates a voice from a `data:<mime>;base64,…` sample. The caller owns
     * consent (UI blocks create until it is given) and passes one
     * [idempotencyKey] per attempt, so a retry never creates a second voice.
     */
    suspend fun createVoice(apiKey: String, name: String, engine: String, audioDataUri: String, idempotencyKey: String): MediaVoice {
        MediaLog.i("Create voice: engine=$engine sample=${audioDataUri.length} chars keyPresent=${apiKey.isNotBlank()}")
        val response = client.post("$baseUrl/api/media/voices") {
            authed(apiKey)
            contentType(ContentType.Application.Json)
            header("Idempotency-Key", idempotencyKey)
            setBody(buildVoiceCreateBody(name, engine, audioDataUri).toString())
        }
        val body = response.bodyAsText()
        if (response.status.value !in 200..299) {
            MediaLog.e("Create voice failed: HTTP ${response.status.value} body=${body.take(500)}")
            val (code, message) = parseVoiceErrorPayload(body)
            throw mapVoiceHttpError(response.status.value, code, message)
        }
        // Response shape is not live-verified: parse defensively, default to
        // Processing — the list endpoint will show the real status.
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
        val voiceObj = (root?.get("voice") as? JsonObject) ?: root
        val id = (voiceObj?.get("id") ?: voiceObj?.get("voice_id"))?.jsonPrimitive?.contentOrNull ?: idempotencyKey
        val status = parseVoiceStatus(voiceObj?.get("status")?.jsonPrimitive?.contentOrNull)
        MediaLog.i("Voice created: id=$id status=$status")
        return MediaVoice(id = id, name = name, status = if (status == VoiceStatus.Unknown) VoiceStatus.Processing else status, engine = engine)
    }

    /** Deletes a cloned voice; 404 maps to the «Голос не найден» card. */
    suspend fun deleteVoice(apiKey: String, voiceId: String) {
        val response = client.delete("$baseUrl/api/media/voices/$voiceId") { authed(apiKey) }
        if (response.status.value !in 200..299) {
            val body = response.bodyAsText()
            MediaLog.w("Delete voice failed: id=$voiceId HTTP ${response.status.value}")
            val (code, message) = parseVoiceErrorPayload(body)
            throw mapVoiceHttpError(response.status.value, code, message)
        }
        MediaLog.i("Voice deleted: $voiceId")
    }

    private fun io.ktor.client.request.HttpRequestBuilder.authed(apiKey: String) {
        if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey")
    }

    /**
     * The exact JSON body sent to `/api/media/generate` and `/api/media/price`.
     * Video models with catalog operations and references go through
     * [planVideoReferences]; everything else keeps the legacy image mapping.
     */
    internal fun buildGenerateBody(request: MediaJobRequest, uploadedFileIds: Map<Int, String> = emptyMap()): JsonObject {
        val optsMap = mutableMapOf<String, JsonElement>()
        val modelInfo = modelsById[request.model]
        val planned = modelInfo != null &&
            modelInfo.kind == MediaKind.Video &&
            modelInfo.operations.isNotEmpty() &&
            request.references.isNotEmpty()
        if (planned && modelInfo != null) {
            val plan = planVideoReferences(modelInfo, request)
            plan.opts.forEach { (k, v) -> optsMap[k] = JsonPrimitive(v) }
            appendPlannedReferences(optsMap, plan, request, uploadedFileIds)
        } else {
            request.opts.forEach { (k, v) -> optsMap[k] = JsonPrimitive(v) }
            appendReferences(optsMap, request)
            // Only a route the model itself declares, and only one of its own
            // family: a foreign value (image-to-image on nano-banana) is a hard
            // 422. No route of that family → no key at all, the provider default
            // stands (see MediaModeOptions.kt).
            val mode = modelInfo?.modeForReferences()
            if (mode != null && request.references.isNotEmpty() && "mode" !in request.opts) {
                optsMap["mode"] = JsonPrimitive(mode)
            }
        }
        val map = mutableMapOf<String, JsonElement>()
        map["model"] = JsonPrimitive(request.model)
        map["prompt"] = JsonPrimitive(request.prompt)
        map["opts"] = JsonObject(optsMap)
        request.quoteId?.let { map["quote_id"] = JsonPrimitive(it) }
        request.maxPriceRub?.let { map["max_price_rub"] = JsonPrimitive(it) }
        return JsonObject(map)
    }

    /**
     * Suspend sibling of [buildGenerateBody]: uploads every video reference the
     * plan routes through Files API and returns the body quote and submit share
     * (same request → same uploads from the cache → identical body). Non-video
     * models simply call [buildGenerateBody]; no network for inline formats.
     */
    internal suspend fun prepareGenerateBody(apiKey: String, request: MediaJobRequest): JsonObject {
        val model = modelsById[request.model]
        val planned = model != null &&
            model.kind == MediaKind.Video &&
            model.operations.isNotEmpty() &&
            request.references.isNotEmpty()
        if (!planned || model == null) return buildGenerateBody(request)
        val plan = planVideoReferences(model, request)
        val ids = mutableMapOf<Int, String>()
        plan.assignments.filter { it.format == ReferenceFormat.FILE_ID }.forEach { assignment ->
            val ref = request.references[assignment.referenceIndex]
            val payload = referencePayload(ref)
                ?: throw MediaException.BadRequest("Референс недоступен: файл не найден или не читается")
            val id = uploadReferenceFile(apiKey, payload.bytes, payload.mime, payload.extension)
            ids[assignment.referenceIndex] = id
        }
        return buildGenerateBody(request, ids)
    }

    private fun appendPlannedReferences(
        opts: MutableMap<String, JsonElement>,
        plan: VideoReferencePlan,
        request: MediaJobRequest,
        uploadedFileIds: Map<Int, String>,
    ) {
        plan.assignments.forEach { assignment ->
            val ref = request.references[assignment.referenceIndex]
            val value = when (assignment.format) {
                ReferenceFormat.URL -> normalizeReferenceUrl(ref)
                    ?: throw MediaException.BadRequest(
                        "Референс ${assignment.referenceIndex + 1}: поле ${assignment.field} принимает только публичную https-ссылку",
                    )

                ReferenceFormat.BASE64 -> resolveDataUri(ref)
                    ?: throw MediaException.BadRequest("Референс недоступен: файл не найден или не читается")

                ReferenceFormat.FILE_ID -> uploadedFileIds[assignment.referenceIndex]
                    ?: throw MediaException.BadRequest(
                        "Референс ${assignment.referenceIndex + 1} требует загрузки в Files API (${assignment.field})",
                    )

                ReferenceFormat.UNSUPPORTED -> throw MediaException.BadRequest(
                    assignment.message ?: "Модель ${request.model} не поддерживает этот референс",
                )
            }
            if (assignment.plural) {
                opts.appendToArray(assignment.field, value)
            } else {
                if (opts.containsKey(assignment.field)) {
                    throw MediaException.BadRequest("Поле ${assignment.field} не может принимать два значения")
                }
                opts[assignment.field] = JsonPrimitive(value)
            }
        }
    }

    private class ReferencePayload(val bytes: ByteArray, val mime: String, val extension: String)

    @OptIn(ExperimentalEncodingApi::class)
    private fun referencePayload(ref: MediaReference): ReferencePayload? {
        val dataUri = ref.base64DataUri ?: ref.url?.takeIf { it.startsWith("data:") }
        if (dataUri != null) {
            val header = dataUri.substringAfter("data:", missingDelimiterValue = "")
            val mime = header.substringBefore(';', missingDelimiterValue = "application/octet-stream")
                .ifBlank { "application/octet-stream" }
            val body = dataUri.substringAfter(";base64,", missingDelimiterValue = "")
            if (body.isEmpty()) return null
            val bytes = runCatching { Base64.decode(body) }.getOrNull() ?: return null
            return ReferencePayload(bytes, mime, fileExtensionForMime(mime))
        }
        val path = ref.localPath ?: return null
        val bytes = readAppStorageBytes(path) ?: return null
        val mime = mediaMimeForPath(path)
        val ext = path.substringAfterLast('.', missingDelimiterValue = "").lowercase()
            .takeIf { it in setOf("png", "jpg", "jpeg", "webp", "mp4", "mov") }
            ?: fileExtensionForMime(mime)
        return ReferencePayload(bytes, mime, ext)
    }

    /**
     * Uploads one reference through `POST /v1/files` (`purpose=user_data`, ≤ 95 MiB)
     * and returns its opaque `file-pv-…` id. Cached by `mime:sha256(bytes)` so a
     * quote followed by submit uploads each file once; failures are not cached.
     */
    internal suspend fun uploadReferenceFile(apiKey: String, bytes: ByteArray, mime: String, extension: String): String {
        if (bytes.size > MAX_UPLOAD_FILE_BYTES) {
            throw MediaException.BadRequest(
                "Файл референса больше ${MAX_UPLOAD_FILE_BYTES / 1024 / 1024} МБ — выбери файл меньше",
            )
        }
        val cacheKey = "$mime:" + sha256Hex(bytes)
        return uploadedFilesMutex.withLock {
            uploadedFileIds[cacheKey]?.let { return@withLock it }
            val response = client.post("$baseUrl/v1/files") {
                authed(apiKey)
                setBody(
                    MultiPartFormDataContent(
                        formData {
                            append("purpose", "user_data")
                            append(
                                "file",
                                bytes,
                                Headers.build {
                                    append(HttpHeaders.ContentType, mime)
                                    append(HttpHeaders.ContentDisposition, "filename=\"ref.$extension\"")
                                },
                            )
                        },
                    ),
                )
            }
            val body = response.bodyAsText()
            if (response.status.value !in 200..299) {
                MediaLog.w("File upload failed: HTTP ${response.status.value} size=${bytes.size} mime=$mime")
                throw mapError(response.status.value, body)
            }
            val id = parseUploadedFileId(body)
                ?: throw MediaException.Unknown("Files API returned no file id")
            uploadedFileIds[cacheKey] = id
            MediaLog.i("Uploaded reference: size=${bytes.size} mime=$mime id=$id")
            id
        }
    }

    private fun parseUploadedFileId(body: String): String? = runCatching {
        val root = json.parseToJsonElement(body).jsonObject
        val direct = (root["id"] as? JsonPrimitive)?.contentOrNull ?: (root["file_id"] as? JsonPrimitive)?.contentOrNull
        val nested = ((root["file"] as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull
        (direct ?: nested)?.takeIf { it.isNotBlank() }
    }.getOrNull()

    /**
     * Maps user references onto the model's own opts keys (URL fields accept
     * only public https; local bytes go to the paired `*_base64` field as a
     * full `data:<mime>;base64,…` string — see `docs/knowledge/media-providers/plusvibe.md`).
     */
    private fun appendReferences(opts: MutableMap<String, JsonElement>, request: MediaJobRequest) {
        if (request.references.isEmpty()) return
        val modelInfo = modelsById[request.model]
        // Several pictures in one request must not share a single-key field: the
        // mapper switches to the plural one (see ImageReferenceFields.kt). With
        // one picture nothing changes — the single key still wins.
        val several = request.references.count { !it.isVideo } > 1
        request.references.forEach { ref ->
            if (ref.isVideo) {
                appendVideoReference(opts, ref, modelInfo)
            } else {
                appendImageReference(opts, ref, modelInfo, several)
            }
        }
    }

    private fun appendImageReference(
        opts: MutableMap<String, JsonElement>,
        ref: MediaReference,
        modelInfo: MediaModel?,
        several: Boolean,
    ) {
        if (modelInfo != null && !modelInfo.acceptsImageReference) {
            throw MediaException.BadRequest("Модель ${modelInfo.id} не принимает референс-изображение")
        }
        val url = normalizeReferenceUrl(ref)
        if (url != null) {
            val field = modelInfo?.imageReferenceField(several)
            when {
                field == null -> {
                    MediaLog.w("Model ${modelInfo?.id ?: "?"}: no image-url key in params, falling back to image_url")
                    opts["image_url"] = JsonPrimitive(url)
                }

                field.plural -> opts.appendToArray(field.key, url)

                else -> opts[field.key] = JsonPrimitive(url)
            }
            return
        }
        val dataUri = resolveDataUri(ref)
            ?: throw MediaException.BadRequest("Референс недоступен: файл не найден или не читается")
        val field = modelInfo?.imageReferenceBase64Field(several)
        when {
            field == null -> {
                MediaLog.w("Model ${modelInfo?.id ?: "?"}: no image-base64 key in params, falling back to image_base64")
                opts["image_base64"] = JsonPrimitive(dataUri)
            }

            field.plural -> opts.appendToArray(field.key, dataUri)

            else -> opts[field.key] = JsonPrimitive(dataUri)
        }
    }

    private fun appendVideoReference(opts: MutableMap<String, JsonElement>, ref: MediaReference, modelInfo: MediaModel?) {
        if (modelInfo != null && !modelInfo.acceptsVideoReference) {
            throw MediaException.BadRequest("Модель ${modelInfo.id} не принимает референс-видео")
        }
        val paramKeys = modelInfo?.params?.map { it.key }?.toSet().orEmpty()
        val url = normalizeReferenceUrl(ref)
        if (url != null) {
            val singleKey = listOf("video_url").firstOrNull { it in paramKeys }
            val pluralKey = listOf("reference_video_urls").firstOrNull { it in paramKeys }
            when {
                singleKey != null -> opts[singleKey] = JsonPrimitive(url)
                pluralKey != null -> opts.appendToArray(pluralKey, url)
                else -> opts["video_url"] = JsonPrimitive(url)
            }
            return
        }
        val dataUri = resolveDataUri(ref)
            ?: throw MediaException.BadRequest("Референс недоступен: файл не найден или не читается")
        opts["video_base64"] = JsonPrimitive(dataUri)
    }

    /** Public https stays a URL; `data:` and anything else goes through the base64 path. */
    private fun normalizeReferenceUrl(ref: MediaReference): String? {
        val url = ref.url ?: return null
        return if (url.startsWith("https://")) url else null
    }

    @OptIn(ExperimentalEncodingApi::class)
    private fun resolveDataUri(ref: MediaReference): String? {
        ref.base64DataUri?.let { return it }
        if (ref.url.orEmpty().startsWith("data:")) return ref.url
        val path = ref.localPath ?: return null
        val bytes = readAppStorageBytes(path) ?: return null
        if (bytes.size > MAX_INLINE_REFERENCE_BYTES) {
            throw MediaException.BadRequest(
                "Файл референса больше ${MAX_INLINE_REFERENCE_BYTES / 1024 / 1024} МБ — сожми его перед отправкой",
            )
        }
        val mime = when {
            path.endsWith(".png", ignoreCase = true) -> "image/png"
            path.endsWith(".jpg", ignoreCase = true) || path.endsWith(".jpeg", ignoreCase = true) -> "image/jpeg"
            path.endsWith(".webp", ignoreCase = true) -> "image/webp"
            path.endsWith(".mp4", ignoreCase = true) -> "video/mp4"
            path.endsWith(".mov", ignoreCase = true) -> "video/quicktime"
            else -> "application/octet-stream"
        }
        return "data:$mime;base64," + Base64.encode(bytes)
    }

    private fun MutableMap<String, JsonElement>.appendToArray(key: String, value: String) {
        val existing = this[key] as? JsonArray
        this[key] = JsonArray(existing?.plus(JsonPrimitive(value)) ?: listOf(JsonPrimitive(value)))
    }

    private fun parseModel(obj: JsonObject): MediaModel? {
        val id = obj["model"]?.jsonPrimitive?.contentOrNull ?: return null
        val kindRaw = obj["kind"]?.jsonPrimitive?.contentOrNull ?: "image"
        val kind = MediaKind.Image.fromProviderId(kindRaw)
        val params = collectParams(obj)
        // Safe cast: a drifted non-primitive element is skipped, not the model.
        val inputTypes = obj["inputTypes"]?.jsonArray?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        val acceptsImage = params.any { it.key in IMAGE_REFERENCE_KEYS } || "image" in inputTypes
        val acceptsVideo = params.any { it.key in VIDEO_REFERENCE_KEYS } || "video" in inputTypes
        val acceptsAudio = params.any { it.key in AUDIO_REFERENCE_KEYS } || "audio" in inputTypes
        return MediaModel(
            id = id,
            kind = kind,
            unit = obj["unit"]?.jsonPrimitive?.contentOrNull,
            note = obj["note"]?.jsonPrimitive?.contentOrNull,
            fromRub = obj["fromRub"]?.jsonPrimitive?.doubleOrNull,
            priceStatus = obj["priceStatus"]?.jsonPrimitive?.contentOrNull,
            priceUnavailable = obj["priceUnavailable"]?.jsonPrimitive?.booleanOrNull == true,
            generationAvailable = obj["generationAvailable"]?.jsonPrimitive?.booleanOrNull ?: true,
            variants = parseVariants(obj),
            tiers = parseTiers(obj),
            params = params,
            promptLimit = parsePromptLimit(obj["note"]?.jsonPrimitive?.contentOrNull),
            task = obj["task"]?.jsonPrimitive?.contentOrNull,
            acceptsImageReference = acceptsImage,
            acceptsVideoReference = acceptsVideo,
            acceptsAudioReference = acceptsAudio,
            imageInputModes = parseImageInputModes(obj),
            operations = parseOperations(obj),
        )
    }

    /**
     * Video route operations from `requiredInputs.operations[]`. Every step is
     * a safe cast: a broken element (or field) is skipped — the model survives
     * catalog drift.
     */
    private fun parseOperations(obj: JsonObject): List<MediaModelOperation> {
        val operations = ((obj["requiredInputs"] as? JsonObject)?.get("operations") as? JsonArray) ?: return emptyList()
        return operations.mapNotNull { el ->
            val op = el as? JsonObject ?: return@mapNotNull null
            val id = (op["id"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val whenMap = (op["when"] as? JsonObject).orEmpty()
                .mapValues { (_, value) -> value.conditionValues() }
                .filterValues { it.isNotEmpty() }
            val allOf = (op["allOf"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                ?.toSet()
                .orEmpty()
            val anyOf = (op["anyOf"] as? JsonArray)
                ?.mapNotNull { group ->
                    (group as? JsonArray)
                        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                        ?.takeIf { it.isNotEmpty() }
                }
                .orEmpty()
            val exactlyOneOf = (op["exactlyOneOf"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                ?.toSet()
                .orEmpty()
            if (id.isBlank() && whenMap.isEmpty() && allOf.isEmpty() && anyOf.isEmpty() && exactlyOneOf.isEmpty()) {
                null
            } else {
                MediaModelOperation(id, whenMap, allOf, anyOf, exactlyOneOf)
            }
        }
    }

    /**
     * Modes the catalog documents with a mandatory image input, read from
     * `requiredInputs.operations[]` (`when.mode` + `anyOf` groups). Every step
     * is a safe cast: a drifted shape drops the alias, never the model.
     */
    private fun parseImageInputModes(obj: JsonObject): Set<String> {
        val operations = ((obj["requiredInputs"] as? JsonObject)?.get("operations") as? JsonArray) ?: return emptySet()
        return operations.mapNotNull { el ->
            val op = el as? JsonObject ?: return@mapNotNull null
            val mode = ((op["when"] as? JsonObject)?.get("mode") as? JsonPrimitive)?.contentOrNull
                ?: return@mapNotNull null
            val anyOf = op["anyOf"] as? JsonArray ?: return@mapNotNull null
            val hasImageInput = anyOf.any { group ->
                (group as? JsonArray)?.any { (it as? JsonPrimitive)?.contentOrNull in IMAGE_INPUT_FIELDS } == true
            }
            if (hasImageInput) mode else null
        }.toSet()
    }

    private fun parseVariants(obj: JsonObject): List<MediaVariantPrice> {
        val arr = obj["variants"] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val address = o["addressAs"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            MediaVariantPrice(
                addressAs = address,
                label = o["label"]?.jsonPrimitive?.contentOrNull,
                priceRub = o["priceRub"]?.jsonPrimitive?.doubleOrNull,
                priceUnavailable = o["priceUnavailable"]?.jsonPrimitive?.booleanOrNull == true,
                priceStatus = o["priceStatus"]?.jsonPrimitive?.contentOrNull,
            )
        }
    }

    /** Price tiers: `{label, priceRub, when: {optKey: optValue | [optValue, …]}}`. */
    private fun parseTiers(obj: JsonObject): List<MediaTierPrice> {
        val arr = obj["tiers"] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val price = o["priceRub"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
            val conditions = (o["when"] as? JsonObject).orEmpty()
                .mapValues { (_, value) -> value.conditionValues() }
            MediaTierPrice(
                label = o["label"]?.jsonPrimitive?.contentOrNull,
                priceRub = price,
                whenConditions = conditions,
            )
        }
    }

    /**
     * One `when` condition: a single option or an array of them («any of
     * these», live since 2026-11-14). An unknown shape becomes an empty set,
     * so its tier never matches instead of breaking the catalog parse.
     */
    private fun JsonElement.conditionValues(): Set<String> = when (this) {
        is JsonPrimitive -> setOf(contentOrNull.orEmpty())
        is JsonArray -> mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()
        else -> emptySet()
    }

    /** The documented per-request text limit: the largest «до N символов» mention in the note. */
    private fun parsePromptLimit(note: String?): Int? {
        val limits = PROMPT_LIMIT_REGEX.findAll(note.orEmpty()).mapNotNull { it.groupValues[1].toIntOrNull() }
        return limits.maxOrNull()
    }

    private fun collectParams(obj: JsonObject): List<MediaParamDef> {
        val merged = linkedMapOf<String, MediaParamDef>()
        // The compact `params` array wins the merge, so option prices and
        // availability parsed from the richer `axes` array are re-attached
        // afterwards (quality selector default and flat-price detection need
        // them, spec §19.1; route availability comes from both shapes).
        val axisOptionPrices = linkedMapOf<String, Map<String, Double>>()
        val axisOptionAvailability = linkedMapOf<String, Map<String, Map<String, Set<String>>>>()
        fun add(
            key: String,
            label: String,
            type: String,
            defaultValue: String?,
            options: List<MediaCapValue>,
            required: Boolean,
            availableWhen: Map<String, Set<String>>,
            maxItems: Int?,
        ) {
            if (key.isBlank() || merged.containsKey(key)) return
            merged[key] = MediaParamDef(key, label, type, defaultValue, options, required, availableWhen, maxItems)
        }
        fun availableWhen(o: JsonObject): Map<String, Set<String>> = (o["availableWhen"] as? JsonObject).orEmpty()
            .mapValues { (_, value) -> value.conditionValues() }
            .filterValues { it.isNotEmpty() }
        fun maxItems(o: JsonObject): Int? = ((o["maxItems"] ?: o["max"]) as? JsonPrimitive)?.intOrNull
        fun fromAxes(arr: JsonArray?) {
            arr?.forEach { el ->
                val o = el as? JsonObject ?: return@forEach
                val key = o["key"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                val label = o["label"]?.jsonPrimitive?.contentOrNull ?: key
                val type = o["type"]?.jsonPrimitive?.contentOrNull ?: "select"
                val defaultValue = o["default"]?.jsonPrimitive?.contentOrNull
                val options = (o["options"] as? JsonArray)?.mapNotNull { opt ->
                    (opt as? JsonObject)?.let {
                        val v = it["value"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                        MediaCapValue(
                            value = v,
                            label = it["label"]?.jsonPrimitive?.contentOrNull ?: v,
                            priceRub = it["priceRub"]?.jsonPrimitive?.doubleOrNull,
                            availableWhen = availableWhen(it),
                        )
                    }
                }.orEmpty()
                axisOptionPrices[key] = options.mapNotNull { option -> option.priceRub?.let { option.value to it } }.toMap()
                axisOptionAvailability[key] = options
                    .mapNotNull { option -> option.availableWhen.takeIf { it.isNotEmpty() }?.let { option.value to it } }
                    .toMap()
                add(
                    key,
                    label,
                    type,
                    defaultValue,
                    options,
                    o["required"]?.jsonPrimitive?.booleanOrNull == true,
                    availableWhen(o),
                    maxItems(o),
                )
            }
        }
        fun fromParams(arr: JsonArray?) {
            arr?.forEach { el ->
                val o = el as? JsonObject ?: return@forEach
                val key = o["key"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                val label = o["label"]?.jsonPrimitive?.contentOrNull ?: key
                val type = o["type"]?.jsonPrimitive?.contentOrNull ?: "select"
                val defaultValue = o["default"]?.jsonPrimitive?.contentOrNull
                val rawOptions = (o["options"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
                val labels = (o["optionLabels"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
                // `optionAvailability` is index-aligned with `options`; a null entry
                // (or a drifted non-object) means «always available».
                val availability = (o["optionAvailability"] as? JsonArray).orEmpty()
                val options = rawOptions.mapIndexed { idx, v ->
                    val whenMap = (availability.getOrNull(idx) as? JsonObject)?.let(::availableWhen).orEmpty()
                    MediaCapValue(v, labels.getOrElse(idx) { v }, availableWhen = whenMap)
                }
                add(
                    key,
                    label,
                    type,
                    defaultValue,
                    options,
                    o["required"]?.jsonPrimitive?.booleanOrNull == true,
                    availableWhen(o),
                    maxItems(o),
                )
            }
        }
        fromParams(obj["params"] as? JsonArray)
        fromAxes(obj["axes"] as? JsonArray)
        if (axisOptionPrices.isEmpty() && axisOptionAvailability.isEmpty()) return merged.values.toList()
        return merged.values.map { def ->
            val prices = axisOptionPrices[def.key].orEmpty()
            val axisAvailability = axisOptionAvailability[def.key].orEmpty()
            if (prices.isEmpty() && axisAvailability.isEmpty()) {
                def
            } else {
                def.copy(
                    options = def.options.map { option ->
                        option.copy(
                            priceRub = prices[option.value] ?: option.priceRub,
                            availableWhen = if (option.availableWhen.isEmpty()) {
                                axisAvailability[option.value].orEmpty()
                            } else {
                                option.availableWhen
                            },
                        )
                    },
                )
            }
        }
    }

    internal fun mapError(code: Int, body: String): MediaException {
        val detail = runCatching {
            val o = json.parseToJsonElement(body).jsonObject
            (o["error"] as? JsonObject)?.get("message")?.jsonPrimitive?.contentOrNull
                ?: o["message"]?.jsonPrimitive?.contentOrNull
                ?: o["failMsg"]?.jsonPrimitive?.contentOrNull
        }.getOrNull()
        return when (code) {
            400 -> MediaException.BadRequest(detail)

            401, 403 -> MediaException.InvalidKey(detail)

            402 -> MediaException.InsufficientBalance(detail)

            404 -> MediaException.ModelNotFound(detail)

            // 422 = server-side validation (unknown parameter or combination, spec §19.4).
            422 -> MediaException.BadRequest(detail)

            429 -> MediaException.RateLimited(detail = detail)

            410 -> MediaException.Expired(detail)

            413 -> MediaException.BadRequest(detail ?: "Файл слишком большой")

            503 -> MediaException.Unavailable(detail)

            502 -> MediaException.UpstreamFailed(detail)

            else -> MediaException.Unknown(detail ?: "HTTP $code")
        }
    }

    companion object {
        private val IMAGE_REFERENCE_KEYS = setOf(
            "image_url", "image_base64", "image_file_id", "image_urls", "input_urls", "input_base64",
            "reference_image", "reference_image_urls", "reference_image_base64", "reference_image_file_id",
            "first_frame_url", "first_frame_base64", "first_frame_file_id",
            "last_frame_url", "last_frame_base64", "last_frame_file_id", "mask_url", "mask_base64",
        )
        private val VIDEO_REFERENCE_KEYS = setOf(
            "video_url",
            "video_base64",
            "video_file_id",
            "reference_video_urls",
        )
        private val AUDIO_REFERENCE_KEYS = setOf(
            "audio_url",
            "audio_base64",
            "audio_file_id",
        )

        /** `anyOf` members that mean «this mode needs an input image». */
        private val IMAGE_INPUT_FIELDS = setOf(
            "opts.image_url",
            "opts.image_file_id",
            "opts.image_base64",
        )

        /** «До 4096 символов за запрос» in catalog notes. */
        private val PROMPT_LIMIT_REGEX = Regex("""[Дд]о\s+(\d+)\s+символов""")

        /** Tolerant JSON for provider payloads (unknown fields never fail parsing). */
        val JsonTolerant: Json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            explicitNulls = false
        }

        @OptIn(ExperimentalUuidApi::class)
        fun newIdempotencyKey(): String = Uuid.random().toString()
    }
}
