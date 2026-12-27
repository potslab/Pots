package com.pusios.pots.tools

import com.pusios.pots.data.SharedJson
import com.pusios.pots.httpClient
import com.pusios.pots.network.tools.ParameterSchema
import com.pusios.pots.network.tools.Tool
import com.pusios.pots.network.tools.ToolSchema
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.formData
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.forms.submitFormWithBinaryData
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import io.ktor.http.parameters
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.time.Duration.Companion.seconds

/**
 * Pure SHA-256 (FIPS 180-4) for hashing files locally in commonMain. Kotlin common has no
 * MessageDigest, and hashing a file before asking any reputation service is the whole privacy
 * point of `file_reputation`: the file never leaves the device unless the owner explicitly asks
 * to upload it. Tested against the standard NIST vectors.
 */
internal object Sha256 {
    private val K = longArrayOf(
        0x428a2f98L, 0x71374491L, 0xb5c0fbcfL, 0xe9b5dba5L, 0x3956c25bL, 0x59f111f1L, 0x923f82a4L, 0xab1c5ed5L,
        0xd807aa98L, 0x12835b01L, 0x243185beL, 0x550c7dc3L, 0x72be5d74L, 0x80deb1feL, 0x9bdc06a7L, 0xc19bf174L,
        0xe49b69c1L, 0xefbe4786L, 0x0fc19dc6L, 0x240ca1ccL, 0x2de92c6fL, 0x4a7484aaL, 0x5cb0a9dcL, 0x76f988daL,
        0x983e5152L, 0xa831c66dL, 0xb00327c8L, 0xbf597fc7L, 0xc6e00bf3L, 0xd5a79147L, 0x06ca6351L, 0x14292967L,
        0x27b70a85L, 0x2e1b2138L, 0x4d2c6dfcL, 0x53380d13L, 0x650a7354L, 0x766a0abbL, 0x81c2c92eL, 0x92722c85L,
        0xa2bfe8a1L, 0xa81a664bL, 0xc24b8b70L, 0xc76c51a3L, 0xd192e819L, 0xd6990624L, 0xf40e3585L, 0x106aa070L,
        0x19a4c116L, 0x1e376c08L, 0x2748774cL, 0x34b0bcb5L, 0x391c0cb3L, 0x4ed8aa4aL, 0x5b9cca4fL, 0x682e6ff3L,
        0x748f82eeL, 0x78a5636fL, 0x84c87814L, 0x8cc70208L, 0x90befffaL, 0xa4506cebL, 0xbef9a3f7L, 0xc67178f2L,
    )
    private val H0 = longArrayOf(
        0x6a09e667L,
        0xbb67ae85L,
        0x3c6ef372L,
        0xa54ff53aL,
        0x510e527fL,
        0x9b05688cL,
        0x1f83d9abL,
        0x5be0cd19L,
    )

    fun hex(bytes: ByteArray): String = digest(bytes).joinToString("") { b ->
        (b.toInt() and 0xFF).toString(16).padStart(2, '0')
    }

    fun digest(message: ByteArray): ByteArray {
        val h = IntArray(8) { H0[it].toInt() }
        val bitLen = message.size.toLong() * 8
        val paddedLen = ((message.size + 9 + 63) / 64) * 64
        val padded = ByteArray(paddedLen)
        message.copyInto(padded)
        padded[message.size] = 0x80.toByte()
        for (i in 0 until 8) {
            padded[paddedLen - 1 - i] = ((bitLen ushr (8 * i)) and 0xFF).toByte()
        }
        val w = IntArray(64)
        var chunk = 0
        while (chunk < paddedLen) {
            for (i in 0 until 16) {
                val j = chunk + i * 4
                w[i] = ((padded[j].toInt() and 0xFF) shl 24) or
                    ((padded[j + 1].toInt() and 0xFF) shl 16) or
                    ((padded[j + 2].toInt() and 0xFF) shl 8) or
                    (padded[j + 3].toInt() and 0xFF)
            }
            for (i in 16 until 64) {
                val s0 = w[i - 15].rotateRight(7) xor w[i - 15].rotateRight(18) xor (w[i - 15] ushr 3)
                val s1 = w[i - 2].rotateRight(17) xor w[i - 2].rotateRight(19) xor (w[i - 2] ushr 10)
                w[i] = w[i - 16] + s0 + w[i - 7] + s1
            }
            var a = h[0]
            var b = h[1]
            var c = h[2]
            var d = h[3]
            var e = h[4]
            var f = h[5]
            var g = h[6]
            var hh = h[7]
            for (i in 0 until 64) {
                val s1 = e.rotateRight(6) xor e.rotateRight(11) xor e.rotateRight(25)
                val ch = (e and f) xor (e.inv() and g)
                val temp1 = hh + s1 + ch + K[i].toInt() + w[i]
                val s0 = a.rotateRight(2) xor a.rotateRight(13) xor a.rotateRight(22)
                val maj = (a and b) xor (a and c) xor (b and c)
                val temp2 = s0 + maj
                hh = g
                g = f
                f = e
                e = d + temp1
                d = c
                c = b
                b = a
                a = temp1 + temp2
            }
            h[0] += a
            h[1] += b
            h[2] += c
            h[3] += d
            h[4] += e
            h[5] += f
            h[6] += g
            h[7] += hh
            chunk += 64
        }
        val out = ByteArray(32)
        for (i in 0 until 8) {
            out[i * 4] = (h[i] ushr 24).toByte()
            out[i * 4 + 1] = (h[i] ushr 16).toByte()
            out[i * 4 + 2] = (h[i] ushr 8).toByte()
            out[i * 4 + 3] = h[i].toByte()
        }
        return out
    }

