package com.pusios.pots.update

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * Channel order is the point of this card: `pots.guru/apps/manifest.json` is asked first and
 * GitHub only after the manifest failed. Every branch is driven by a mocked status code, so no
 * test here touches the network.
 */
class UpdateChannelTest {

    private val requests = mutableListOf<String>()

    private fun manager(
        currentVersion: String = "3.21.4",
        currentCode: Long? = null,
        os: UpdateOs = UpdateOs.Android,
        arch: UpdateArch = UpdateArch.Arm64,
        manifest: (() -> String)? = { MANIFEST_JSON },
        manifestStatus: HttpStatusCode = HttpStatusCode.OK,
        github: (() -> String)? = { NEWER_RELEASE_JSON },
    ): AppUpdateManager = AppUpdateManager(
        client = HttpClient(
            MockEngine { request ->
                val url = request.url.toString()
                requests += url
                when (url) {
                    POTS_MANIFEST_URL -> {
                        val body = manifest ?: return@MockEngine respondError(manifestStatus)
                        respond(body(), manifestStatus, headersOf(HttpHeaders.ContentType, "application/json"))
                    }

                    POTS_RELEASES_URL -> {
                        val body = github ?: return@MockEngine respondError(HttpStatusCode.NotFound)
                        respond(body(), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                    }

                    else -> respondError(HttpStatusCode.NotFound)
                }
            },
        ),
        currentVersionName = currentVersion,
        os = os,
        arch = arch,
        currentVersionCode = currentCode,
    )

    @Test
    fun theManifestIsTheChannelAndGithubIsNeverAsked() = runTest {
        val check = manager().check()

        val available = assertIs<UpdateCheck.Available>(check)
        assertEquals("3.21.5", available.release.versionName)
        assertEquals("Pots-3.21.5-android.apk", available.asset.name)
        assertEquals("https://pots.guru/apps/downloads/Pots-3.21.5-android.apk", available.asset.downloadUrl)
        assertEquals(listOf(POTS_MANIFEST_URL), requests)
    }

    @Test
    fun aMissingManifestFallsBackToGithub() = runTest {
        val check = manager(currentVersion = "3.13.1", manifest = null, manifestStatus = HttpStatusCode.NotFound).check()

        val available = assertIs<UpdateCheck.Available>(check)
        assertEquals("3.14.0", available.release.versionName)
        assertEquals("Pots-3.14.0-android.apk", available.asset.name)
        assertEquals(listOf(POTS_MANIFEST_URL, POTS_RELEASES_URL), requests)
    }

    @Test
    fun aTimedOutManifestFallsBackToGithub() = runTest {
        val check = manager(currentVersion = "3.13.1", manifest = { throw RuntimeException("timeout") }).check()

        assertIs<UpdateCheck.Available>(check)
        assertEquals(listOf(POTS_MANIFEST_URL, POTS_RELEASES_URL), requests)
    }

    @Test
    fun anUnreadableManifestFallsBackToGithub() = runTest {
        val check = manager(currentVersion = "3.13.1", manifest = { "<html>proxy error</html>" }).check()

        assertIs<UpdateCheck.Available>(check)
        assertEquals(listOf(POTS_MANIFEST_URL, POTS_RELEASES_URL), requests)
    }

    @Test
    fun aBrokenManifestServerFallsBackToGithub() = runTest {
        val check = manager(
            currentVersion = "3.13.1",
            manifest = null,
            manifestStatus = HttpStatusCode.InternalServerError,
        ).check()

        assertIs<UpdateCheck.Available>(check)
    }

    @Test
    fun bothChannelsDownReportTheManifestError() = runTest {
        val check = manager(manifest = null, manifestStatus = HttpStatusCode.NotFound, github = null).check()

        assertEquals(UpdateCheck.Failed(UpdateError.NotFound), check)
        assertEquals(listOf(POTS_MANIFEST_URL, POTS_RELEASES_URL), requests)
    }

    @Test
    fun theManifestIsComparedWithTheRunningVersionName() = runTest {
        assertEquals(UpdateCheck.UpToDate("3.21.5"), manager(currentVersion = "3.21.5").check())
    }

    @Test
    fun anOlderManifestIsNotOffered() = runTest {
        assertEquals(UpdateCheck.UpToDate("3.21.5"), manager(currentVersion = "3.21.6").check())
    }

    @Test
    fun aRebuildWithTheSameVersionNameIsAnUpdate() = runTest {
        // 3.21.5 (234) is published while the installed build is 3.21.5 (233): the name cannot
        // tell them apart, the manifest's own build number can.
        val check = manager(currentVersion = "3.21.5", currentCode = 233).check()

        assertIs<UpdateCheck.Available>(check)
    }

    @Test
    fun theSameBuildNumberIsUpToDate() = runTest {
        assertEquals(UpdateCheck.UpToDate("3.21.5"), manager(currentVersion = "3.21.5", currentCode = 234).check())
    }

    @Test
    fun aGithubTagIsNeverComparedWithTheInstalledBuildNumber() = runTest {
        // The tag only yields a name-derived code (3021005), which is a different scale than the
        // APK's 234 — comparing them would call every release newer than the app.
        val check = manager(
            currentVersion = "3.21.5",
            currentCode = 234,
            manifest = null,
            manifestStatus = HttpStatusCode.NotFound,
            github = { GITHUB_3215_JSON },
        ).check()

        assertEquals(UpdateCheck.UpToDate("3.21.5"), check)
    }

    @Test
    fun theLinuxBuildFromTheManifestIsTheDeb() = runTest {
        val check = manager(currentVersion = "3.21.4", os = UpdateOs.Linux, arch = UpdateArch.Arm64).check()

        val available = assertIs<UpdateCheck.Available>(check)
        assertEquals("Pots-3.21.5-linux-arm64.deb", available.asset.name)
    }

    @Test
    fun aPlatformTheManifestDoesNotBuildForSaysSo() = runTest {
        val check = manager(currentVersion = "3.21.4", os = UpdateOs.Windows, arch = UpdateArch.X64).check()

        assertEquals(UpdateCheck.Failed(UpdateError.NoAssetForPlatform), check)
    }

    @Test
    fun anUnparseableLocalVersionRefusesToCompare() = runTest {
        assertEquals(UpdateCheck.Failed(UpdateError.InvalidResponse), manager(currentVersion = "nightly").check())
    }
}

/** The same release as published by the old GitHub job, for the fallback branch. */
private val GITHUB_3215_JSON = """
{"tag_name":"v3.21.5","html_url":"https://github.com/pusi-os/pots/releases/tag/v3.21.5","body":"",
 "assets":[{"name":"Pots-3.21.5-android.apk","size":10,
            "browser_download_url":"https://github.com/pusi-os/pots/releases/download/v3.21.5/Pots-3.21.5-android.apk"}]}
"""
