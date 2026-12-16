package com.pusios.pots.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The Pots update channel: the manifest the release job rewrites on every publish
 * (`pots_publish.py`), next to the builds it describes.
 */
const val POTS_MANIFEST_URL = "https://pots.guru/apps/manifest.json"

/**
 * The old GitHub Releases endpoint. It stopped at v3.21.4 — new builds are published to the
 * manifest above — so this is only a fallback for when that manifest cannot be read, never the
 * primary source.
 */
const val POTS_RELEASES_URL = "https://api.github.com/repos/pusi-os/pots/releases/latest"

/** Public page a user can fall back to when the in-app update cannot run. */
const val POTS_RELEASES_PAGE = "https://pots.guru/apps/"

/** One downloadable file attached to a release. */
data class ReleaseAsset(
    val name: String,
    val sizeBytes: Long,
    val downloadUrl: String,
    /** Lowercase hex SHA-256 of the file, when the channel publishes one (the manifest does). */
    val sha256: String? = null,
    /** Lowercase hex SHA-256 of the APK signing certificate, when the channel publishes one. */
    val signatureSha256: String? = null,
    /** The OS the channel declares for this asset; null means "read it from the name". */
    val declaredOs: UpdateOs? = null,
    /** The CPU family the channel declares for this asset; null means "read it from the name". */
    val declaredArch: UpdateArch? = null,
) {
    /**
     * The OS this asset belongs to: what the channel declared, or — for a channel that only
     * publishes file names (GitHub) — the `<name>-<os>.<ext>` convention of the release job,
     * and `<name>-<os>-<arch>.<ext>` for the tarball, which carries an architecture token
     * before the extension.
     */
    val os: UpdateOs?
        get() = declaredOs ?: UpdateOs.entries.firstOrNull {
            name.contains("-${it.assetToken}.") || name.contains("-${it.assetToken}-")
        }

    /**
     * The CPU family the asset is built for, or null when nothing says — the
     * `.deb`/`.rpm`/`.AppImage`/`.flatpak` builds are named without an architecture token,
     * the tarball is the only one that carries it.
     */
    val arch: UpdateArch?
        get() = declaredArch ?: when {
            name.contains("aarch64") || name.contains("arm64") -> UpdateArch.Arm64
            name.contains("x86_64") || name.contains("amd64") || name.contains("x64") -> UpdateArch.X64
            else -> null
        }
}

/** A parsed release from the update channel. */
data class AppRelease(
    val versionName: String,
    /** The build number to compare: the channel's own when it publishes one, else [versionCodeOf]. */
    val versionCode: Long,
    val notes: String,
    val pageUrl: String,
    val assets: List<ReleaseAsset>,
    /**
     * The channel's own build number, or null when it publishes none (a GitHub tag carries
     * only a name). Only a published number may be compared with the installed package's
     * `versionCode`: a name-derived stand-in lives on another scale (`3.21.5` → 3021005 against
     * the APK's 234), so mixing the two would call every release older than the app.
     */
    val publishedVersionCode: Long? = null,
)

enum class UpdateOs(val assetToken: String, val formats: List<String>) {
    Android("android", listOf(".apk")),
    Windows("windows", listOf(".msi")),
    MacOS("macos", listOf(".dmg")),

    // Distro-neutral fallback order used when the distro family is unknown: the portable
    // AppImage opens on any Linux, the distro's own package takes precedence via
    // linuxFormatPreference() / hostFormatPreference().
    Linux("linux", listOf(".AppImage", ".appimage", ".deb", ".rpm", ".flatpak", ".tar.gz")),
    ;

    /** Position of the asset's format in [preference], or -1 when unsupported. */
    fun formatRank(fileName: String, preference: List<String> = formats): Int = preference.indexOfFirst { fileName.endsWith(it) }
}

/**
 * Linux container order, best first, for a host described by the contents of `/etc/os-release`.
 *
 * A distro's own package comes first so the OS installer handles it (`dpkg`/`apt` on Debian and
 * Ubuntu, `rpm`/`dnf` on Fedora/RHEL/SUSE); the portable AppImage is next, flatpak and the tarball
 * follow. On a distro we do not recognise — Arch, for example, where a `.deb` is useless — the
 * order starts with the distro-neutral AppImage.
 */