    private fun Int.rotateRight(n: Int): Int = (this ushr n) or (this shl (32 - n))
}

/** Limits of the reputation flow, shared by the tool and its tests. */
internal object FileReputationLimits {
    /** Direct multipart upload cap (VirusTotal `POST /files`). */
    const val DIRECT_UPLOAD_BYTES: Long = 32L * 1024 * 1024

    /** Large upload via `upload_url` cap (VirusTotal documented 650 MB). */
    const val MAX_UPLOAD_BYTES: Long = 650L * 1024 * 1024

    /**
     * Local hashing reads the file into memory, so both the hash lookup and an upload from `path`
     * refuse files bigger than this before reading a single byte; bigger files must be hashed in
     * the sandbox and passed as `file_hash`.
     */
    const val MAX_HASH_BYTES: Long = 64L * 1024 * 1024

    /** `GET /api/v3/analyses/{id}` attempts while an analysis is still queued. */
    const val POLL_ATTEMPTS: Int = 3

    /** Pause between analysis polls; a real VirusTotal analysis is not done in milliseconds. */
    const val POLL_DELAY_MS: Long = 2_000L

    const val DEFAULT_BASE_URL: String = "https://www.virustotal.com"
    const val PRIVACY_WARNING: String =
        "VirusTotal is public: any file, URL, domain or IP sent for analysis or lookup becomes part of " +
            "the public VirusTotal dataset. Upload a file only with the owner's explicit consent " +
            "(upload=true AND confirm_upload=true)."
}

/** Summary stats VirusTotal reports for a file, URL, domain or IP (`last_analysis_stats`). */
data class VtStats(
    val malicious: Int = 0,
    val suspicious: Int = 0,
    val harmless: Int = 0,
    val undetected: Int = 0,
    val timeout: Int = 0,
    val failure: Int = 0,
) {
    fun toMap(): Map<String, Any> = mapOf(
        "malicious" to malicious,
        "suspicious" to suspicious,
        "harmless" to harmless,
        "undetected" to undetected,
        "timeout" to timeout,
        "failure" to failure,
    )
}

data class VtDetection(
    val engine: String,
    val category: String,
    val result: String?,
    val method: String? = null,
)

/** Parsed VirusTotal attributes shared by file/url/domain/ip reports. */
data class VtReport(
    val stats: VtStats? = null,
    val detections: List<VtDetection> = emptyList(),
    val id: String? = null,
    val name: String? = null,
    val size: Long? = null,
    val typeDescription: String? = null,
    val reputation: Int? = null,
    val link: String? = null,
    val lastAnalysisDateEpoch: Long? = null,
    val status: String? = null,
)

/** Outcome of one VirusTotal call. Never carries the API key or file bytes. */
sealed interface VtResult {
    data class Ok(val report: VtReport) : VtResult
    data object NotFound : VtResult
    data class Error(val code: String, val message: String) : VtResult
}

/**
 * Reputation provider surface used by [FileReputationTool]: one report lookup per indicator kind
 * plus the submit → analysis-poll flow for URLs and unknown files. [VtClient] is the first
 * (VirusTotal v3) implementation; another provider only has to implement these calls.
 */
internal interface ReputationClient {
    suspend fun fileReport(hash: String): VtResult

    suspend fun urlReport(urlId: String): VtResult

    suspend fun domainReport(domain: String): VtResult

    suspend fun ipReport(ip: String): VtResult

    suspend fun scanUrl(url: String): VtResult

    suspend fun uploadForAnalysis(bytes: ByteArray, filename: String): VtResult

    suspend fun analysis(id: String): VtResult
}

