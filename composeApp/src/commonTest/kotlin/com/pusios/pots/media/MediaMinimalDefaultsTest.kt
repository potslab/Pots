package com.pusios.pots.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Pure rules of the agent minimal-price defaults: explicit opts are validated,
 * cheapest tiers/options win, and the catalog default (`high`) never leaks in.
 */
class MediaMinimalDefaultsTest {

    private fun select(key: String, default: String? = null, vararg options: String) = MediaParamDef(
        key = key,
        label = key,
        type = "select",
        defaultValue = default,
        options = options.map { MediaCapValue(it, it) },
    )

    private fun pricedSelect(key: String, default: String?, vararg options: Pair<String, Double>) = MediaParamDef(
        key = key,
        label = key,
        type = "select",
        defaultValue = default,
        options = options.map { (value, price) -> MediaCapValue(value, value, price) },
    )

    private fun model(
        id: String = "m",
        kind: MediaKind = MediaKind.Image,
        params: List<MediaParamDef>,
        tiers: List<MediaTierPrice> = emptyList(),
    ) = MediaModel(id = id, kind = kind, params = params, tiers = tiers)

    @Test
    fun cheapestTierAndCheapestOptionsWin() {
        val m = model(
            id = "gpt-image-2-6",
            params = listOf(
                select("aspect_ratio", "16:9", "1:1", "16:9"),
                pricedSelect("resolution", "1K", "1K" to 2.0, "2K" to 18.0, "4K" to 18.0),
                select("quality", "high", "low", "medium", "high"),
                select("complexity", "high", "low", "medium", "high"),
            ),
            tiers = listOf(
                MediaTierPrice("2K", 18.0, mapOf("resolution" to setOf("2K"))),
                MediaTierPrice("1K", 2.0, mapOf("resolution" to setOf("1K"))),
            ),
        )
        val plan = MediaMinimalDefaults.resolve(m)
        assertTrue(plan.isValid)
        assertEquals("1K", plan.opts["resolution"])
        assertEquals("low", plan.opts["quality"])
        assertEquals("low", plan.opts["complexity"])
        assertFalse(plan.opts.values.any { it.equals("high", ignoreCase = true) }, plan.opts.toString())
    }

    @Test
    fun explicitQualityAndResolutionArePreserved() {
        val m = model(
            params = listOf(
                pricedSelect("resolution", "1K", "1K" to 2.0, "2K" to 18.0, "4K" to 18.0),
                select("quality", "high", "low", "medium", "high"),
            ),
        )
        val plan = MediaMinimalDefaults.resolve(m, mapOf("quality" to "high", "resolution" to "4K"))
        assertTrue(plan.isValid)
        assertEquals("high", plan.opts["quality"])
        assertEquals("4K", plan.opts["resolution"])
    }

    @Test
    fun unknownKeyAndUnsupportedValueAreRejectedBeforeSubmit() {
        val m = model(params = listOf(select("quality", "high", "low", "medium", "high")))
        val unknown = MediaMinimalDefaults.resolve(m, mapOf("foo" to "bar"))
        assertFalse(unknown.isValid)
        assertTrue(unknown.errors.single().contains("foo"), unknown.errors.toString())
        assertTrue(unknown.opts.isEmpty())

        val badValue = MediaMinimalDefaults.resolve(m, mapOf("quality" to "ultra"))
        assertFalse(badValue.isValid)
        assertTrue(badValue.errors.single().contains("ultra"), badValue.errors.toString())
        assertTrue(badValue.opts.isEmpty())
    }

    @Test
    fun explicitValueIsMatchedCaseInsensitivelyToCanonicalOption() {
        val m = model(params = listOf(select("quality", "low", "low", "high")))
        val plan = MediaMinimalDefaults.resolve(m, mapOf("quality" to "HIGH"))
        assertTrue(plan.isValid)
        assertEquals("high", plan.opts["quality"])
    }

