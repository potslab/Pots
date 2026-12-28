package com.pusios.pots.ui.tts

import com.pusios.pots.data.Service
import com.pusios.pots.media.CloudTtsSettings
import com.pusios.pots.media.MediaCapValue
import com.pusios.pots.media.MediaJobRequest
import com.pusios.pots.media.MediaJobState
import com.pusios.pots.media.MediaJobStatus
import com.pusios.pots.media.MediaKind
import com.pusios.pots.media.MediaModel
import com.pusios.pots.media.MediaParamDef
import com.pusios.pots.media.MediaPriceQuote
import com.pusios.pots.media.MediaProvider
import com.pusios.pots.ui.media.MediaAudioEngine
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Cloud TTS engine against a fake provider and a fake audio engine: quote,
 * submit, poll, download and playback are all synthetic — no network, no
 * sound, no paid calls.
 */
class CloudTextToSpeechTest {

    private val syntheticAudio = "ID3-synthetic-cloud-tts".encodeToByteArray()

    private fun voiceParam(
        key: String = "voice",
        vararg values: String,
        type: String = "select",
        default: String? = null,
    ) = MediaParamDef(
        key = key,
        label = key,
        type = type,
        defaultValue = default,
        options = values.map { MediaCapValue(it) },
    )

    private fun model(
        id: String = "gpt-4o-mini-tts",
        unit: String? = "за 1000 символов",
        vararg extra: MediaParamDef,
    ) = MediaModel(
        id = id,
        kind = MediaKind.Audio,
        unit = unit,
        task = "tts",
        params = listOf(voiceParam(values = arrayOf("alloy", "nova"), default = "nova")) + extra.toList(),
    )

    private val withMp3Format = MediaParamDef(
        key = "response_format",
        label = "Format",
        type = "select",
        options = listOf(MediaCapValue("wav"), MediaCapValue("mp3")),
    )

    private class FakeProvider(private val audioBytes: ByteArray) : MediaProvider {
        override val supportsTts: Boolean = true
        var catalog: List<MediaModel> = emptyList()
        var listModelsCalls = 0
        var listModelsError: Exception? = null
        var submitError: Exception? = null
        val quoteRequests = mutableListOf<MediaJobRequest>()
        val submitRequests = mutableListOf<MediaJobRequest>()
        val downloadUrls = mutableListOf<String>()
        var pollStates: ArrayDeque<MediaJobState> = ArrayDeque(emptyList())
        var pollCalls = 0
        var onPoll: ((Int) -> Unit)? = null
        var onDownload: (() -> Unit)? = null

        /** Default sequence: two Processing answers, then Success with one result URL. */
        fun defaultPolling() {
            pollStates = ArrayDeque(
                listOf(
                    MediaJobState(jobId = "job-1", status = MediaJobStatus.Processing),
                    MediaJobState(jobId = "job-1", status = MediaJobStatus.Processing),
                    MediaJobState(jobId = "job-1", status = MediaJobStatus.Success, resultUrls = listOf("https://cdn.test/tts.mp3")),
                ),
            )
        }

        override suspend fun listModels(apiKey: String): List<MediaModel> {
            listModelsCalls++
            listModelsError?.let { throw it }
            return catalog
        }

        override suspend fun quotePrice(apiKey: String, request: MediaJobRequest): MediaPriceQuote {
            quoteRequests += request
            return MediaPriceQuote(priceRub = 0.5, quoteId = "mq-1")
        }

        override suspend fun submitJob(apiKey: String, request: MediaJobRequest): MediaJobState {
            submitRequests += request
            submitError?.let { throw it }
            return MediaJobState(jobId = "job-1", status = MediaJobStatus.Submitting)
        }

        override suspend fun pollJob(apiKey: String, jobId: String): MediaJobState {
            pollCalls++
            onPoll?.invoke(pollCalls)
            return pollStates.removeFirstOrNull()
                ?: MediaJobState(jobId = jobId, status = MediaJobStatus.Success, resultUrls = listOf("https://cdn.test/tts.mp3"))
        }