fun linuxFormatPreference(osRelease: String?): List<String> {
    val tokens = osRelease.orEmpty().lines()
        .mapNotNull { line ->
            val key = line.substringBefore('=').trim().uppercase()
            if (key != "ID" && key != "ID_LIKE") return@mapNotNull null
            line.substringAfter('=', "").trim().trim('"', '\'').lowercase().split(' ').filter { it.isNotEmpty() }
        }
        .flatten()
        .toSet()
    val debianFamily = setOf("debian", "ubuntu", "linuxmint", "pop", "elementary", "kali", "raspbian", "zorin")
    val rpmFamily = setOf("fedora", "rhel", "centos", "rocky", "almalinux", "opensuse", "suse", "sles", "mageia", "oracle")
    return when {
        tokens.any { it in debianFamily } -> listOf(".deb", ".AppImage", ".appimage", ".flatpak", ".tar.gz", ".rpm")
        tokens.any { it in rpmFamily } -> listOf(".rpm", ".AppImage", ".appimage", ".flatpak", ".tar.gz", ".deb")
        else -> UpdateOs.Linux.formats
    }
}

enum class UpdateArch { X64, Arm64 }

/** The OS an update channel's `os` field names, or null when it names an unknown one. */
fun osFromToken(token: String): UpdateOs? = UpdateOs.entries.firstOrNull { it.assetToken == token.trim().lowercase() }

/** The CPU family an update channel's `arch` field names, or null when it names an unknown one. */
fun archFromToken(token: String): UpdateArch? = when (token.trim().lowercase()) {
    "arm64", "aarch64" -> UpdateArch.Arm64
    "x64", "x86_64", "amd64" -> UpdateArch.X64
    else -> null
}

/** Why an update could not be checked, downloaded or handed over. */
enum class UpdateError {
    /** The request never reached the update server: offline, DNS, timeout. */
    NetworkError,

    /** The server answered 403/429 — a rate limit or a refused request. */
    RateLimited,
    NotFound,
    ServerError,

    /** 200 with a body that carries no usable version or assets. */
    InvalidResponse,

    NotEnoughSpace,

    /** Fewer bytes landed on disk than the release declares. */
    IncompleteDownload,

    /** The container header does not match the file type its name promises. */
    CorruptArchive,

    /** The downloaded bytes do not hash to the SHA-256 the update channel publishes for them. */
    ChecksumMismatch,

    /** The APK is signed with a different certificate than the installed app. */
    SignatureMismatch,

    /** The release has no build for this OS/architecture. */
    NoAssetForPlatform,

    /** iOS installs through the App Store, the web build has no filesystem. */
    UnsupportedPlatform,
}

/** The version a running build compares itself against. */
sealed interface UpdateCheck {
    data class Available(val release: AppRelease, val asset: ReleaseAsset) : UpdateCheck
    data class UpToDate(val versionName: String) : UpdateCheck
    data class Failed(val error: UpdateError) : UpdateCheck
}

/** Bytes that landed, out of how many, and how fast. */
data class DownloadProgress(
    val bytesReceived: Long,
    val totalBytes: Long,
    val bytesPerSecond: Long,
) {
    val fraction: Float
        get() = if (totalBytes <= 0L) 0f else (bytesReceived.toFloat() / totalBytes).coerceIn(0f, 1f)
}

/** What the downloader is doing right now, so the UI can follow along. */
sealed interface UpdateEvent {
    data class Progress(val progress: DownloadProgress) : UpdateEvent

    /** The bytes are on disk; the container header is being validated. Archives only. */
    data object Unpacking : UpdateEvent
}

sealed interface UpdateDownload {
    /** The file is written and verified under `updates/<fileName>` in the app files directory. */
    data class Ready(val fileName: String) : UpdateDownload
    data class Failed(val error: UpdateError) : UpdateDownload
}

/**
 * Numeric stand-in for the Android versionCode, used on both sides of the comparison.
 *
 * A GitHub release publishes only its tag (`v3.13.1`) — the APK's versionCode never leaves
 * the build. Encoding the tag into a number keeps the check honest: `3.9.0` (3_009_000)
 * sorts below `3.13.0` (3_013_000), where a string comparison would call 3.9 the winner.
 * Minor and patch are expected to stay below 1000, which the release numbering does.
 */
