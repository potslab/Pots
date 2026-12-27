package com.pusios.pots.skills

/**
 * Registry of skills that ship inside the app (compose resources, `files/skills/<id>/SKILL.md`).
 *
 * Kept in one place because two independent layers need the same list: [SkillManager] loads them
 * from resources, and `AppSettings.isActiveProfileSkillEnabled` keeps every built-in available to
 * every profile without persisting a selection. Adding a skill to one list and not the other made
 * the slash command work while the profile gate said "not enabled" (or the reverse).
 */
object BuiltInSkills {
    const val SYSADMIN = "sysadmin"
    const val NET_ADMIN = "net-admin"
    const val PENTEST_LAB = "pentest-lab"
    const val THREAT_ANALYSIS = "threat-analysis"
    const val FILE_REPUTATION = "file-reputation"
    const val LIVE_CAMERA = "live-camera"

    /** Skills that belong to the «Сисадмин» character; a profile switching to it gets them enabled. */
    val SYSADMIN_SKILL_IDS = listOf(SYSADMIN, NET_ADMIN, PENTEST_LAB, THREAT_ANALYSIS, FILE_REPUTATION, LIVE_CAMERA)

    /** Every bundled skill id, in load order. */
    val IDS = listOf("create-skill", "mini-app-authoring", "obsidian-vault", "media-generation") + SYSADMIN_SKILL_IDS
}
