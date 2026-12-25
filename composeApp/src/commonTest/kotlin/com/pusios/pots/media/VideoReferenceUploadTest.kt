package com.pusios.pots.media

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Files API upload path of video references: MockEngine stands in for
 * `POST /v1/files` and `/api/media/{price,generate}` — no network, no paid call.
 * Three local references on kling-v4 must be uploaded once each, quoted and
 * submitted with the identical body, with the ids substituted from the cache.
 */
class VideoReferenceUploadTest {

    private val catalog = """
        {"models":[
          {"model":"kling-v4","kind":"video","unit":"за ролик","fromRub":105,
           "params":[
             {"key":"input","label":"Вход","type":"select","default":"text-to-video",
              "options":["text-to-video","keyframe-to-video","reference-to-video"],"availableWhen":null},
             {"key":"image_url","label":"Первый кадр","type":"text","availableWhen":{"input":"keyframe-to-video"}},
             {"key":"last_frame_url","label":"Последний кадр","type":"text","availableWhen":{"input":"keyframe-to-video"}},
             {"key":"reference_image_urls","label":"Референсы","type":"array","availableWhen":{"input":"reference-to-video"},"maxItems":10},
             {"key":"reference_video_urls","label":"Видео","type":"array","availableWhen":{"input":"reference-to-video"},"maxItems":5}
           ],
           "requiredInputs":{"operations":[
             {"id":"kling-v4-text-to-video","when":{"input":"text-to-video"},"allOf":["prompt"],"anyOf":[],"exactlyOneOf":[]},
             {"id":"kling-v4-keyframe-to-video","when":{"input":"keyframe-to-video"},"allOf":["prompt"],"anyOf":[],"exactlyOneOf":[]},
             {"id":"kling-v4-reference-to-video","when":{"input":"reference-to-video"},"allOf":["prompt"],"anyOf":[],"exactlyOneOf":[]}
           ]}
          }
        ]}
    """.trimIndent()

    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

    private class Harness(
        val requests: MutableList<HttpRequestData> = mutableListOf(),
        var uploadCounter: Int = 0,
        val uploadBodies: MutableList<String> = mutableListOf(),
    )

    private fun MockRequestHandleScope.respondJson(
        content: String,
        status: HttpStatusCode = HttpStatusCode.OK,
    ): HttpResponseData = respond(content = content, status = status, headers = jsonHeaders)

    private fun engine(
        harness: Harness,
        uploadResponse: (Int) -> Pair<String, HttpStatusCode> = { n -> """{"id":"file-pv-$n"}""" to HttpStatusCode.OK },
    ): MockEngine = MockEngine { request ->
        harness.requests += request
        when {
            request.method == HttpMethod.Post && request.url.encodedPath == "/v1/files" -> {
                harness.uploadCounter++
                harness.uploadBodies += request.body.toByteArray().decodeToString()
                val (body, status) = uploadResponse(harness.uploadCounter)
                respondJson(body, status)
            }

            request.url.encodedPath == "/api/media/price" -> respondJson("""{"priceRub":105.0,"quoteId":"mq_1"}""")

            request.url.encodedPath == "/api/media/generate" ->
                respondJson("""{"ok":true,"jobId":"job-1","status":"processing"}""", HttpStatusCode.Accepted)

            else -> respondJson("""{"error":{"message":"not found"}}""", HttpStatusCode.NotFound)
        }
    }

    private fun provider(harness: Harness, uploadResponse: (Int) -> Pair<String, HttpStatusCode> = { n -> """{"id":"file-pv-$n"}""" to HttpStatusCode.OK }): PlusVibeMediaProvider {
        val provider = PlusVibeMediaProvider(clientOverride = HttpClient(engine(harness, uploadResponse)))
        provider.parseCatalog(catalog)
        return provider
    }

    private fun localRefs(count: Int): List<MediaReference> = (0 until count).map { i ->
        MediaReference(base64DataUri = "data:image/png;base64," + "AAAA".dropLast(1) + "ABCD".substring(i, i + 1))
    }

    private fun request(refs: List<MediaReference>) = MediaJobRequest(
        model = "kling-v4",
        prompt = "тест",
        references = refs,
        idempotencyKey = "idem-1",
    )

    private fun bodyOf(request: HttpRequestData): String = (request.body as? TextContent)?.text.orEmpty()

