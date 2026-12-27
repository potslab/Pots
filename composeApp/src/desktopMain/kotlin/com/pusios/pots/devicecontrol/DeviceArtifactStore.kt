package com.pusios.pots.devicecontrol

import kotlinx.serialization.Serializable
import java.io.File

/**
 * One file of the locally installed Pots Device Agent distribution, as listed in the catalog
 * `manifest.json` written by `scripts/package-device-agent.sh`. The catalog is a plain index of
 * what exists on disk (path relative to the store root); trust still comes from the signed
 * [DeviceArtifactManifest] the controller issues per share.
 */
@Serializable
data class DeviceArtifactFile(
    val os: String,
    val arch: String,
    val filename: String,
    val size: Long,
    val sha256: String,
    /** Human-facing format: `tar.gz`, `deb`, `zip`, `apk`. */
    val kind: String = "",
    /** The package the share flow serves for this OS when several formats exist (e.g. tar.gz). */
    val primary: Boolean = false,
    val note: String = "",
)

/** Catalog shipped next to the artifacts (`manifest.json`). */
@Serializable
data class DeviceArtifactCatalog(
    val schema: Int = CATALOG_SCHEMA,
    val version: String = "",
    val generatedAt: String = "",
    val artifacts: List<DeviceArtifactFile> = emptyList(),
) {
    companion object {
        const val CATALOG_SCHEMA = 1
    }
}

/** Raised when the artifact store or a catalogued file cannot be trusted (missing, size/hash drift). */
class DeviceArtifactException(message: String) : Exception(message)

/**
 * Local store of the packages the controller can hand to another device: a directory with
 * `manifest.json` and the package files it lists. Every read re-checks size and SHA-256 against
 * the catalog, so a half-copied or tampered package never reaches the LAN share.
 */
class DeviceArtifactStore(val root: File) {
    fun catalog(): DeviceArtifactCatalog {
        val manifest = File(root, MANIFEST_FILE)
        if (!manifest.isFile) throw DeviceArtifactException("no $MANIFEST_FILE in ${root.absolutePath}")
        val parsed =
            try {
                DeviceControlJson.json.decodeFromString(DeviceArtifactCatalog.serializer(), manifest.readText())
            } catch (e: Exception) {
                throw DeviceArtifactException("$MANIFEST_FILE is unreadable: ${e.message}")
            }
        if (parsed.schema != DeviceArtifactCatalog.CATALOG_SCHEMA) {
            throw DeviceArtifactException("unsupported artifact catalog schema ${parsed.schema}")
        }
        return parsed
    }

    /**
     * The package to serve for [os] on [arch] (defaults to null = any listed arch, used when the
     * caller does not know the target). `universal` artifacts (the Android APK) match every arch.
     */
    fun find(
        os: DeviceOs,
        arch: String? = null,
    ): DeviceArtifactFile? {
        val candidates = catalog().artifacts.filter { it.os == os.wire }
        val matching =
            if (arch == null) {
                candidates
            } else {
                candidates.filter { it.arch == arch || it.arch == UNIVERSAL_ARCH }
            }
        return matching.firstOrNull { it.primary } ?: matching.firstOrNull()
    }

    /** Reads a catalogued artifact after checking its size and SHA-256 against the catalog. */
    fun read(record: DeviceArtifactFile): ByteArray {
        if (File(record.filename).name != record.filename || record.filename.contains('\\')) {
            throw DeviceArtifactException("artifact filename escapes the store: ${record.filename}")
        }
        val file = File(root, record.filename)
        if (!file.isFile) throw DeviceArtifactException("artifact ${record.filename} is missing from ${root.absolutePath}")
        val bytes = file.readBytes()
        if (bytes.size.toLong() != record.size) {
            throw DeviceArtifactException("artifact ${record.filename} size mismatch: ${bytes.size} != ${record.size}")
        }
        val actual = DeviceCrypto.sha256Hex(bytes)
        if (actual != record.sha256) {
            throw DeviceArtifactException("artifact ${record.filename} sha256 mismatch: $actual != ${record.sha256}")
        }
        return bytes
    }

    companion object {
        const val MANIFEST_FILE = "manifest.json"

        /** Android's APK carries every ABI, so it is not tied to one machine architecture. */
        const val UNIVERSAL_ARCH = "universal"

        /** `amd64` / `arm64` for this JVM's `os.arch`. */
        fun hostArch(): String {
            val arch = System.getProperty("os.arch").orEmpty().lowercase()
            return when {
                "aarch64" in arch || "arm64" in arch -> "arm64"
                else -> "amd64"
            }
        }

        /**
         * Default store for a controller data directory (`~/.pots/device-control/artifacts`),
         * overridable with `POTS_DEVICE_ARTIFACTS_DIR` for packaged app builds.
         */
        fun defaultFor(dataDirectory: File): DeviceArtifactStore {
            val override = System.getenv("POTS_DEVICE_ARTIFACTS_DIR")?.takeIf { it.isNotBlank() }
            return DeviceArtifactStore(override?.let(::File) ?: File(dataDirectory, "artifacts"))
        }
    }
}
