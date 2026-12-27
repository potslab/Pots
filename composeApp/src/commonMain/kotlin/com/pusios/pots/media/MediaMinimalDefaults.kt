package com.pusios.pots.media

/**
 * Minimal-price defaults for the agent media tools.
 *
 * Owner directive: the agent generates with the cheapest allowed quality unless
 * the user explicitly asked for more (the word «красивое/классное» is not an
 * upgrade request). The helper is a pure catalog calculation:
 *
 *  - explicit opts are validated against [MediaModel.params]: unknown keys,
 *    unsupported values, options unavailable under the chosen axes and routes
 *    that need an input the request does not carry are rejected before any
 *    submit;
 *  - only routes compatible with the concrete request are selected (no image
 *    reference → the text route; image reference → the image/edit route; video
 *    input → the video route). Compatibility is derived from
 *    `requiredInputs.operations[]` (`when` + `allOf`/`anyOf`) and known route
 *    value names (`image-to-video`, `with-video`, …);
 *  - the cheapest price tier consistent with the explicit choices and the
 *    available inputs contributes its `when` conditions;
 *  - remaining cost/quality axes pick their cheapest allowed *available* option
 *    — minimal `priceRub` when the catalog publishes option prices, otherwise
 *    the shortest/cheapest catalog option. Option availability
 *    (`optionAvailability`/`availableWhen`) and negative sentinel values
 *    (`duration=-1`) are respected. The catalog default is deliberately
 *    ignored: `gpt-image-2-6` ships `quality=high`, the cost trap this helper
 *    closes.
 *
 * The GUI Media Studio keeps its own [applyMediaOptDefaults] path; this helper
 * is used only by the tools.
 */
object MediaMinimalDefaults {

    /** Result of [resolve]: the opts to send and validation errors (empty when valid). */
    data class Plan(
        val opts: Map<String, String>,
        val errors: List<String>,
    ) {
        val isValid: Boolean get() = errors.isEmpty()
    }

    /**
     * Media inputs the concrete request actually carries: attached references
     * ([hasImage]/[hasVideo]/[hasAudio]) plus explicit input fields detected in
     * the opts. Route selection never picks a route these inputs cannot satisfy.
     */
    data class RequestInputs(
        val hasImage: Boolean = false,
        val hasVideo: Boolean = false,
        val hasAudio: Boolean = false,
    )

    /** Axes where a cheaper option may exist even without per-option prices. */
    private val COST_AXIS_KEYS = setOf(
        "quality",
        "complexity",
        "resolution",
        "mode",
        "tier",
        "version",
        "engine",
        "output_format",
        "duration",
        "max_mode",
        "audio",
        "generate_audio",
    )

    private enum class RouteKind { Image, Video, Audio, Text, Other }

    private val IMAGE_ROUTE_VALUES = setOf(
        "image-to-image",
        "image-edit",
        "image-to-video",
        "flash-image-to-video",
        "keyframe-to-video",
        "first-frame-to-video",
        "first-last-frame-to-video",
        "reference-to-video",
        "reference_2_video",
        "first_and_last_frames_2_video",
        "image-to-3d",
    )

    private val VIDEO_ROUTE_VALUES = setOf(
        "with-video",
        "video",
        "video-edit",
        "video-extend",
    )

    private val TEXT_ROUTE_VALUES = setOf(
        "text-to-image",
        "text-to-video",
        "text_2_video",
        "text-to-3d",
        "no-video",
        "without-video",
    )

    private val OTHER_ROUTE_VALUES = setOf(
        "edit",
        "extend",
        "remix",
        "reframe",
        "transition",
        "remove-bg",
        "upscale",
    )

    private val ROUTE_VALUES = IMAGE_ROUTE_VALUES + VIDEO_ROUTE_VALUES + TEXT_ROUTE_VALUES + OTHER_ROUTE_VALUES

    private val IMAGE_INPUT_KEYS = setOf(
        "image_url",
        "image_urls",
        "imageurls",
        "image_base64",
        "image_file_id",
        "image_references",
        "input_urls",
        "input_base64",
        "input_file_ids",
        "reference_image",
        "reference_image_url",
        "reference_image_urls",
        "reference_image_file_ids",
        "reference_image_file_id",
        "reference_image_base64",
        "first_frame",
        "first_frame_url",
        "first_frame_file_id",
        "first_frame_base64",
        "last_frame_url",
        "last_frame_file_id",
        "end_frame_url",
        "end_image_url",
        "keyframes",
        "keyframe_urls",
        "first_clip_url",
        "front_image",
        "back_image",
        "left_image",
        "right_image",
        "mask_url",
        "marked_image_url",
    )