    @Test
    fun threeLocalReferencesUploadOnceAndQuoteAndSubmitShareTheBody() = runTest {
        val harness = Harness()
        val provider = provider(harness)
        val req = request(localRefs(3))

        val quote = provider.quotePrice("sk-test", req)
        assertEquals("mq_1", quote.quoteId)
        assertEquals(3, harness.uploadCounter, "three distinct references → three uploads")
        harness.uploadBodies.forEach { body ->
            assertTrue(body.contains("user_data"), "multipart carries purpose=user_data")
            assertTrue(body.contains("purpose"), "multipart names the purpose field")
            assertTrue(body.contains("name=file") || body.contains("name=\"file\""), "multipart has the file part")
            assertTrue(body.contains("ref.png"), "multipart filename keeps the extension")
        }

        val priceRequest = harness.requests.last { it.url.encodedPath == "/api/media/price" }
        assertEquals("Bearer sk-test", priceRequest.headers[HttpHeaders.Authorization])
        val quoteBody = bodyOf(priceRequest)
        assertTrue(quoteBody.contains("reference-to-video"), "route input=reference-to-video")
        assertTrue(quoteBody.contains("file-pv-1"))
        assertTrue(quoteBody.contains("file-pv-2"))
        assertTrue(quoteBody.contains("file-pv-3"))
        assertTrue(quoteBody.contains("reference_image_file_ids"))

        val state = provider.submitJob("sk-test", req)
        assertEquals("job-1", state.jobId)
        assertEquals(3, harness.uploadCounter, "submit reuses cached file ids — no new uploads")

        val generateRequest = harness.requests.last { it.url.encodedPath == "/api/media/generate" }
        assertEquals("Bearer sk-test", generateRequest.headers[HttpHeaders.Authorization])
        assertEquals("idem-1", generateRequest.headers["Idempotency-Key"])
        assertEquals(quoteBody, bodyOf(generateRequest), "quote and submit bodies are identical")
    }

    @Test
    fun upload413IsBadRequestAndGenerateIsNeverCalled() = runTest {
        val harness = Harness()
        val provider = provider(harness) { """{"error":{"message":"file too large"}}""" to HttpStatusCode.PayloadTooLarge }

        val failure = assertFailsWith<MediaException.BadRequest> {
            provider.quotePrice("sk-test", request(localRefs(3)))
        }
        assertEquals("file too large", failure.detail)
        assertTrue(harness.requests.none { it.url.encodedPath == "/api/media/generate" })
        assertTrue(harness.requests.none { it.url.encodedPath == "/api/media/price" })
    }

    @Test
    fun upload401IsInvalidKey() = runTest {
        val harness = Harness()
        val provider = provider(harness) { """{"error":{"message":"bad key"}}""" to HttpStatusCode.Unauthorized }

        assertFailsWith<MediaException.InvalidKey> {
            provider.quotePrice("sk-test", request(localRefs(3)))
        }
    }

    @Test
    fun uploadFilenameAndContentTypeFollowVideoMime() = runTest {
        val harness = Harness()
        val provider = provider(harness)
        val id = provider.uploadReferenceFile("sk-test", byteArrayOf(9, 8, 7), "video/mp4", "mp4")
        assertEquals("file-pv-1", id)
        val body = harness.uploadBodies.single()
        assertTrue(body.contains("ref.mp4"), "filename ref.mp4")
        assertTrue(body.contains("video/mp4"), "part content type video/mp4")
    }

    @Test
    fun uploadIdIsParsedFromNestedAndSnakeCaseShapes() = runTest {
        listOf(
            """{"file_id":"file-pv-snake"}""" to "file-pv-snake",
            """{"file":{"id":"file-pv-nested"}}""" to "file-pv-nested",
            """{"id":"file-pv-direct"}""" to "file-pv-direct",
        ).forEach { (payload, expected) ->
            val harness = Harness()
            val provider = provider(harness) { payload to HttpStatusCode.OK }
            assertEquals(expected, provider.uploadReferenceFile("sk-test", byteArrayOf(1), "image/png", "png"))
        }
    }

    @Test
    fun emptyUploadAnswerIsUnknownError() = runTest {
        val harness = Harness()
        val provider = provider(harness) { """{"ok":true}""" to HttpStatusCode.OK }
        val failure = assertFailsWith<MediaException.Unknown> {
            provider.uploadReferenceFile("sk-test", byteArrayOf(1), "image/png", "png")
        }
        assertEquals("Files API returned no file id", failure.detail)
    }

    @Test
    fun mapErrorMaps413ToBadRequest() {
        val provider = PlusVibeMediaProvider()
        val mapped = provider.mapError(413, "")
        assertIs<MediaException.BadRequest>(mapped)
        assertEquals("Файл слишком большой", mapped.detail)
    }
}
