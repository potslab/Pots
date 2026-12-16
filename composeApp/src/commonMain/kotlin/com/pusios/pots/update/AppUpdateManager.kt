package com.pusios.pots.update

import com.pusios.pots.Version
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private const val USER_AGENT = "Pots/${Version.appVersion}"
private const val DOWNLOAD_CHUNK_BYTES = 64 * 1024
private const val GITHUB_ACCEPT = "application/vnd.github+json"

/** Headroom kept free on top of the download itself, so a full disk cannot eat the database. */
internal const val UPDATE_DISK_SPACE_BUFFER_BYTES = 64L * 1024 * 1024

/** One attempt against one update channel: either a parsed release or why it failed. */
private sealed interface ChannelResult {
    data class Published(val release: AppRelease) : ChannelResult
    data class Unavailable(val error: UpdateError) : ChannelResult
}

/**
 * Checks the Pots update channel for a newer build and downloads it on explicit user action.
 *
 * The manifest at [POTS_MANIFEST_URL] is the channel. GitHub's releases endpoint is read only
 * after the manifest request failed: GitHub Releases stopped at v3.21.4, so the fallback is a
 * stale mirror and never the preferred source. Nothing here runs on its own: the settings screen
 * calls [check] when the user presses the button, and [download] only after the check found a
 * newer release.
 */