    private val VIDEO_INPUT_KEYS = setOf(
        "video_url",
        "video_urls",
        "video_file_id",
        "video_list",
        "reference_video",
        "reference_video_urls",
        "reference_video_file_ids",
        "input_video_url",
        "input_video_file_id",
    )

    private val AUDIO_INPUT_KEYS = setOf(
        "audio_url",
        "audio_urls",
        "audio_file_id",
        "audio_ids",
        "reference_audio_urls",
        "reference_audio_file_ids",
        "target_audio_url",
        "source_audio_id",
        "source_audio",
        "audio_file",
    )

    /**
     * Computes the minimal-price opts for [model].
     *
     * [requested] are the user-explicit values (only those the caller collected
     * from explicit tool arguments). [skipAxes] are axes the caller owns — e.g.
     * `mode` when a reference image rides the job and the provider injects the
     * model's own edit route. [inputs] describes references the request carries
     * outside `opts`; input fields already present in [requested] are detected
     * automatically.
     */
    fun resolve(
        model: MediaModel?,
        requested: Map<String, String> = emptyMap(),
        skipAxes: Set<String> = emptySet(),
        inputs: RequestInputs = RequestInputs(),
    ): Plan {
        if (model == null) return Plan(requested, emptyList())
        val params = model.params.associateBy { it.key }
        val errors = mutableListOf<String>()
        val explicit = linkedMapOf<String, String>()
        for ((key, raw) in requested) {
            val def = params[key]
            if (def == null) {
                errors += "Unknown option '$key' for model ${model.id}. Supported: ${supportedKeys(model)}"
                continue
            }
            val value = normalizeValue(def, raw)
            if (value == null) {
                errors += if (def.options.isEmpty()) {
                    "Option '$key' expects ${def.type}, got '$raw'"
                } else {
                    "Option '$key'='$raw' is not supported by model ${model.id}. Allowed: ${def.options.joinToString(", ") { it.value }}"
                }
                continue
            }
            explicit[key] = value
        }
        if (errors.isNotEmpty()) return Plan(emptyMap(), errors)

        val effectiveInputs = inputs.withInputsFrom(explicit)
        val explicitErrors = validateExplicit(model, explicit, effectiveInputs, params)
        if (explicitErrors.isNotEmpty()) return Plan(emptyMap(), explicitErrors)

        val opts = linkedMapOf<String, String>()
        opts.putAll(explicit)

        // 1) Cheapest price tier that agrees with the explicit choices and the inputs.
        val tier = model.tiers
            .mapNotNull { realizeTier(model, it, explicit, skipAxes, effectiveInputs, params) }
            .minWithOrNull(compareBy<TierPick>({ it.price }, { it.values.size }))
        if (tier != null) {
            for ((key, value) in tier.values) {
                if (key !in opts) opts[key] = value
            }
        }

        // 2) Route axes the tier left open: the route matching the inputs
        //    (text without references, image/video route with them).
        for (def in model.params) {
            if (def.key in opts || def.key in skipAxes) continue
            if (!isRouteAxis(model, def)) continue
            val candidates = def.options.filter { candidateOk(model, def.key, it.value, opts, effectiveInputs, params) }
            val value = candidates.minWithOrNull(
                compareBy<MediaCapValue>(
                    { routeRank(model, def.key, it.value, effectiveInputs) },
                    { it.priceRub ?: Double.MAX_VALUE },
                    { numericValue(it.value) ?: Double.MAX_VALUE },
                ),
            )?.value
            if (value != null) opts[def.key] = value
        }

        // 3) Remaining cost/quality axes: the cheapest available value.
        for (def in model.params) {
            if (def.key in opts || def.key in skipAxes) continue
            if (isRouteAxis(model, def)) continue
            if (!isCostAxis(def)) continue
            val value = cheapestAxisValue(model, def, opts, effectiveInputs, params) ?: continue
            opts[def.key] = value
        }

        if (model.operations.isNotEmpty() && !routeCompatible(model, opts, effectiveInputs)) {
            val error = missingInputError(model, effectiveInputs)
                ?: "Model ${model.id}: no catalog route matches the requested inputs. Use list_media_models to pick another model."
            return Plan(emptyMap(), listOf(error))
        }
        return Plan(opts, emptyList())
    }

