package com.pusios.pots.media

/**
 * Minimal-price defaults for the agent media tools.
 *
 * Owner directive: the agent generates with the cheapest allowed quality unless
 * the user explicitly asked for more (the word «красивое/классное» is not an
 * upgrade request). The helper is a pure catalog calculation:
 *
 *  - explicit opts are validated against [MediaModel.params]: unknown keys and
 *    unsupported values are rejected before any submit;
 *  - the cheapest price tier consistent with the explicit choices contributes
 *    its `when` conditions;
 *  - remaining cost/quality axes pick their cheapest option — minimal
 *    `priceRub` when the catalog publishes option prices, otherwise the first
 *    (cheapest) catalog option. The catalog default is deliberately ignored:
 *    `gpt-image-2-6` ships `quality=high`, the cost trap this helper closes.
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

    /**
     * Computes the minimal-price opts for [model].
     *
     * [requested] are the user-explicit values (only those the caller collected
     * from explicit tool arguments). [skipAxes] are axes the caller owns — e.g.
     * `mode` when a reference image rides the job and the provider injects the
     * model's own edit route.
     */
    fun resolve(
        model: MediaModel?,
        requested: Map<String, String> = emptyMap(),
        skipAxes: Set<String> = emptySet(),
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

        val opts = linkedMapOf<String, String>()
        opts.putAll(explicit)

        // 1) Cheapest price tier that agrees with the explicit choices.
        val tier = model.tiers
            .filter { tierMatches(it, explicit, skipAxes, params) }
            .minWithOrNull(compareBy<MediaTierPrice>({ it.priceRub ?: Double.MAX_VALUE }, { it.whenConditions.size }))
        if (tier != null) {
            for ((key, allowed) in tier.whenConditions) {
                if (key in opts || key in skipAxes) continue
                val def = params[key] ?: continue
                val value = cheapestValueAmong(def, allowed) ?: continue
                opts[key] = value
            }
        }

        // 2) Remaining cost/quality axes: the cheapest allowed value.
        for (def in model.params) {
            if (def.key in opts || def.key in skipAxes) continue
            if (!isCostAxis(def)) continue
            val value = cheapestValue(def) ?: continue
            opts[def.key] = value
        }
        return Plan(opts, emptyList())
    }

    private fun tierMatches(
        tier: MediaTierPrice,
        explicit: Map<String, String>,
        skipAxes: Set<String>,
        params: Map<String, MediaParamDef>,
    ): Boolean {
        for ((key, allowed) in tier.whenConditions) {
            if (key in skipAxes) continue
            if (allowed.isEmpty()) return false
            val chosen = explicit[key]
            if (chosen != null) {
                if (chosen !in allowed) return false
            } else {
                val def = params[key] ?: return false
                if (cheapestValueAmong(def, allowed) == null) return false
            }
        }
        return true
    }

    private fun isCostAxis(def: MediaParamDef): Boolean = def.key in COST_AXIS_KEYS || def.options.any { it.priceRub != null }

    /** Cheapest allowed value of a condition set; null when the catalog cannot supply one. */
    private fun cheapestValueAmong(def: MediaParamDef, allowed: Set<String>): String? {
        if (def.options.isNotEmpty()) {
            val candidates = def.options.filter { it.value in allowed }
            if (candidates.isEmpty()) return null
            return cheapestOption(candidates)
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
            val min = numbers.min()
            allowed.first { numericValue(it) == min }
        } else {
            allowed.firstOrNull()
        }
    }

    /** Cheapest allowed value of the whole axis; null for free-form text/number axes. */
    private fun cheapestValue(def: MediaParamDef): String? {
        if (def.options.isNotEmpty()) return cheapestOption(def.options)
        return if (def.type == "bool" || def.type == "boolean") "false" else null
    }

    /** Minimal `priceRub` wins; ties and missing prices fall back to the first catalog option. */
    private fun cheapestOption(options: List<MediaCapValue>): String {
        val priced = options.filter { it.priceRub != null }
        if (priced.isNotEmpty()) {
            val min = priced.minOf { it.priceRub ?: Double.MAX_VALUE }
            return priced.first { it.priceRub == min }.value
        }
        val numbers = options.mapNotNull { numericValue(it.value) }
        if (numbers.isNotEmpty() && numbers.size == options.size) {
            val min = numbers.min()
            return options.first { numericValue(it.value) == min }.value
        }
        return options.first().value
    }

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
