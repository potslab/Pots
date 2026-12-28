package com.pusios.pots.ui.tts

import com.pusios.pots.data.Service
import com.pusios.pots.media.CloudTtsSettings
import com.pusios.pots.media.DEFAULT_POLL_MAX_MS
import com.pusios.pots.media.DEFAULT_POLL_START_MS
import com.pusios.pots.media.MediaJobRequest
import com.pusios.pots.media.MediaJobStatus
import com.pusios.pots.media.MediaLog
import com.pusios.pots.media.MediaModel
import com.pusios.pots.media.MediaProvider
import com.pusios.pots.media.buildCloudTtsOpts
import com.pusios.pots.media.cloudTtsVoiceParameter
import com.pusios.pots.media.mediaProviderFor
import com.pusios.pots.media.resolveCloudTtsVoice
import com.pusios.pots.media.runMediaJob
import com.pusios.pots.ui.media.MediaAudioEngine
import com.pusios.pots.ui.media.createMediaAudioEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** Polling interval while a cloud utterance is being played. */
const val CLOUD_TTS_AUDIO_POLL_MS: Long = 40L

/** How long playback may take to report `isPlaying` before it is treated as silent. */
const val CLOUD_TTS_START_GRACE_MS: Long = 1_000L

/** What the Cloud voice «test» button says. */
const val CLOUD_TTS_TEST_PHRASE = "Привет! Я Потсик. Так звучит облачный голос."

/**
 * Cloud speech: synthesizes each utterance through the Cloud TTS provider
 * chosen in the settings (PlusVibe / GPTunnel family — anything with the
 * `supportsTts` capability), downloads the audio and plays it through the
 * in-app [MediaAudioEngine].
 *
 * The target is re-read from [settingsSnapshot] on every call, so a change in
 * the settings screen reaches the next sentence. Nothing is cached across
 * configuration changes: the provider catalog is fetched lazily per
 * instance+model and kept for the lifetime of this engine, which `App`
 * recreates whenever the engine/service/model/voice changes.
 *
 * Cancellation: [stop] bumps [stopGeneration] and cancels the in-flight
 * synthesis job; the poll loop checks the generation between attempts, and
 * playback is paused before the engine is released.
 */
