package com.pusios.pots.devicecontrol

import kotlin.test.Test
import kotlin.test.assertEquals

/** Privilege reporting stays honest: it reflects the token/uid the agent actually runs with. */
class DevicePrivilegeTest {
    @Test
    fun `root on unix is reported as root and ordinary users as user`() {
        assertEquals(PrivilegeLevel.Root, DeviceTools.detectPrivilege("root"))
        assertEquals(PrivilegeLevel.User, DeviceTools.detectPrivilege("alice"))
    }

    @Test
    fun `windows admin token is admin while a deny-only administrators group stays user`() {
        val elevated =
            """
            Mandatory Label\High Mandatory Level  Label  S-1-16-12288
            BUILTIN\Administrators                 Group  S-1-5-32-544  Enabled group, Enabled by default
            """.trimIndent()
        assertEquals(PrivilegeLevel.Admin, DeviceTools.parseWindowsPrivilegeGroups(elevated))

        val denyOnly =
            """
            BUILTIN\Administrators  Group  S-1-5-32-544  Group used for deny only
            """.trimIndent()
        assertEquals(PrivilegeLevel.User, DeviceTools.parseWindowsPrivilegeGroups(denyOnly))

        val localizedDeny =
            """
            BUILTIN\Администраторы  Group  S-1-5-32-544  Группа, используемая только для запрета
            """.trimIndent()
        assertEquals(PrivilegeLevel.User, DeviceTools.parseWindowsPrivilegeGroups(localizedDeny))

        val system =
            """
            NT AUTHORITY\SYSTEM  User  S-1-5-18
            """.trimIndent()
        assertEquals(PrivilegeLevel.Admin, DeviceTools.parseWindowsPrivilegeGroups(system))
    }
}
