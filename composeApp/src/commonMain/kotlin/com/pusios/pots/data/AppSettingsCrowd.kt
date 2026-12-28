package com.pusios.pots.data

import com.pusios.pots.crowd.CrowdSettings
import com.pusios.pots.crowd.CrowdTuningOverride

/** Settings keys of the «Толпа» mode; shared with the export/import layer. */
object CrowdSettingKeys {
    const val ENABLED = "crowd_enabled"
    const val MAX_CONCURRENT = "crowd_max_concurrent"
    const val SUB_PROMPT = "crowd_sub_prompt"
    const val USE_PROFILES = "crowd_use_profiles"
    const val TIMEOUT_SECONDS = "crowd_timeout_seconds"
    const val MAX_QUEUE = "crowd_max_queue"
    const val TOOL_CALLS_PER_MINUTE = "crowd_tool_calls_per_minute"
    const val MAX_REPEATED_TOOL_CALLS = "crowd_max_repeated_tool_calls"
    const val MAX_TOOL_ITERATIONS = "crowd_max_tool_iterations"
    const val MAX_PARALLEL_TOOL_CALLS = "crowd_max_parallel_tool_calls"
    const val MAX_API_RETRIES = "crowd_max_api_retries"
    const val TASKS_JSON = "crowd_tasks_json"

    val ALL = listOf(
        ENABLED,
        MAX_CONCURRENT,
        SUB_PROMPT,
        USE_PROFILES,
        TIMEOUT_SECONDS,
        MAX_QUEUE,
        TOOL_CALLS_PER_MINUTE,
        MAX_REPEATED_TOOL_CALLS,
        MAX_TOOL_ITERATIONS,
        MAX_PARALLEL_TOOL_CALLS,
        MAX_API_RETRIES,
    )
}

/** Cheap check for the hot tool-building path; full settings come from [getCrowdSettings]. */
fun AppSettings.isCrowdEnabled(): Boolean = settings.getBoolean(CrowdSettingKeys.ENABLED, false)

/**
 * Reads the crowd settings. Enabled is off by default, every numeric knob is clamped, and an
 * absent override key means "inherit the main agent's [AgentTuning]" rather than "zero".
 */
fun AppSettings.getCrowdSettings(): CrowdSettings {
    val storedSubPrompt = settings.getString(CrowdSettingKeys.SUB_PROMPT, "")
    return CrowdSettings(
        enabled = settings.getBoolean(CrowdSettingKeys.ENABLED, false),
        maxConcurrent = settings.getInt(CrowdSettingKeys.MAX_CONCURRENT, CrowdSettings.DEFAULT_MAX_CONCURRENT),
        subPrompt = storedSubPrompt.ifBlank { CrowdSettings.DEFAULT_SUB_PROMPT },
        useProfiles = settings.getBoolean(CrowdSettingKeys.USE_PROFILES, true),
        timeoutSeconds = settings.getInt(CrowdSettingKeys.TIMEOUT_SECONDS, CrowdSettings.DEFAULT_TIMEOUT_SECONDS),
        maxQueue = settings.getInt(CrowdSettingKeys.MAX_QUEUE, CrowdSettings.DEFAULT_MAX_QUEUE),
        tuning = CrowdTuningOverride(
            toolCallsPerMinute = settings.intOrNull(CrowdSettingKeys.TOOL_CALLS_PER_MINUTE),
            maxRepeatedToolCalls = settings.intOrNull(CrowdSettingKeys.MAX_REPEATED_TOOL_CALLS),
            maxToolIterations = settings.intOrNull(CrowdSettingKeys.MAX_TOOL_ITERATIONS),
            maxParallelToolCalls = settings.intOrNull(CrowdSettingKeys.MAX_PARALLEL_TOOL_CALLS),
            maxApiRetries = settings.intOrNull(CrowdSettingKeys.MAX_API_RETRIES),
        ),
    ).clamped()
}

/** Saves [crowd] clamped to its ranges; a blank sub-prompt is stored as the built-in default. */
fun AppSettings.setCrowdSettings(crowd: CrowdSettings) {
    val clamped = crowd.clamped()
    settings.putBoolean(CrowdSettingKeys.ENABLED, clamped.enabled)
    settings.putInt(CrowdSettingKeys.MAX_CONCURRENT, clamped.maxConcurrent)
    settings.putString(CrowdSettingKeys.SUB_PROMPT, clamped.effectiveSubPrompt)
    settings.putBoolean(CrowdSettingKeys.USE_PROFILES, clamped.useProfiles)
    settings.putInt(CrowdSettingKeys.TIMEOUT_SECONDS, clamped.timeoutSeconds)
    settings.putInt(CrowdSettingKeys.MAX_QUEUE, clamped.maxQueue)
    settings.putIntOrRemove(CrowdSettingKeys.TOOL_CALLS_PER_MINUTE, clamped.tuning.toolCallsPerMinute)
    settings.putIntOrRemove(CrowdSettingKeys.MAX_REPEATED_TOOL_CALLS, clamped.tuning.maxRepeatedToolCalls)
    settings.putIntOrRemove(CrowdSettingKeys.MAX_TOOL_ITERATIONS, clamped.tuning.maxToolIterations)
    settings.putIntOrRemove(CrowdSettingKeys.MAX_PARALLEL_TOOL_CALLS, clamped.tuning.maxParallelToolCalls)
    settings.putIntOrRemove(CrowdSettingKeys.MAX_API_RETRIES, clamped.tuning.maxApiRetries)
}

/** Restores the built-in sub-prompt, keeping every other crowd setting as it is. */
fun AppSettings.resetCrowdSubPrompt(): CrowdSettings {
    val updated = getCrowdSettings().copy(subPrompt = CrowdSettings.DEFAULT_SUB_PROMPT)
    setCrowdSettings(updated)
    return updated
}

fun AppSettings.getCrowdTasksJson(): String = settings.getString(CrowdSettingKeys.TASKS_JSON, "")

fun AppSettings.setCrowdTasksJson(json: String) {
    settings.putString(CrowdSettingKeys.TASKS_JSON, json)
}

private fun com.russhwolf.settings.Settings.intOrNull(key: String): Int? = if (hasKey(key)) getInt(key, 0) else null

private fun com.russhwolf.settings.Settings.putIntOrRemove(key: String, value: Int?) {
    if (value == null) remove(key) else putInt(key, value)
}
