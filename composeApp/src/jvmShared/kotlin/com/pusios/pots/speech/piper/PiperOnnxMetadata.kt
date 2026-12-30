package com.pusios.pots.speech.piper

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Appends ONNX `metadata_props` to Piper voices that were exported without them.
 *
 * sherpa-onnx reads `sample_rate` and `n_speakers` from the protobuf
 * `metadata_props` (field 14 of `ModelProto`, repeated) and calls
 * `_Exit(-1)` when either is missing — upstream `rhasspy/piper-voices` 1.5.0
 * exports carry no metadata at all, which killed the process on the first
 * utterance. Protobuf allows repeated fields anywhere, so the entries are
 * appended to the end of the file instead of re-serializing the 63 MB graph.
 */
object PiperOnnxMetadata {
    const val SAMPLE_RATE_KEY = "sample_rate"
    const val N_SPEAKERS_KEY = "n_speakers"

    /** Longest block this helper ever appends; callers use it as size slack of a patched model. */
    const val MAX_BYTES = 4096

    private const val METADATA_FIELD = 14
    private const val KEY_FIELD = 1
    private const val VALUE_FIELD = 2

    /** Protobuf base-128 varint (LEB128). */
    fun varint(value: Int): ByteArray {
        require(value >= 0) { "varint must be non-negative: $value" }
        val out = ArrayList<Byte>(5)
        var rest = value
        while (true) {
            val b = rest and 0x7F
            rest = rest ushr 7
            if (rest != 0) {
                out.add((b or 0x80).toByte())
            } else {
                out.add(b.toByte())
                break
            }
        }
        return out.toByteArray()
    }

    private fun lengthDelimited(field: Int, payload: ByteArray): ByteArray = varint((field shl 3) or 2) + varint(payload.size) + payload

    /** One `ModelProto.metadata_props` entry: protobuf map entry `{1: key, 2: value}`. */
    fun entry(key: String, value: String): ByteArray {
        val inner = lengthDelimited(KEY_FIELD, key.toByteArray(Charsets.UTF_8)) +
            lengthDelimited(VALUE_FIELD, value.toByteArray(Charsets.UTF_8))
        return lengthDelimited(METADATA_FIELD, inner)
    }

    /** Concatenated `metadata_props` entries ready to be appended to a model file. */
    fun patchBytes(entries: List<Pair<String, String>>): ByteArray = entries.fold(ByteArray(0)) { acc, (key, value) -> acc + entry(key, value) }

    /**
     * Metadata entries derived from a voice's `onnx.json`: `sample_rate`,
     * `n_speakers`, `language` and `comment`. Null when the json is not a
     * Piper voice config — without a sample rate the model cannot be fixed.
     */
    fun entriesFromJson(json: String): List<Pair<String, String>>? {
        val root = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return null
        val sampleRate = root["audio"].asObjectOrNull()?.get("sample_rate").asIntOrNull() ?: return null
        val speakers = root["num_speakers"].asIntOrNull() ?: return null
        val language = root["language"].asObjectOrNull()?.get("name_english").asStringOrNull()
        val entries = mutableListOf(
            SAMPLE_RATE_KEY to sampleRate.toString(),
            N_SPEAKERS_KEY to speakers.toString(),
        )
        if (!language.isNullOrEmpty()) entries += "language" to language
        entries += "comment" to "piper"
        return entries
    }

    /** True when the model bytes already carry [key] (e.g. `sample_rate`). */
    fun hasMetadata(model: File, key: String = SAMPLE_RATE_KEY): Boolean = model.isFile && containsBytes(model, key.toByteArray(Charsets.US_ASCII))

    /**
     * Makes sure [source] carries [entries] by appending them to the end of the
     * file through `<name>.meta.part` and an atomic rename. Idempotent: a model
     * that already has `sample_rate` is left untouched. Returns true when the
     * metadata is present afterwards.
     */
    fun injectMetadata(source: File, entries: List<Pair<String, String>>): Boolean {
        if (!source.isFile) return false
        if (hasMetadata(source)) return true
        if (entries.isEmpty()) return false
        val patch = patchBytes(entries)
        if (patch.size > MAX_BYTES) return false
        val part = File(source.absoluteFile.parentFile, "${source.name}.meta.part")
        return try {
            source.inputStream().use { ins ->
                FileOutputStream(part).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                    }
                    out.write(patch)
                }
            }
            moveIntoPlace(part, source)
            true
        } catch (_: Throwable) {
            part.delete()
            false
        }
    }

    /** True when the model ends with exactly [patch] — a patched model of the expected shape. */
    fun endsWithPatch(model: File, patch: ByteArray): Boolean {
        if (patch.isEmpty() || !model.isFile || model.length() < patch.size) return false
        val tail = ByteArray(patch.size)
        return try {
            RandomAccessFile(model, "r").use { raf ->
                raf.seek(model.length() - patch.size)
                raf.readFully(tail)
            }
            tail.contentEquals(patch)
        } catch (_: Throwable) {
            false
        }
    }

    private fun moveIntoPlace(from: File, to: File) {
        try {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun containsBytes(file: File, needle: ByteArray): Boolean {
        if (needle.isEmpty()) return true
        var matched = 0
        val buf = ByteArray(64 * 1024)
        return try {
            file.inputStream().use { ins ->
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    for (i in 0 until n) {
                        val b = buf[i]
                        if (b == needle[matched]) {
                            matched++
                            if (matched == needle.size) return true
                        } else {
                            matched = if (b == needle[0]) 1 else 0
                        }
                    }
                }
                false
            }
        } catch (_: Throwable) {
            false
        }
    }
}

private fun JsonElement?.asObjectOrNull(): JsonObject? = this as? JsonObject

private fun JsonElement?.asIntOrNull(): Int? = (this as? JsonPrimitive)?.intOrNull

private fun JsonElement?.asStringOrNull(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
