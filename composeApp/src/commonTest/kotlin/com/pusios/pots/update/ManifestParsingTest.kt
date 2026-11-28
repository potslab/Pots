package com.pusios.pots.update

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The manifest is the contract with `pots_publish.py`: `latest` carries the version, the build
 * number the APK was built with, and one entry per published file. The fixture below is
 * schema-identical to what `pots_publish.py` writes for a 3.21.5 publish — the APK and both
 * Linux containers — with synthetic sizes, dates and checksums.
 */
class ManifestParsingTest {

    private val release = parseManifest(MANIFEST_JSON)!!

    @Test
    fun readsTheVersionAndThePublishedBuildNumber() {
        assertEquals("3.21.5", release.versionName)
        assertEquals(234L, release.versionCode)
        assertEquals(234L, release.publishedVersionCode)
    }

    @Test
    fun readsTheNotesAndThePageTheyLiveOn() {
        assertEquals("Канал обновлений переехал на pots.guru/apps", release.notes)
        assertEquals("https://pots.guru/apps/notes/3.21.5.md", release.pageUrl)
    }

    @Test
    fun keepsEveryAssetWithItsSizeAndChecksum() {
        assertEquals(
            listOf("Pots-3.21.5-android.apk", "Pots-3.21.5-linux-arm64.deb", "Pots-3.21.5-linux-arm64.tar.gz"),
            release.assets.map { it.name },
        )
        val apk = release.assets.first()
        assertEquals(246_704_254L, apk.sizeBytes)
        assertEquals("https://pots.guru/apps/downloads/Pots-3.21.5-android.apk", apk.downloadUrl)
        assertEquals(64, apk.sha256?.length)
        assertEquals(64, apk.signatureSha256?.length)
        // Only the APK is signed; the Linux containers carry no certificate.
        assertNull(release.assets[1].signatureSha256)
    }

    @Test
    fun theDeclaredOsAndArchitectureAreRead() {
        val apk = release.assets.first()
        assertEquals(UpdateOs.Android, apk.os)
        assertEquals(UpdateArch.Arm64, apk.arch)
        assertEquals(UpdateOs.Linux, release.assets[1].os)
        assertEquals(UpdateArch.Arm64, release.assets[1].arch)
    }

    @Test
    fun theManifestArchitectureOverridesWhatTheNameSuggests() {
        val asset = parseManifest(
            manifestWithAsset(
                """
                {"os":"linux","arch":"arm64","format":"deb","name":"Pots-9.0.0-linux-x86_64.deb",
                 "url":"https://pots.guru/apps/downloads/Pots-9.0.0-linux-x86_64.deb",
                 "sizeBytes":1,"sha256":"${"a".repeat(64)}"}
                """.trimIndent(),
            ),
        )!!.assets.single()

        // The name says x86_64, the manifest says arm64 — the manifest is the channel's word.
        assertEquals(UpdateArch.Arm64, asset.arch)
        assertEquals(UpdateOs.Linux, asset.os)
    }

    @Test
    fun anAssetWithoutAnArchitectureTokenStillGetsOne() {
        val asset = parseManifest(
            manifestWithAsset(
                """
                {"os":"linux","arch":"arm64","format":"deb","name":"Pots-9.0.0-linux.deb",
                 "url":"https://pots.guru/apps/downloads/Pots-9.0.0-linux.deb",
                 "sizeBytes":1,"sha256":"${"a".repeat(64)}"}
                """.trimIndent(),
            ),
        )!!.assets.single()

        assertEquals(UpdateArch.Arm64, asset.arch)
    }

    @Test
    fun theBuildNumberFallsBackToTheVersionNameOnlyWhenTheManifestOmitsIt() {
        val release = parseManifest(
            manifestWithAsset(
                """
                {"os":"android","arch":"arm64","format":"apk","name":"Pots-9.0.0-android.apk",
                 "url":"https://pots.guru/apps/downloads/Pots-9.0.0-android.apk",
                 "sizeBytes":1,"sha256":"${"a".repeat(64)}"}
                """.trimIndent(),
                versionCode = 0,
            ),
        )!!

        assertEquals(9_000_000L, release.versionCode)
        assertNull(release.publishedVersionCode)
    }

    @Test
    fun aVPrefixedVersionNameIsTrimmed() {
        val release = parseManifest(MANIFEST_JSON.replace("\"3.21.5\"", "\"v3.21.5\""))

        assertEquals("3.21.5", release?.versionName)
    }

    @Test
    fun anAssetWithoutAChecksumIsNotOffered() {
        val manifest = manifestWithAsset(
            """
            {"os":"android","arch":"arm64","format":"apk","name":"Pots-9.0.0-android.apk",
             "url":"https://pots.guru/apps/downloads/Pots-9.0.0-android.apk","sizeBytes":1}
            """.trimIndent(),
        )

        assertNull(parseManifest(manifest), "a file the channel cannot vouch for must not be offered")
    }