fun versionCodeOf(versionName: String): Long? {
    val core = versionName.trim().removePrefix("v").removePrefix("V").substringBefore('-').substringBefore('+')
    val parts = core.split('.')
    if (parts.size > 3) return null
    val numbers = parts.map { it.toLongOrNull() ?: return null }
    val major = numbers.getOrNull(0) ?: return null
    val minor = numbers.getOrNull(1) ?: 0L
    val patch = numbers.getOrNull(2) ?: 0L
    if (major < 0 || minor !in 0..999 || patch !in 0..999) return null
    return major * 1_000_000 + minor * 1_000 + patch
}

private val channelJson = Json { ignoreUnknownKeys = true }

@Serializable
private data class ReleaseDto(
    @SerialName("tag_name") val tagName: String = "",
    @SerialName("html_url") val htmlUrl: String = "",
    val body: String = "",
    val assets: List<AssetDto> = emptyList(),
)

@Serializable
private data class AssetDto(
    val name: String = "",
    @SerialName("browser_download_url") val downloadUrl: String = "",
    val size: Long = 0,
)

/** Parses a `GET /releases/latest` body; null when it carries no usable version or assets. */
fun parseRelease(body: String): AppRelease? {
    val dto = try {
        channelJson.decodeFromString<ReleaseDto>(body)
    } catch (_: Exception) {
        return null
    }
    val versionName = dto.tagName.trim().removePrefix("v")
    val versionCode = versionCodeOf(versionName) ?: return null
    val assets = dto.assets.mapNotNull { asset ->
        asset.name.takeIf { it.isNotBlank() && asset.downloadUrl.isNotBlank() }
            ?.let { ReleaseAsset(name = it, sizeBytes = asset.size, downloadUrl = asset.downloadUrl) }
    }
    if (assets.isEmpty()) return null
    return AppRelease(
        versionName = versionName,
        versionCode = versionCode,
        notes = dto.body.trim(),
        pageUrl = dto.htmlUrl,
        assets = assets,
    )
}

@Serializable
private data class ManifestDto(
    val latest: ManifestReleaseDto? = null,
)

@Serializable
private data class ManifestReleaseDto(
    val versionName: String = "",
    val versionCode: Long = 0,
    val notes: String = "",
    val notesUrl: String = "",
    val assets: List<ManifestAssetDto> = emptyList(),
)

@Serializable
private data class ManifestAssetDto(
    val os: String = "",
    val arch: String = "",
    val name: String = "",
    val url: String = "",
    val sizeBytes: Long = 0,
    val sha256: String = "",
    val signatureSha256: String? = null,
)

/**
 * Parses `https://pots.guru/apps/manifest.json` — schema 1, written by `pots_publish.py` on
 * every publish. Null when the body carries no usable latest release.
 *
 * `versionCode` is the manifest's own build number, exactly as published; [versionCodeOf] is
 * only the fallback for a manifest that omits it. The `format` field is not read: the container
 * is ranked from the file name, exactly as for the GitHub payload. An asset without a SHA-256 is
 * dropped — the manifest always carries one, and a file the channel cannot vouch for must not be
 * offered.
 */
fun parseManifest(body: String): AppRelease? {
    val latest = try {
        channelJson.decodeFromString<ManifestDto>(body).latest
    } catch (_: Exception) {
        return null
    } ?: return null

    val versionName = latest.versionName.trim().removePrefix("v").removePrefix("V")
    if (versionName.isBlank()) return null
    val publishedCode = latest.versionCode.takeIf { it > 0L }
    val versionCode = publishedCode ?: versionCodeOf(versionName) ?: return null

    val assets = latest.assets.mapNotNull { asset ->
        if (asset.name.isBlank() || asset.url.isBlank()) return@mapNotNull null
        val sha256 = asset.sha256.trim().lowercase().takeIf { it.length == 64 } ?: return@mapNotNull null
        ReleaseAsset(
            name = asset.name.substringAfterLast('/'),
            sizeBytes = asset.sizeBytes,
            downloadUrl = asset.url,
            sha256 = sha256,
            signatureSha256 = asset.signatureSha256?.trim()?.lowercase()?.takeIf { it.isNotEmpty() },
            declaredOs = osFromToken(asset.os),
            declaredArch = archFromToken(asset.arch),
        )
    }
    if (assets.isEmpty()) return null

    return AppRelease(
        versionName = versionName,
        versionCode = versionCode,
        notes = latest.notes.trim(),
        pageUrl = latest.notesUrl.trim().ifBlank { POTS_RELEASES_PAGE },
        assets = assets,
        publishedVersionCode = publishedCode,
    )
}