class CloudTextToSpeech(
    private val settingsSnapshot: () -> CloudTtsSettings?,
    private val providerFor: (Service) -> MediaProvider? = ::mediaProviderFor,
    private val audioEngineFactory: () -> MediaAudioEngine = ::createMediaAudioEngine,
    private val pollStartMs: Long = DEFAULT_POLL_START_MS,
    private val pollMaxMs: Long = DEFAULT_POLL_MAX_MS,
    private val audioPollMs: Long = CLOUD_TTS_AUDIO_POLL_MS,
    private val startGraceMs: Long = CLOUD_TTS_START_GRACE_MS,
) : PotsTextToSpeech {

    @Volatile
    private var stops = 0

    @Volatile
    private var closed = false

    @Volatile
    private var activePlayback: MediaAudioEngine? = null

    @Volatile
    private var activeJob: Job? = null

    /** One playback engine per instance: loaded before each piece, released after it. */
    private var audioEngine: MediaAudioEngine? = null

    private fun audio(): MediaAudioEngine = audioEngine ?: audioEngineFactory().also { audioEngine = it }

    /** Serializes utterances so `sayChunked` and concurrent callers play one after another. */
    private val utterance = Mutex()

    /** Catalog per `instance:model`, fetched on first synthesis of that target. */
    private val catalogCache = mutableMapOf<String, List<MediaModel>>()

    override val stopGeneration: Int get() = stops

    override val isAvailable: Boolean
        get() = !closed && settingsSnapshot() != null && playbackSupported

    private val playbackSupported: Boolean by lazy {
        runCatching { audio().isSupported }.getOrDefault(false)
    }

    override suspend fun say(text: String, flush: Boolean, interrupt: Boolean) {
        speak(text)
    }

    /**
     * Synthesizes and plays [text], blocking until the last piece finished (or
     * the utterance was stopped). Returns true when audio was produced; the
     * settings «test the voice» button reports the result, [say] stays silent.
     */
    suspend fun speak(text: String): Boolean {
        val chunks = chunkTextForCloudSpeech(text)
        if (chunks.isEmpty() || closed || !playbackSupported) return false
        return utterance.withLock {
            if (closed || settingsSnapshot() == null) return@withLock false
            val generation = stops
            coroutineScope {
                var produced = false
                val job = launch {
                    for (chunk in chunks) {
                        if (closed || stops != generation) return@launch
                        val bytes = try {
                            synthesize(chunk, generation)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            MediaLog.e("Cloud TTS synthesis failed: ${e.message}", e)
                            return@launch
                        } ?: return@launch
                        if (closed || stops != generation) return@launch
                        if (!playAndWait(bytes, generation)) return@launch
                    }
                    produced = true
                }
                activeJob = job
                try {
                    job.join()
                } finally {
                    if (activeJob === job) activeJob = null
                }
                produced
            }
        }
    }

    override fun stop() {
        stops += 1
        runCatching { activePlayback?.pause() }
        activeJob?.cancel()
    }

    override fun close() {
        closed = true
        stop()
        catalogCache.clear()
        audioEngine?.let { runCatching { it.release() } }
        audioEngine = null
    }

    /** One synthesis request: catalog → voice key/voice → job → downloaded audio bytes. */
    private suspend fun synthesize(text: String, generation: Int): ByteArray? {
        val target = settingsSnapshot() ?: return null
        val provider = providerFor(target.service) ?: run {
            MediaLog.w("Cloud TTS: no media provider for ${target.service.id}")
            return null
        }
        val catalog = catalogFor(target, provider)
        val model = catalog.firstOrNull { it.id == target.model } ?: run {
            MediaLog.w("Cloud TTS: model ${target.model} is not in the catalog")
            return null
        }
        val voiceParam = model.cloudTtsVoiceParameter() ?: run {
            MediaLog.w("Cloud TTS: model ${model.id} has no selectable voice")
            return null
        }
        val voice = resolveCloudTtsVoice(model, target.voice) ?: run {
            MediaLog.w("Cloud TTS: model ${model.id} offers no voices")
            return null
        }
        val request = MediaJobRequest(
            model = model.id,
            prompt = text,
            opts = buildCloudTtsOpts(model, voiceParam.key, voice),
            idempotencyKey = newIdempotencyKey(),
        )
        MediaLog.d("Cloud TTS: model=${request.model} voice=${voiceParam.key}=$voice chars=${text.length}")
        val job = runMediaJob(
            provider = provider,
            apiKey = target.apiKey,
            request = request,
            model = model,
            pollStartMs = pollStartMs,
            pollMaxMs = pollMaxMs,
            isCancelled = { closed || stops != generation },
        )
        if (closed || stops != generation) return null
        if (job.status != MediaJobStatus.Success) {
            MediaLog.w("Cloud TTS job failed: status=${job.status} fail=${job.failMsg}")
            return null
        }
        val url = job.resultUrls.firstOrNull() ?: run {
            MediaLog.w("Cloud TTS job succeeded without a result URL")
            return null
        }
        return provider.downloadResult(target.apiKey, url)
    }

    private suspend fun catalogFor(target: CloudTtsSettings, provider: MediaProvider): List<MediaModel> {
        val key = "${target.instanceId}:${target.model}"
        catalogCache[key]?.let { return it }
        val fresh = provider.listModels(target.apiKey)
        catalogCache[key] = fresh
        return fresh
    }

    /**
     * Loads and plays [bytes], returning when playback ends, the utterance is
     * stopped or the engine is closed. The audio engine is released in all
     * cases; a platform without an embedded player logs and returns quietly.
     * Returns true only when the piece was played to its end.
     */
    private suspend fun playAndWait(bytes: ByteArray, generation: Int): Boolean {
        val audio = audio()
        var completed = false
        try {
            if (!audio.isSupported) {
                MediaLog.w("Cloud TTS: playback is not supported on this platform")
                return false
            }
            audio.load(bytes)
            activePlayback = audio
            if (closed || stops != generation) return false
            audio.play()
            var seenPlaying = false
            var waitedMs = 0L
            while (true) {
                if (closed || stops != generation) {
                    runCatching { audio.pause() }
                    return false
                }
                if (audio.isPlaying) {
                    seenPlaying = true
                } else if (seenPlaying || waitedMs >= startGraceMs) {
                    break
                }
                delay(audioPollMs)
                waitedMs += audioPollMs
            }
            completed = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MediaLog.e("Cloud TTS playback failed: ${e.message}", e)
        } finally {
            if (activePlayback === audio) activePlayback = null
            runCatching { audio.release() }
        }
        return completed
    }

    @OptIn(ExperimentalUuidApi::class)
    private fun newIdempotencyKey(): String = Uuid.random().toString()
}