/**
 * VirusTotal API v3 implementation of [ReputationClient]. The API key comes from a lambda
 * (Settings → Tools, encrypted storage) and is only ever placed in the `x-apikey` header — never
 * returned in an error, never logged.
 */
internal class VtClient(
    private val client: HttpClient,
    private val apiKey: () -> String,
    private val baseUrl: String = FileReputationLimits.DEFAULT_BASE_URL,
    private val pollAttempts: Int = FileReputationLimits.POLL_ATTEMPTS,
    private val pollDelayMs: Long = FileReputationLimits.POLL_DELAY_MS,
    private val directUploadLimit: Long = FileReputationLimits.DIRECT_UPLOAD_BYTES,
) : ReputationClient {

    override suspend fun fileReport(hash: String): VtResult = getReport("/api/v3/files/$hash", linkFor = "https://www.virustotal.com/gui/file/$hash")

    override suspend fun urlReport(urlId: String): VtResult = getReport("/api/v3/urls/$urlId", linkFor = "https://www.virustotal.com/gui/url/$urlId")

    override suspend fun domainReport(domain: String): VtResult = getReport("/api/v3/domains/$domain", linkFor = "https://www.virustotal.com/gui/domain/$domain")

    override suspend fun ipReport(ip: String): VtResult = getReport("/api/v3/ip_addresses/$ip", linkFor = "https://www.virustotal.com/gui/ip-address/$ip")

    /** `POST /api/v3/urls`: submits the URL for analysis and returns the analysis id. */
    override suspend fun scanUrl(url: String): VtResult {
        val key = apiKey().trim()
        if (key.isEmpty()) return missingKey()
        return try {
            val response = client.submitForm(
                url = "$baseUrl/api/v3/urls",
                formParameters = parameters { append("url", url) },
            ) { header("x-apikey", key) }
            val body = response.bodyAsText()
            if (!response.status.isSuccess()) return httpError(response.status, body)
            val analysisId = runCatching {
                SharedJson.parseToJsonElement(body).jsonObject["data"]?.jsonObject?.get("id")?.jsonPrimitive?.contentOrNull
            }.getOrNull() ?: return VtResult.Error("bad_response", "VirusTotal returned no analysis id for the URL.")
            VtResult.Ok(VtReport(id = analysisId, link = "https://www.virustotal.com/gui/url/${urlIdFor(url)}"))
        } catch (e: Exception) {
            networkError(e)
        }
    }

    /**
     * Uploads [bytes] for analysis. Files up to 32 MB go straight to `POST /api/v3/files`; bigger
     * ones ask for a one-time `upload_url` first (up to 650 MB). Returns the analysis id.
     */
    override suspend fun uploadForAnalysis(bytes: ByteArray, filename: String): VtResult {
        val key = apiKey().trim()
        if (key.isEmpty()) return missingKey()
        return try {
            val url = if (bytes.size <= directUploadLimit) {
                "$baseUrl/api/v3/files"
            } else {
                val uploadUrl = fetchUploadUrl(key) ?: return VtResult.Error(
                    "upload_url_failed",
                    "VirusTotal did not return a large-file upload URL.",
                )
                uploadUrl
            }
            val response = client.submitFormWithBinaryData(
                url = url,
                formData = formData {
                    append(
                        "file",
                        bytes,
                        Headers.build {
                            append(HttpHeaders.ContentType, "application/octet-stream")
                            append(HttpHeaders.ContentDisposition, "filename=\"${safeFilename(filename)}\"")
                        },
                    )
                },
            ) { header("x-apikey", key) }
            val body = response.bodyAsText()
            if (!response.status.isSuccess()) return httpError(response.status, body)
            val analysisId = runCatching {
                SharedJson.parseToJsonElement(body).jsonObject["data"]?.jsonObject?.get("id")?.jsonPrimitive?.contentOrNull
            }.getOrNull() ?: return VtResult.Error("bad_response", "VirusTotal returned no analysis id for the upload.")
            VtResult.Ok(VtReport(id = analysisId))
        } catch (e: Exception) {
            networkError(e)
        }
    }

    private suspend fun fetchUploadUrl(key: String): String? {
        val response = client.get("$baseUrl/api/v3/files/upload_url") { header("x-apikey", key) }
        if (!response.status.isSuccess()) return null
        val body = response.bodyAsText()
        return runCatching {
            val data = SharedJson.parseToJsonElement(body).jsonObject["data"]
            if (data is JsonArray) data.first().jsonPrimitive.contentOrNull else data?.jsonPrimitive?.contentOrNull
        }.getOrNull()?.takeIf { it.startsWith("http") }
    }

    /** `GET /api/v3/analyses/{id}`, polled a few times while the analysis is still queued. */
    override suspend fun analysis(id: String): VtResult {
        val key = apiKey().trim()
        if (key.isEmpty()) return missingKey()
        var last: VtResult = VtResult.Error("analysis_failed", "VirusTotal analysis $id did not complete.")
        repeat(pollAttempts.coerceAtLeast(1)) { attempt ->
            if (attempt > 0 && pollDelayMs > 0) delay(pollDelayMs)
            val response = try {
                client.get("$baseUrl/api/v3/analyses/$id") { header("x-apikey", key) }
            } catch (e: Exception) {
                return networkError(e)
            }
            val body = try {
                response.bodyAsText()
            } catch (e: Exception) {
                return networkError(e)
            }
            if (!response.status.isSuccess()) return httpError(response.status, body)
            val parsed = try {
                val root = SharedJson.parseToJsonElement(body).jsonObject
                val attributes = root["data"]?.jsonObject?.get("attributes")?.jsonObject
                val status = attributes?.get("status")?.jsonPrimitive?.contentOrNull
                VtResult.Ok(parseReportAttributes(attributes, id = id).copy(status = status))
            } catch (e: Exception) {
                networkError(e)
            }
            last = parsed
            if (parsed is VtResult.Ok) {
                val status = parsed.report.status
                if (status == null || status == "completed") return parsed
            } else {
                return parsed
            }
        }
        return last
    }

    private suspend fun getReport(path: String, linkFor: String): VtResult {
        val key = apiKey().trim()
        if (key.isEmpty()) return missingKey()
        return try {
            val response = client.get("$baseUrl$path") { header("x-apikey", key) }
            val body = response.bodyAsText()
            if (response.status == HttpStatusCode.NotFound) return VtResult.NotFound
            if (!response.status.isSuccess()) return httpError(response.status, body)
            val root = SharedJson.parseToJsonElement(body).jsonObject
            val data = root["data"]?.jsonObject
            val attributes = data?.get("attributes")?.jsonObject
            val report = parseReportAttributes(attributes, id = data?.get("id")?.jsonPrimitive?.contentOrNull ?: linkFor.substringAfterLast('/'))
            VtResult.Ok(report.copy(link = linkFor))
        } catch (e: Exception) {
            networkError(e)
        }
    }

    private fun missingKey(): VtResult = VtResult.Error(
        "no_api_key",
        "VirusTotal API key is not configured. Add it in Settings → Tools → VirusTotal. " +
            "Local SHA-256 hashing and URL/domain/IP validation still work without a key.",
    )

    private fun httpError(status: HttpStatusCode, body: String): VtResult = when (status.value) {
        401, 403 -> VtResult.Error("unauthorized", "VirusTotal rejected the API key (HTTP ${status.value}). Check the key in Settings → Tools.")
        429 -> VtResult.Error("rate_limited", "VirusTotal rate limit hit (HTTP 429). Wait and retry, or use a key with a higher quota.")
        else -> VtResult.Error("http_${status.value}", "VirusTotal request failed (HTTP ${status.value}): ${body.take(200)}")
    }

    private fun networkError(e: Exception): VtResult = VtResult.Error(
        "network",
        "VirusTotal request failed: ${e.message?.take(160) ?: (e::class.simpleName ?: "network error")}",
    )

    private fun safeFilename(name: String): String = name.substringAfterLast('/').substringAfterLast('\\')
        .filter { it.isLetterOrDigit() || it in "._-" }.take(80).ifEmpty { "file.bin" }

    companion object {
        fun parseReportAttributes(attributes: JsonObject?, id: String?): VtReport {
            if (attributes == null) return VtReport(id = id)
            val statsObj = (attributes["last_analysis_stats"] ?: attributes["stats"]) as? JsonObject
            val stats = statsObj?.let { s ->
                VtStats(
                    malicious = s["malicious"]?.jsonPrimitive?.intOrNull ?: 0,
                    suspicious = s["suspicious"]?.jsonPrimitive?.intOrNull ?: 0,
                    harmless = s["harmless"]?.jsonPrimitive?.intOrNull ?: 0,
                    undetected = s["undetected"]?.jsonPrimitive?.intOrNull ?: 0,
                    timeout = s["timeout"]?.jsonPrimitive?.intOrNull ?: 0,
                    failure = s["failure"]?.jsonPrimitive?.intOrNull ?: 0,
                )
            }
            val results = attributes["last_analysis_results"] ?: attributes["results"]
            val detections = mutableListOf<VtDetection>()
            if (results is JsonObject) {
                for ((engine, entry) in results) {
                    val obj = entry as? JsonObject ?: continue
                    val category = obj["category"]?.jsonPrimitive?.contentOrNull ?: continue
                    val result = obj["result"]?.jsonPrimitive?.contentOrNull
                    val method = obj["method"]?.jsonPrimitive?.contentOrNull
                    if (category == "malicious" || category == "suspicious") {
                        detections += VtDetection(engine = engine, category = category, result = result, method = method)
                    }
                }
            }
            return VtReport(
                stats = stats,
                detections = detections.sortedWith(compareByDescending<VtDetection> { it.category == "malicious" }.thenBy { it.engine }),
                id = id,
                name = attributes["meaningful_name"]?.jsonPrimitive?.contentOrNull
                    ?: attributes["name"]?.jsonPrimitive?.contentOrNull,
                size = attributes["size"]?.jsonPrimitive?.longOrNull,
                typeDescription = attributes["type_description"]?.jsonPrimitive?.contentOrNull,
                reputation = attributes["reputation"]?.jsonPrimitive?.intOrNull,
                lastAnalysisDateEpoch = attributes["last_analysis_date"]?.jsonPrimitive?.longOrNull,
            )
        }
    }
}