        override suspend fun downloadResult(apiKey: String, url: String): ByteArray {
            downloadUrls += url
            onDownload?.invoke()
            return audioBytes
        }
    }

    private class FakeAudioEngine(
        override val isSupported: Boolean = true,
        private val playingPolls: Int = 2,
    ) : MediaAudioEngine {
        var loadedBytes: ByteArray? = null
        var playCalls = 0
        var pauseCalls = 0
        var releaseCalls = 0
        var failOnLoad = false
        var onPlay: (() -> Unit)? = null
        private var pollsLeft = 0

        override val durationMs: Long = 1_000L
        override val positionMs: Long = 0L
        override val isPlaying: Boolean
            get() = if (pollsLeft > 0) {
                pollsLeft -= 1
                true
            } else {
                false
            }

        override fun load(bytes: ByteArray) {
            if (failOnLoad) error("cannot decode")
            loadedBytes = bytes
        }

        override fun play() {
            playCalls += 1
            pollsLeft = playingPolls
            onPlay?.invoke()
        }

        override fun pause() {
            pauseCalls += 1
            pollsLeft = 0
        }

        override fun seek(positionMs: Long) = Unit

        override fun release() {
            releaseCalls += 1
            pollsLeft = 0
        }
    }

    private fun target(
        service: Service = Service.PlusVibe,
        model: String = "gpt-4o-mini-tts",
        voice: String = "alloy",
    ) = CloudTtsSettings(
        instanceId = "plusvibe",
        service = service,
        apiKey = "test-key",
        model = model,
        voice = voice,
    )

    private fun engine(
        provider: MediaProvider,
        snapshot: () -> CloudTtsSettings?,
        audio: FakeAudioEngine = FakeAudioEngine(),
    ) = CloudTextToSpeech(
        settingsSnapshot = snapshot,
        providerFor = { provider },
        audioEngineFactory = { audio },
        pollStartMs = 10L,
        pollMaxMs = 20L,
        audioPollMs = 5L,
        startGraceMs = 50L,
    )

    @Test
    fun sayQuotesSubmitsPollsDownloadsAndPlaysThroughTheFakeProvider() = runTest {
        val provider = FakeProvider(syntheticAudio).also {
            it.catalog = listOf(model(extra = arrayOf(withMp3Format)))
            it.defaultPolling()
        }
        val audio = FakeAudioEngine()
        val engine = engine(provider, { target() }, audio)

        assertTrue(engine.isAvailable)
        engine.say("Привет, Потсик!")

        assertEquals(1, provider.listModelsCalls)
        assertEquals(1, provider.quoteRequests.size, "metered TTS model is quoted before submit")
        val submit = provider.submitRequests.single()
        assertEquals("gpt-4o-mini-tts", submit.model)
        assertEquals("Привет, Потсик!", submit.prompt)
        assertEquals("alloy", submit.opts["voice"])
        assertEquals("mp3", submit.opts["response_format"], "mp3 requested when the model offers it")
        assertEquals("mq-1", submit.quoteId)
        assertEquals(0.5, submit.maxPriceRub)
        assertNotNull(submit.idempotencyKey)
        assertEquals(3, provider.pollCalls)
        assertEquals("https://cdn.test/tts.mp3", provider.downloadUrls.single())

        assertEquals(syntheticAudio.toList(), audio.loadedBytes?.toList())
        assertEquals(1, audio.playCalls)
        assertEquals(1, audio.releaseCalls)
        assertEquals(0, engine.stopGeneration)
    }

    @Test
    fun fixedPriceModelSubmitsWithoutAQuote() = runTest {
        val provider = FakeProvider(syntheticAudio).also {
            it.catalog = listOf(model(unit = "за файл"))
            it.defaultPolling()
        }
        val engine = engine(provider, { target() })

        assertTrue(engine.speak("Привет"))

        assertEquals(0, provider.quoteRequests.size)
        assertEquals(1, provider.submitRequests.size)
        assertEquals(null, provider.submitRequests.single().quoteId)
    }

