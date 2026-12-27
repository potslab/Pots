package com.pusios.pots.media

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Minimal-price defaults checked against the live catalog fixture
 * (`docs/design/media-expansion/pots-media-catalog-live-2026-12-25.json`):
 * image, video, music and TTS resolve to the cheapest allowed axes, explicit
 * upgrades survive, `gpt-image-2-6` never gets `high` by default, and unknown
 * or unsupported options are rejected before submit.
 */
class MediaMinimalDefaultsFixtureTest {

    private val provider = PlusVibeMediaProvider()

    private val catalog: List<MediaModel> by lazy { provider.parseCatalog(loadFixture()) }

    private fun loadFixture(): String {
        val candidates = listOf(
            File("../docs/design/media-expansion/pots-media-catalog-live-2026-12-25.json"),
            File("docs/design/media-expansion/pots-media-catalog-live-2026-12-25.json"),
            File("../../docs/design/media-expansion/pots-media-catalog-live-2026-12-25.json"),
        )
        val found = candidates.firstOrNull { it.isFile }
        assertNotNull(found, "fixture not found; tried: " + candidates.joinToString { it.absolutePath })
        return found.readText()
    }

    private fun model(id: String): MediaModel = catalog.first { it.id == id }

    private fun resolve(
        id: String,
        requested: Map<String, String> = emptyMap(),
        skipAxes: Set<String> = emptySet(),
        inputs: MediaMinimalDefaults.RequestInputs = MediaMinimalDefaults.RequestInputs(),
    ): MediaMinimalDefaults.Plan = MediaMinimalDefaults.resolve(model(id), requested, skipAxes, inputs)

    // --- image ---

    @Test
    fun gptImage26NeverGetsHighByDefault() {
        val plan = resolve("gpt-image-2-6")
        assertTrue(plan.isValid, plan.errors.toString())
        assertEquals("low", plan.opts["quality"])
        assertEquals("low", plan.opts["complexity"])
        assertEquals("1K", plan.opts["resolution"])
        assertEquals("flare", plan.opts["tier"])
        assertEquals("text-to-image", plan.opts["mode"])
        assertFalse(plan.opts.values.any { it.equals("high", ignoreCase = true) }, plan.opts.toString())
    }

    @Test
    fun gptImage26ExplicitQualityAndResolutionSurvive() {
        val plan = resolve("gpt-image-2-6", mapOf("quality" to "high", "resolution" to "4K"))
        assertTrue(plan.isValid, plan.errors.toString())
        assertEquals("high", plan.opts["quality"])
        assertEquals("4K", plan.opts["resolution"])
        assertEquals("low", plan.opts["complexity"])
    }

    @Test
    fun gptImage2ResolvesCheapestTierCombination() {
        val plan = resolve("gpt-image-2")
        assertTrue(plan.isValid, plan.errors.toString())
        assertEquals("1K", plan.opts["resolution"])
        assertEquals("text-to-image", plan.opts["mode"])
        assertEquals("1:1", plan.opts["aspect_ratio"])
        assertEquals(0.53, model("gpt-image-2").tierPrice(plan.opts))
    }

    @Test
    fun referenceSkipsModeAxisSoProviderCanInjectEditRoute() {
        val plan = resolve("gpt-image-2", skipAxes = setOf("mode"))
        assertTrue(plan.isValid, plan.errors.toString())
        assertFalse("mode" in plan.opts, plan.opts.toString())
        assertEquals("1K", plan.opts["resolution"])
    }

    @Test
    fun gptImage26BadOptionValueIsRejectedBeforeSubmit() {
        val plan = resolve("gpt-image-2-6", mapOf("quality" to "ultra"))
        assertFalse(plan.isValid)
        assertTrue(plan.opts.isEmpty())
        assertTrue(plan.errors.single().contains("ultra"), plan.errors.toString())
    }

    // --- video ---

    @Test
    fun veo31ResolvesCheapestLite720pTier() {
        val plan = resolve("veo-3.1")
        assertTrue(plan.isValid, plan.errors.toString())
        assertEquals("lite", plan.opts["tier"])
        assertEquals("720p", plan.opts["resolution"])
        assertEquals("4", plan.opts["duration"])
        assertEquals(16.97, model("veo-3.1").tierPrice(plan.opts))
    }

