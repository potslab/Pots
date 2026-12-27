package com.pusios.pots.media

import androidx.compose.runtime.Immutable

// Video references (Pots 3.24.2): the live catalog (2026-12-25) describes video
// models with `requiredInputs.operations[]` (route axis in `when`) and
// `params[]` with `availableWhen`/`maxItems`. A video model is routed
// automatically from the references the user attached — no manual route chips:
//   * one image       → image-to-video / keyframe-to-video;
//   * two images      → primary + last_frame_url pair, else a plural field;
//   * three and more  → reference-to-video (or a plural field with capacity);
//   * images + videos → reference-to-video only;
//   * videos only     → reference-to-video, else a route taking video_url.
//
// Formats follow the provider contract (`docs/knowledge/media-providers/plusvibe.md`):
// a public https URL stays a URL, local bytes go to the paired inline base64
// field when the docs name one (`image_base64`, `input_base64[]`), otherwise
// they are uploaded through Files API and replaced by a `*_file_id`.

/** Wire representation of one reference value. */
enum class ReferenceFormat {
    /** Public `https://` URL sent as-is. */
    URL,

    /** Inline `data:<mime>;base64,…` string. */
    BASE64,

    /** Opaque id of a file uploaded through `POST /v1/files`. */
    FILE_ID,

    /** The target field cannot carry this reference (only a public https URL is accepted). */
    UNSUPPORTED,
}

/** Where one reference index of [MediaJobRequest.references] lands. */
@Immutable
data class ReferenceAssignment(
    val referenceIndex: Int,
    /** Actual `opts` key after format mapping (`image_base64`, `first_frame_file_id`, `imageUrls`, …). */
    val field: String,
    val format: ReferenceFormat,
    /** True when [field] is an array. */
    val plural: Boolean,
    /** Russian explanation for [ReferenceFormat.UNSUPPORTED]. */
    val message: String? = null,
)

@Immutable
data class VideoReferencePlan(
    /** Final `opts`: request opts plus the selected route axis value. */
    val opts: Map<String, String>,
    val assignments: List<ReferenceAssignment>,
)

/**
 * Pure planner: picks the video route and maps every reference to its field.
 * No network, no file reads — the provider resolves bytes and uploads later.
 * [MediaModel.operations] must be non-empty (the provider keeps the legacy path
 * for drifted catalogs without operations).
 */
fun planVideoReferences(model: MediaModel, request: MediaJobRequest): VideoReferencePlan {
    require(request.references.isNotEmpty()) { "planVideoReferences needs at least one reference" }
    val refs = request.references
    val imageIndexes = refs.indices.filter { !refs[it].isVideo }
    val videoIndexes = refs.indices.filter { refs[it].isVideo }
    val imageCount = imageIndexes.size
    val videoCount = videoIndexes.size
    val mixed = imageCount > 0 && videoCount > 0

    val axis = findVideoRouteAxis(model)
    if (axis == null) {
        val fields = VideoFields(model, request.opts)
        var requirementMessage: String? = null
        val assignments = planForRoute(
            model = model,
            request = request,
            imageIndexes = imageIndexes,
            videoIndexes = videoIndexes,
            fields = fields,
            routeValue = null,
            axisKey = null,
            onRequirementMiss = { requirementMessage = it },
        ) ?: throw MediaException.BadRequest(requirementMessage ?: unsupportedMessage(model, imageCount, videoCount))
        return VideoReferencePlan(request.opts, assignments)
    }

    val routeParam = model.params.first { it.key == axis }
    val routeValues = routeParam.options.map { it.value }.filter { isVideoRouteValue(it, allowBareEdit = true) }
    val userValue = request.opts[axis]?.takeIf { it.isNotBlank() }
    val candidates = when {
        userValue != null -> listOf(userValue)

        // Images + videos are only accepted by a reference-to-video route.
        mixed -> routeValues.filter { isReferenceRouteValue(it) }

        else ->
            routeValues
                .filterNot { isTextOnlyRouteValue(it) }
                .sortedBy { if (videoCount > 0) videoRouteRank(it) else imageRouteRank(it, imageCount) }
    }

    var requirementMessage: String? = null
    for (routeValue in candidates) {
        val effectiveOpts = if (userValue != null) request.opts else request.opts + (axis to routeValue)
        val fields = VideoFields(model, effectiveOpts)
        // A candidate must be a declared operation of the model (an operation
        // without conditions, `when: {}`, matches any route — veo).
        if (model.operations.isNotEmpty() && fields.matchedOps.isEmpty()) continue
        val assignments = planForRoute(
            model = model,
            request = request,
            imageIndexes = imageIndexes,
            videoIndexes = videoIndexes,
            fields = fields,
            routeValue = routeValue,
            axisKey = axis,
            onRequirementMiss = { requirementMessage = it },
        ) ?: continue
        return VideoReferencePlan(effectiveOpts, assignments)
    }
    val suffix = if (userValue != null) " при выбранном $axis=$userValue" else ""
    throw MediaException.BadRequest(requirementMessage ?: unsupportedMessage(model, imageCount, videoCount) + suffix)
}

