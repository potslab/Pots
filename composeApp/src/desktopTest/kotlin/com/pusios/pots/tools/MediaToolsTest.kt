package com.pusios.pots.tools

import com.pusios.pots.data.AppSettings
import com.pusios.pots.data.MemoryStore
import com.pusios.pots.data.TaskStore
import com.pusios.pots.mcp.McpServerManager
import com.pusios.pots.media.MediaJobRequest
import com.pusios.pots.media.MediaJobState
import com.pusios.pots.media.MediaJobStatus
import com.pusios.pots.media.MediaModel
import com.pusios.pots.media.MediaPriceQuote
import com.pusios.pots.media.MediaProvider
import com.pusios.pots.media.PlusVibeMediaProvider
import com.pusios.pots.media.setInstanceMediaAudioModelId
import com.pusios.pots.media.setInstanceMediaAudioMusicModelId
import com.pusios.pots.media.setInstanceMediaAudioTtsModelId
import com.pusios.pots.media.setInstanceMediaImageModelId
import com.pusios.pots.media.setInstanceMediaVideoModelId
import com.pusios.pots.network.tools.Tool
import com.pusios.pots.ui.potsik.PotsikStage
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Wiring of the agent media tools against the live catalog fixture and a
 * recording mock provider (no real generation, no `/api/media/generate`).
 * Covers music/TTS tools, minimal-price defaults in the tool path, explicit
 * overrides, rejected unsupported opts, the provider body and skill/tool set
 * registration.
 */
class MediaToolsTest {

    private val providerWithCatalog = PlusVibeMediaProvider()

    private val catalog: List<MediaModel> by lazy { providerWithCatalog.parseCatalog(loadFixture()) }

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

    private class RecordingProvider(
        private val catalog: List<MediaModel>,
        private val priceRub: Double = 42.5,
        private val resultUrls: List<String> = listOf("https://cdn.example/result.mp3"),
    ) : MediaProvider {
        val submitted = mutableListOf<MediaJobRequest>()
        var listCalls = 0

        override suspend fun listModels(apiKey: String): List<MediaModel> {
            listCalls++
            return catalog
        }

        override suspend fun quotePrice(apiKey: String, request: MediaJobRequest): MediaPriceQuote = MediaPriceQuote(priceRub)

        override suspend fun submitJob(apiKey: String, request: MediaJobRequest): MediaJobState {
            submitted += request
            return MediaJobState(
                jobId = "job-${submitted.size}",
                status = MediaJobStatus.Success,
                model = request.model,
                resultUrls = resultUrls,
                priceRub = priceRub,
            )
        }

        override suspend fun pollJob(apiKey: String, jobId: String): MediaJobState = error("pollJob must not be needed for a synchronous success")

        override suspend fun downloadResult(apiKey: String, url: String): ByteArray = ByteArray(0)
    }

    private fun settings(): AppSettings = AppSettings(MapSettings())

    private suspend fun Tool.call(args: Map<String, Any>): Map<*, *> = execute(args) as Map<*, *>

    // --- generate_music ---

    @Test
    fun generateMusicUsesSettingsModelAndMinimalSunoOptions() = runTest {
        val app = settings()
        app.setInstanceMediaAudioMusicModelId("inst", "suno")
        val provider = RecordingProvider(catalog)
        val tool = MediaTools.generateMusicTool(app, { "test-key" }, { "inst" }, provider)

        val result = tool.call(mapOf("prompt" to "lo-fi song о дожде"))

        assertEquals(true, result["success"], result.toString())
        val req = provider.submitted.single()
        assertEquals("suno", req.model)
        assertEquals("v6", req.opts["version"])
        assertEquals("false", req.opts["max_mode"])
        assertEquals("", req.opts["personaModel"])
        assertEquals("suno", result["model"])
        assertEquals("job-1", result["jobId"])
        assertEquals(42.5, result["costRub"])
        assertEquals("Success", result["status"])
        assertTrue((result["markdown"] as String).contains("https://cdn.example/result.mp3"), result["markdown"].toString())
        assertTrue((result["hint"] as String).isNotBlank())

        // The provider receives the minimal opts in the actual wire body.
        val body = providerWithCatalog.buildGenerateBody(req)
        val bodyOpts = body["opts"]!!.jsonObject
        assertEquals("v6", bodyOpts["version"]!!.jsonPrimitive.contentOrNull)
        assertEquals("false", bodyOpts["max_mode"]!!.jsonPrimitive.contentOrNull)
        assertEquals("lo-fi song о дожде", body["prompt"]!!.jsonPrimitive.contentOrNull)
    }

