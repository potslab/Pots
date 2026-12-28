package com.pusios.pots.speech.piper

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/**
 * One Russian Piper voice (medium VITS model) the app knows how to install.
 *
 * [bundled] voices ship inside the APK under `assets/piper/<id>/` and are
 * never downloaded; the rest are fetched from Hugging Face on an explicit tap
 * in the settings and verified against [onnxSha256] / [onnxJsonSha256] before
 * they become installable.
 */
data class PiperVoice(
    val id: String,
    val nameRu: String,
    val nameEn: String,
    val sizeBytes: Long,
    val jsonSizeBytes: Long,
    val onnxUrl: String,
    val onnxJsonUrl: String,
    val onnxSha256: String,
    val onnxJsonSha256: String,
    val bundled: Boolean = false,
) {
    /** Whole download: the onnx model plus its config. */
    val totalBytes: Long get() = sizeBytes + jsonSizeBytes

    /** Rough download size for the settings card, MiB. */
    val approxSizeMb: Int get() = (totalBytes / (1024L * 1024L)).toInt()
}

/**
 * The catalog of Russian Piper voices (imported from `rhasspy/piper-voices`).
 *
 * Sizes and SHA-256 digests are pinned: a download that does not match them is
 * never marked installed. The upstream `ru_RU-irina-medium` files differ from
 * the copy bundled in the APK (the bundled one has its own 151-symbol tokens),
 * so irina is never downloaded or overwritten.
 */
object PiperVoiceCatalog {
    private const val BASE = "https://huggingface.co/rhasspy/piper-voices/resolve/main/ru/ru_RU"

    /** All five medium voices have the same model size upstream. */
    const val ONNX_BYTES: Long = 63_221_984L

    private fun voice(
        slug: String,
        nameRu: String,
        nameEn: String,
        jsonSizeBytes: Long,
        onnxSha256: String,
        onnxJsonSha256: String,
        bundled: Boolean = false,
    ): PiperVoice {
        val id = "ru_RU-$slug-medium"
        val folder = "$BASE/$slug/medium"
        return PiperVoice(
            id = id,
            nameRu = nameRu,
            nameEn = nameEn,
            sizeBytes = ONNX_BYTES,
            jsonSizeBytes = jsonSizeBytes,
            onnxUrl = "$folder/$id.onnx",
            onnxJsonUrl = "$folder/$id.onnx.json",
            onnxSha256 = onnxSha256,
            onnxJsonSha256 = onnxJsonSha256,
            bundled = bundled,
        )
    }

    val all: List<PiperVoice> = listOf(
        voice(
            slug = "denis",
            nameRu = "Денис",
            nameEn = "Denis",
            jsonSizeBytes = 6196,
            onnxSha256 = "a75aaa81894398a3ae26c74745572e1a6d2e00d596170c321228cab03feff877",
            onnxJsonSha256 = "5891b94580ae739a8cdc5d17591db6800333f85164d13599aca893883d99b9eb",
        ),
        voice(
            slug = "dmitri",
            nameRu = "Дмитрий",
            nameEn = "Dmitri",
            jsonSizeBytes = 6197,
            onnxSha256 = "d992435ce5372b495d270a000fee6f824f3553b8a668503dc736eb7dfa0a4125",
            onnxJsonSha256 = "c3741c9c1558fc38e902fd80d39155c32a7d019d7d17e3a43eac66b7bd3fbe09",
        ),
        voice(
            slug = "irina",
            nameRu = "Ирина",
            nameEn = "Irina",
            jsonSizeBytes = 6142,
            onnxSha256 = "18b3250b4f6efff0cee9210b3dc5262ae5b2acd3897646c1042569a226b1b122",
            onnxJsonSha256 = "f525573fbc96f2f8c07cb4a1299496bd1aee3b807c81a27f408a6a282310491f",
            bundled = true,
        ),
        voice(
            slug = "natasha",
            nameRu = "Наташа",
            nameEn = "Natasha",
            jsonSizeBytes = 6205,
            onnxSha256 = "f00efd2c0e586f05d9b461d71d6395a0c6b94dc2b1b7ac0899d018cce9fe3732",
            onnxJsonSha256 = "f3d579337ceba34873c7ef473c522eb83d00587e09863b7991afdc886846e64c",
        ),
        voice(
            slug = "ruslan",
            nameRu = "Руслан",
            nameEn = "Ruslan",
            jsonSizeBytes = 6216,
            onnxSha256 = "a4e99c788b679f3c804236d1f52da6bcd41d3c546feafca20e974e85cd727c4c",
            onnxJsonSha256 = "430d08ebafe33b6d187a7d7918517b9ab410534230d426db94452b32ebb13de1",
        ),
    )

    /** The built-in voice; also the fallback when a chosen voice is gone. */
    val default: PiperVoice = all.first { it.bundled }

    fun find(id: String): PiperVoice? = all.firstOrNull { it.id == id }

    /**
     * The voice that actually has files on disk: [selectedId] when it is known
     * and installed, otherwise the built-in default, otherwise null.
     */
    fun effectiveVoiceId(selectedId: String, isInstalled: (String) -> Boolean): String? {
        if (find(selectedId) != null && isInstalled(selectedId)) return selectedId
        val fallbackId = default.id
        return if (isInstalled(fallbackId)) fallbackId else null
    }

    /**
     * `tokens.txt` for a downloaded voice, generated from its `onnx.json`.
     *
     * The upstream Piper releases ship no tokens file, and sherpa-onnx needs
     * one; the format is the one the bundled voice uses — `<symbol> <space>
     * <id>` per line (a single space separator, so the space symbol's own line
     * starts with two spaces), in `phoneme_id_map` order. Generating from the
     * bundled irina JSON reproduces its tokens.txt byte for byte.
     */
    fun tokensFromPhonemeIdMap(json: String): String? {
        val root = runCatching { Json.parseToJsonElement(json).jsonObject }.getOrNull() ?: return null
        val map = root["phoneme_id_map"] as? JsonObject ?: return null
        if (map.isEmpty()) return null
        val out = StringBuilder()
        for ((symbol, value) in map) {
            val id = (value as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.intOrNull } ?: return null
            out.append(symbol).append(' ').append(id).append('\n')
        }
        return out.toString()
    }
}