    @Test
    fun veo31ExplicitResolutionSurvives() {
        val plan = resolve("veo-3.1", mapOf("resolution" to "1080p"))
        assertTrue(plan.isValid, plan.errors.toString())
        assertEquals("1080p", plan.opts["resolution"])
        assertEquals("lite", plan.opts["tier"])
        assertEquals("4", plan.opts["duration"])
    }

    @Test
    fun klingVideoResolvesCheapestStd5sWithoutAudio() {
        val plan = resolve("kling-v3.0")
        assertTrue(plan.isValid, plan.errors.toString())
        assertEquals("std", plan.opts["mode"])
        assertEquals("5", plan.opts["duration"])
        assertEquals("false", plan.opts["audio"])
        assertEquals(42.7, model("kling-v3.0").tierPrice(plan.opts))
    }

    @Test
    fun klingVideoExplicitProAndLongerDurationSurvive() {
        val plan = resolve("kling-v3.0", mapOf("mode" to "pro", "duration" to "10"))
        assertTrue(plan.isValid, plan.errors.toString())
        assertEquals("pro", plan.opts["mode"])
        assertEquals("10", plan.opts["duration"])
        assertEquals("false", plan.opts["audio"])
    }

    @Test
    fun klingVideoExplicitSoundKeepsCheapestMatchingCombination() {
        val plan = resolve("kling-v3.0", mapOf("mode" to "pro", "audio" to "true"))
        assertTrue(plan.isValid, plan.errors.toString())
        assertEquals("pro", plan.opts["mode"])
        assertEquals("true", plan.opts["audio"])
        assertEquals("5", plan.opts["duration"])
    }

    // --- music ---

    @Test
    fun sunoResolvesCheapestStandardMode() {
        val plan = resolve("suno")
        assertTrue(plan.isValid, plan.errors.toString())
        assertEquals("v6", plan.opts["version"])
        assertEquals("false", plan.opts["max_mode"])
        assertEquals("", plan.opts["personaModel"])
        assertEquals(6.6, model("suno").tierPrice(plan.opts))
    }

    @Test
    fun sunoExplicitVersionSurvives() {
        val plan = resolve("suno", mapOf("version" to "v6.1"))
        assertTrue(plan.isValid, plan.errors.toString())
        assertEquals("v6.1", plan.opts["version"])
        assertEquals("false", plan.opts["max_mode"])
    }

    @Test
    fun sunoExplicitMaxModeIsKept() {
        val plan = resolve("suno", mapOf("version" to "v6", "max_mode" to "true"))
        assertTrue(plan.isValid, plan.errors.toString())
        assertEquals("true", plan.opts["max_mode"])
        assertEquals("v6", plan.opts["version"])
    }

    @Test
    fun elevenlabsMusicResolvesCheapestShortestTrack() {
        val plan = resolve("elevenlabs-music")
        assertTrue(plan.isValid, plan.errors.toString())
        assertEquals("10", plan.opts["duration"])
        assertEquals("mp3", plan.opts["output_format"])
        assertEquals(10.0, model("elevenlabs-music").tierPrice(plan.opts))
    }

    @Test
    fun musicUnknownVersionIsRejected() {
        val plan = resolve("suno", mapOf("version" to "v99"))
        assertFalse(plan.isValid)
        assertTrue(plan.opts.isEmpty())
    }

    // --- TTS ---

    @Test
    fun elevenlabsTtsResolvesCheapestTurboEngine() {
        val plan = resolve("elevenlabs-v4-tts")
        assertTrue(plan.isValid, plan.errors.toString())
        assertEquals("turbo", plan.opts["engine"])
    }

    @Test
    fun elevenlabsTtsExplicitEngineAndVoiceSurvive() {
        val plan = resolve("elevenlabs-v4-tts", mapOf("engine" to "v4", "voice" to "Rachel"))
        assertTrue(plan.isValid, plan.errors.toString())
        assertEquals("v4", plan.opts["engine"])
        assertEquals("Rachel", plan.opts["voice"])
    }

    @Test
    fun ttsAggregatorResolvesCheapestEngineTier() {
        val plan = resolve("tts")
        assertTrue(plan.isValid, plan.errors.toString())
        assertEquals("turbo", plan.opts["engine"])
        assertEquals(7.54, model("tts").tierPrice(plan.opts))
    }