/**
 * Compares [release] with the running build: positive when the release is newer, zero when it is
 * the same build, negative when it is older. Null when [currentVersionName] cannot be encoded, so
 * the caller can report an unreadable local version instead of guessing.
 *
 * The version names decide first — that numbering is monotonic and is the one scale both sides
 * always carry. Only when the names are equal can a build number settle it, and only the
 * channel's own number may be compared with the installed package's `versionCode`.
 */
fun compareVersions(release: AppRelease, currentVersionName: String, currentVersionCode: Long?): Int? {
    val currentNameCode = versionCodeOf(currentVersionName) ?: return null
    val releaseNameCode = versionCodeOf(release.versionName) ?: return null
    if (releaseNameCode != currentNameCode) return releaseNameCode.compareTo(currentNameCode)

    val published = release.publishedVersionCode ?: return 0
    if (currentVersionCode == null) return 0
    return published.compareTo(currentVersionCode)
}

/**
 * The single asset that should be installed on [os]/[arch].
 *
 * Assets built for another CPU family are dropped rather than ranked, so an arm64 host
 * never receives an x86_64 tarball; names without an architecture token (`.deb`, `.rpm`,
 * `.AppImage`, `.flatpak`, `.dmg`, `.msi`, `.apk`) are architecture-neutral as published.
 * The manifest declares `os`/`arch` for every asset; for a channel that publishes only names
 * (GitHub) both are read from the file name. [formatPreference] overrides the OS's default
 * container order — on Linux the host's distro family decides (`linuxFormatPreference`).
 */
fun selectAsset(
    release: AppRelease,
    os: UpdateOs,
    arch: UpdateArch,
    formatPreference: List<String> = os.formats,
): ReleaseAsset? = release.assets
    .filter { it.os == os && os.formatRank(it.name, formatPreference) >= 0 }
    .filter { it.arch == null || it.arch == arch }
    .minWithOrNull(compareBy({ os.formatRank(it.name, formatPreference) }, { it.name }))

/** True for containers the app must open before the OS installer can use them. */
fun requiresUnpacking(fileName: String): Boolean = when {
    fileName.endsWith(".tar.gz", ignoreCase = true) -> true
    fileName.endsWith(".zip", ignoreCase = true) -> true
    fileName.endsWith(".flatpak", ignoreCase = true) -> true
    else -> false
}

/**
 * Whether the first bytes of a download match the container its name promises.
 *
 * This is the "битый архив" guard: a proxy error page or a truncated file still reports a
 * 200 and a byte count, but it never starts with the magic number of an APK, a gzip stream,
 * a deb, an rpm, an MSI or an ELF AppImage. Unknown containers are accepted as-is.
 */
fun archiveHeaderMatches(fileName: String, head: ByteArray): Boolean {
    fun startsWith(vararg bytes: Int): Boolean = head.size >= bytes.size && bytes.indices.all { head[it] == bytes[it].toByte() }

    return when {
        fileName.endsWith(".apk", ignoreCase = true) || fileName.endsWith(".zip", ignoreCase = true) ->
            startsWith(0x50, 0x4B, 0x03, 0x04) || startsWith(0x50, 0x4B, 0x05, 0x06)

        fileName.endsWith(".tar.gz", ignoreCase = true) -> startsWith(0x1F, 0x8B)

        fileName.endsWith(".deb", ignoreCase = true) -> head.size >= 8 && head.decodeToString(0, 8) == "!<arch>\n"

        fileName.endsWith(".rpm", ignoreCase = true) -> startsWith(0xED, 0xAB, 0xEE, 0xDB)

        fileName.endsWith(".msi", ignoreCase = true) -> startsWith(0xD0, 0xCF, 0x11, 0xE0)

        fileName.endsWith(".AppImage", ignoreCase = true) -> startsWith(0x7F, 0x45, 0x4C, 0x46)

        else -> true
    }
}