private fun unsupportedMessage(model: MediaModel, imageCount: Int, videoCount: Int): String = when {
    imageCount > 0 && videoCount > 0 ->
        "Модель ${model.id} не поддерживает референсы изображений и видео одновременно " +
            "(изображений: $imageCount, видео: $videoCount)"

    videoCount > 0 -> "Модель ${model.id} не поддерживает $videoCount видео-референс(ов)"

    else -> "Модель ${model.id} не поддерживает $imageCount изображений-референсов"
}

// ── Route axis detection ────────────────────────────────────────────────────

private val ROUTE_AXIS_EXCLUDED = setOf("omni_reference_task_type", "video_mode", "version", "tier")
private val ROUTE_AXIS_PRIORITY = listOf("input", "mode", "generationType")

/**
 * The axis that selects a video route: a `select` param of the model whose
 * options name video routes. `input` → `mode` → `generationType` wins; `input`
 * beats a legacy `mode` (wan-3-0-prime). When no operation lists route values
 * in `when` (veo-3.1 has one operation with `when: {}`), a param whose options
 * are route values still counts (`generationType`).
 */
private fun findVideoRouteAxis(model: MediaModel): String? {
    val selects = model.params.filter {
        it.type == "select" && it.options.isNotEmpty() && it.key !in ROUTE_AXIS_EXCLUDED
    }
    val whenKeys = model.operations.flatMap { it.whenConditions.keys }.toSet()
    val fromOperations = selects.filter { it.key in whenKeys && it.options.any { o -> isVideoRouteValue(o.value, allowBareEdit = true) } }
    val fromParams = selects.filter { it.options.any { o -> isVideoRouteValue(o.value, allowBareEdit = false) } }
    return priorityAxis(fromOperations) ?: priorityAxis(fromParams)
}

private fun priorityAxis(params: List<MediaParamDef>): String? {
    if (params.isEmpty()) return null
    return params.minWithOrNull(
        compareBy<MediaParamDef> { p ->
            ROUTE_AXIS_PRIORITY.indexOf(p.key).let { if (it < 0) ROUTE_AXIS_PRIORITY.size else it }
        },
    )?.key
}

private val STRONG_VIDEO_ROUTE_VALUES = setOf(
    "text-to-video",
    "text_2_video",
    "image-to-video",
    "reference-to-video",
    "keyframe-to-video",
    "first-frame-to-video",
    "first-last-frame-to-video",
    "video-edit",
    "extend",
    "video-extend",
    "first_and_last_frames_2_video",
    "reference_2_video",
)

/**
 * Route-looking values: `image-to-video`, `*-image-to-video` (flash-image-to-video),
 * `keyframe-to-video`, `reference-to-video`, `first-frame-to-video`,
 * `first-last-frame-to-video`, `video-edit`, `extend` (flux-3, pixverse-v6),
 * the veo `*_2_VIDEO` family; bare `edit` only when it comes from
 * `operations[].when` (wan-2-7). Quality axes (`std`, `pro`, `4K`, `speed`,
 * `cost`, `normal`, `fun`, `spicy`) never match.
 */
