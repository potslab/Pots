package com.pusios.pots.update

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * The 3.22.12 publish shape: one manifest carrying Android, Windows and
 * Linux assets. This is the contract `pots_publish_sync.py` writes and the
 * 3.22.12 app reads — every platform must select its own asset, and Linux
 * must follow the host distro's preference order.
 */
class Manifest312AssetSelectionTest {

    private val release = parseManifest(MANIFEST_3_22_12)!!

    @Test
    fun parsesVersionAndCode() {
        assertEquals("3.22.12", release.versionName)
        assertEquals(256L, release.versionCode)
        assertEquals(256L, release.publishedVersionCode)
        assertEquals("https://pots.guru/apps/notes/3.22.12.md", release.pageUrl)
    }

    @Test
    fun androidSelectsTheApkWithSignature() {
        val asset = selectAsset(release, UpdateOs.Android, UpdateArch.Arm64)
        assertNotNull(asset)
        assertEquals("Pots-3.22.12-android.apk", asset.name)
        assertEquals("74a50246d414fca6bb323af8814419c3a8e239ea778be6d0e50f132a8b969c4d", asset.signatureSha256)
    }

    @Test
    fun windowsSelectsTheMsi() {
        val asset = selectAsset(release, UpdateOs.Windows, UpdateArch.X64)
        assertNotNull(asset)
        assertEquals("Pots-3.22.12-windows.msi", asset.name)
        assertEquals(UpdateArch.X64, asset.arch)
    }

    @Test
    fun linuxSelectsByDistroPreference() {
        assertEquals(
            "Pots-3.22.12-linux.deb",
            selectAsset(release, UpdateOs.Linux, UpdateArch.X64, linuxFormatPreference("ID=ubuntu\nID_LIKE=debian"))?.name,
        )
        assertEquals(
            "Pots-3.22.12-linux.rpm",
            selectAsset(release, UpdateOs.Linux, UpdateArch.X64, linuxFormatPreference("ID=fedora"))?.name,
        )
        assertEquals(
            "Pots-3.22.12-linux.AppImage",
            selectAsset(release, UpdateOs.Linux, UpdateArch.X64, linuxFormatPreference("ID=arch"))?.name,
        )
        // No distro knowledge: the neutral order starts with the AppImage.
        assertEquals(
            "Pots-3.22.12-linux.AppImage",
            selectAsset(release, UpdateOs.Linux, UpdateArch.X64)?.name,
        )
    }

    @Test
    fun linuxFallsBackThroughThePreferenceOrder() {
        val ubuntu = linuxFormatPreference("ID=ubuntu")
        val withoutDeb = release.copy(assets = release.assets.filterNot { it.name.endsWith(".deb") })
        assertEquals(
            "Pots-3.22.12-linux.AppImage",
            selectAsset(withoutDeb, UpdateOs.Linux, UpdateArch.X64, ubuntu)?.name,
        )
        val debAndRpmOnly = release.copy(
            assets = release.assets.filter { it.name.endsWith(".deb") || it.name.endsWith(".rpm") },
        )
        assertEquals(
            "Pots-3.22.12-linux.deb",
            selectAsset(debAndRpmOnly, UpdateOs.Linux, UpdateArch.X64, ubuntu)?.name,
        )
    }

    @Test
    fun macOsGetsNothingFromTheNewChannel() {
        assertNull(selectAsset(release, UpdateOs.MacOS, UpdateArch.Arm64))
    }
}

private val MANIFEST_3_22_12 = """
{
  "schema": 1,
  "channel": "pots-guru",
  "generatedAt": "2026-12-14T10:00:00Z",
  "latest": {
    "versionName": "3.22.12",
    "versionCode": 256,
    "releasedAt": "2026-12-14T10:00:00Z",
    "notes": "v3.22.12",
    "notesUrl": "https://pots.guru/apps/notes/3.22.12.md",
    "assets": [
      {"os":"android","arch":"arm64","format":"apk","name":"Pots-3.22.12-android.apk",
       "url":"https://pots.guru/apps/downloads/Pots-3.22.12-android.apk","sizeBytes":216736730,
       "sha256":"${"a".repeat(64)}","signatureSha256":"74a50246d414fca6bb323af8814419c3a8e239ea778be6d0e50f132a8b969c4d"},
      {"os":"windows","arch":"x64","format":"msi","name":"Pots-3.22.12-windows.msi",
       "url":"https://pots.guru/apps/downloads/Pots-3.22.12-windows.msi","sizeBytes":280000000,
       "sha256":"${"b".repeat(64)}"},
      {"os":"linux","arch":"x64","format":"deb","name":"Pots-3.22.12-linux.deb",
       "url":"https://pots.guru/apps/downloads/Pots-3.22.12-linux.deb","sizeBytes":300000000,
       "sha256":"${"c".repeat(64)}"},
      {"os":"linux","arch":"x64","format":"rpm","name":"Pots-3.22.12-linux.rpm",
       "url":"https://pots.guru/apps/downloads/Pots-3.22.12-linux.rpm","sizeBytes":300000001,
       "sha256":"${"d".repeat(64)}"},
      {"os":"linux","arch":"x64","format":"AppImage","name":"Pots-3.22.12-linux.AppImage",
       "url":"https://pots.guru/apps/downloads/Pots-3.22.12-linux.AppImage","sizeBytes":320000000,
       "sha256":"${"e".repeat(64)}"},
      {"os":"linux","arch":"x64","format":"tar.gz","name":"Pots-3.22.12-linux-x86_64.tar.gz",
       "url":"https://pots.guru/apps/downloads/Pots-3.22.12-linux-x86_64.tar.gz","sizeBytes":310000000,
       "sha256":"${"f".repeat(64)}"},
      {"os":"linux","arch":"x64","format":"flatpak","name":"Pots-3.22.12-linux.flatpak",
       "url":"https://pots.guru/apps/downloads/Pots-3.22.12-linux.flatpak","sizeBytes":330000000,
       "sha256":"${"1".repeat(64)}"}
    ]
  },
  "history": []
}
""".trimIndent()
