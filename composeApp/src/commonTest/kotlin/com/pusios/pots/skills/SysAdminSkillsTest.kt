package com.pusios.pots.skills

import com.pusios.pots.testutil.FakeSandboxController
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The seven sysadmin built-in skills ship inside the app (compose resources) and are loaded by
 * [SkillManager] without any sandbox install; the slash-command flow resolves them by the same
 * `getInstalled()` list the autocomplete uses.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SysAdminSkillsTest {

    private fun manager() = SkillManager(FakeSandboxController(), backgroundDispatcher = UnconfinedTestDispatcher())

    @Test
    fun `all sysadmin skills are listed in BUILT_IN_SKILL_IDS`() {
        val expected = listOf(
            "sysadmin",
            "net-admin",
            "pentest-lab",
            "threat-analysis",
            "file-reputation",
            "live-camera",
            "android-tv-debloat",
        )
        for (id in expected) {
            assertTrue(id in SkillManager.BUILT_IN_SKILL_IDS, "$id missing from BUILT_IN_SKILL_IDS")
            assertTrue(id in BuiltInSkills.IDS)
        }
        assertTrue(BuiltInSkills.SYSADMIN_SKILL_IDS == expected)
    }

    @Test
    fun `sysadmin built-ins load as packaged skills with their content`() = runTest {
        val mgr = manager()
        mgr.load()
        val expectedMarkers = mapOf(
            "sysadmin" to listOf("network_probe", "network_scan", "adb_list_devices", "obsidian_write_note", "чек-лист"),
            "net-admin" to listOf("network_probe", "network_scan", "openssl s_client", "security", "бэкап"),
            "pentest-lab" to listOf("scope", "ROE", "запрещено", "VirusTotal", "Obsidian"),
            "threat-analysis" to listOf("MITRE ATT&CK", "IoC", "таймлайн", "file_reputation", "Obsidian"),
            "file-reputation" to listOf("VirusTotal", "confirm_upload", "публичный датасет", "sha256sum"),
            "live-camera" to listOf("camera_capture", "camera_unavailable", "wait_ms", "EXIF/GPS"),
            "android-tv-debloat" to listOf(
                "adb_list_devices",
                "adb_shell",
                "pm disable-user",
                "pm uninstall",
                "TvInputService",
                "resolve-activity",
                "PatchWall",
                "Xiaomi / Mi TV",
                "5555",
                "obsidian_write_note",
            ),
        )
        for ((id, markers) in expectedMarkers) {
            val skill = assertNotNull(mgr.getSkill(id), "built-in skill '$id' did not load")
            assertTrue(skill.isBuiltIn, "$id must be marked built-in")
            assertEquals(id, skill.id)
            assertTrue(skill.description.isNotBlank(), "$id has no description")
            val body = skill.body.lowercase()
            for (marker in markers) {
                assertTrue(marker.lowercase() in body, "$id skill body is missing '$marker'")
            }
            // Slash-command resolution: what ChatViewModel's parseSkillInvocation looks up.
            assertTrue(mgr.getInstalled().any { it.id.equals(id, ignoreCase = true) }, "$id not resolvable by slash command")
        }
    }

    @Test
    fun `android tv debloat skill is self-contained inside its SKILL md`() = runTest {
        val mgr = manager()
        mgr.load()
        val skill = assertNotNull(mgr.getSkill(BuiltInSkills.ANDROID_TV_DEBLOAT))
        // Built-ins load only SKILL.md — the Xiaomi reference is inlined, nothing points at a
        // references/ folder that does not ship with the app.
        assertTrue("Xiaomi / Mi TV specifics" in skill.body, "Xiaomi reference must be inlined")
        assertTrue("references/xiaomi-mitv" !in skill.body, "no dangling reference to an unsupported references file")
        assertTrue("adb pull" !in skill.body, "the app has no adb binary to pull APKs with")
    }

    @Test
    fun `sysadmin built-ins never require a sandbox folder`() = runTest {
        val mgr = manager()
        mgr.load()
        val builtInIds = mgr.getInstalled().filter { it.isBuiltIn }.map { it.id }.toSet()
        assertTrue(builtInIds.containsAll(BuiltInSkills.SYSADMIN_SKILL_IDS))
        assertTrue(builtInIds.containsAll(listOf("create-skill", "mini-app-authoring", "obsidian-vault", "media-generation")))
    }
}