private fun isVideoRouteValue(value: String, allowBareEdit: Boolean): Boolean {
    val v = value.lowercase()
    if (v in STRONG_VIDEO_ROUTE_VALUES) return true
    if (v.endsWith("-image-to-video")) return true
    return allowBareEdit && v == "edit"
}

private fun isTextOnlyRouteValue(value: String): Boolean {
    val v = value.lowercase()
    return v == "text-to-video" || v == "text_2_video"
}

private fun isReferenceRouteValue(value: String): Boolean {
    val v = value.lowercase()
    return v == "reference-to-video" || v == "reference_2_video" || v.endsWith("-reference-to-video")
}

private fun imageRouteRank(raw: String, imageCount: Int): Int {
    val v = raw.lowercase()
    return when {
        v == "text-to-video" || v == "text_2_video" -> 90

        v == "image-to-video" || v.endsWith("-image-to-video") -> if (imageCount >= 3) 20 else 10

        v == "keyframe-to-video" || v == "first-frame-to-video" || v == "first-last-frame-to-video" ->
            if (imageCount >= 3) 40 else 20

        v == "reference-to-video" -> if (imageCount >= 3) 10 else 30

        v == "first_and_last_frames_2_video" -> if (imageCount >= 3) 50 else 40

        v == "reference_2_video" -> if (imageCount >= 3) 30 else 50

        v == "video-edit" || v == "edit" || v == "extend" || v == "video-extend" -> 60

        else -> 70
    }
}

private fun videoRouteRank(raw: String): Int {
    val v = raw.lowercase()
    return when {
        v == "reference-to-video" -> 10
        v == "video-edit" || v == "edit" || v == "extend" || v == "video-extend" -> 20
        v == "text-to-video" || v == "text_2_video" -> 90
        else -> 40
    }
}

// ── Field availability under the effective opts ─────────────────────────────

private class VideoFields(
    private val model: MediaModel,
    private val effective: Map<String, String>,
) {
    private val paramsByKey = model.params.associateBy { it.key }

    /** Operations whose conditions hold for [effective] (defaults fill missing axes). */
    val matchedOps: List<MediaModelOperation> = model.operations.filter { op ->
        op.whenConditions.all { (axis, allowed) -> valueOf(axis)?.let { it in allowed } == true }
    }

    /** Input fields named by any operation of the model: these belong to a route. */
    private val routedFields: Set<String> = model.operations
        .flatMap { it.anyOf }
        .flatten()
        .map(::stripOpts)
        .filter { it.isNotBlank() }
        .toSet()

    /** Input fields accepted by the operations matched under [effective]. */
    private val matchedAnyOfFields: Set<String> = matchedOps
        .flatMap { it.anyOf }
        .flatten()
        .map(::stripOpts)
        .filter { it.isNotBlank() }
        .toSet()

    private fun valueOf(axis: String): String? = effective[axis] ?: paramsByKey[axis]?.defaultValue

    private fun paramAvailable(key: String): Boolean {
        val param = paramsByKey[key] ?: return false
        return param.availableWhen.all { (axis, allowed) ->
            val value = valueOf(axis)
            value != null && value in allowed
        }
    }

    /**
     * A logical URL field is available when `params` declares it with its
     * `availableWhen` satisfied (or the matched operation lists it in `anyOf`
     * without a `params` entry). A field that some operation claims through
     * `anyOf` belongs to that route: under a different route it is not
     * available (happyhorse `video_url` belongs to `video-edit`, not
     * `reference-to-video`). Fields no operation claims are supplementary
     * (kling-v4-edit `reference_image_urls` next to a required `video_url`).
     * [secondary] relaxes the route check for a pair's second frame.
     */
    fun isAvailable(logical: String, secondary: Boolean = false): Boolean {
        val inParams = paramsByKey.containsKey(logical)
        val listedByMatched = logical in matchedAnyOfFields
        val paramOk = inParams && paramAvailable(logical)
        if (!paramOk && !listedByMatched) return false
        if (logical in routedFields && matchedOps.isNotEmpty() && !listedByMatched && !secondary) return false
        return true
    }

    /** True when a matched operation lists one of [logicalFields] in its `anyOf`. */
    fun matchedOperationRequiresAny(logicalFields: List<String>): Boolean = matchedOps.any { op ->
        op.anyOf.any { group -> group.any { stripOpts(it) in logicalFields } }
    }

    /**
     * Checks the `anyOf` requirements of the matched operations against the
     * planned assignments and the caller's `opts`. Returns a Russian message
     * naming the missing input when no matched operation is satisfied.
     */
    fun requirementMessage(assignedFields: Set<String>, requestOpts: Map<String, String>): String? {
        if (matchedOps.isEmpty()) return null
        val provided = mutableSetOf<String>()
        assignedFields.forEach { provided += fieldFamily(it) }
        requestOpts.filterValues { it.isNotBlank() }.keys.forEach { provided += it }
        val satisfied = matchedOps.any { op ->
            op.anyOf.all { group -> group.any { stripOpts(it) in provided } }
        }
        if (satisfied) return null
        val op = matchedOps.minByOrNull { it.anyOf.sumOf { group -> group.size } } ?: return null
        val required = op.anyOf.joinToString("; ") { group -> group.joinToString(" или ") { stripOpts(it) } }
        return "Модель ${model.id}: операция ${op.id} требует вход ($required) — добавьте его в opts"
    }

    fun capacity(logical: String, routeValue: String?): Int {
        val declared = paramsByKey[logical]?.maxItems
        val fallback = when (logical) {
            "input_urls", "reference_image_urls", "reference_video_urls" -> 16

            "image_urls" -> 10

            "imageUrls" -> when {
                routeValue.equals("FIRST_AND_LAST_FRAMES_2_VIDEO", ignoreCase = true) -> 2
                else -> 3
            }

            else -> 1
        }
        val base = declared ?: fallback
        return if (logical == "imageUrls" && routeValue.equals("FIRST_AND_LAST_FRAMES_2_VIDEO", ignoreCase = true)) {
            minOf(base, 2)
        } else {
            base
        }
    }
}