    @Test
    fun aTruncatedChecksumIsNotAChecksum() {
        val manifest = manifestWithAsset(
            """
            {"os":"android","arch":"arm64","format":"apk","name":"Pots-9.0.0-android.apk",
             "url":"https://pots.guru/apps/downloads/Pots-9.0.0-android.apk","sizeBytes":1,
             "sha256":"${"a".repeat(63)}"}
            """.trimIndent(),
        )

        assertNull(parseManifest(manifest))
    }

    @Test
    fun rejectsABodyWithoutALatestRelease() {
        assertNull(parseManifest("""{"schema":1,"channel":"pots-guru","history":[]}"""))
        assertNull(parseManifest("""{"latest":{}}"""))
    }

    @Test
    fun rejectsABodyThatIsNotJson() {
        assertNull(parseManifest("<html>404 Not Found</html>"))
        assertNull(parseManifest(""))
    }

    @Test
    fun thePageFallsBackToTheChannelRootWhenTheNotesUrlIsMissing() {
        val release = parseManifest(
            manifestWithAsset(
                """
                {"os":"android","arch":"arm64","format":"apk","name":"Pots-9.0.0-android.apk",
                 "url":"https://pots.guru/apps/downloads/Pots-9.0.0-android.apk",
                 "sizeBytes":1,"sha256":"${"a".repeat(64)}"}
                """.trimIndent(),
            ),
        )!!

        assertEquals(POTS_RELEASES_PAGE, release.pageUrl)
        assertTrue(POTS_RELEASES_PAGE.startsWith("https://pots.guru/apps/"))
    }
}

/** One manifest with a single asset, for the cases the full fixture does not cover. */
private fun manifestWithAsset(asset: String, versionCode: Int = 234, versionName: String = "9.0.0"): String = """
    {"schema":1,"channel":"pots-guru","generatedAt":"2026-11-28T09:15:00Z",
     "latest":{"versionName":"$versionName","versionCode":$versionCode,
               "releasedAt":"2026-11-28T09:15:00Z","notes":"","notesUrl":"","assets":[$asset]},
     "history":[]}
""".trimIndent()

/**
 * A real 3.21.5 publish as `pots_publish.py` writes it (checksums are the SHA-256 of the file
 * names, so every value is a genuine 64-digit digest), keeping the schema, the `history` tail and
 * the `format` field the app deliberately ignores.
 */
internal val MANIFEST_JSON = """
{
  "schema": 1,
  "channel": "pots-guru",
  "generatedAt": "2026-11-28T09:15:00Z",
  "latest": {
    "versionName": "3.21.5",
    "versionCode": 234,
    "releasedAt": "2026-11-28T09:15:00Z",
    "notes": "Канал обновлений переехал на pots.guru/apps",
    "notesUrl": "https://pots.guru/apps/notes/3.21.5.md",
    "assets": [
      {
        "os": "android",
        "arch": "arm64",
        "format": "apk",
        "name": "Pots-3.21.5-android.apk",
        "url": "https://pots.guru/apps/downloads/Pots-3.21.5-android.apk",
        "sizeBytes": 246704254,
        "sha256": "969e47521e5078e0335dd62269694a6ea5321457b49f104ec2c91b828c509eac",
        "signatureSha256": "b1946ac92492d2347c6235b4d2611184b1946ac92492d2347c6235b4d2611184"
      },
      {
        "os": "linux",
        "arch": "arm64",
        "format": "deb",
        "name": "Pots-3.21.5-linux-arm64.deb",
        "url": "https://pots.guru/apps/downloads/Pots-3.21.5-linux-arm64.deb",
        "sizeBytes": 310000000,
        "sha256": "adf7a44f983c9016160e3d6ebafe7edb17df01152e50baf630b8f0462fc31cf8"
      },
      {
        "os": "linux",
        "arch": "arm64",
        "format": "tar.gz",
        "name": "Pots-3.21.5-linux-arm64.tar.gz",
        "url": "https://pots.guru/apps/downloads/Pots-3.21.5-linux-arm64.tar.gz",
        "sizeBytes": 320000000,
        "sha256": "37f7c763ffd4cc9de4232973a2e0a4e0b3df337928f4b1cee864e7fabe7dcd55"
      }
    ]
  },
  "history": [
    {
      "versionName": "3.21.5",
      "versionCode": 234,
      "releasedAt": "2026-11-28T09:15:00Z",
      "notes": "Канал обновлений переехал на pots.guru/apps",
      "notesUrl": "https://pots.guru/apps/notes/3.21.5.md",
      "assets": []
    }
  ]
}
"""