    @Test
    fun savedVoiceMissingFromCatalogFallsBackToTheModelDefault() = runTest {
        val provider = FakeProvider(syntheticAudio).also {
            it.catalog = listOf(model())
            it.defaultPolling()
        }
        val engine = engine(provider, { target(voice = "gone-voice") })

        assertTrue(engine.speak("Привет"))

        assertEquals("nova", provider.submitRequests.single().opts["voice"])
    }

    @Test
    fun failedJobReturnsQuietlyWithoutDownloadOrPlayback() = runTest {
        val provider = FakeProvider(syntheticAudio).also {
            it.catalog = listOf(model())
            it.pollStates = ArrayDeque(
                listOf(MediaJobState(jobId = "job-1", status = MediaJobStatus.Processing), MediaJobState(jobId = "job-1", status = MediaJobStatus.Fail, failMsg = "upstream")),
            )
        }
        val audio = FakeAudioEngine()
        val engine = engine(provider, { target() }, audio)

        assertFalse(engine.speak("Привет"))

        assertTrue(provider.downloadUrls.isEmpty())
        assertEquals(0, audio.playCalls)
        assertNull(audio.loadedBytes)
    }

    @Test
    fun providerErrorIsReportedAsFailureAndNeverThrows() = runTest {
        val provider = FakeProvider(syntheticAudio).also {
            it.catalog = listOf(model())
            it.submitError = IllegalStateException("network down")
        }
        val audio = FakeAudioEngine()
        val engine = engine(provider, { target() }, audio)

        assertFalse(engine.speak("Привет"))
        assertEquals(0, audio.playCalls)
        assertEquals(0, provider.pollCalls)
    }

    @Test
    fun modelWithoutSelectableVoiceIsNeverSubmitted() = runTest {
        val provider = FakeProvider(syntheticAudio).also {
            it.catalog = listOf(
                MediaModel(
                    id = "gpt-4o-mini-tts",
                    kind = MediaKind.Audio,
                    task = "tts",
                    params = listOf(
                        MediaParamDef(key = "voice_id", label = "Voice", type = "text"),
                        MediaParamDef(key = "dialogue", label = "Dialogue", type = "select", options = emptyList()),
                    ),
                ),
            )
        }
        val engine = engine(provider, { target() })

        assertFalse(engine.speak("Привет"))
        assertTrue(provider.submitRequests.isEmpty())
    }

    @Test
    fun missingModelInCatalogProducesNoRequest() = runTest {
        val provider = FakeProvider(syntheticAudio).also { it.catalog = emptyList() }
        val engine = engine(provider, { target() })

        assertFalse(engine.speak("Привет"))
        assertEquals(1, provider.listModelsCalls)
        assertTrue(provider.submitRequests.isEmpty())
    }

    @Test
    fun catalogIsCachedForTheEngineTargetAcrossUtterances() = runTest {
        val provider = FakeProvider(syntheticAudio).also {
            it.catalog = listOf(model())
            it.defaultPolling()
        }
        val audio = FakeAudioEngine()
        val engine = engine(provider, { target() }, audio)

        assertTrue(engine.speak("Раз"))
        assertTrue(engine.speak("Два"))

        assertEquals(1, provider.listModelsCalls)
        assertEquals(2, provider.submitRequests.size)
        assertEquals(2, audio.playCalls)
    }

    @Test
    fun longTextIsSplitIntoCloudSizedRequests() = runTest {
        val provider = FakeProvider(syntheticAudio).also {
            it.catalog = listOf(model())
            it.defaultPolling()
        }
        val audio = FakeAudioEngine()
        val engine = engine(provider, { target() }, audio)
        val longText = (1..3).joinToString(" ") { "Предложение $it " + "слово ".repeat(80).trim() + "." }

        assertTrue(engine.speak(longText))

        val prompts = provider.submitRequests.map { it.prompt }
        assertTrue(prompts.size >= 2, "long text is chunked, got ${prompts.size} request(s)")
        assertTrue(prompts.all { it.length <= MAX_CLOUD_SPEECH_CHUNK_CHARS }, "prompts: ${prompts.map { it.length }}")
        assertEquals(3, prompts.sumOf { prompt -> Regex("Предложение \\d").findAll(prompt).count() })
        assertEquals(prompts.size, audio.playCalls)
    }