internal fun stripOpts(raw: String): String = raw.removePrefix("opts.").trim()

private val FIELD_FAMILIES: List<Set<String>> = listOf(
    setOf("image_url", "image_file_id", "image_base64"),
    setOf("first_frame_url", "first_frame_file_id"),
    setOf("last_frame_url", "last_frame_file_id"),
    setOf("reference_image", "reference_image_file_id", "reference_image_base64"),
    setOf("input_urls", "input_file_ids", "input_base64"),
    setOf("reference_image_urls", "reference_image_file_ids"),
    setOf("image_urls", "input_file_ids"),
    setOf("video_url", "video_file_id"),
    setOf("reference_video_urls", "reference_video_file_ids"),
)

/** Every wire name that carries the same logical input as [field]. */
internal fun fieldFamily(field: String): Set<String> {
    val family = FIELD_FAMILIES.firstOrNull { field in it } ?: return setOf(field)
    return family + field
}

// ── Route planning ──────────────────────────────────────────────────────────

private fun planForRoute(
    model: MediaModel,
    request: MediaJobRequest,
    imageIndexes: List<Int>,
    videoIndexes: List<Int>,
    fields: VideoFields,
    routeValue: String?,
    axisKey: String?,
    onRequirementMiss: (String) -> Unit,
): List<ReferenceAssignment>? {
    val refs = request.references
    if (axisKey == "generationType") {
        // veo-3.1: imageUrls only, 1–2 images for FIRST_AND_LAST_FRAMES_2_VIDEO,
        // 1–3 for REFERENCE_2_VIDEO; TEXT_2_VIDEO takes no references.
        if (videoIndexes.isNotEmpty() || imageIndexes.isEmpty()) return null
        val capacity = when (routeValue?.uppercase()) {
            "FIRST_AND_LAST_FRAMES_2_VIDEO" -> 2
            "REFERENCE_2_VIDEO" -> 3
            else -> return null
        }
        if (!fields.isAvailable("imageUrls")) return null
        if (imageIndexes.size > capacity) return null
        val assignments = imageIndexes.map { index ->
            assignmentFor(model, index, refs[index], "imageUrls", plural = true)
        }
        fields.requirementMessage(assignments.map { it.field }.toSet(), request.opts)?.let {
            onRequirementMiss(it)
            return null
        }
        return assignments
    }

    val referenceStyle = isReferenceStyle(fields, routeValue) ||
        (videoIndexes.isNotEmpty() && fields.isAvailable("reference_image_urls"))
    val assignments = mutableListOf<ReferenceAssignment>()
    if (imageIndexes.isNotEmpty()) {
        val images = if (referenceStyle) {
            planReferenceStyleImages(model, refs, imageIndexes, fields, routeValue)
        } else {
            planNormalImages(model, refs, imageIndexes, fields, routeValue)
        } ?: return null
        assignments += images
    }
    if (videoIndexes.isNotEmpty()) {
        val videos = planVideoReferencesOfModel(model, refs, videoIndexes, fields, referenceStyle) ?: return null
        assignments += videos
    }
    val missing = fields.requirementMessage(assignments.map { it.field }.toSet(), request.opts)
    if (missing != null) {
        onRequirementMiss(missing)
        return null
    }
    return assignments.sortedBy { it.referenceIndex }
}