    /**
     * Public compatibility predicate: true when [opts] (with catalog defaults
     * for unset axes) select a route whose required inputs are carried by
     * [inputs]/[opts], every option is available under the selected axes, and
     * every value is supported by [model].
     */
    fun routeCompatible(
        model: MediaModel,
        opts: Map<String, String>,
        inputs: RequestInputs = RequestInputs(),
    ): Boolean {
        val params = model.params.associateBy { it.key }
        val effectiveInputs = inputs.withInputsFrom(opts)
        for ((key, value) in opts) {
            val def = params[key] ?: return false
            if (!paramAvailable(def, opts, params)) return false
            if (def.options.isNotEmpty()) {
                val option = def.options.firstOrNull { it.value == value } ?: return false
                if (!optionAvailable(option, opts, params)) return false
            }
            if (!valueInputCompatible(model, key, value, effectiveInputs)) return false
        }
        if (model.operations.isEmpty()) return true
        val matched = matchedOperations(model, opts, params)
        if (matched.isEmpty()) return false
        return matched.any { opSatisfied(it, opts, effectiveInputs) }
    }

    // ── Explicit validation ──────────────────────────────────────────────

    private fun validateExplicit(
        model: MediaModel,
        explicit: Map<String, String>,
        inputs: RequestInputs,
        params: Map<String, MediaParamDef>,
    ): List<String> {
        val errors = mutableListOf<String>()
        for ((key, value) in explicit) {
            val def = params[key] ?: continue
            if (!paramAvailable(def, explicit, params)) {
                errors += "Option '$key' is not available for model ${model.id} " +
                    "(requires ${formatConditions(def.availableWhen)})"
                continue
            }
            val option = def.options.firstOrNull { it.value == value }
            if (option != null && !optionAvailable(option, explicit, params)) {
                errors += "Option '$key'='$value' is not available for model ${model.id} with the selected " +
                    "options (requires ${formatConditions(option.availableWhen)})"
                continue
            }
            if (!valueInputCompatible(model, key, value, inputs)) {
                errors += "Option '$key'='$value' for model ${model.id} requires " +
                    "${neededInputText(routeKind(model, key, value))}, but the request does not carry one."
            }
        }
        return errors
    }

    // ── Tier selection ───────────────────────────────────────────────────

    private data class TierPick(val price: Double, val values: Map<String, String>)

    private fun realizeTier(
        model: MediaModel,
        tier: MediaTierPrice,
        explicit: Map<String, String>,
        skipAxes: Set<String>,
        inputs: RequestInputs,
        params: Map<String, MediaParamDef>,
    ): TierPick? {
        val price = tier.priceRub ?: return null
        val chosen = linkedMapOf<String, String>()
        for ((key, allowed) in tier.whenConditions) {
            if (allowed.isEmpty()) return null
            val explicitValue = explicit[key]
            if (explicitValue != null) {
                if (explicitValue !in allowed) return null
                continue
            }
            val def = params[key] ?: return null
            if (key in skipAxes) {
                // The caller/provider owns this axis: the tier applies when at
                // least one allowed value fits the inputs, but it is not emitted.
                val probe = explicit + chosen
                val fits = def.options.any { opt ->
                    opt.value in allowed && candidateOk(model, key, opt.value, probe, inputs, params)
                }
                if (!fits) return null
                continue
            }
            val value = pickConditionValue(model, key, def, allowed, explicit + chosen, inputs, params) ?: return null
            chosen[key] = value
        }
        val combined = explicit + chosen
        if (!routeCompatible(model, combined, inputs)) return null
        return TierPick(price, chosen)
    }