/** Base64url of a URL, no padding — the `url_id` shape VirusTotal v3 expects. */
@OptIn(ExperimentalEncodingApi::class)
internal fun urlIdFor(url: String): String = Base64.UrlSafe.encode(url.encodeToByteArray()).trimEnd('=')

internal fun isValidSha256(value: String): Boolean = value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

internal fun isValidDomain(value: String): Boolean {
    if (value.isEmpty() || value.length > 253 || '.' !in value) return false
    return value.split('.').all { label ->
        label.isNotEmpty() && label.length <= 63 &&
            label.all { it.isLetterOrDigit() || it == '-' } &&
            !label.startsWith('-') && !label.endsWith('-')
    }
}

internal fun isValidIpLiteral(value: String): Boolean {
    if (parseIpv4(value) != null) return true
    if (':' !in value) return false
    return value.all { it in "0123456789abcdefABCDEF:." }
}

/**
 * `file_reputation`: VirusTotal-compatible reputation check for a file hash, a local file, a URL,
 * a domain or an IP.
 *
 * Order of operations is deliberate: the local SHA-256 is computed first, the report is requested
 * by hash, and an upload happens only when the caller passed `upload=true` **and**
 * `confirm_upload=true` — a single boolean is never enough, because anything submitted to
 * VirusTotal becomes public. The API key is read from Settings → Tools (encrypted store) per call;
 * no key and no file content ever appear in the result.
 */