private fun isReferenceStyle(fields: VideoFields, routeValue: String?): Boolean {
    if (routeValue.equals("reference-to-video", ignoreCase = true)) return true
    if (routeValue.equals("REFERENCE_2_VIDEO", ignoreCase = true)) return true
    return fields.matchedOps.any { it.id.contains("reference-to-video", ignoreCase = true) }
}

private fun planReferenceStyleImages(
    model: MediaModel,
    refs: List<MediaReference>,
    indexes: List<Int>,
    fields: VideoFields,
    routeValue: String?,
): List<ReferenceAssignment>? {
    val count = indexes.size
    if (fields.isAvailable("reference_image_urls")) {
        val capacity = fields.capacity("reference_image_urls", routeValue)
        if (count <= capacity) {
            return indexes.map { index ->
                assignmentFor(model, index, refs[index], "reference_image_urls", plural = true)
            }
        }
    }
    // Fall back to single/plural fields the route declares (`image_url`,
    // `image_urls`, `input_urls`); gemini-omni-flash-1-1-flow declares
    // `image_urls` only under `input=reference-to-video`.
    return planNormalImages(model, refs, indexes, fields, routeValue)
}

private fun planNormalImages(
    model: MediaModel,
    refs: List<MediaReference>,
    indexes: List<Int>,
    fields: VideoFields,
    routeValue: String?,
): List<ReferenceAssignment>? {
    val count = indexes.size
    return when {
        count == 1 -> {
            val single = SINGLE_IMAGE_FIELDS.firstOrNull { fields.isAvailable(it) }
            if (single != null) {
                listOf(assignmentFor(model, indexes[0], refs[indexes[0]], single, plural = false))
            } else {
                val plural = PLURAL_IMAGE_FIELDS.firstOrNull { fields.isAvailable(it) && fields.capacity(it, routeValue) >= 1 }
                plural?.let { field ->
                    indexes.map { index -> assignmentFor(model, index, refs[index], field, plural = true) }
                }
            }
        }

        count == 2 -> {
            val primary = SINGLE_IMAGE_FIELDS.firstOrNull { fields.isAvailable(it) }
            val secondary = SECOND_IMAGE_FIELDS.firstOrNull { it != primary && fields.isAvailable(it, secondary = true) }
            if (primary != null && secondary != null) {
                listOf(
                    assignmentFor(model, indexes[0], refs[indexes[0]], primary, plural = false),
                    assignmentFor(model, indexes[1], refs[indexes[1]], secondary, plural = false),
                )
            } else {
                planPluralImages(model, refs, indexes, fields, routeValue, count)
            }
        }

        else -> planPluralImages(model, refs, indexes, fields, routeValue, count)
    }
}

private fun planPluralImages(
    model: MediaModel,
    refs: List<MediaReference>,
    indexes: List<Int>,
    fields: VideoFields,
    routeValue: String?,
    count: Int,
): List<ReferenceAssignment>? {
    val plural = PLURAL_IMAGE_FIELDS.firstOrNull { fields.isAvailable(it) && fields.capacity(it, routeValue) >= count }
        ?: return null
    return indexes.map { index -> assignmentFor(model, index, refs[index], plural, plural = true) }
}