    @Test
    fun generateMusicPassesExplicitSupportedArgs() = runTest {
        val app = settings()
        app.setInstanceMediaAudioMusicModelId("inst", "suno")
        val provider = RecordingProvider(catalog)
        val tool = MediaTools.generateMusicTool(app, { "test-key" }, { "inst" }, provider)

        val result = tool.call(
            mapOf(
                "prompt" to "песня о дожде",
                "style" to "lo-fi",
                "title" to "Дождь",
                "instrumental" to true,
            ),
        )

        assertEquals(true, result["success"], result.toString())
        val opts = provider.submitted.single().opts
        assertEquals("lo-fi", opts["style"])
        assertEquals("Дождь", opts["title"])
        assertEquals("true", opts["instrumental"])
        assertEquals("v6", opts["version"])
    }

    @Test
    fun generateMusicFallsBackToLegacyAudioModel() = runTest {
        val app = settings()
        app.setInstanceMediaAudioModelId("inst", "suno")
        val provider = RecordingProvider(catalog)
        val tool = MediaTools.generateMusicTool(app, { "test-key" }, { "inst" }, provider)

        val result = tool.call(mapOf("prompt" to "трек"))

        assertEquals(true, result["success"], result.toString())
        assertEquals("suno", provider.submitted.single().model)
    }

    @Test
    fun generateMusicFallsBackToCatalogDefaultWhenSettingsBlank() = runTest {
        val app = settings()
        val provider = RecordingProvider(catalog)
        val tool = MediaTools.generateMusicTool(app, { "k" }, { "inst" }, provider)

        val result = tool.call(mapOf("prompt" to "трек"))

        assertEquals(true, result["success"], result.toString())
        assertEquals("suno", provider.submitted.single().model)
    }

    @Test
    fun generateMusicRejectsWrongFlowModelWithoutSubmit() = runTest {
        val app = settings()
        app.setInstanceMediaAudioMusicModelId("inst", "gpt-4o-mini-tts")
        val provider = RecordingProvider(catalog)
        val tool = MediaTools.generateMusicTool(app, { "k" }, { "inst" }, provider)

        val result = tool.call(mapOf("prompt" to "трек"))

        assertEquals(false, result["success"])
        assertTrue((result["error"] as String).contains("not a music", ignoreCase = true), result["error"].toString())
        assertTrue(provider.submitted.isEmpty())
    }

    @Test
    fun generateMusicRejectsUnknownCatalogModelWithoutSubmit() = runTest {
        val app = settings()
        app.setInstanceMediaAudioMusicModelId("inst", "no-such-model")
        val provider = RecordingProvider(catalog)
        val tool = MediaTools.generateMusicTool(app, { "k" }, { "inst" }, provider)

        val result = tool.call(mapOf("prompt" to "трек"))

        assertEquals(false, result["success"])
        assertTrue((result["error"] as String).contains("not in the provider catalog"), result["error"].toString())
        assertTrue(provider.submitted.isEmpty())
    }

    @Test
    fun generateMusicRejectsUnsupportedOptionBeforeSubmit() = runTest {
        val app = settings()
        app.setInstanceMediaAudioMusicModelId("inst", "suno")
        val provider = RecordingProvider(catalog)
        val tool = MediaTools.generateMusicTool(app, { "k" }, { "inst" }, provider)

        val result = tool.call(mapOf("prompt" to "песня", "lyrics" to "слова песни"))

        assertEquals(false, result["success"])
        assertTrue((result["error"] as String).contains("lyrics"), result["error"].toString())
        assertTrue(provider.submitted.isEmpty())
    }

    @Test
    fun generateMusicReportsEmptyCatalogWithoutSubmit() = runTest {
        val app = settings()
        val provider = RecordingProvider(emptyList())
        val tool = MediaTools.generateMusicTool(app, { "k" }, { "inst" }, provider)

        val result = tool.call(mapOf("prompt" to "трек"))

        assertEquals(false, result["success"])
        assertTrue((result["error"] as String).contains("music model"), result["error"].toString())
        assertTrue(provider.submitted.isEmpty())
    }

    // --- generate_speech ---