class AppUpdateManager(
    private val client: HttpClient,
    private val currentVersionName: String,
    private val os: UpdateOs,
    private val arch: UpdateArch,
    private val currentVersionCode: Long? = installedVersionCode(),
    private val installedSignature: () -> String? = ::installedSignatureSha256,
    private val sinkFactory: (String) -> UpdateFileSink? = ::openUpdateFileSink,
    private val formatPreference: List<String> = os.formats,
) {
    /** Compares the published release with the running build; never throws on network trouble. */
    suspend fun check(): UpdateCheck {
        val release = when (val manifest = fetch(POTS_MANIFEST_URL, ::parseManifest)) {
            is ChannelResult.Published -> manifest.release

            is ChannelResult.Unavailable -> when (val github = fetch(POTS_RELEASES_URL, ::parseRelease, GITHUB_ACCEPT)) {
                is ChannelResult.Published -> github.release

                // Both channels are down; the manifest's error is the one worth showing.
                is ChannelResult.Unavailable -> return UpdateCheck.Failed(manifest.error)
            }
        }
        return decide(release)
    }

    /** Turns a parsed release into the answer the settings screen renders. */
    private fun decide(release: AppRelease): UpdateCheck {
        val comparison = compareVersions(release, currentVersionName, currentVersionCode)
            ?: return UpdateCheck.Failed(UpdateError.InvalidResponse)
        if (comparison <= 0) return UpdateCheck.UpToDate(release.versionName)

        val asset = selectAsset(release, os, arch, formatPreference) ?: return UpdateCheck.Failed(UpdateError.NoAssetForPlatform)
        return UpdateCheck.Available(release, asset)
    }

    /** Reads one channel; every failure is mapped to an [UpdateError] instead of throwing. */
    private suspend fun fetch(
        url: String,
        parse: (String) -> AppRelease?,
        accept: String? = null,
    ): ChannelResult {
        val response = try {
            client.get(url) {
                header(HttpHeaders.UserAgent, USER_AGENT)
                if (accept != null) header(HttpHeaders.Accept, accept)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return ChannelResult.Unavailable(UpdateError.NetworkError)
        }
        if (!response.status.isSuccess()) return ChannelResult.Unavailable(statusError(response.status.value))

        val body = try {
            response.bodyAsText()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return ChannelResult.Unavailable(UpdateError.NetworkError)
        }

        val release = parse(body) ?: return ChannelResult.Unavailable(UpdateError.InvalidResponse)
        return ChannelResult.Published(release)
    }

    /**
     * Streams [asset] into `updates/<name>` and validates what landed there: size, container
     * header, the channel's SHA-256, and — for an APK the channel signs — the certificate of the
     * installed package.
     *
     * Cancelling the calling coroutine aborts the transfer and deletes the partial file, which
     * is what the «Отмена» button does.
     */
    suspend fun download(asset: ReleaseAsset, onEvent: (UpdateEvent) -> Unit = {}): UpdateDownload {
        val sink = sinkFactory(asset.name) ?: return UpdateDownload.Failed(UpdateError.UnsupportedPlatform)
        var completed = false
        try {
            val freeSpace = sink.freeSpaceBytes()
            if (freeSpace in 0 until asset.sizeBytes + UPDATE_DISK_SPACE_BUFFER_BYTES) {
                return UpdateDownload.Failed(UpdateError.NotEnoughSpace)
            }

            var received = 0L
            var head = ByteArray(0)
            var failure: UpdateError? = null
            var lastPercent = -1
            val startedAt = TimeSource.Monotonic.markNow()
            val hasher = Sha256()

            client.prepareGet(asset.downloadUrl) { header(HttpHeaders.UserAgent, USER_AGENT) }.execute { response ->
                if (!response.status.isSuccess()) {
                    failure = statusError(response.status.value)
                    return@execute
                }
                val declared = response.headers[HttpHeaders.ContentLength]?.toLongOrNull() ?: 0L
                val total = asset.sizeBytes.takeIf { it > 0L } ?: declared
                val channel = response.bodyAsChannel()
                val buffer = ByteArray(DOWNLOAD_CHUNK_BYTES)

                while (!channel.isClosedForRead) {
                    currentCoroutineContext().ensureActive()
                    val read = channel.readAvailable(buffer, 0, buffer.size)
                    if (read <= 0) break
                    if (received == 0L) head = buffer.copyOf(minOf(read, 8))
                    if (!sink.write(buffer, read)) {
                        failure = UpdateError.NotEnoughSpace
                        break
                    }
                    hasher.update(buffer, 0, read)
                    received += read
                    val percent = if (total > 0L) (received * 100 / total).toInt() else -1
                    if (percent != lastPercent) {
                        lastPercent = percent
                        onEvent(UpdateEvent.Progress(progressOf(received, total, startedAt)))
                    }
                }
            }

            failure?.let { return UpdateDownload.Failed(it) }
            if (!sink.close()) return UpdateDownload.Failed(UpdateError.NotEnoughSpace)
            if (received == 0L || (asset.sizeBytes > 0L && received != asset.sizeBytes)) {
                return UpdateDownload.Failed(UpdateError.IncompleteDownload)
            }
            if (requiresUnpacking(asset.name)) onEvent(UpdateEvent.Unpacking)
            if (!archiveHeaderMatches(asset.name, head)) return UpdateDownload.Failed(UpdateError.CorruptArchive)

            // The channel's checksum is the only proof that what landed is what was published.
            val expectedSha256 = asset.sha256
            if (expectedSha256 != null && !hasher.hexDigest().equals(expectedSha256, ignoreCase = true)) {
                return UpdateDownload.Failed(UpdateError.ChecksumMismatch)
            }
            // An APK signed by another key cannot be installed over this app, and an unknown
            // local signature is no better: refuse rather than hand it over.
            val expectedSigner = asset.signatureSha256
            if (expectedSigner != null && asset.name.endsWith(".apk", ignoreCase = true) &&
                !expectedSigner.equals(installedSignature(), ignoreCase = true)
            ) {
                return UpdateDownload.Failed(UpdateError.SignatureMismatch)
            }

            completed = true
            return UpdateDownload.Ready(asset.name)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return UpdateDownload.Failed(UpdateError.NetworkError)
        } finally {
            sink.close()
            if (!completed) sink.delete()
        }
    }

    private fun progressOf(received: Long, total: Long, startedAt: TimeMark): DownloadProgress {
        val elapsedMs = startedAt.elapsedNow().inWholeMilliseconds.coerceAtLeast(1L)
        return DownloadProgress(
            bytesReceived = received,
            totalBytes = total,
            bytesPerSecond = received * 1000 / elapsedMs,
        )
    }

    private fun statusError(status: Int): UpdateError = when (status) {
        403, 429 -> UpdateError.RateLimited
        404 -> UpdateError.NotFound
        else -> UpdateError.ServerError
    }
}