    private fun pickConditionValue(
        model: MediaModel,
        key: String,
        def: MediaParamDef,
        allowed: Set<String>,
        current: Map<String, String>,
        inputs: RequestInputs,
        params: Map<String, MediaParamDef>,
    ): String? {
        if (def.options.isNotEmpty()) {
            val candidates = def.options.filter { it.value in allowed && candidateOk(model, key, it.value, current, inputs, params) }
            if (candidates.isEmpty()) return null
            val priced = candidates.filter { it.priceRub != null }
            if (priced.isNotEmpty()) {
                val min = priced.minOf { it.priceRub ?: Double.MAX_VALUE }
                return priced.first { it.priceRub == min }.value
            }
            if (candidates.all { numericValue(it.value) != null }) {
                val nonNegative = candidates.filter { (numericValue(it.value) ?: 0.0) >= 0.0 }
                val pool = if (nonNegative.isNotEmpty()) nonNegative else candidates
                val min = pool.minOf { numericValue(it.value) ?: Double.MAX_VALUE }
                return pool.first { numericValue(it.value) == min }.value
            }
            return candidates.minWithOrNull(
                compareBy<MediaCapValue> { routeRank(model, key, it.value, inputs) },
            )?.value
        }
        if (def.type == "bool" || def.type == "boolean") {
            return when {
                "false" in allowed -> "false"
                "true" in allowed -> "true"
                else -> allowed.firstOrNull()
            }
        }
        val numbers = allowed.mapNotNull { numericValue(it) }
        return if (allowed.isNotEmpty() && numbers.size == allowed.size) {
            val nonNegative = allowed.filter { (numericValue(it) ?: 0.0) >= 0.0 }
            val pool = if (nonNegative.isNotEmpty()) nonNegative else allowed.toList()
            val min = pool.mapNotNull { numericValue(it) }.minOrNull() ?: return null
            pool.first { numericValue(it) == min }
        } else {
            allowed.firstOrNull()
        }
    }

    // ── Route & availability predicates ──────────────────────────────────

    private fun effective(opts: Map<String, String>, params: Map<String, MediaParamDef>, axis: String): String? = opts[axis] ?: params[axis]?.defaultValue

    private fun conditionsMet(
        conditions: Map<String, Set<String>>,
        opts: Map<String, String>,
        params: Map<String, MediaParamDef>,
    ): Boolean = conditions.all { (axis, allowed) ->
        val value = effective(opts, params, axis)
        value != null && value in allowed
    }

    private fun paramAvailable(def: MediaParamDef, opts: Map<String, String>, params: Map<String, MediaParamDef>): Boolean = conditionsMet(def.availableWhen, opts, params)

    private fun optionAvailable(option: MediaCapValue, opts: Map<String, String>, params: Map<String, MediaParamDef>): Boolean = conditionsMet(option.availableWhen, opts, params)

    private fun matchedOperations(
        model: MediaModel,
        opts: Map<String, String>,
        params: Map<String, MediaParamDef>,
    ): List<MediaModelOperation> = model.operations.filter { op ->
        op.whenConditions.all { (axis, allowed) ->
            val value = effective(opts, params, axis)
            value != null && value in allowed
        }
    }

    private fun opSatisfied(
        op: MediaModelOperation,
        opts: Map<String, String>,
        inputs: RequestInputs,
    ): Boolean {
        if (op.anyOf.any { group -> group.none { fieldSatisfied(it, opts, inputs) } }) return false
        if (op.allOf.any { raw -> isMediaInputField(raw) && !fieldSatisfied(raw, opts, inputs) }) return false
        if (op.exactlyOneOf.isNotEmpty() && op.exactlyOneOf.none { fieldSatisfied(it, opts, inputs) }) return false
        return true
    }

    private fun fieldSatisfied(rawField: String, opts: Map<String, String>, inputs: RequestInputs): Boolean {
        val field = stripOpts(rawField)
        val family = fieldFamily(field)
        if (family.any { key -> opts[key]?.isNotBlank() == true }) return true
        if (family.any(::isImageInputField) && inputs.hasImage) return true
        if (family.any(::isVideoInputField) && inputs.hasVideo) return true
        if (family.any(::isAudioInputField) && inputs.hasAudio) return true
        return false
    }

    private fun valueInputCompatible(model: MediaModel, axis: String, value: String, inputs: RequestInputs): Boolean = when (routeKind(model, axis, value)) {
        RouteKind.Image -> inputs.hasImage
        RouteKind.Video -> inputs.hasVideo
        RouteKind.Audio -> inputs.hasAudio
        RouteKind.Text, RouteKind.Other -> true
    }

    private fun routeKind(model: MediaModel, axis: String, value: String): RouteKind {
        val v = value.lowercase()
        if (v in IMAGE_ROUTE_VALUES) return RouteKind.Image
        if (v in VIDEO_ROUTE_VALUES) return RouteKind.Video
        if (v in TEXT_ROUTE_VALUES) return RouteKind.Text
        if (v in OTHER_ROUTE_VALUES) {
            val kinds = model.operations
                .filter { op -> value in op.whenConditions[axis].orEmpty() }
                .mapNotNull { op -> inputRequirementKind(op) }
                .distinct()
            if (kinds.size == 1) return kinds.single()
        }
        return RouteKind.Other
    }

