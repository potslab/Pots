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

    private fun resolve(id: String, requested: Map<String, String> = emptyMap(), skipAxes: Set<String> = emptySet()): MediaMinimalDefaults.Plan = MediaMinimalDefaults.resolve(model(id), requested, skipAxes)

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

    @Test
    fun everyTieredModelResolvesToItsCheapestTierOrLeavesOptionsValid() {
        // Guard across the whole fixture: no model ever resolves an unknown or
        // unsupported option, and a tiered model with no explicit opts never
        // resolves more expensive than its cheapest tier.
        var checkedTiers = 0
        for (m in catalog) {
            val plan = MediaMinimalDefaults.resolve(m)
            assertTrue(plan.isValid, "${m.id}: ${plan.errors}")
            for ((key, value) in plan.opts) {
                val def = m.params.firstOrNull { it.key == key }
                assertNotNull(def, "${m.id}: unknown resolved key $key")
                if (def.options.isNotEmpty()) {
                    assertTrue(def.options.any { it.value == value }, "${m.id}: $key=$value not in options")
                }
            }
            if (m.tiers.isNotEmpty()) {
                val minTier = m.tiers.mapNotNull { it.priceRub }.minOrNull() ?: continue
                val matching = m.tiers.filter { tier ->
                    tier.whenConditions.all { (key, values) -> plan.opts[key] in values }
                }
                val resolvedPrice = matching.mapNotNull { it.priceRub }.minOrNull() ?: continue
                assertTrue(resolvedPrice <= minTier + 1e-9, "${m.id}: resolved $resolvedPrice > cheapest tier $minTier (${plan.opts})")
                checkedTiers++
            }
        }
        assertTrue(checkedTiers >= 20, "expected tiered models checked, got $checkedTiers")
    }
}
