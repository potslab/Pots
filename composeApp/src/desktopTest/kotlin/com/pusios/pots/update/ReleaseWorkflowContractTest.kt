package com.pusios.pots.update

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The release workflow is a contract: it builds only Android/Linux/Windows.
 * iOS/macOS jobs must never come back — every asset the pots.guru publisher
 * and the in-app updater see is produced here.
 */
class ReleaseWorkflowContractTest {

    private val workflow: String by lazy {
        val candidates = listOf(
            File(".github/workflows/release.yml"),
            File("../../../.github/workflows/release.yml"),
            File("../.github/workflows/release.yml"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("release.yml not found from ${File(".").absolutePath}")
        file.readText()
    }

    @Test
    fun noMacOSOrIOSRunnerIsUsed() {
        assertFalse(workflow.contains("macos-"), "release.yml must not use a macOS runner")
        assertFalse(workflow.contains("packageReleaseDmg"), "release.yml must not build a DMG")
        assertFalse(workflow.contains("-macos."), "release.yml must not publish a macOS asset")
        assertFalse(workflow.contains("dmg-package"), "release.yml must not download a DMG artifact")
    }

    @Test
    fun releaseJobNeedsOnlySupportedPlatformJobs() {
        // The release job must depend on apk/msi/linux jobs only.
        // flatpak->linux-tar is the first needs line; the release job's line carries apk.
        val needsLine = workflow.lines().firstOrNull { it.trim().startsWith("needs:") && it.contains("apk") }.orEmpty()
        assertTrue(needsLine.contains("apk"), needsLine)
        assertTrue(needsLine.contains("msi"), needsLine)
        assertFalse(needsLine.contains("dmg"), needsLine)
    }

    @Test
    fun supportedPlatformsAreBuilt() {
        assertTrue(workflow.contains("assembleFossRelease"), "Android APK job missing")
        assertTrue(workflow.contains("packageReleaseMsi"), "Windows MSI job missing")
        assertTrue(workflow.contains("packageReleaseDeb"), "Linux DEB job missing")
        assertTrue(workflow.contains("packageReleaseRpm"), "Linux RPM job missing")
    }
}