private fun planVideoReferencesOfModel(
    model: MediaModel,
    refs: List<MediaReference>,
    indexes: List<Int>,
    fields: VideoFields,
    referenceStyle: Boolean,
): List<ReferenceAssignment>? {
    val count = indexes.size
    val prefersVideoUrl = fields.matchedOperationRequiresAny(VIDEO_URL_FIELDS) || !referenceStyle
    if (prefersVideoUrl && fields.isAvailable("video_url")) {
        val rest = count - 1
        if (rest == 0) {
            return listOf(assignmentFor(model, indexes[0], refs[indexes[0]], "video_url", plural = false))
        }
        if (fields.isAvailable("reference_video_urls") && fields.capacity("reference_video_urls", routeValue = null) >= rest) {
            return listOf(
                assignmentFor(model, indexes[0], refs[indexes[0]], "video_url", plural = false),
            ) + indexes.drop(1).map { index ->
                assignmentFor(model, index, refs[index], "reference_video_urls", plural = true)
            }
        }
    }
    if (fields.isAvailable("reference_video_urls")) {
        val capacity = fields.capacity("reference_video_urls", routeValue = null)
        if (count <= capacity) {
            return indexes.map { index ->
                assignmentFor(model, index, refs[index], "reference_video_urls", plural = true)
            }
        }
    }
    if (count == 1 && fields.isAvailable("video_url")) {
        return listOf(assignmentFor(model, indexes[0], refs[indexes[0]], "video_url", plural = false))
    }
    return null
}

private val VIDEO_URL_FIELDS = listOf("video_url", "video_file_id")
private val SINGLE_IMAGE_FIELDS = listOf("image_url", "first_frame_url", "reference_image")
private val SECOND_IMAGE_FIELDS = listOf("last_frame_url", "end_image_url")
private val PLURAL_IMAGE_FIELDS = listOf("input_urls", "image_urls", "reference_image_urls")

private fun isLocalReference(ref: MediaReference): Boolean = ref.url?.startsWith("https://") != true

private fun assignmentFor(
    model: MediaModel,
    index: Int,
    ref: MediaReference,
    logical: String,
    plural: Boolean,
): ReferenceAssignment {
    val local = isLocalReference(ref)
    val httpsOnlyMessage = "Модель ${model.id} принимает в поле $logical только публичные https-ссылки — " +
        "локальный файл загрузить нельзя"
    fun url(field: String) = ReferenceAssignment(index, field, ReferenceFormat.URL, plural)
    fun fileId(field: String) = ReferenceAssignment(index, field, ReferenceFormat.FILE_ID, plural)
    fun base64(field: String) = ReferenceAssignment(index, field, ReferenceFormat.BASE64, plural)
    fun unsupported(field: String) = ReferenceAssignment(
        referenceIndex = index,
        field = field,
        format = ReferenceFormat.UNSUPPORTED,
        plural = plural,
        message = httpsOnlyMessage,
    )
    return when (logical) {
        "image_url" -> if (local) base64("image_base64") else url("image_url")
        "first_frame_url" -> if (local) fileId("first_frame_file_id") else url("first_frame_url")
        "last_frame_url" -> if (local) fileId("last_frame_file_id") else url("last_frame_url")
        "end_image_url" -> if (local) unsupported("end_image_url") else url("end_image_url")
        "reference_image" -> if (local) unsupported("reference_image") else url("reference_image")
        "input_urls" -> if (local) base64("input_base64") else url("input_urls")
        "reference_image_urls" -> if (local) fileId("reference_image_file_ids") else url("reference_image_urls")
        "image_urls" -> if (local) fileId("input_file_ids") else url("image_urls")
        "imageUrls" -> if (local) unsupported("imageUrls") else url("imageUrls")
        "video_url" -> if (local) fileId("video_file_id") else url("video_url")
        "reference_video_urls" -> if (local) fileId("reference_video_file_ids") else url("reference_video_urls")
        else -> error("unknown reference field $logical")
    }
}
