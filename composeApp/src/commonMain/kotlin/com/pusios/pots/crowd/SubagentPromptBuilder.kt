package com.pusios.pots.crowd

import com.pusios.pots.data.AgentPersonaPresets
import com.pusios.pots.data.DEFAULT_SYSADMIN_SECTION
import com.pusios.pots.skills.BuiltInSkills

/**
 * Builds the isolated system prompt and the single user message of a sub-agent run.
 *
 * The sub-agent never sees the main chat history: its prompt is the profile's soul/character
 * plus the crowd sub-prompt, and its only user message is the brief (plus the optional
 * explicit context the main agent chose to hand over).
 */
object SubagentPromptBuilder {

    private const val UI_LIMITS_SECTION =
        "## Ограничения\n" +
            "Ты работаешь без пользовательского интерфейса: инструменты, которым нужен экран " +
            "(формы, pots-ui, живая камера, персонаж), тебе недоступны. Если для решения нужен " +
            "выбор пользователя — верни вопрос и варианты основному агенту. " +
            "Не создавай других суб-агентов. Не раскрывай и не запрашивай секреты и ключи."

    /**
     * @param personaId the profile's character; «Сисадмин» carries its method section the same
     *   way the main prompt does, unless its own skill is already active.
     * @param activeSkillId id of the skill whose body was appended, so the sysadmin skill wins
     *   over the compact section.
     */
    fun build(
        soul: String,
        subPrompt: String,
        skillBody: String? = null,
        personaId: String? = null,
        activeSkillId: String? = null,
    ): String = buildString {
        val base = soul.trim().ifEmpty { DEFAULT_SUBAGENT_SOUL }
        append(base)
        if (personaId == AgentPersonaPresets.SYSADMIN && activeSkillId != BuiltInSkills.SYSADMIN) {
            append("\n\n")
            append(DEFAULT_SYSADMIN_SECTION)
        }
        append("\n\n## Роль суб-агента\n")
        append(subPrompt.trim().ifEmpty { CrowdSettings.DEFAULT_SUB_PROMPT })
        if (!skillBody.isNullOrBlank()) {
            append("\n\n## Навык\n")
            append(skillBody.trim())
        }
        append("\n\n")
        append(UI_LIMITS_SECTION)
    }

    /** The one user row of the isolated run: the task, then the explicitly passed context. */
    fun userMessage(brief: String, context: String?): String = buildString {
        append(brief.trim())
        val explicit = context?.trim().orEmpty()
        if (explicit.isNotEmpty()) {
            append("\n\n## Контекст от основного агента\n")
            append(explicit)
        }
    }

    /**
     * Splits a leading `/skill-id` command off [brief]. Returns the skill id (without slash) and
     * the remaining task; a brief without such a prefix returns null and the unchanged text.
     */
    fun splitSkillCommand(brief: String): Pair<String?, String> {
        val trimmed = brief.trimStart()
        if (!trimmed.startsWith("/")) return null to brief
        val head = trimmed.substring(1).substringBefore(' ').substringBefore('\n').trim()
        if (head.isEmpty()) return null to brief
        val rest = trimmed.substring(1 + head.length).trimStart()
        return head to rest.ifBlank { trimmed }
    }

    const val DEFAULT_SUBAGENT_SOUL = "Ты — суб-агент Pots."
}