internal class FileReputationTool(
    private val apiKey: () -> String,
    private val client: HttpClient,
    private val baseUrl: String = FileReputationLimits.DEFAULT_BASE_URL,
    private val pollAttempts: Int = FileReputationLimits.POLL_ATTEMPTS,
    private val pollDelayMs: Long = FileReputationLimits.POLL_DELAY_MS,
    private val readFileSize: (String) -> Long? = ::localFilePathSize,
    private val readFileBytes: (String, Long) -> ByteArray? = ::readLocalFilePath,
    private val directUploadLimit: Long = FileReputationLimits.DIRECT_UPLOAD_BYTES,
    private val vt: ReputationClient = VtClient(client, apiKey, baseUrl, pollAttempts, pollDelayMs, directUploadLimit),
) : Tool {

    override val timeout = 90.seconds

    override val schema = ToolSchema(
        name = ID,
        description = "Check reputation of a file, URL, domain or IP via VirusTotal (v3). " +
            "Provide exactly one of: file_hash (SHA-256), path (local file — hashed locally first), " +
            "url, domain, ip. Hash report is requested before any upload; upload happens only when " +
            "upload=true AND confirm_upload=true. IMPORTANT: everything submitted or looked up goes " +
            "into the public VirusTotal dataset — warn the owner and ask for explicit consent before " +
            "any upload. Returns stats (malicious/suspicious/harmless/undetected), detection names, " +
            "link and analysis id. Requires the VirusTotal API key in Settings → Tools.",
        parameters = mapOf(
            "file_hash" to ParameterSchema(
                type = "string",
                description = "SHA-256 hash of the file (preferred: no upload, no file content leaves the device)",
                required = false,
            ),
            "path" to ParameterSchema(
                type = "string",
                description = "Local file path; the tool computes SHA-256 locally and looks up the hash",
                required = false,
            ),
            "url" to ParameterSchema(
                type = "string",
                description = "http(s) URL to check (submitted to VirusTotal for analysis)",
                required = false,
            ),
            "domain" to ParameterSchema(
                type = "string",
                description = "Domain name to look up",
                required = false,
            ),
            "ip" to ParameterSchema(
                type = "string",
                description = "IPv4/IPv6 address to look up",
                required = false,
            ),
            "upload" to ParameterSchema(
                type = "boolean",
                description = "Explicitly request uploading the file at 'path' when its hash is unknown. Publishes the file to VirusTotal.",
                required = false,
            ),
            "confirm_upload" to ParameterSchema(
                type = "boolean",
                description = "Must also be true together with upload=true — the owner confirmed the public disclosure",
                required = false,
            ),
        ),
    )

    override suspend fun execute(args: Map<String, Any>): Any {
        val hashArg = args["file_hash"]?.toString()?.trim()?.lowercase().orEmpty()
        val pathArg = args["path"]?.toString()?.trim().orEmpty()
        val urlArg = args["url"]?.toString()?.trim().orEmpty()
        val domainArg = args["domain"]?.toString()?.trim()?.lowercase()?.trimEnd('.').orEmpty()
        val ipArg = args["ip"]?.toString()?.trim().orEmpty()
        val upload = boolArg(args, "upload")
        val confirmUpload = boolArg(args, "confirm_upload")

        val provided = listOf(hashArg, pathArg, urlArg, domainArg, ipArg).count { it.isNotEmpty() }
        if (provided == 0) {
            return fail("missing_indicator", "Provide one of: file_hash, path, url, domain, ip.")
        }
        if (provided > 1) {
            return fail("multiple_indicators", "Provide exactly one of: file_hash, path, url, domain, ip.")
        }
        if (upload && !confirmUpload) {
            return fail(
                "upload_requires_confirmation",
                "Upload publishes the file to the public VirusTotal dataset. Ask the owner for explicit " +
                    "consent, warn them, and only then call again with upload=true and confirm_upload=true.",
            )
        }
        if (confirmUpload && !upload) {
            return fail("confirm_without_upload", "confirm_upload=true requires upload=true.")
        }

        val keyPresent = apiKey().trim().isNotEmpty()

        // --- local file: hash first, never upload implicitly --------------------------------
        if (pathArg.isNotEmpty()) {
            val size = readFileSize(pathArg)
                ?: return fail(
                    "file_unreadable",
                    "Cannot read a regular file at '$pathArg' on this platform. In the Linux sandbox run " +
                        "`sha256sum <file>` with execute_shell_command and pass the hash as file_hash.",
                )
            if (size > FileReputationLimits.MAX_UPLOAD_BYTES) {
                return fail("file_too_large", "File is $size bytes; VirusTotal accepts at most ${FileReputationLimits.MAX_UPLOAD_BYTES} bytes.")
            }
            if (size > FileReputationLimits.MAX_HASH_BYTES) {
                return fail(
                    "file_too_large_to_hash",
                    "Local files are read into memory to compute SHA-256 and are limited to " +
                        "${FileReputationLimits.MAX_HASH_BYTES} bytes ($size bytes given). " +
                        "Run `sha256sum <file>` in the sandbox and pass the result as file_hash.",
                )
            }
            val bytes = readFileBytes(pathArg, FileReputationLimits.MAX_HASH_BYTES)
                ?: return fail("file_unreadable", "Cannot read '$pathArg' (too large or permission denied).")
            val localHash = Sha256.hex(bytes)
            if (!keyPresent) {
                return fail(
                    "no_api_key",
                    "VirusTotal API key is not configured (Settings → Tools → VirusTotal). " +
                        "Local SHA-256 computed successfully; the report needs a key.",
                    extra = mapOf("sha256" to localHash, "size" to bytes.size.toLong()),
                )
            }
            return lookupFileHash(localHash, uploadBytes = if (upload && confirmUpload) bytes else null, uploadName = pathArg)
        }

        // --- hash only ----------------------------------------------------------------------
        if (hashArg.isNotEmpty()) {
            if (!isValidSha256(hashArg)) {
                return fail("invalid_hash", "file_hash must be a 64-character hexadecimal SHA-256.")
            }
            if (!keyPresent) {
                return fail(
                    "no_api_key",
                    "VirusTotal API key is not configured (Settings → Tools → VirusTotal).",
                    extra = mapOf("sha256" to hashArg),
                )
            }
            if (upload) {
                return fail("upload_needs_path", "upload=true requires 'path' (the tool needs the file bytes to upload).")
            }
            return lookupFileHash(hashArg, uploadBytes = null, uploadName = null)
        }

        if (urlArg.isNotEmpty()) {
            val normalized = urlArg.lowercase()
            if (!normalized.startsWith("http://") && !normalized.startsWith("https://")) {
                return fail("invalid_url", "url must start with http:// or https://.")
            }
            if ('@' in urlArg.substringAfter("://").substringBefore('/')) {
                return fail("invalid_url", "URLs with embedded credentials are not sent to VirusTotal.")
            }
            if (upload) return fail("upload_needs_path", "upload=true only applies to a local file 'path'.")
            val urlId = urlIdFor(urlArg)
            if (!keyPresent) {
                return fail(
                    "no_api_key",
                    "VirusTotal API key is not configured (Settings → Tools → VirusTotal).",
                    extra = mapOf("url_id" to urlId, "url" to urlArg),
                )
            }
            val scan = vt.scanUrl(urlArg)
            if (scan is VtResult.Error) return resultFail(scan, mapOf("url" to urlArg, "url_id" to urlId))
            val analysisId = (scan as VtResult.Ok).report.id
            val analysis = if (analysisId != null) vt.analysis(analysisId) else null
            val report = vt.urlReport(urlId)
            val reportOk = (report as? VtResult.Ok)?.report
            val analysisOk = (analysis as? VtResult.Ok)?.report
            val merged = mergeReports(reportOk, analysisOk, link = "https://www.virustotal.com/gui/url/$urlId")
            return buildMap<String, Any?> {
                putAll(baseResult(kind = "url", indicator = urlArg))
                put("url_id", urlId)
                put("analysis_id", analysisId)
                putAll(reportPayload(merged))
                if (merged?.stats == null && merged?.status == null) {
                    put("found", false)
                    put("message", "VirusTotal has no report for this URL yet.")
                } else {
                    put("found", true)
                }
            }
        }

        if (domainArg.isNotEmpty()) {
            if (!isValidDomain(domainArg)) return fail("invalid_domain", "'$domainArg' is not a valid domain name.")
            if (upload) return fail("upload_needs_path", "upload=true only applies to a local file 'path'.")
            if (!keyPresent) {
                return fail("no_api_key", "VirusTotal API key is not configured (Settings → Tools → VirusTotal).", extra = mapOf("domain" to domainArg))
            }
            return when (val report = vt.domainReport(domainArg)) {
                is VtResult.Ok -> buildMap<String, Any?> {
                    putAll(baseResult(kind = "domain", indicator = domainArg))
                    put("found", true)
                    putAll(reportPayload(report.report))
                }

                VtResult.NotFound -> buildMap<String, Any?> {
                    putAll(baseResult(kind = "domain", indicator = domainArg))
                    put("success", true)
                    put("found", false)
                    put("message", "VirusTotal has no report for this domain.")
                }

                is VtResult.Error -> resultFail(report, mapOf("domain" to domainArg))
            }
        }

        // --- IP -----------------------------------------------------------------------------
        if (!isValidIpLiteral(ipArg)) return fail("invalid_ip", "'$ipArg' is not an IP address.")
        if (upload) return fail("upload_needs_path", "upload=true only applies to a local file 'path'.")
        if (!keyPresent) {
            return fail("no_api_key", "VirusTotal API key is not configured (Settings → Tools → VirusTotal).", extra = mapOf("ip" to ipArg))
        }
        return when (val report = vt.ipReport(ipArg)) {
            is VtResult.Ok -> buildMap<String, Any?> {
                putAll(baseResult(kind = "ip", indicator = ipArg))
                put("found", true)
                putAll(reportPayload(report.report))
            }

            VtResult.NotFound -> buildMap<String, Any?> {
                putAll(baseResult(kind = "ip", indicator = ipArg))
                put("success", true)
                put("found", false)
                put("message", "VirusTotal has no report for this IP.")
            }

            is VtResult.Error -> resultFail(report, mapOf("ip" to ipArg))
        }
    }

    private suspend fun lookupFileHash(hash: String, uploadBytes: ByteArray?, uploadName: String?): Any {
        val report = vt.fileReport(hash)
        when (report) {
            is VtResult.Ok -> return buildMap<String, Any?> {
                putAll(baseResult(kind = "file_hash", indicator = hash))
                put("sha256", hash)
                put("found", true)
                putAll(reportPayload(report.report))
            }

            VtResult.NotFound -> {
                if (uploadBytes == null || uploadName == null) {
                    return buildMap<String, Any?> {
                        putAll(baseResult(kind = "file_hash", indicator = hash))
                        put("success", true)
                        put("found", false)
                        put(
                            "message",
                            "Hash is unknown to VirusTotal. Lookup by hash is free of upload; " +
                                "upload the file only with the owner's explicit consent (upload=true, confirm_upload=true).",
                        )
                    }
                }
                val upload = vt.uploadForAnalysis(uploadBytes, uploadName)
                if (upload is VtResult.Error) return resultFail(upload, mapOf("sha256" to hash))
                val analysisId = (upload as VtResult.Ok).report.id
                val analysis = analysisId?.let { vt.analysis(it) }
                return buildMap<String, Any?> {
                    putAll(baseResult(kind = "file_hash", indicator = hash))
                    put("sha256", hash)
                    put("uploaded", true)
                    put("upload_mode", if (uploadBytes.size <= directUploadLimit) "direct" else "upload_url")
                    put("analysis_id", analysisId)
                    when (analysis) {
                        null, VtResult.NotFound -> put("found", false)

                        is VtResult.Ok -> {
                            put("found", true)
                            put("analysis_status", analysis.report.status)
                            putAll(reportPayload(analysis.report))
                        }

                        is VtResult.Error -> {
                            put("found", true)
                            put("analysis_error", analysis.code)
                            put("analysis_message", analysis.message)
                        }
                    }
                }
            }

            is VtResult.Error -> return resultFail(report, mapOf("sha256" to hash))
        }
    }

    private fun baseResult(kind: String, indicator: String): Map<String, Any?> = mapOf(
        "success" to true,
        "kind" to kind,
        "indicator" to indicator,
        "privacy_warning" to FileReputationLimits.PRIVACY_WARNING,
    )

    private fun reportPayload(report: VtReport?): Map<String, Any?> {
        if (report == null) return emptyMap()
        val payload = mutableMapOf<String, Any?>()
        report.stats?.let { stats ->
            payload["stats"] = stats.toMap()
            payload["verdict"] = when {
                stats.malicious > 0 -> "malicious"
                stats.suspicious > 0 -> "suspicious"
                stats.malicious == 0 && stats.suspicious == 0 && (stats.harmless + stats.undetected) > 0 -> "clean_or_undetected"
                else -> "unknown"
            }
        }
        if (report.detections.isNotEmpty()) {
            payload["detections"] = report.detections.map {
                mapOf("engine" to it.engine, "category" to it.category, "result" to it.result, "method" to it.method)
            }
        }
        report.name?.let { payload["name"] = it }
        report.size?.let { payload["size"] = it }
        report.typeDescription?.let { payload["type_description"] = it }
        report.reputation?.let { payload["reputation"] = it }
        report.link?.let { payload["link"] = it }
        report.id?.let { payload["id"] = it }
        report.lastAnalysisDateEpoch?.let { payload["last_analysis_date_epoch"] = it }
        report.status?.let { payload["analysis_status"] = it }
        return payload
    }

    private fun mergeReports(primary: VtReport?, analysis: VtReport?, link: String): VtReport? {
        if (primary == null && analysis == null) return null
        val base = primary ?: analysis!!
        val other = if (base === primary) analysis else primary
        return base.copy(
            stats = base.stats ?: other?.stats,
            detections = base.detections.ifEmpty { other?.detections.orEmpty() },
            status = other?.status ?: base.status,
            link = link,
        )
    }

    private fun resultFail(error: VtResult.Error, extra: Map<String, Any?>): Map<String, Any?> = buildMap {
        put("success", false)
        put("error", error.code)
        put("message", error.message)
        for ((k, v) in extra) put(k, v)
    }

    private fun fail(code: String, message: String, extra: Map<String, Any?> = emptyMap()): Map<String, Any?> = buildMap {
        put("success", false)
        put("error", code)
        put("message", message)
        put("privacy_warning", FileReputationLimits.PRIVACY_WARNING)
        for ((k, v) in extra) put(k, v)
    }

    private fun boolArg(args: Map<String, Any>, key: String): Boolean = when (val value = args[key]) {
        is Boolean -> value
        is String -> value.equals("true", ignoreCase = true) || value == "1"
        is Number -> value.toInt() != 0
        else -> false
    }

    companion object {
        const val ID = "file_reputation"

        fun create(
            apiKey: () -> String,
            client: HttpClient = defaultClient(),
            baseUrl: String = FileReputationLimits.DEFAULT_BASE_URL,
        ): Tool = FileReputationTool(apiKey = apiKey, client = client, baseUrl = baseUrl)

        internal fun forTests(
            apiKey: () -> String,
            client: HttpClient,
            baseUrl: String = "https://vt.test",
            pollAttempts: Int = 3,
            pollDelayMs: Long = 0L,
            readFileSize: (String) -> Long? = { null },
            readFileBytes: (String, Long) -> ByteArray? = { _, _ -> null },
            directUploadLimit: Long = FileReputationLimits.DIRECT_UPLOAD_BYTES,
        ): FileReputationTool = FileReputationTool(
            apiKey = apiKey,
            client = client,
            baseUrl = baseUrl,
            pollAttempts = pollAttempts,
            pollDelayMs = pollDelayMs,
            readFileSize = readFileSize,
            readFileBytes = readFileBytes,
            directUploadLimit = directUploadLimit,
        )

        private fun defaultClient(): HttpClient = httpClient()
    }
}