    @Test
    fun booleanTierConditionPinsTheCheaperFalse() {
        val m = model(
            params = listOf(
                select("version", "v6", "v6", "v6.1"),
                MediaParamDef("max_mode", "max", type = "bool", defaultValue = "false"),
            ),
            tiers = listOf(
                MediaTierPrice("max", 15.0, mapOf("version" to setOf("v6"), "max_mode" to setOf("true"))),
                MediaTierPrice("std", 6.0, mapOf("version" to setOf("v6"), "max_mode" to setOf("false"))),
            ),
        )
        val plan = MediaMinimalDefaults.resolve(m)
        assertTrue(plan.isValid)
        assertEquals("v6", plan.opts["version"])
        assertEquals("false", plan.opts["max_mode"])
    }

    @Test
    fun numericDurationPicksTheSmallestOption() {
        val m = model(kind = MediaKind.Video, params = listOf(select("duration", "8", "8", "4", "6")))
        val plan = MediaMinimalDefaults.resolve(m)
        assertTrue(plan.isValid)
        assertEquals("4", plan.opts["duration"])
    }

    @Test
    fun skippedAxesAreNotFilledOrMatchedFromTiers() {
        val m = model(
            params = listOf(select("mode", "text-to-image", "text-to-image", "image-to-image")),
            tiers = listOf(MediaTierPrice("t", 1.0, mapOf("mode" to setOf("text-to-image")))),
        )
        val plan = MediaMinimalDefaults.resolve(m, skipAxes = setOf("mode"))
        assertTrue(plan.isValid)
        assertFalse("mode" in plan.opts)
    }

    @Test
    fun unavailableOptionIsSkippedAndSentinelDurationIsNotMinimal() {
        val m = model(
            kind = MediaKind.Video,
            params = listOf(
                select("video_input", "without-video", "without-video", "with-video"),
                MediaParamDef(
                    key = "duration",
                    label = "duration",
                    type = "select",
                    defaultValue = "5",
                    options = listOf(
                        MediaCapValue("-1", "-1", availableWhen = mapOf("video_input" to setOf("with-video"))),
                        MediaCapValue("5", "5", availableWhen = mapOf("video_input" to setOf("with-video"))),
                        MediaCapValue("10", "10", availableWhen = mapOf("video_input" to setOf("with-video"))),
                    ),
                ),
            ),
        )
        val plan = MediaMinimalDefaults.resolve(m)
        assertTrue(plan.isValid, plan.errors.toString())
        assertEquals("without-video", plan.opts["video_input"])
        assertFalse("duration" in plan.opts, plan.opts.toString())

        val withVideo = MediaMinimalDefaults.resolve(m, inputs = MediaMinimalDefaults.RequestInputs(hasVideo = true))
        assertTrue(withVideo.isValid, withVideo.errors.toString())
        assertEquals("with-video", withVideo.opts["video_input"])
        assertEquals("5", withVideo.opts["duration"])
    }

    @Test
    fun routePredicateRejectsImageRouteWithoutImageInput() {
        val m = model(
            params = listOf(select("mode", "text-to-image", "text-to-image", "image-to-image")),
            tiers = listOf(MediaTierPrice("edit", 1.0, mapOf("mode" to setOf("image-to-image")))),
        )
        val plan = MediaMinimalDefaults.resolve(m)
        assertTrue(plan.isValid, plan.errors.toString())
        assertEquals("text-to-image", plan.opts["mode"])
        assertFalse(MediaMinimalDefaults.routeCompatible(m, mapOf("mode" to "image-to-image")))
        assertTrue(
            MediaMinimalDefaults.routeCompatible(
                m,
                mapOf("mode" to "image-to-image"),
                MediaMinimalDefaults.RequestInputs(hasImage = true),
            ),
        )
        val explicit = MediaMinimalDefaults.resolve(m, mapOf("mode" to "image-to-image"))
        assertFalse(explicit.isValid)
        assertTrue(explicit.errors.single().contains("image input"), explicit.errors.toString())
    }

    @Test
    fun modelWithoutPriceAxesGetsNoInventedOptions() {
        val m = model(params = listOf(MediaParamDef("style", "Стиль", type = "text"), MediaParamDef("bpm", "BPM", type = "number")))
        val plan = MediaMinimalDefaults.resolve(m)
        assertTrue(plan.isValid)
        assertTrue(plan.opts.isEmpty(), plan.opts.toString())
    }
}
