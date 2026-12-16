package com.pusios.pots.update

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Linux containers are ranked by the distro family read from `/etc/os-release`. */
class LinuxFormatPreferenceTest {

    @Test
    fun debianAndUbuntuPreferDeb() {
        assertEquals(".deb", linuxFormatPreference("ID=ubuntu\nID_LIKE=debian").first())
        assertEquals(".deb", linuxFormatPreference("NAME=\"Debian GNU/Linux\"\nID=debian").first())
        assertEquals(".deb", linuxFormatPreference("ID=linuxmint\nID_LIKE=\"ubuntu debian\"").first())
    }

    @Test
    fun rpmDistrosPreferRpm() {
        assertEquals(".rpm", linuxFormatPreference("ID=fedora").first())
        assertEquals(".rpm", linuxFormatPreference("ID=\"rhel\"\nID_LIKE=\"fedora\"").first())
        assertEquals(".rpm", linuxFormatPreference("ID=opensuse-leap\nID_LIKE=\"suse\"").first())
    }

    @Test
    fun unknownAndArchStartWithThePortableAppImage() {
        assertEquals(".AppImage", linuxFormatPreference("ID=arch").first())
        assertEquals(".AppImage", linuxFormatPreference(null).first())
        assertEquals(".AppImage", linuxFormatPreference("").first())
    }

    @Test
    fun everyOrderOffersAllPublishedLinuxContainers() {
        val published = setOf(".deb", ".rpm", ".AppImage", ".flatpak", ".tar.gz")
        for (osRelease in listOf("ID=ubuntu", "ID=fedora", "ID=arch", null)) {
            val order = linuxFormatPreference(osRelease)
            assertTrue(order.containsAll(published), "$osRelease: $order")
        }
    }
}