    @Test
    fun stopWhilePollingAbortsAndPreventsDownloadAndPlayback() = runTest {
        val provider = FakeProvider(syntheticAudio).also {
            it.catalog = listOf(model())
            it.pollStates = ArrayDeque(List(20) { MediaJobState(jobId = "job-1", status = MediaJobStatus.Processing) })
        }
        val audio = FakeAudioEngine()
        var engine: CloudTextToSpeech? = null
        provider.onPoll = { call -> if (call == 1) engine?.stop() }
        engine = engine(provider, { target() }, audio)

        assertFalse(engine.speak("Привет"))

        assertEquals(1, engine.stopGeneration)
        assertTrue(provider.downloadUrls.isEmpty())
        assertEquals(0, audio.playCalls)
        assertTrue(provider.pollCalls <= 2, "polling stopped after the first answer, got ${provider.pollCalls}")
    }

    @Test
    fun stopDuringFirstDownloadDropsTheRemainingChunks() = runTest {
        val provider = FakeProvider(syntheticAudio).also {
            it.catalog = listOf(model())
            it.defaultPolling()
        }
        val audio = FakeAudioEngine()
        var engine: CloudTextToSpeech? = null
        provider.onDownload = { engine?.stop() }
        engine = engine(provider, { target() }, audio)
        val longText = (1..4).joinToString(" ") { "Предложение $it " + "слово ".repeat(80).trim() + "." }

        assertFalse(engine.speak(longText))

        assertEquals(1, provider.submitRequests.size, "no second synthesis after stop")
        assertEquals(1, provider.downloadUrls.size)
        assertEquals(0, audio.playCalls)
    }

    @Test
    fun stopDuringPlaybackPausesTheEngineAndReleasesIt() = runTest {
        val provider = FakeProvider(syntheticAudio).also {
            it.catalog = listOf(model())
            it.defaultPolling()
        }
        val audio = FakeAudioEngine(playingPolls = 100)
        var engine: CloudTextToSpeech? = null
        audio.onPlay = { engine?.stop() }
        engine = engine(provider, { target() }, audio)

        assertFalse(engine.speak("Привет"))

        assertEquals(1, audio.playCalls)
        assertTrue(audio.pauseCalls >= 1)
        assertEquals(1, audio.releaseCalls)
        assertEquals(1, engine.stopGeneration)
    }

    @Test
    fun isAvailableNeedsAConfiguredTargetAndPlaybackSupport() = runTest {
        val provider = FakeProvider(syntheticAudio).also { it.catalog = listOf(model()) }

        assertFalse(engine(provider, { null }).isAvailable, "no configured target")
        assertFalse(engine(provider, { target() }, FakeAudioEngine(isSupported = false)).isAvailable, "no playback on this platform")
        assertTrue(engine(provider, { target() }).isAvailable)

        val unavailable = engine(provider, { target() }, FakeAudioEngine(isSupported = false))
        assertFalse(unavailable.speak("Привет"))
        assertEquals(0, provider.listModelsCalls, "no network when the engine is unavailable")
    }

    @Test
    fun closeReleasesEverythingAndRefusesFurtherSpeech() = runTest {
        val provider = FakeProvider(syntheticAudio).also {
            it.catalog = listOf(model())
            it.defaultPolling()
        }
        val audio = FakeAudioEngine()
        val engine = engine(provider, { target() }, audio)

        assertTrue(engine.speak("Привет"))
        assertEquals(1, audio.releaseCalls, "playback releases the engine when the piece ends")
        engine.close()

        assertFalse(engine.isAvailable)
        assertEquals(2, audio.releaseCalls, "close releases the retained playback engine once more")
        assertFalse(engine.speak("Ещё"))
        assertEquals(1, provider.submitRequests.size)
    }
}
