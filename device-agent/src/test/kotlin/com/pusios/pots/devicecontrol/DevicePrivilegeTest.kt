package com.pusios.pots.devicecontrol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Privilege reporting stays honest: it reflects the token/uid the agent actually runs with.
 * Platform branches are exercised with an explicit OS name and an injected elevation probe, so
 * the test does not depend on the host OS or on the privileges of the test runner itself.
 */
class DevicePrivilegeTest {
    @Test
    fun `root on unix is reported as root and ordinary users as user`() {
        assertEquals(PrivilegeLevel.Root, DeviceTools.detectPrivilege(user = "root", osName = "Linux", windowsElevated = { null }))
        assertEquals(PrivilegeLevel.User, DeviceTools.detectPrivilege(user = "alice", osName = "Linux", windowsElevated = { null }))
        assertEquals(PrivilegeLevel.User, DeviceTools.detectPrivilege(user = "alice", osName = "Mac OS X", windowsElevated = { null }))
    }

    @Test
    fun `windows reports admin only for an elevated token or a system account`() {
        assertEquals(
            PrivilegeLevel.Admin,
            DeviceTools.detectPrivilege(user = "alice", osName = "Windows 11", windowsElevated = { true }),
        )
        assertEquals(
            PrivilegeLevel.User,
            DeviceTools.detectPrivilege(user = "alice", osName = "Windows 11", windowsElevated = { false }),
        )
        assertEquals(PrivilegeLevel.Admin, DeviceTools.detectWindowsPrivilege("SYSTEM") { false })
        assertEquals(PrivilegeLevel.Admin, DeviceTools.detectWindowsPrivilege("DESKTOP-AB12$") { false })
    }

    /**
     * Regression: the first version parsed "Group used for deny only" from `whoami /groups`,
     * which is localized (de: "Nur zur Verweigerung verwendete Gruppe", fr: "Groupe utilisé
     * uniquement pour le refus"); a non-elevated admin on non-en/ru Windows was reported as
     * `admin`. No localized text is read any more — the exit codes and IsInRole boolean below
     * are language-independent, so a non-elevated token stays `user` on any UI language.
     */
    @Test
    fun `windows elevation is decided by exit codes and the non-localized IsInRole boolean`() {
        assertEquals(true, DeviceTools.elevationFromProbes(fltmcExit = 0, netSessionExit = null, isInRole = null))
        assertEquals(false, DeviceTools.elevationFromProbes(fltmcExit = 5, netSessionExit = null, isInRole = null))
        // fltmc could not decide (e.g. Filter Manager service stopped): net session answers.
        assertEquals(true, DeviceTools.elevationFromProbes(fltmcExit = 1, netSessionExit = 0, isInRole = null))
        assertEquals(false, DeviceTools.elevationFromProbes(fltmcExit = null, netSessionExit = 2, isInRole = null))
        // Both exit-code probes inconclusive: PowerShell IsInRole decides.
        assertEquals(true, DeviceTools.elevationFromProbes(fltmcExit = 1, netSessionExit = 2114, isInRole = true))
        assertEquals(false, DeviceTools.elevationFromProbes(fltmcExit = 1, netSessionExit = 2114, isInRole = false))
        assertNull(DeviceTools.elevationFromProbes(fltmcExit = null, netSessionExit = null, isInRole = null))
    }

    @Test
    fun `an unverifiable elevation probe never claims admin`() {
        assertEquals(PrivilegeLevel.User, DeviceTools.detectWindowsPrivilege("alice") { null })
    }
}
