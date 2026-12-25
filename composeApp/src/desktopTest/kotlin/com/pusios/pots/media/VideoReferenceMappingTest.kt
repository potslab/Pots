package com.pusios.pots.media

import com.pusios.pots.writeAppStorageBytes
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Video + reference mapping against the verbatim live catalog snapshot of
 * 2026-12-25 (`docs/design/media-expansion/pots-media-catalog-live-2026-12-25.json`):
 * real [PlusVibeMediaProvider.parseCatalog] + real [PlusVibeMediaProvider.buildGenerateBody].
 *
 * No network, no paid calls: Files API ids arrive through the `uploadedFileIds`
 * map of `buildGenerateBody`, exactly as `prepareGenerateBody` would pass them.
 */
class VideoReferenceMappingTest {

    private val provider = PlusVibeMediaProvider()

    private lateinit var fakeHome: File
    private lateinit var originalHome: String

    @BeforeTest
    fun setUp() {
        fakeHome = kotlin.io.path.createTempDirectory("pots-video-refs").toFile()
        originalHome = System.getProperty("user.home")
        System.setProperty("user.home", fakeHome.absolutePath)
    }

    @AfterTest
    fun tearDown() {
        System.setProperty("user.home", originalHome)
        fakeHome.deleteRecursively()
    }

    private val catalog: List<MediaModel> by lazy { provider.parseCatalog(loadFixture()) }
    private val catalogIds: Set<String> by lazy { catalog.map { it.id }.toSet() }

    private fun model(id: String): MediaModel = catalog.first { it.id == id }

    private fun local(name: String = "a", mime: String = "image/png") = MediaReference(base64DataUri = "data:$mime;base64,AAAA")

    private fun remote(name: String) = MediaReference(url = "https://example.test/$name.png")

    private fun localVideo() = MediaReference(base64DataUri = "data:video/mp4;base64,AAAA", isVideo = true)

    private fun remoteVideo(name: String = "v") = MediaReference(url = "https://example.test/$name.mp4", isVideo = true)

    private fun body(
        modelId: String,
        references: List<MediaReference>,
        opts: Map<String, String> = emptyMap(),
        uploaded: Map<Int, String> = emptyMap(),
    ): JsonObject {
        check(modelId in catalogIds) { "model $modelId is missing from the live fixture" }
        return provider.buildGenerateBody(
            MediaJobRequest(model = modelId, prompt = "тест", opts = opts, references = references),
            uploaded,
        )
    }

    private fun opts(body: JsonObject): JsonObject = body["opts"]!!.jsonObject

