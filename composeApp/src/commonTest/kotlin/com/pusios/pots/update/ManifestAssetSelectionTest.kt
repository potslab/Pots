package com.pusios.pots.update

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Asset choice on the manifest channel: `os`/`arch` come from the manifest, formats from the name. */
class ManifestAssetSelectionTest {

    private val release = parseManifest(MANIFEST_JSON)!!

    @Test
    fun androidTakesTheApk() {
        assertEquals(
            "Pots-3.21.5-android.apk",
            selectAsset(release, UpdateOs.Android, UpdateArch.Arm64)?.name,
        )
    }

    @Test
    fun linuxPrefersTheDebOverTheTarball() {
        assertEquals(
            "Pots-3.21.5-linux-arm64.deb",
            selectAsset(release, UpdateOs.Linux, UpdateArch.Arm64)?.name,
        )
    }

    @Test
    fun linuxFallsBackToTheTarballWhenNoDebIsPublished() {
        val tarballOnly = AppRelease(
            versionName = "9.0.0",
            versionCode = 9_000_000L,
            notes = "",
            pageUrl = "",
            assets = listOf(
                ReleaseAsset(
                    name = "Pots-9.0.0-linux-arm64.tar.gz",
                    sizeBytes = 1,
                    downloadUrl = "https://example/tar",
                    sha256 = "a".repeat(64),
                    declaredOs = UpdateOs.Linux,
                    declaredArch = UpdateArch.Arm64,
                ),
            ),
        )

        assertEquals("Pots-9.0.0-linux-arm64.tar.gz", selectAsset(tarballOnly, UpdateOs.Linux, UpdateArch.Arm64)?.name)
    }

    @Test
    fun anAssetOfAnotherArchitectureIsNeverChosen() {
        val twoArches = AppRelease(
            versionName = "9.0.0",
            versionCode = 9_000_000L,
            notes = "",
            pageUrl = "",
            assets = listOf(
                ReleaseAsset(
                    name = "Pots-9.0.0-linux-x64.deb",
                    sizeBytes = 1,
                    downloadUrl = "https://example/x64",
                    sha256 = "a".repeat(64),
                    declaredOs = UpdateOs.Linux,
                    declaredArch = UpdateArch.X64,
                ),
                ReleaseAsset(
                    name = "Pots-9.0.0-linux-arm64.deb",
                    sizeBytes = 1,
                    downloadUrl = "https://example/arm64",
                    sha256 = "a".repeat(64),
                    declaredOs = UpdateOs.Linux,
                    declaredArch = UpdateArch.Arm64,
                ),
            ),
        )

        assertEquals("Pots-9.0.0-linux-arm64.deb", selectAsset(twoArches, UpdateOs.Linux, UpdateArch.Arm64)?.name)
        assertEquals("Pots-9.0.0-linux-x64.deb", selectAsset(twoArches, UpdateOs.Linux, UpdateArch.X64)?.name)
    }

    @Test
    fun theManifestChannelOffersNothingToAnotherOs() {
        // The publish carries an APK and Linux containers only: Windows and macOS get nothing.
        assertNull(selectAsset(release, UpdateOs.Windows, UpdateArch.X64))
        assertNull(selectAsset(release, UpdateOs.MacOS, UpdateArch.Arm64))
    }
}