    private fun inputRequirementKind(op: MediaModelOperation): RouteKind? {
        val fields = op.anyOf.flatten().map(::stripOpts) +
            op.allOf.map(::stripOpts).filter(::isMediaInputField) +
            op.exactlyOneOf.map(::stripOpts)
        if (fields.isEmpty()) return null
        val image = fields.any(::isImageInputField)
        val video = fields.any(::isVideoInputField)
        val audio = fields.any(::isAudioInputField)
        return when {
            image && !video && !audio -> RouteKind.Image
            video && !image && !audio -> RouteKind.Video
            audio && !image && !video -> RouteKind.Audio
            else -> null
        }
    }

    private fun routeRank(model: MediaModel, axis: String, value: String, inputs: RequestInputs): Int {
        val kind = routeKind(model, axis, value)
        return when {
            inputs.hasVideo -> when (kind) {
                RouteKind.Video -> 0
                RouteKind.Image -> 1
                RouteKind.Text -> 2
                RouteKind.Audio, RouteKind.Other -> 3
            }

            inputs.hasImage -> when (kind) {
                RouteKind.Image -> 0
                RouteKind.Text -> 1
                RouteKind.Video, RouteKind.Audio, RouteKind.Other -> 2
            }

            else -> when (kind) {
                RouteKind.Text -> 0
                RouteKind.Image, RouteKind.Video, RouteKind.Audio, RouteKind.Other -> 2
            }
        }
    }

    /** True when the axis selects a route (or has input-gated values like `with-video`). */
    private fun isRouteAxis(model: MediaModel, def: MediaParamDef): Boolean = def.options.any { option ->
        option.value.lowercase() in ROUTE_VALUES || routeKind(model, def.key, option.value) != RouteKind.Other
    }

    private fun isCostAxis(def: MediaParamDef): Boolean = def.key in COST_AXIS_KEYS || def.options.any { it.priceRub != null }

    /**
     * A candidate value is acceptable when its own axis/option availability
     * holds, its input requirements are met and the resulting opts still pick a
     * route this request can actually run.
     */
    private fun candidateOk(
        model: MediaModel,
        key: String,
        value: String,
        current: Map<String, String>,
        inputs: RequestInputs,
        params: Map<String, MediaParamDef>,
    ): Boolean {
        val def = params[key] ?: return false
        val hypothetical = current + (key to value)
        if (!paramAvailable(def, hypothetical, params)) return false
        val option = def.options.firstOrNull { it.value == value }
        if (option != null && !optionAvailable(option, hypothetical, params)) return false
        val effectiveInputs = inputs.withInputsFrom(hypothetical)
        if (!valueInputCompatible(model, key, value, effectiveInputs)) return false
        return routeCompatible(model, hypothetical, effectiveInputs)
    }

    /** Cheapest available option (or boolean `false`) for a non-route cost axis. */
    private fun cheapestAxisValue(
        model: MediaModel,
        def: MediaParamDef,
        current: Map<String, String>,
        inputs: RequestInputs,
        params: Map<String, MediaParamDef>,
    ): String? {
        if (def.options.isNotEmpty()) {
            val candidates = def.options.filter { candidateOk(model, def.key, it.value, current, inputs, params) }
            if (candidates.isEmpty()) return null
            val priced = candidates.filter { it.priceRub != null }
            if (priced.isNotEmpty()) {
                val min = priced.minOf { it.priceRub ?: Double.MAX_VALUE }
                return priced.first { it.priceRub == min }.value
            }
            if (candidates.all { numericValue(it.value) != null }) {
                val nonNegative = candidates.filter { (numericValue(it.value) ?: 0.0) >= 0.0 }
                val pool = if (nonNegative.isNotEmpty()) nonNegative else candidates
                val min = pool.minOf { numericValue(it.value) ?: Double.MAX_VALUE }
                return pool.first { numericValue(it.value) == min }.value
            }
            return candidates.minWithOrNull(compareBy<MediaCapValue> { it.priceRub ?: Double.MAX_VALUE })?.value
                ?: candidates.first().value
        }
        if (def.type == "bool" || def.type == "boolean") return "false"
        return null
    }

