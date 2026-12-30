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
            onnxSha256 = "879bc365cb14d1380e3f5ed6044162ccf54c99f6161871569b7f830aec3ce841",
            onnxJsonSha256 = "5891b94580ae739a8cdc5d17591db6800333f85164d13599aca893883d99b9eb",
        ),
        voice(
            slug = "dmitri",
            nameRu = "Дмитрий",
            nameEn = "Dmitri",
            jsonSizeBytes = 6197,
            onnxSha256 = "9ed9941bac7373f2ec1be36627e0e71a349a59ca5522d4363fd50701db05193a",
            onnxJsonSha256 = "c3741c9c1558fc38e902fd80d39155c32a7d019d7d17e3a43eac66b7bd3fbe09",
        ),
        voice(
            slug = "irina",
            nameRu = "Ирина",
            nameEn = "Irina",
            jsonSizeBytes = 6142,
            onnxSha256 = "4b728cb782e535c3042df35a7f29c08a720e72ceb3ad681d5bc786db4011fadd",
            onnxJsonSha256 = "f525573fbc96f2f8c07cb4a1299496bd1aee3b807c81a27f408a6a282310491f",
            bundled = true,
        ),
        voice(
            slug = "natasha",
            nameRu = "Наташа",
            nameEn = "Natasha",
            jsonSizeBytes = 6205,
            onnxSha256 = "e8b6fda373e043e0e45d806c92eb782aec3b92e7c04633f44eecde6cd9538b7e",
            onnxJsonSha256 = "f3d579337ceba34873c7ef473c522eb83d00587e09863b7991afdc886846e64c",
        ),
        voice(
            slug = "ruslan",
            nameRu = "Руслан",
            nameEn = "Ruslan",
            jsonSizeBytes = 6216,
            onnxSha256 = "0e1ca670683224328d07a6b28d45295dd00de18f50d4b94b62882b8e39681ffa",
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
     *
     * Symbols longer than one UTF-16 code unit (`aɪ`, `aʊ`, `ɔɪ`, `eɪ`, `oʊ` —
     * English vowel clusters in upstream 1.5.0 maps) are dropped: sherpa-onnx's
     * `ReadPiperTokens` requires every symbol to be exactly one Unicode code
     * point and calls `_Exit(-1)` on a longer one.
     */
    fun tokensFromPhonemeIdMap(json: String): String? {
        val root = runCatching { Json.parseToJsonElement(json).jsonObject }.getOrNull() ?: return null
        val map = root["phoneme_id_map"] as? JsonObject ?: return null
        if (map.isEmpty()) return null
        val out = StringBuilder()
        for ((symbol, value) in map) {
            if (symbol.length != 1) continue
            val id = (value as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.intOrNull } ?: return null
            out.append(symbol).append(' ').append(id).append('\n')
        }
        return out.takeIf { it.isNotEmpty() }?.toString()
    }
}
