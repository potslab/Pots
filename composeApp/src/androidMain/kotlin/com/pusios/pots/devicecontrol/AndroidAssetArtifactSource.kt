package com.pusios.pots.devicecontrol

import android.content.res.AssetManager
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream

/**
 * Reads the installers bundled in the APK (`assets/device-control/artifacts/`): the catalog
 * `manifest.json` and the primary Linux/Windows packages. Package bytes stay in the APK until
 * the share streams them; [DeviceProvisionedPackage.buildToFile] verifies size and SHA-256
 * against the catalog while copying, so a damaged asset never reaches the LAN.
 */
class AndroidAssetArtifactSource(
    private val assets: AssetManager,
    private val root: String = ASSET_ROOT,
) : DeviceArtifactSource {
    override fun catalog(): DeviceArtifactCatalog {
        val bytes = try {
            assets.open("$root/${DeviceArtifactStore.MANIFEST_FILE}").use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
        } catch (e: Exception) {
            throw DeviceArtifactException("no ${DeviceArtifactStore.MANIFEST_FILE} in APK assets ($root)", e)
        }
        return DeviceArtifactStore.parseCatalog(bytes.decodeToString())
    }

    override fun open(record: DeviceArtifactFile): InputStream {
        val stored = record.asset.ifBlank { record.filename }
        if (File(stored).name != stored || stored.contains('\\')) {
            throw DeviceArtifactException("artifact filename escapes the assets: $stored")
        }
        return try {
            assets.open("$root/$stored")
        } catch (e: Exception) {
            throw DeviceArtifactException("artifact $stored is missing from APK assets ($root)", e)
        }
    }

    companion object {
        /** Where the Gradle asset check expects the packages (`androidApp/src/main/assets/`). */
        const val ASSET_ROOT = "device-control/artifacts"
    }
}