    @Test
    fun generateSpeechUsesTtsModelAndCheapestEngine() = runTest {
        val app = settings()
        app.setInstanceMediaAudioTtsModelId("inst", "elevenlabs-v4-tts")
        val provider = RecordingProvider(catalog, resultUrls = listOf("https://cdn.example/speech.mp3"))
        val tool = MediaTools.generateSpeechTool(app, { "k" }, { "inst" }, provider)

        val result = tool.call(mapOf("text" to "Привет, мир", "voice" to "Rachel"))

        assertEquals(true, result["success"], result.toString())
        val req = provider.submitted.single()
        assertEquals("elevenlabs-v4-tts", req.model)
        assertEquals("Привет, мир", req.prompt)
        assertEquals("turbo", req.opts["engine"])
        assertEquals("Rachel", req.opts["voice"])
        assertEquals("elevenlabs-v4-tts", result["model"])
        assertEquals(42.5, result["costRub"])
        assertTrue((result["markdown"] as String).contains("https://cdn.example/speech.mp3"), result["markdown"].toString())
    }

    @Test
    fun generateSpeechFallsBackToLegacyModelAndPromptAlias() = runTest {
        val app = settings()
        app.setInstanceMediaAudioModelId("inst", "gpt-4o-mini-tts")
        val provider = RecordingProvider(catalog, resultUrls = listOf("https://cdn.example/voice.mp3"))
        val tool = MediaTools.generateSpeechTool(app, { "k" }, { "inst" }, provider)

        val result = tool.call(mapOf("prompt" to "Текст озвучки"))

        assertEquals(true, result["success"], result.toString())
        val req = provider.submitted.single()
        assertEquals("gpt-4o-mini-tts", req.model)
        assertEquals("Текст озвучки", req.prompt)
    }

    @Test
    fun generateSpeechRejectsMusicModelWithoutSubmit() = runTest {
        val app = settings()
        app.setInstanceMediaAudioTtsModelId("inst", "suno")
        val provider = RecordingProvider(catalog)
        val tool = MediaTools.generateSpeechTool(app, { "k" }, { "inst" }, provider)

        val result = tool.call(mapOf("text" to "Привет"))

        assertEquals(false, result["success"])
        assertTrue((result["error"] as String).contains("not a speech", ignoreCase = true), result["error"].toString())
        assertTrue(provider.submitted.isEmpty())
    }

    @Test
    fun generateSpeechRejectsLocalTtsModelWithoutSubmit() = runTest {
        val app = settings()
        app.setInstanceMediaAudioTtsModelId("inst", "local:system")
        val provider = RecordingProvider(catalog)
        val tool = MediaTools.generateSpeechTool(app, { "k" }, { "inst" }, provider)

        val result = tool.call(mapOf("text" to "Привет"))

        assertEquals(false, result["success"])
        assertTrue((result["error"] as String).contains("Local TTS", ignoreCase = true), result["error"].toString())
        assertTrue(provider.submitted.isEmpty())
    }

    // --- generate_image / generate_video ---

    @Test
    fun generateImageNeverSendsHighByDefault() = runTest {
        val app = settings()
        app.setInstanceMediaImageModelId("inst", "gpt-image-2-6")
        val provider = RecordingProvider(catalog, resultUrls = listOf("https://cdn.example/pic.png"))
        val tool = MediaTools.generateImageTool(app, { "k" }, { "inst" }, provider)

        val result = tool.call(mapOf("prompt" to "кот на крыше"))

        assertEquals(true, result["success"], result.toString())
        val req = provider.submitted.single()
        assertEquals("gpt-image-2-6", req.model)
        assertEquals("low", req.opts["quality"])
        assertEquals("1K", req.opts["resolution"])
        assertFalse(req.opts.values.any { it.equals("high", ignoreCase = true) }, req.opts.toString())
        assertEquals(42.5, result["costRub"])
        assertTrue((result["markdown"] as String).contains("https://cdn.example/pic.png"))

        val bodyOpts = providerWithCatalog.buildGenerateBody(req)["opts"]!!.jsonObject
        assertEquals("low", bodyOpts["quality"]!!.jsonPrimitive.contentOrNull)
        assertEquals("1K", bodyOpts["resolution"]!!.jsonPrimitive.contentOrNull)
    }

    @Test
    fun generateImagePreservesExplicitHighQuality() = runTest {
        val app = settings()
        app.setInstanceMediaImageModelId("inst", "gpt-image-2-6")
        val provider = RecordingProvider(catalog, resultUrls = listOf("https://cdn.example/pic.png"))
        val tool = MediaTools.generateImageTool(app, { "k" }, { "inst" }, provider)

        val result = tool.call(mapOf("prompt" to "кот", "quality" to "high", "resolution" to "4K"))

        assertEquals(true, result["success"], result.toString())
        val opts = provider.submitted.single().opts
        assertEquals("high", opts["quality"])
        assertEquals("4K", opts["resolution"])
    }