    private fun missingInputError(model: MediaModel, inputs: RequestInputs): String? {
        val probes = listOf(
            RequestInputs(hasImage = true) to neededInputText(RouteKind.Image),
            RequestInputs(hasVideo = true) to neededInputText(RouteKind.Video),
            RequestInputs(hasAudio = true) to neededInputText(RouteKind.Audio),
        )
        for ((probe, label) in probes) {
            if (routeCompatible(
                    model,
                    emptyMap(),
                    inputs.copy(
                        hasImage = inputs.hasImage || probe.hasImage,
                        hasVideo = inputs.hasVideo || probe.hasVideo,
                        hasAudio = inputs.hasAudio || probe.hasAudio,
                    ),
                )
            ) {
                if (probe.hasImage && inputs.hasImage) continue
                if (probe.hasVideo && inputs.hasVideo) continue
                if (probe.hasAudio && inputs.hasAudio) continue
                return "Model ${model.id} requires $label, but the request does not carry one."
            }
        }
        return null
    }

    private fun neededInputText(kind: RouteKind): String = when (kind) {
        RouteKind.Image -> "an image input (reference_image or image_url)"
        RouteKind.Video -> "a video input (video_url)"
        RouteKind.Audio -> "an audio input (audio_url)"
        else -> "an input"
    }

    private fun formatConditions(conditions: Map<String, Set<String>>): String = conditions.entries.joinToString("; ") { (axis, allowed) ->
        "$axis in [${allowed.joinToString(", ")}]"
    }

    private fun RequestInputs.withInputsFrom(opts: Map<String, String>): RequestInputs {
        var image = hasImage
        var video = hasVideo
        var audio = hasAudio
        for ((key, raw) in opts) {
            if (raw.isBlank()) continue
            if (isImageInputField(key)) image = true
            if (isVideoInputField(key)) video = true
            if (isAudioInputField(key)) audio = true
        }
        return RequestInputs(hasImage = image, hasVideo = video, hasAudio = audio)
    }

    private fun isImageInputField(field: String): Boolean {
        val f = field.lowercase()
        if (f in IMAGE_INPUT_KEYS) return true
        return f.startsWith("image_url") || f.startsWith("image_file") || f.startsWith("image_base") ||
            f.startsWith("reference_image") || f.startsWith("first_frame") || f.startsWith("last_frame") ||
            f.startsWith("keyframe") || f.contains("image_reference") || f.contains("frame_url") ||
            f.contains("frame_file")
    }

    private fun isVideoInputField(field: String): Boolean {
        val f = field.lowercase()
        if (f in VIDEO_INPUT_KEYS) return true
        return f.startsWith("video_") && ("url" in f || "file" in f || "list" in f)
    }

    private fun isAudioInputField(field: String): Boolean {
        val f = field.lowercase()
        if (f in AUDIO_INPUT_KEYS) return true
        return (f.startsWith("audio_") && ("url" in f || "file" in f)) ||
            f.endsWith("_audio_url") || f.endsWith("_audio_file_id")
    }

    private fun isMediaInputField(raw: String): Boolean {
        val field = stripOpts(raw)
        return isImageInputField(field) || isVideoInputField(field) || isAudioInputField(field)
    }

    // ── Option value helpers ─────────────────────────────────────────────

    /** Numeric value of a plain number or a resolution-like token (`720p`, `4k`). */
    private fun numericValue(raw: String): Double? = raw.toDoubleOrNull()
        ?: RESOLUTION_NUMBER.find(raw)?.groupValues?.get(1)?.toDoubleOrNull()

    private fun normalizeValue(def: MediaParamDef, raw: String): String? {
        val value = raw.trim()
        if (def.options.isNotEmpty()) {
            return def.options.firstOrNull { it.value == value }?.value
                ?: def.options.firstOrNull { it.value.equals(value, ignoreCase = true) }?.value
        }
        return when (def.type.lowercase()) {
            "bool", "boolean" -> when (value.lowercase()) {
                "true", "1", "yes", "on" -> "true"
                "false", "0", "no", "off" -> "false"
                else -> null
            }

            "number" -> value.takeIf { it.toDoubleOrNull() != null }

            else -> value.takeIf { it.isNotBlank() }
        }
    }

    private fun supportedKeys(model: MediaModel): String = model.params.joinToString(", ") { it.key }.ifEmpty { "none" }

    private val RESOLUTION_NUMBER = Regex("""^(\d+(?:\.\d+)?)\s*[pPkK]$""")
}