    @Test
    fun unknownOptionKeyIsRejected() {
        val plan = resolve("gpt-4o-mini-tts", mapOf("quality" to "high"))
        assertFalse(plan.isValid)
        assertTrue(plan.opts.isEmpty())
        assertTrue(plan.errors.single().contains("quality"), plan.errors.toString())
    }

    // --- route compatibility: no input → text route, input → input route ---

    @Test
    fun qwenImageModelsWithoutReferencePickTextRoute() {
        for (id in listOf("qwen-image-2-1", "qwen3-image")) {
            val plan = resolve(id)
            assertTrue(plan.isValid, "$id: ${plan.errors}")
            assertTrue(plan.opts["mode"] != "image-to-image", "$id: ${plan.opts}")
            assertEquals("1K", plan.opts["resolution"], "$id: ${plan.opts}")
            assertTrue(MediaMinimalDefaults.routeCompatible(model(id), plan.opts), "$id: ${plan.opts}")
        }
        val qwen = resolve("qwen-image-2-1")
        assertEquals("text-to-image", qwen.opts["mode"])
        assertEquals(2.93, model("qwen-image-2-1").tierPrice(qwen.opts))
    }

    @Test
    fun qwenImageModelsWithReferencePickEditRoute() {
        val withInputs = MediaMinimalDefaults.RequestInputs(hasImage = true)
        val plan = resolve("qwen-image-2-1", inputs = withInputs)
        assertTrue(plan.isValid, plan.errors.toString())
        assertEquals("image-to-image", plan.opts["mode"])
        assertEquals(2.51, model("qwen-image-2-1").tierPrice(plan.opts))
        val qwen3 = resolve("qwen3-image", inputs = withInputs)
        assertEquals("image-to-image", qwen3.opts["mode"])
        // generate_image leaves mode to the provider when a reference rides the job.
        val skipped = resolve("qwen-image-2-1", skipAxes = setOf("mode"), inputs = withInputs)
        assertTrue(skipped.isValid, skipped.errors.toString())
        assertFalse("mode" in skipped.opts, skipped.opts.toString())
        assertEquals("1K", skipped.opts["resolution"])
    }

    @Test
    fun viduQ3WithoutReferencePicksTextRoute() {
        val plan = resolve("vidu-q3")
        assertTrue(plan.isValid, plan.errors.toString())
        assertEquals("text-to-video", plan.opts["input"])
        assertEquals(20.11, model("vidu-q3").tierPrice(plan.opts))
        assertTrue(MediaMinimalDefaults.routeCompatible(model("vidu-q3"), plan.opts))
    }

    @Test
    fun viduQ3WithImageUrlPicksImageRoute() {
        val plan = resolve("vidu-q3", mapOf("image_url" to "https://example.com/frame.png"))
        assertTrue(plan.isValid, plan.errors.toString())
        assertEquals("image-to-video", plan.opts["input"])
        assertEquals(16.2, model("vidu-q3").tierPrice(plan.opts))
    }

    @Test
    fun seedance25WithoutReferenceNeverPicksWithVideoOrSentinelDuration() {
        val plan = resolve("seedance-2.5")
        assertTrue(plan.isValid, plan.errors.toString())
        assertEquals("without-video", plan.opts["video_input"])
        assertEquals("480p", plan.opts["resolution"])
        assertEquals("4", plan.opts["duration"])
        assertFalse("-1" in plan.opts.values, plan.opts.toString())
        assertFalse("with-video" in plan.opts.values, plan.opts.toString())
        assertEquals(15.84, model("seedance-2.5").tierPrice(plan.opts))
        assertTrue(MediaMinimalDefaults.routeCompatible(model("seedance-2.5"), plan.opts))
    }

    @Test
    fun seedance25WithVideoInputPicksWithVideoWithoutSentinelDuration() {
        val plan = MediaMinimalDefaults.resolve(
            model("seedance-2.5"),
            inputs = MediaMinimalDefaults.RequestInputs(hasVideo = true),
        )
        assertTrue(plan.isValid, plan.errors.toString())
        assertEquals("with-video", plan.opts["video_input"])
        assertEquals("480p", plan.opts["resolution"])
        assertEquals("4", plan.opts["duration"])
        assertFalse("-1" in plan.opts.values, plan.opts.toString())
        assertEquals(9.62, model("seedance-2.5").tierPrice(plan.opts))
    }