    @Test
    fun generateImageRejectsUnsupportedOptionValueBeforeSubmit() = runTest {
        val app = settings()
        app.setInstanceMediaImageModelId("inst", "gpt-image-2-6")
        val provider = RecordingProvider(catalog)
        val tool = MediaTools.generateImageTool(app, { "k" }, { "inst" }, provider)

        val result = tool.call(mapOf("prompt" to "кот", "quality" to "ultra"))

        assertEquals(false, result["success"])
        assertTrue((result["error"] as String).contains("ultra"), result["error"].toString())
        assertTrue(provider.submitted.isEmpty())
    }

    @Test
    fun generateImageWithReferenceLeavesModeToProvider() = runTest {
        val app = settings()
        app.setInstanceMediaImageModelId("inst", "gpt-image-2")
        val provider = RecordingProvider(catalog, resultUrls = listOf("https://cdn.example/edit.png"))
        val tool = MediaTools.generateImageTool(app, { "k" }, { "inst" }, provider)

        val result = tool.call(mapOf("prompt" to "сделай теплее", "reference_image" to "https://example.com/photo.png"))

        assertEquals(true, result["success"], result.toString())
        val req = provider.submitted.single()
        assertEquals(1, req.references.size)
        assertFalse("mode" in req.opts, req.opts.toString())
        val bodyOpts = providerWithCatalog.buildGenerateBody(req)["opts"]!!.jsonObject
        assertEquals("image-to-image", bodyOpts["mode"]!!.jsonPrimitive.contentOrNull)
        assertEquals("1K", bodyOpts["resolution"]!!.jsonPrimitive.contentOrNull)
    }

    @Test
    fun generateVideoResolvesMinimalVeoOptionsAndPreservesResolution() = runTest {
        val app = settings()
        app.setInstanceMediaVideoModelId("inst", "veo-3.1")
        val provider = RecordingProvider(catalog, resultUrls = listOf("https://cdn.example/video.mp4"))
        val tool = MediaTools.generateVideoTool(app, { "k" }, { "inst" }, provider)

        val first = tool.call(mapOf("prompt" to "закат"))
        assertEquals(true, first["success"], first.toString())
        val minimal = provider.submitted[0].opts
        assertEquals("lite", minimal["tier"])
        assertEquals("720p", minimal["resolution"])
        assertEquals("4", minimal["duration"])

        val second = tool.call(mapOf("prompt" to "закат", "resolution" to "1080p"))
        assertEquals(true, second["success"], second.toString())
        val explicit = provider.submitted[1].opts
        assertEquals("1080p", explicit["resolution"])
        assertEquals("lite", explicit["tier"])
    }

    @Test
    fun generateVideoViduPicksTextRouteWithoutImageAndImageRouteWithIt() = runTest {
        val app = settings()
        app.setInstanceMediaVideoModelId("inst", "vidu-q3")
        val provider = RecordingProvider(catalog, resultUrls = listOf("https://cdn.example/video.mp4"))
        val tool = MediaTools.generateVideoTool(app, { "k" }, { "inst" }, provider)

        val text = tool.call(mapOf("prompt" to "закат"))
        assertEquals(true, text["success"], text.toString())
        val textReq = provider.submitted[0]
        assertEquals("text-to-video", textReq.opts["input"])
        assertEquals("540p", textReq.opts["resolution"])
        assertEquals("5", textReq.opts["duration"])
        assertEquals(42.5, text["costRub"])
        val bodyOpts = providerWithCatalog.buildGenerateBody(textReq)["opts"]!!.jsonObject
        assertEquals("text-to-video", bodyOpts["input"]!!.jsonPrimitive.contentOrNull)
        assertEquals("540p", bodyOpts["resolution"]!!.jsonPrimitive.contentOrNull)

        val withImage = tool.call(mapOf("prompt" to "закат", "image_url" to "https://example.com/frame.png"))
        assertEquals(true, withImage["success"], withImage.toString())
        val imageReq = provider.submitted[1]
        assertEquals("image-to-video", imageReq.opts["input"])
        assertEquals("https://example.com/frame.png", imageReq.opts["image_url"])
        assertEquals("540p", imageReq.opts["resolution"])
    }