    private fun JsonObject.text(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull

    private fun JsonObject.array(key: String): List<String> = (this[key] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()

    private fun ids(count: Int, prefix: String = "file-pv"): Map<Int, String> = (0 until count).associateWith { "$prefix-${it + 1}" }

    // ── kling-v4 ────────────────────────────────────────────────────────────

    @Test
    fun klingV4OneLocalImageUsesKeyframeRouteAndImageBase64() {
        val o = opts(body("kling-v4", listOf(local())))
        assertEquals("keyframe-to-video", o.text("input"))
        assertEquals("data:image/png;base64,AAAA", o.text("image_base64"))
        assertNull(o.text("image_url"))
        assertNull(o.text("reference_image_urls"))
    }

    @Test
    fun klingV4TwoLocalImagesUsePrimaryAndLastFramePair() {
        val o = opts(body("kling-v4", listOf(local("a"), local("b")), uploaded = mapOf(1 to "file-pv-2")))
        assertEquals("keyframe-to-video", o.text("input"))
        assertEquals("data:image/png;base64,AAAA", o.text("image_base64"))
        assertEquals("file-pv-2", o.text("last_frame_file_id"))
        assertNull(o.text("image_url"))
    }

    @Test
    fun klingV4ThreeImagesSwitchToReferenceRoute() {
        val uploaded = ids(3)
        val localBody = opts(body("kling-v4", listOf(local("a"), local("b"), local("c")), uploaded = uploaded))
        assertEquals("reference-to-video", localBody.text("input"))
        assertEquals(listOf("file-pv-1", "file-pv-2", "file-pv-3"), localBody.array("reference_image_file_ids"))
        assertNull(localBody.text("reference_image_urls"))

        val urlBody = opts(body("kling-v4", listOf(remote("a"), remote("b"), remote("c"))))
        assertEquals("reference-to-video", urlBody.text("input"))
        assertEquals(
            listOf("https://example.test/a.png", "https://example.test/b.png", "https://example.test/c.png"),
            urlBody.array("reference_image_urls"),
        )
    }

    // ── minimax-h3 ──────────────────────────────────────────────────────────

    @Test
    fun minimaxH3OneLocalImageBecomesFirstFrame() {
        val o = opts(body("minimax-h3", listOf(local()), uploaded = mapOf(0 to "file-pv-1")))
        assertEquals("image-to-video", o.text("input"))
        assertEquals("file-pv-1", o.text("first_frame_file_id"))
        assertNull(o.text("first_frame_url"))
        assertNull(o.text("reference_image_urls"))
    }

    @Test
    fun minimaxH3TwoLocalImagesBecomeFirstAndLastFrame() {
        val o = opts(body("minimax-h3", listOf(local("a"), local("b")), uploaded = mapOf(0 to "file-pv-1", 1 to "file-pv-2")))
        assertEquals("image-to-video", o.text("input"))
        assertEquals("file-pv-1", o.text("first_frame_file_id"))
        assertEquals("file-pv-2", o.text("last_frame_file_id"))
    }

    @Test
    fun minimaxH3ThreeImagesSwitchToReferenceRoute() {
        val uploaded = ids(3)
        val localBody = opts(body("minimax-h3", listOf(local("a"), local("b"), local("c")), uploaded = uploaded))
        assertEquals("reference-to-video", localBody.text("input"))
        assertEquals(listOf("file-pv-1", "file-pv-2", "file-pv-3"), localBody.array("reference_image_file_ids"))

        val urlBody = opts(body("minimax-h3", listOf(remote("a"), remote("b"), remote("c"))))
        assertEquals("reference-to-video", urlBody.text("input"))
        assertEquals(
            listOf("https://example.test/a.png", "https://example.test/b.png", "https://example.test/c.png"),
            urlBody.array("reference_image_urls"),
        )
    }

    // ── seedance-2.0 ────────────────────────────────────────────────────────

    @Test
    fun seedanceOneLocalImageUsesImageToVideoInlineBase64() {
        val o = opts(body("seedance-2.0", listOf(local())))
        assertEquals("image-to-video", o.text("input"))
        assertEquals("data:image/png;base64,AAAA", o.text("image_base64"))
    }

    @Test
    fun seedanceTwoLocalImagesPairPrimaryAndLastFrame() {
        val o = opts(body("seedance-2.0", listOf(local("a"), local("b")), uploaded = mapOf(1 to "file-pv-2")))
        assertEquals("image-to-video", o.text("input"))
        assertEquals("data:image/png;base64,AAAA", o.text("image_base64"))
        assertEquals("file-pv-2", o.text("last_frame_file_id"))
    }

    @Test
    fun seedanceThreeLocalImagesUsePluralInputBase64() {
        val o = opts(body("seedance-2.0", listOf(local("a"), local("b"), local("c"))))
        assertEquals("image-to-video", o.text("input"))
        assertEquals(3, o.array("input_base64").size)
        assertTrue(o.array("input_base64").all { it.startsWith("data:image/png;base64,") })
        assertNull(o.text("image_base64"))
    }

    // ── pixverse-v7 ─────────────────────────────────────────────────────────

    @Test
    fun pixverseV7OneLocalImageUsesImageToVideo() {
        val o = opts(body("pixverse-v7", listOf(local())))
        assertEquals("image-to-video", o.text("mode"))
        assertEquals("data:image/png;base64,AAAA", o.text("image_base64"))
    }

    @Test
    fun pixverseV7TwoImagesSwitchToReferenceRoute() {
        val localBody = opts(
            body("pixverse-v7", listOf(local("a"), local("b")), uploaded = mapOf(0 to "file-pv-1", 1 to "file-pv-2")),
        )
        assertEquals("reference-to-video", localBody.text("mode"))
        assertEquals(listOf("file-pv-1", "file-pv-2"), localBody.array("reference_image_file_ids"))

        val urlBody = opts(body("pixverse-v7", listOf(remote("a"), remote("b"))))
        assertEquals("reference-to-video", urlBody.text("mode"))
        assertEquals(listOf("https://example.test/a.png", "https://example.test/b.png"), urlBody.array("reference_image_urls"))
    }

    // ── wan-2-7 ─────────────────────────────────────────────────────────────

    @Test
    fun wan27OneAndTwoLocalImagesStayInImageToVideo() {
        val one = opts(body("wan-2-7", listOf(local())))
        assertEquals("image-to-video", one.text("mode"))
        assertEquals("data:image/png;base64,AAAA", one.text("image_base64"))

        val two = opts(body("wan-2-7", listOf(local("a"), local("b")), uploaded = mapOf(1 to "file-pv-2")))
        assertEquals("image-to-video", two.text("mode"))
        assertEquals("data:image/png;base64,AAAA", two.text("image_base64"))
        assertEquals("file-pv-2", two.text("last_frame_file_id"))
    }

    // ── grok-imagine-video ──────────────────────────────────────────────────

    @Test
    fun grokImagineVideoUsesInputRouteAndDoesNotForceVersion() {
        val o = opts(body("grok-imagine-video", listOf(local())))
        assertEquals("image-to-video", o.text("input"))
        assertEquals("data:image/png;base64,AAAA", o.text("image_base64"))
        assertNull(o.text("version"), "version is not a route axis — the catalog default stands")
    }

    // ── veo-3.1 ─────────────────────────────────────────────────────────────

    @Test
    fun veoOneAndTwoHttpsUrlsUseFirstAndLastFrames() {
        val one = opts(body("veo-3.1", listOf(remote("a"))))
        assertEquals("FIRST_AND_LAST_FRAMES_2_VIDEO", one.text("generationType"))
        assertEquals(listOf("https://example.test/a.png"), one.array("imageUrls"))

        val two = opts(body("veo-3.1", listOf(remote("a"), remote("b"))))
        assertEquals("FIRST_AND_LAST_FRAMES_2_VIDEO", two.text("generationType"))
        assertEquals(
            listOf("https://example.test/a.png", "https://example.test/b.png"),
            two.array("imageUrls"),
        )
    }

    @Test
    fun veoThreeHttpsUrlsUseReferenceGeneration() {
        val o = opts(body("veo-3.1", listOf(remote("a"), remote("b"), remote("c"))))
        assertEquals("REFERENCE_2_VIDEO", o.text("generationType"))
        assertEquals(
            listOf("https://example.test/a.png", "https://example.test/b.png", "https://example.test/c.png"),
            o.array("imageUrls"),
        )
    }

    @Test
    fun veoRejectsLocalImageWithHttpsExplanation() {
        val failure = assertFailsWith<MediaException.BadRequest> { body("veo-3.1", listOf(local())) }
        val message = failure.message.orEmpty()
        assertTrue(message.contains("https", ignoreCase = true), "message explains https-only: $message")
        assertTrue(message.contains("публичн", ignoreCase = true), "message says public: $message")
    }

    @Test
    fun veoFourUrlsAreRefused() {
        assertFailsWith<MediaException.BadRequest> {
            body("veo-3.1", listOf(remote("a"), remote("b"), remote("c"), remote("d")))
        }
    }

    // ── kling-v3.0 ──────────────────────────────────────────────────────────

    @Test
    fun klingV30AddsNoModeAndMapsImageAndLastFrame() {
        val one = opts(body("kling-v3.0", listOf(local())))
        assertNull(one.text("mode"), "std/pro/4K is a quality axis, not a route — no mode added")
        assertEquals("data:image/png;base64,AAAA", one.text("image_base64"))

        val two = opts(body("kling-v3.0", listOf(local("a"), local("b")), uploaded = mapOf(1 to "file-pv-2")))
        assertNull(two.text("mode"))
        assertEquals("data:image/png;base64,AAAA", two.text("image_base64"))
        assertEquals("file-pv-2", two.text("last_frame_file_id"))
    }

    // ── wan-3-0-prime ───────────────────────────────────────────────────────

    @Test
    fun wan30PrimeChoosesInputAxisAndLeavesLegacyModeAlone() {
        val o = opts(body("wan-3-0-prime", listOf(local())))
        assertEquals("image-to-video", o.text("input"))
        assertEquals("data:image/png;base64,AAAA", o.text("image_base64"))
        assertNull(o.text("mode"), "legacy mode must not be added")

        val withMode = opts(body("wan-3-0-prime", listOf(local()), opts = mapOf("mode" to "first-frame-to-video")))
        assertEquals("image-to-video", withMode.text("input"))
        assertEquals("first-frame-to-video", withMode.text("mode"), "user mode survives untouched")
    }

    // ── p-video-2-pro-reference ─────────────────────────────────────────────

    @Test
    fun pVideo2ProReferencePrefersReferenceImageUrlsAndKeepsMode() {
        val urlBody = opts(body("p-video-2-pro-reference", listOf(remote("a"))))
        assertEquals(listOf("https://example.test/a.png"), urlBody.array("reference_image_urls"))
        assertNull(urlBody.text("first_frame_url"))
        assertNull(urlBody.text("mode"))

        val localBody = opts(body("p-video-2-pro-reference", listOf(local()), uploaded = mapOf(0 to "file-pv-1")))
        assertEquals(listOf("file-pv-1"), localBody.array("reference_image_file_ids"))
        assertNull(localBody.text("first_frame_file_id"))
        assertNull(localBody.text("mode"))
    }

    // ── happyhorse ──────────────────────────────────────────────────────────

    @Test
    fun happyhorseLocalImageUsesImageToVideo() {
        val o = opts(body("happyhorse", listOf(local())))
        assertEquals("image-to-video", o.text("input"))
        assertEquals("data:image/png;base64,AAAA", o.text("image_base64"))
    }

    // ── explicit route and refusals ─────────────────────────────────────────

    @Test
    fun explicitInputRouteIsNeverOverridden() {
        val o = opts(
            body(
                "kling-v4",
                listOf(remote("a")),
                opts = mapOf("input" to "reference-to-video"),
            ),
        )
        assertEquals("reference-to-video", o.text("input"))
        assertEquals(listOf("https://example.test/a.png"), o.array("reference_image_urls"))
    }

    @Test
    fun unsupportedImageCountIsRefusedBeforeAnyPaidCall() {
        // grok-imagine-video 1.0/1.5, kling-v2.6, wan-2-5, vidu-q3, happyhorse-1.1:
        // one image only, no plural field — two images are a local BadRequest.
        listOf("grok-imagine-video", "kling-v2.6", "wan-2-5", "vidu-q3", "happyhorse-1.1").forEach { id ->
            val failure = assertFailsWith<MediaException.BadRequest>(id) {
                body(id, listOf(local("a"), local("b")))
            }
            assertTrue(failure.message.orEmpty().contains(id), "$id is named in the error: ${failure.message}")
        }
    }

    // ── mixed image + video, edit models, extend, required inputs ───────────

    @Test
    fun wan27MixedReferencesUseReferenceRouteWithSingleImageField() {
        val o = opts(body("wan-2-7", listOf(local("img"), localVideo()), uploaded = mapOf(1 to "file-pv-vid")))
        assertEquals("reference-to-video", o.text("mode"))
        assertEquals("data:image/png;base64,AAAA", o.text("image_base64"))
        assertEquals("file-pv-vid", o.text("video_file_id"))
    }

    @Test
    fun geminiOmniFlashFlowMixedReferencesUseImageUrlsAndReferenceVideo() {
        val o = opts(body("gemini-omni-flash-1-1-flow", listOf(remote("a"), remoteVideo())))
        assertEquals("reference-to-video", o.text("input"))
        assertEquals(listOf("https://example.test/a.png"), o.array("image_urls"))
        assertEquals(listOf("https://example.test/v.mp4"), o.array("reference_video_urls"))
    }

    @Test
    fun happyhorseMixedReferencesAreRefused() {
        val failure = assertFailsWith<MediaException.BadRequest> {
            body("happyhorse", listOf(local("img"), localVideo()), uploaded = mapOf(0 to "f1", 1 to "f2"))
        }
        assertTrue(failure.message.orEmpty().contains("happyhorse"), failure.message.orEmpty())
    }

    @Test
    fun klingV4EditAcceptsImageReferenceBesideVideo() {
        val uploaded = mapOf(0 to "file-pv-img", 1 to "file-pv-vid")
        listOf("kling-v4-edit", "kling-v4-flash-edit").forEach { id ->
            val o = opts(body(id, listOf(local("img"), localVideo()), uploaded = uploaded))
            assertEquals("file-pv-vid", o.text("video_file_id"), id)
            assertEquals(listOf("file-pv-img"), o.array("reference_image_file_ids"), id)
        }
    }

    @Test
    fun editModelWithOnlyImageReportsTheRequiredVideoInput() {
        val failure = assertFailsWith<MediaException.BadRequest> {
            body("kling-v4-edit", listOf(local("img")), uploaded = mapOf(0 to "file-pv-img"))
        }
        val message = failure.message.orEmpty()
        assertTrue(message.contains("video_url"), "message names required video input: $message")
        assertFalse(message.contains("не поддерживает 1 изображений"), message)
    }

    @Test
    fun klingV3OmniTransformationMapsImageAndVideo() {
        val o = opts(
            body(
                "kling-v3-omni-transformation",
                listOf(local("img"), localVideo()),
                uploaded = mapOf(0 to "file-pv-img", 1 to "file-pv-vid"),
            ),
        )
        assertEquals("file-pv-vid", o.text("video_file_id"))
        assertEquals("data:image/png;base64,AAAA", o.text("image_base64"))
    }

    @Test
    fun pVideoEditMapsImageReferenceAndVideo() {
        val o = opts(
            body(
                "p-video-edit",
                listOf(local("img"), localVideo()),
                uploaded = mapOf(0 to "file-pv-img", 1 to "file-pv-vid"),
            ),
        )
        assertEquals("file-pv-vid", o.text("video_file_id"))
        assertEquals(listOf("data:image/png;base64,AAAA"), o.array("input_base64"))
    }

    @Test
    fun ltxAudioToVideoNamesTheRequiredAudioInput() {
        val failure = assertFailsWith<MediaException.BadRequest> {
            body("ltx-2.5-audio-to-video", listOf(local("img")))
        }
        val message = failure.message.orEmpty()
        assertTrue(message.contains("audio_url"), "message names required audio input: $message")
    }

    @Test
    fun flux3AndPixverseV6VideoOnlyUseExtendRoute() {
        listOf("flux-3", "pixverse-v6").forEach { id ->
            val localBody = opts(body(id, listOf(localVideo()), uploaded = mapOf(0 to "file-pv-vid")))
            assertEquals("extend", localBody.text("mode"), id)
            assertEquals("file-pv-vid", localBody.text("video_file_id"), id)

            val urlBody = opts(body(id, listOf(remoteVideo())))
            assertEquals("extend", urlBody.text("mode"), id)
            assertEquals("https://example.test/v.mp4", urlBody.text("video_url"), id)
        }
    }

    @Test
    fun pixverseV6ImageRoutesUseInputUrlsAndRefuseUnsupportedReferenceArray() {
        val two = opts(body("pixverse-v6", listOf(local("a"), local("b"))))
        assertEquals("image-to-video", two.text("mode"))
        assertEquals(listOf("data:image/png;base64,AAAA", "data:image/png;base64,AAAA"), two.array("input_base64"))

        val failure = assertFailsWith<MediaException.BadRequest> {
            body("pixverse-v6", listOf(local("a"), local("b"), local("c")))
        }
        assertTrue(failure.message.orEmpty().contains("pixverse-v6"), failure.message.orEmpty())
    }

    @Test
    fun everyVideoModelPlansOrRefusesCleanlyAcrossScenarios() {
        val known = setOf(
            "image_url", "image_base64", "first_frame_url", "first_frame_file_id",
            "last_frame_url", "last_frame_file_id", "end_image_url", "reference_image",
            "input_urls", "input_base64", "reference_image_urls", "reference_image_file_ids",
            "image_urls", "input_file_ids", "imageUrls", "video_url", "video_file_id",
            "reference_video_urls", "reference_video_file_ids",
        )
        val scenarios = listOf(
            listOf(local("a")),
            listOf(local("a"), local("b")),
            listOf(local("a"), local("b"), local("c")),
            listOf(remote("a")),
            listOf(remote("a"), remote("b")),
            listOf(remote("a"), remote("b"), remote("c")),
            listOf(localVideo()),
            listOf(local("a"), localVideo()),
        )
        val videoModels = catalog.filter { it.kind == MediaKind.Video }
        assertEquals(99, videoModels.size)
        videoModels.forEach { model ->
            val declared = model.params.map { it.key }.toSet() +
                model.operations.flatMap { it.anyOf }.flatten().map { it.removePrefix("opts.") }
            val families = listOf(
                setOf("image_url", "image_file_id", "image_base64"),
                setOf("first_frame_url", "first_frame_file_id"),
                setOf("last_frame_url", "last_frame_file_id"),
                setOf("input_urls", "input_file_ids", "input_base64"),
                setOf("reference_image_urls", "reference_image_file_ids"),
                setOf("image_urls", "input_file_ids"),
                setOf("video_url", "video_file_id"),
                setOf("reference_video_urls", "reference_video_file_ids"),
            )
            // Documented format variants (image_base64, *_file_id, …) are wire
            // keys of the logical URL field declared by the catalog.
            val accepted = declared + families.filter { family -> family.any { it in declared } }.flatten()
            scenarios.forEach scenario@{ refs ->
                val plan = try {
                    planVideoReferences(model, MediaJobRequest(model = model.id, prompt = "тест", references = refs))
                } catch (e: MediaException.BadRequest) {
                    return@scenario
                }
                plan.assignments.forEach { assignment ->
                    assertTrue(assignment.field in known, "${model.id}: unknown field ${assignment.field}")
                    assertTrue(assignment.field in accepted, "${model.id}: field ${assignment.field} is not declared by the catalog")
                }
            }
        }
    }

    @Test
    fun imagePathStaysUntouched() {
        val o = opts(body("nano-banana", listOf(local())))
        assertEquals("edit", o.text("mode"))
        assertEquals("data:image/png;base64,AAAA", o.text("image_base64"))
    }

    // ── picker extension and MIME through the provider ──────────────────────

    @Test
    fun localReferenceMimeComesFromTheKeptExtension() {
        val bytes = byteArrayOf(1, 2, 3)
        listOf(
            "pic.png" to "image/png",
            "pic.jpg" to "image/jpeg",
            "pic.jpeg" to "image/jpeg",
            "pic.webp" to "image/webp",
        ).forEach { (name, mime) ->
            val path = "media/refs/$name"
            assertTrue(writeAppStorageBytes(path, bytes), "fixture $path")
            val o = opts(body("kling-v3.0", listOf(MediaReference(localPath = path))))
            val dataUri = o.text("image_base64").orEmpty()
            assertTrue(dataUri.startsWith("data:$mime;base64,"), "$name must carry $mime, got ${dataUri.take(40)}")
        }
    }

    @Test
    fun catalogExposesOperationsAndParamAvailability() {
        val kling = model("kling-v4")
        assertTrue(kling.operations.isNotEmpty())
        assertEquals(setOf("keyframe-to-video"), kling.operations.first { it.id.contains("keyframe") }.whenConditions["input"])
        val imageUrl = kling.params.first { it.key == "image_url" }
        assertEquals(mapOf("input" to setOf("keyframe-to-video")), imageUrl.availableWhen)
        val refs = kling.params.first { it.key == "reference_image_urls" }
        assertEquals(10, refs.maxItems)

        val veo = model("veo-3.1")
        assertIs<MediaModelOperation>(veo.operations.single())
        assertTrue(veo.operations.single().whenConditions.isEmpty())
        assertEquals(3, veo.params.first { it.key == "imageUrls" }.maxItems)
    }

    private companion object {
        const val FIXTURE = "pots-media-catalog-live-2026-12-25.json"

        fun loadFixture(): String {
            val candidates = listOf(
                File("../docs/design/media-expansion/$FIXTURE"),
                File("docs/design/media-expansion/$FIXTURE"),
                File("../../docs/design/media-expansion/$FIXTURE"),
            )
            val found = candidates.firstOrNull { it.isFile }
            assertNotNull(found, "fixture $FIXTURE not found; tried: " + candidates.joinToString { it.absolutePath })
            return found.readText()
        }
    }
}