    @Test
    fun seedance26WithoutReferenceNeverPicksWithVideoOrSentinelDuration() {
        val plan = resolve("seedance-2.6")
        assertTrue(plan.isValid, plan.errors.toString())
        assertEquals("without-video", plan.opts["video_input"])
        assertEquals("4", plan.opts["duration"])
        assertEquals("720p", plan.opts["resolution"])
        assertFalse("-1" in plan.opts.values, plan.opts.toString())
        assertFalse("with-video" in plan.opts.values, plan.opts.toString())
        assertEquals(180.0, model("seedance-2.6").tierPrice(plan.opts))
        assertTrue(MediaMinimalDefaults.routeCompatible(model("seedance-2.6"), plan.opts))
    }

    @Test
    fun explicitInputOnlyRouteWithoutInputIsRejectedBeforeSubmit() {
        val vidu = resolve("vidu-q3", mapOf("input" to "image-to-video"))
        assertFalse(vidu.isValid)
        assertTrue(vidu.opts.isEmpty())
        assertTrue(vidu.errors.single().contains("image input"), vidu.errors.toString())

        val qwen = resolve("qwen-image-2-1", mapOf("mode" to "image-to-image"))
        assertFalse(qwen.isValid)
        assertTrue(qwen.errors.single().contains("image input"), qwen.errors.toString())
    }

    @Test
    fun unavailableOptionValueIsRejectedBeforeSubmit() {
        // `duration=-1` is only available with a video reference; default axes cannot carry it.
        val plan = resolve("seedance-2.5", mapOf("duration" to "-1"))
        assertFalse(plan.isValid)
        assertTrue(plan.opts.isEmpty())
        assertTrue(plan.errors.single().contains("duration") || plan.errors.single().contains("video_input"), plan.errors.toString())

        // With the required input and axis the same explicit value is accepted.
        val explicitOk = resolve(
            "seedance-2.5",
            mapOf("video_input" to "with-video", "duration" to "-1", "video_url" to "https://example.com/clip.mp4"),
        )
        assertTrue(explicitOk.isValid, explicitOk.errors.toString())
        assertEquals("-1", explicitOk.opts["duration"])
        assertEquals("with-video", explicitOk.opts["video_input"])
    }

    @Test
    fun everyModelResolvesRouteCompatibleOptsForEachInputAvailability() {
        // Guard across the whole fixture: whatever the inputs, the resolved opts
        // only use options that are available under the selected axes and only a
        // route those inputs can satisfy; a model whose every route needs an
        // input refuses with a clear error instead of picking an unreachable route.
        val scenarios = listOf(
            "no-input" to MediaMinimalDefaults.RequestInputs(),
            "image" to MediaMinimalDefaults.RequestInputs(hasImage = true),
            "video" to MediaMinimalDefaults.RequestInputs(hasVideo = true),
            "image+video" to MediaMinimalDefaults.RequestInputs(hasImage = true, hasVideo = true),
        )
        var resolvedCount = 0
        var inputGatedCount = 0
        for (m in catalog) {
            for ((label, inputs) in scenarios) {
                val plan = MediaMinimalDefaults.resolve(m, inputs = inputs)
                if (!plan.isValid) {
                    assertTrue(m.operations.isNotEmpty(), "${m.id} [$label]: ${plan.errors}")
                    inputGatedCount++
                    continue
                }
                for ((key, value) in plan.opts) {
                    val def = m.params.firstOrNull { it.key == key }
                    assertNotNull(def, "${m.id} [$label]: unknown resolved key $key")
                    if (def.options.isNotEmpty()) {
                        val option = def.options.firstOrNull { it.value == value }
                        assertNotNull(option, "${m.id} [$label]: $key=$value not in options")
                        for ((axis, allowed) in option.availableWhen) {
                            val effective = plan.opts[axis] ?: m.params.firstOrNull { it.key == axis }?.defaultValue
                            assertTrue(
                                effective != null && effective in allowed,
                                "${m.id} [$label]: $key=$value unavailable (needs $axis in $allowed, got $effective)",
                            )
                        }
                    }
                }
                assertTrue(
                    MediaMinimalDefaults.routeCompatible(m, plan.opts, inputs),
                    "${m.id} [$label]: route not compatible with inputs (${plan.opts})",
                )
                resolvedCount++
            }
        }
        assertTrue(resolvedCount >= 700, "expected most models to resolve, got $resolvedCount")
        assertTrue(inputGatedCount > 0, "expected some input-gated models to refuse without input")
    }
}