    @Test
    fun generateImageInputGatedModelWithoutReferenceFailsBeforeSubmit() = runTest {
        val app = settings()
        app.setInstanceMediaImageModelId("inst", "recraft")
        val provider = RecordingProvider(catalog)
        val tool = MediaTools.generateImageTool(app, { "k" }, { "inst" }, provider)

        val result = tool.call(mapOf("prompt" to "кот"))

        assertEquals(false, result["success"])
        assertTrue((result["error"] as String).contains("image input"), result["error"].toString())
        assertTrue(provider.submitted.isEmpty())
    }

    // --- list_media_models / enhance_prompt ---

    @Test
    fun listMediaModelsFiltersMusicTtsAndQuery() = runTest {
        val provider = RecordingProvider(catalog)
        val tool = MediaTools.listModelsTool({ "k" }, provider)

        val music = tool.execute(mapOf("kind" to "music")) as List<*>
        assertTrue(music.isNotEmpty())
        assertTrue(music.all { (it as Map<*, *>)["kind"] == "music" }, music.take(3).toString())

        val tts = tool.execute(mapOf("kind" to "tts")) as List<*>
        assertTrue(tts.isNotEmpty())
        assertTrue(tts.all { (it as Map<*, *>)["task"] == "tts" }, tts.take(3).toString())

        val queried = tool.execute(mapOf("query" to "suno")) as List<*>
        assertTrue(queried.isNotEmpty())
        assertTrue(queried.all { ((it as Map<*, *>)["model"] as String).contains("suno", ignoreCase = true) }, queried.toString())
    }

    @Test
    fun enhancePromptUsesTargetTemplateAndAddsNoQualityWords() = runTest {
        val tool = MediaTools.enhancePromptTool()

        val music = tool.call(mapOf("prompt" to "лоуфай бит", "target" to "music"))
        assertEquals(true, music["success"])
        assertEquals("music", music["target"])
        val musicPrompt = music["prompt"] as String
        assertTrue(musicPrompt.contains("музык"), musicPrompt)
        assertFalse(musicPrompt.contains("photorealistic", ignoreCase = true), musicPrompt)
        assertFalse(musicPrompt.contains("high quality", ignoreCase = true), musicPrompt)
        assertTrue((music["note"] as String).contains("agent"), music["note"].toString())

        val tts = tool.call(mapOf("prompt" to "Привет, запятая, мир", "target" to "tts"))
        assertEquals("tts", tts["target"])
        assertTrue((tts["prompt"] as String).contains("озвуч"), tts["prompt"].toString())

        val defaulted = tool.call(mapOf("prompt" to "кот"))
        assertEquals("image", defaulted["target"])
        assertTrue((defaulted["prompt"] as String).contains("изображения"), defaulted["prompt"].toString())

        val bad = tool.call(mapOf("prompt" to "кот", "target" to "audio"))
        assertEquals(false, bad["success"])
    }

    // --- registration ---

    @Test
    fun toolInfosIncludeNewMediaToolsAsUserToggleableDefaults() {
        val infos = MediaTools.toolInfos().associateBy { it.id }
        for (id in listOf(MediaTools.ID_GENERATE_MUSIC, MediaTools.ID_GENERATE_SPEECH)) {
            val info = infos[id]
            assertNotNull(info, "missing ToolInfo for $id")
            assertTrue(info.isEnabled, "$id must be enabled by default")
            assertTrue(info.userToggleable, "$id must be user-toggleable")
        }
    }

    @Test
    fun agentToolSetRegistersMusicAndSpeechByDefaultAndRespectsToggle() {
        val app = settings()
        fun names() = buildAgentToolSet(
            appSettings = app,
            memoryStore = MemoryStore(app),
            taskStore = TaskStore(app),
            mcpServerManager = McpServerManager(app),
            potsikStage = PotsikStage(),
        ).map { it.schema.name }.toSet()

        val defaultNames = names()
        assertTrue(MediaTools.ID_GENERATE_MUSIC in defaultNames, defaultNames.toString())
        assertTrue(MediaTools.ID_GENERATE_SPEECH in defaultNames, defaultNames.toString())

        app.setToolEnabled(MediaTools.ID_GENERATE_MUSIC, false)
        val toggled = names()
        assertFalse(MediaTools.ID_GENERATE_MUSIC in toggled)
        assertTrue(MediaTools.ID_GENERATE_SPEECH in toggled)
    }
}
