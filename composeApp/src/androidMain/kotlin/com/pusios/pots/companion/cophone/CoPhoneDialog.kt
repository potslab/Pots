package com.pusios.pots.companion.cophone

import android.content.Context
import android.util.Log
import com.pusios.pots.companion.CopotsApprovalRelay
import com.pusios.pots.companion.CopotsConfirmFrames
import com.pusios.pots.companion.CopotsConfirmRelay
import com.pusios.pots.companion.CopotsLook
import com.pusios.pots.companion.CopotsSpeechFeed
import com.pusios.pots.companion.CopotsSttRoute
import com.pusios.pots.companion.CopotsTurnGate
import com.pusios.pots.companion.CopotsTurnOutcome
import com.pusios.pots.companion.copotsSttRoute
import com.pusios.pots.companion.unavailableReason
import com.pusios.pots.data.Conversation
import com.pusios.pots.data.DataRepository
import com.pusios.pots.data.SttEngine
import com.pusios.pots.data.TtsEngine
import com.pusios.pots.handsfree.SttFallback
import com.pusios.pots.handsfree.sttRuntimeFacts
import com.pusios.pots.speech.sherpa.SherpaSttModels
import com.pusios.pots.speech.vosk.VoskModels
import com.pusios.pots.ui.chat.History
import com.pusios.pots.ui.chat.lastRenderedAssistant
import com.pusios.pots.ui.potsik.PotsikLook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.LinkedBlockingQueue

/**
 * The voice dialog between a bonded PotsCharm cube and the Pots agent.
 *
 * Adapted from the PixelTag `CoPhoneBridge` audio core (Apache-2.0): the
 * transport, framing and the sentence-streamed, paced Opus downlink follow
 * the reference, while PixelTag's companion engine is replaced by Pots' own
 * agent pipeline — a dialog continues the currently open chat,
 * the transcribed utterance is submitted with [DataRepository.ask] and the
 * reply is read back from [DataRepository.chatHistory]. Both the user line
 * and the reply therefore land in the phone's chat screen AND on the cube's
 * transcript as bubbles.
 *
 * Loop (the cube runs its own VAD and streams the mic while the dialog is
 * open):
 *   cube "dialog" / LISTEN_START -> [startDialog] (open capture window, new
 *                                   turn generation bound to the open chat)
 *   cube AUDIO_UP frames          -> [onAudioUp] (collect raw Opus)
 *   cube LISTEN_STOP              -> [stopDialog] -> decode -> the engine the
 *                                   app's settings name -> one turn
 *   turn reply                    -> TTS -> Opus -> AUDIO_DOWN, paced + bubbles
 *                                   (cloud speech as a fallback)
 *
 * Two rules from the D4 plan hold the whole loop together: an utterance is
 * recognized by exactly the engine `DataRepository.getSttEngine()` names (no
 * substitution, no cloud fallback), and a result that arrives after the link
 * dropped, an abort or a chat switch starts no turn at all ([CopotsTurnGate]).
 * An MCP confirmation raised during the turn is shown on the cube as the stock
 * prompt screen and answered back through [CopotsConfirmRelay].
 */
internal class CoPhoneDialog(
    context: Context,
    private val gatt: CoPhoneGatt,
    private val prefs: CoPhonePrefs,
    private val repository: DataRepository,
) {
    private val appCtx = context.applicationContext
    private val tts = CoPhoneTts(appCtx)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // One utterance, one turn: the generation the capture window opened under
    // and the chat it was spoken in (plan D4). A late transcription is dropped.
    private val turns = CopotsTurnGate()

    // The MCP confirmation currently shown on the cube, if any: forwarded once,
    // answered once, and only for the request the gate bound to this turn.
    private val confirms = CopotsConfirmRelay()
    private var confirmJob: Job? = null

    // The remote backend's approval for the running turn, shown on the same
    // prompt screen. Hermes holds the run until it is answered, so a turn whose
    // approval nobody sees never produces a reply at all.
    private val approvals = CopotsApprovalRelay()
    private var approvalJob: Job? = null

    /** The look last sent to the cube, so an unchanged one is not sent twice. */
    private var lastLookSent: PotsikLook? = null

    /** Follows the active agent's look while the link is up. */
    private var lookJob: Job? = null

    init {
        live = this
    }

    @Volatile
    private var peerMac: String? = null

    @Volatile
    private var dialogOpen = false

    private val opus = ArrayList<ByteArray>()

    /** Set when the turn is interrupted (ABORT) so the paced sender stops. */
    @Volatile
    private var abortAudio = false

    @Volatile
    private var turnRunning = false

    /** The agent turn in flight; ABORT cancels it. */
    @Volatile
    private var turnJob: Job? = null

    /** Generation of the speaker pipeline; stale loops exit on mismatch. */
    @Volatile
    private var audioGen = 0

    @Volatile
    private var speechStarted = false

    @Volatile
    private var realStarted = false

    // Sentence-streamed speech: completed sentences go here, a synth thread
    // turns each into Opus and a pace thread emits it at real time. SPEECH_END
    // is a sentinel, never null (LinkedBlockingQueue rejects null).
    private val speechQ = LinkedBlockingQueue<String>()
    private val playQ = LinkedBlockingQueue<Any>()

    private class SpeechChunk(val text: String, val packets: List<ByteArray>)

    private val playEnd = Any()
    private var synthThread: Thread? = null
    private var paceThread: Thread? = null

    // The cube's session list holds 9-char ids at most, while Pots
    // conversations are UUIDs: the wire gets short indices, mapped here.
    private val sessionIds = ArrayList<String>()

    // ---- wiring from the GATT listener -------------------------------------

    fun onConnected(mac: String) {
        peerMac = mac
        Log.i(TAG, "dialog: connected $mac")
        // Warm the chosen offline recognizer in the background so the first
        // utterance does not sit out the model load. The engine is the app's
        // own setting, read here and again at every START — never a companion
        // preference, never a default.
        val engine = repository.getSttEngine()
        if (copotsSttRoute(engine, sttFacts()) is CopotsSttRoute.Engine) {
            val model = if (engine == SttEngine.Neural) repository.getSttNeuralModel() else repository.getSttVoskModel()
            if (engine == SttEngine.Vosk) {
                Thread { runCatching { VoskModels.ensure(appCtx, model) } }.apply { isDaemon = true }.start()
            }
        }
        startConfirmRelay()
        watchLook()
    }

    fun sendLook() {
        if (peerMac == null) return
        val look = repository.potsikLookFlow.value
        if (look == lastLookSent) return  // the same look twice changes nothing on the cube
        lastLookSent = look
        for (frame in CopotsLook.frames(look)) sendText(frame)
        Log.i(TAG, "look: outfit ${look.outfit.name}")
    }

    /**
     * The active agent's look can be edited in the app while the cube is on:
     * the character follows the setting instead of waiting for a reconnect.
     */
    private fun watchLook() {
        lookJob?.cancel()
        lookJob = scope.launch {
            repository.potsikLookFlow.drop(1).collect { sendLook() }
        }
    }

    fun onDisconnected(mac: String) {
        if (peerMac == mac) {
            peerMac = null
            resetAudioState()
            stopConfirmRelay()
            lookJob?.cancel()
            lookJob = null
            lastLookSent = null  // a new link starts from the current look, not the old one
            Log.i(TAG, "dialog: disconnected $mac")
        }
    }

    fun onAudioUp(bytes: ByteArray) {
        if (!dialogOpen) return
        synchronized(opus) {
            if (opus.size < MAX_FRAMES) opus.add(bytes)
        }
    }

    fun onTextUp(text: String) {
        try {
            val o = JSONObject(text)
            when (o.optString("type")) {
                "dialog", "wake" -> {
                    Log.i(TAG, "dialog: start from the cube")
                    sendLook()
                    // The device and phone share the currently open conversation.
                    sendHistory()
                    // ...and the agents it may switch to (its VOL- menu), and the
                    // chats it may return to (its session list).
                    sendProfiles()
                    sendSessions()
                    startDialog()
                }

                "session_new" -> {
                    if (!turnRunning) newSession()
                    startDialog()
                }

                "sessions" -> sendSessions()

                // The cube's grid: the agents this app offers, plus its own
                // Settings cell. Sent with every snapshot so the roster is never
                // stale on a device that reconnected.
                "profiles" -> sendProfiles()

                "profile.select" -> selectAgent(o.optString("profile"))

                "session" -> switchSession(o.optString("id"))

                "set" -> {
                    prefs.ttsReplies = o.optInt("tts", 1) != 0
                    if (!prefs.ttsReplies) abortSpeech()
                }

                "text" -> {
                    val t = o.optString("text").trim()
                    if (t.isNotEmpty() && !turnRunning) {
                        val g = turns.begin(repository.currentConversationId.value)
                        sendStt(t)
                        runTurn(CopotsTurnOutcome.Turn(g, repository.currentConversationId.value, t))
                    }
                }

                // The cube's two buttons. Two questions can ride this frame: a
                // remote backend's approval for the running turn (Hermes stops
                // the run until the owner answers) and an MCP confirmation. The
                // approval is asked first — the run is blocked on it — and both
                // relays refuse a repeat, so a double press or a late answer
                // changes nothing.
                "prompt.reply" -> {
                    val reply = CopotsConfirmFrames.parseReply(text) ?: return
                    val answer = approvals.onReply(reply)
                    if (answer != null) {
                        Log.i(TAG, "approval: ${answer.choice} ${answer.id}")
                        scope.launch {
                            runCatching { repository.respondBackendApproval(answer.id, answer.choice) }
                        }
                        return
                    }
                    val id = confirms.onReply(reply)
                    if (id != null) {
                        Log.i(TAG, "mcp: ${if (reply.allowed) "allow" else "deny"} $id")
                        repository.respondMcpConfirmation(id, reply.allowed)
                    } else {
                        Log.i(TAG, "mcp: stale answer ignored")
                    }
                }

                else -> Unit
            }
        } catch (t: Throwable) {
            Log.w(TAG, "dialog: bad text frame", t)
        }
    }

    fun onCtrl(op: Int, rest: ByteArray) {
        when (op) {
            CoPhoneUuids.LISTEN_START -> startDialog()
            CoPhoneUuids.LISTEN_STOP -> stopDialog()
            CoPhoneUuids.ABORT -> abortSpeech()
            else -> Unit
        }
    }

    // ---- dialog -------------------------------------------------------------

    private fun newSession() {
        if (turnRunning) return
        runCatching { repository.startNewChat() }
        // The cube's chat list follows the fresh chat: without the snapshot its
        // picker would keep pointing at the chat that is no longer open. No
        // history here — the firmware already cleared the screen for the new
        // chat, and a transcript card would land on top of that.
        sendSessions()
        Log.i(TAG, "dialog: fresh chat for the voice session")
    }

    private fun startDialog() {
        if (peerMac == null) {
            Log.w(TAG, "dialog: listen with no peer")
            return
        }
        if (turnRunning && !abortAudio) {
            // The cube streams on its own VAD; while a turn is being answered
            // just drop the capture window instead of buffering a reply-to-be.
            return
        }
        abortAudio = false
        dialogOpen = true
        speechQ.clear()
        playQ.clear()
        synchronized(opus) { opus.clear() }
        // The utterance belongs to the chat that is open now: the generation
        // carries it, so a result arriving after a switch is not submitted here.
        turns.begin(repository.currentConversationId.value)
        // Proof of life for the cube side: the header flips to "слушаю" the
        // moment the phone is really in the loop.
        sendText(JSONObject().put("type", "state").put("state", "listen").toString())
        Log.i(TAG, "dialog: capture window open")
    }

    private fun stopDialog() {
        if (!dialogOpen) return
        dialogOpen = false
        val frames: List<ByteArray> = synchronized(opus) {
            val c = opus.toList()
            opus.clear()
            c
        }
        Log.i(TAG, "dialog: utterance end, ${frames.size} frames")
        if (frames.isEmpty()) {
            reArm()
            return
        }
        val generation = turns.current()
        Thread {
            // The link may have dropped, the turn been aborted or the chat
            // switched while the recognizer ran: that result starts no turn.
            when (val heard = recognize(frames)) {
                is Heard.Text -> when (val outcome = turns.accept(generation, heard.text)) {
                    CopotsTurnOutcome.Stale -> Log.i(TAG, "asr: stale result dropped")
                    CopotsTurnOutcome.Empty -> reArm(generation)  // unreachable: the text is not blank
                    is CopotsTurnOutcome.Turn -> {
                        Log.i(TAG, "asr: ${outcome.text.take(60)}")
                        sendStt(outcome.text)
                        runTurn(outcome)
                    }
                }

                // The engine ran and heard nothing. The cube says so instead of
                // silently going back to listening with no trace of the attempt.
                Heard.Silent -> {
                    Log.i(TAG, "asr: nothing heard (${frames.size} frames)")
                    sendStatus("Не расслышал. Повторите.")
                    reArm(generation)
                }

                // The chosen engine could not take this audio at all; the cube
                // already shows the reason that was sent with it.
                Heard.Refused -> reArm(generation)
            }
        }.apply { isDaemon = true }.start()
    }

    /** Interrupted from the cube: stop the turn and the speaker at once. */
    private fun abortSpeech() {
        abortAudio = true
        turnRunning = false
        dialogOpen = false
        turns.invalidate()  // a transcription still in flight starts no turn
        audioGen++
        runCatching { turnJob?.cancel() }
        turnJob = null
        try {
            speechQ.put(SPEECH_END)
        } catch (_: InterruptedException) {
        }
        runCatching { speechQ.clear() }
        runCatching { playQ.clear() }
        reapAudioThreads()
        Log.i(TAG, "dialog: aborted")
    }

    /** Re-open the capture window after an utterance produced no speech. */
    private fun reArm(generation: Long = turns.current()) {
        if (abortAudio) return
        // The window that answer belonged to is gone (link drop, abort, a newer
        // utterance): re-arming would open a microphone nobody is waiting for.
        if (generation != turns.current()) return
        synchronized(opus) { opus.clear() }
        speechQ.clear()
        playQ.clear()
        dialogOpen = true
        // The cube streams the mic on its own VAD, so "listen again" is only a
        // status line, not a mic re-arm.
        sendText(JSONObject().put("type", "state").put("state", "listen").toString())
    }

    /** What one recorded utterance became on the recognition side. */
    private sealed interface Heard {
        /** The engine's transcript. */
        data class Text(val text: String) : Heard

        /** The engine ran and heard nothing usable. */
        data object Silent : Heard

        /** The chosen engine could not run at all; the cube already shows why. */
        data object Refused : Heard
    }

    /**
     * Cube Opus -> PCM -> the engine the app's own settings name, and nothing else.
     *
     * The engine is read here, at every utterance, from
     * `DataRepository.getSttEngine()` — not from a companion preference and not
     * from a default. The owner may switch engines between utterances, and the
     * cube must hear the new one without a restart.
     *
     * A chosen engine that cannot take a recorded buffer (the platform
     * recognizer) or whose model is missing is reported to the cube as a status
     * and the utterance is dropped. The dialog never swaps in another engine and
     * never calls the cloud transcription endpoint on its own: a silent
     * substitution is exactly what the owner ruled out.
     */
    private fun recognize(frames: List<ByteArray>): Heard {
        val engine = repository.getSttEngine()
        val route = copotsSttRoute(engine, sttFacts())
        if (route is CopotsSttRoute.Unsupported) {
            Log.w(TAG, "asr: ${engine.name} cannot take the cube's audio")
            sendStatus(route.reason)
            return Heard.Refused
        }
        val pcm = CoPhoneOpus.decodeAll(frames)
        if (pcm == null || pcm.isEmpty()) {
            Log.w(TAG, "asr: decode fail ${CoPhoneOpus.lastError ?: "empty"}")
            sendStatus("Не разобрал аудио с кубика. Повторите.")
            return Heard.Refused
        }
        Log.i(TAG, "asr: ${engine.name} pcm=${pcm.size} rms=${rmsOf(pcm)}")
        val heard = when ((route as CopotsSttRoute.Engine).engine) {
            SttEngine.Vosk -> voskText(pcm)
            SttEngine.Neural -> neuralText(pcm)
            // Unreachable: copotsSttRoute never routes the platform recognizer here.
            SttEngine.System -> null
        }
        if (heard.isNullOrBlank()) return Heard.Silent
        return Heard.Text(heard)
    }

    /** The device's side of the engine decision, the same one the chat uses. */
    private fun sttFacts() = sttRuntimeFacts(repository.getSttNeuralModel())

    /** Vosk on the model the settings name; installed from the bundled asset on first use. */
    private fun voskText(pcm: ShortArray): String? {
        val model = repository.getSttVoskModel()
        if (!VoskModels.ready(model)) sendFiller("Гружу модель речи...")
        VoskModels.ensure(appCtx, model)
        return CoPhoneAsr.transcribe(pcm, model)
    }

    /** sherpa-onnx offline (GigaAM): one pass over the whole utterance. */
    private fun neuralText(pcm: ShortArray): String? {
        val model = repository.getSttNeuralModel()
        if (!SherpaSttModels.isInstalled(appCtx, model)) sendFiller("Гружу модель речи...")
        val recognizer = SherpaSttModels.recognizer(appCtx, model)
        if (recognizer == null) {
            sendStatus(unavailableReason(SttEngine.Neural, SttFallback.ModelMissing))
            return null
        }
        val samples = FloatArray(pcm.size) { pcm[it] / 32768f }
        return SherpaSttModels.transcribe(recognizer, samples)
    }

    private fun rmsOf(pcm: ShortArray): Int {
        var acc = 0.0
        for (s in pcm) acc += s.toDouble() * s
        return kotlin.math.sqrt(acc / pcm.size).toInt()
    }

    // ---- the agent turn -----------------------------------------------------

    private fun runTurn(turn: CopotsTurnOutcome.Turn) {
        if (turnRunning) {
            sendTextReply("Занят другим разговором, повтори через пару секунд.")
            return
        }
        turnRunning = true
        sendFiller("Думаю…")
        turnJob = scope.launch {
            // Speech starts on the first finished sentence and keeps up with the
            // rest of the answer. A remote backend (Hermes) streams one reply
            // over a minute and more: speaking only after the turn ended left the
            // cube silent for the whole wait, which is heard as a broken answer.
            val feed = CopotsSpeechFeed()
            var speaking = false
            try {
                // The reply that answers THIS request: the id of the last reply
                // already on screen is remembered, so an older answer is not read
                // out as this turn's (plan D4: no global "last assistant").
                val before = repository.chatHistory.value.lastRenderedAssistant()?.id
                if (prefs.ttsReplies) {
                    startSpeech()
                    speaking = true
                }
                val feeder = if (speaking) {
                    scope.launch {
                        repository.chatHistory.collect { rows ->
                            val row = rows.lastOrNull {
                                it.role == History.Role.ASSISTANT && it.id != before && it.content.isNotEmpty()
                            } ?: return@collect
                            for (s in feed.update(row.content)) {
                                runCatching { speechQ.put(s) }
                            }
                        }
                    }
                } else {
                    null
                }
                try {
                    repository.ask(turn.text, emptyList())
                } finally {
                    feeder?.cancel()
                }
                if (abortAudio) return@launch
                // The turn belongs to the chat it was spoken in: if the chat was
                // switched while the agent worked, its reply is not spoken here.
                if (!turns.replyBelongs(turn.generation, repository.currentConversationId.value)) {
                    Log.i(TAG, "turn: stale generation or another chat; reply not spoken")
                    return@launch
                }
                val reply = repository.chatHistory.value.lastRenderedAssistant()
                    ?.takeIf { it.id != before }
                    ?.content
                if (reply.isNullOrBlank() && !feed.started) {
                    reArm(turn.generation)
                    return@launch
                }
                if (speaking) {
                    for (s in feed.finish(reply ?: "")) {
                        runCatching { speechQ.put(s) }
                    }
                    finishSpeech()
                    speaking = false
                    // Nothing synthesized (engine missing, no voice): the cube
                    // still gets the answer as text instead of a stuck spinner.
                    if (!speechStarted) speakTranscript(reply ?: "")
                } else {
                    speak(cleanReply(reply ?: ""))
                }
                reArm(turn.generation)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                Log.w(TAG, "turn failed", t)
                sendTextReply("Ошибка: " + (t.message ?: "неизвестная").take(160))
                reArm(turn.generation)
            } finally {
                if (speaking) runCatching { finishSpeech() }
                turnRunning = false
            }
        }
    }

    /** Strip UI-only markup the cube cannot render. */
    private fun cleanReply(text: String): String {
        var t = text
        // Drop fenced code / pots-ui blocks entirely — they are screen-only.
        t = Regex("```[\\s\\S]*?```").replace(t, " ")
        return t.trim()
    }

    // ---- sentence-streamed, paced speech -----------------------------------

    /** Synthesize + pace the whole reply (batch of sentences). */
    private fun speak(reply: String) {
        val sentences = sentences(reply)
        if (sentences.isEmpty()) return
        if (!prefs.ttsReplies) {
            speakTranscript(reply)
            return
        }
        startSpeech()
        try {
            for (s in sentences) speechQ.put(s)
        } catch (_: InterruptedException) {
        }
        finishSpeech()
    }

    /**
     * The answer as text only: the cube shows it in bubbles and reads nothing.
     * Used when voice replies are switched off on the cube, and as a fallback
     * when the chosen engine produced no audio at all — a silent synth must not
     * leave the cube on a spinner until its own timeout.
     */
    private fun speakTranscript(reply: String) {
        val sentences = sentences(cleanReply(reply))
        if (sentences.isEmpty()) return
        sendTtsStart()
        for (s in sentences) sendSentenceBubble(s)
        sendTtsStop()
    }

    private fun startSpeech() {
        abortAudio = false
        speechStarted = false
        realStarted = false
        speechQ.clear()
        playQ.clear()
        val g = ++audioGen
        val s = Thread { synthLoop(g) }
        s.isDaemon = true
        synthThread = s
        s.start()
        val p = Thread { paceLoop(g) }
        p.isDaemon = true
        paceThread = p
        p.start()
    }

    /** End the turn: drain both stages, then tell the cube to stop speaking. */
    private fun finishSpeech() {
        try {
            speechQ.put(SPEECH_END)
        } catch (_: InterruptedException) {
        }
        val st = synthThread
        val pt = paceThread
        synthThread = null
        paceThread = null
        try {
            st?.join(8000)
        } catch (_: InterruptedException) {
        }
        try {
            pt?.join(60000)
        } catch (_: InterruptedException) {
        }
        if (speechStarted) sendTtsStop()
    }

    /** Stage 1 — synthesize each sentence to Opus, staying ahead of playback. */
    private fun synthLoop(g: Int) {
        try {
            while (true) {
                if (g != audioGen || abortAudio) break
                val s = try {
                    speechQ.take()
                } catch (_: InterruptedException) {
                    break
                }
                if (g != audioGen || abortAudio) break
                if (s == SPEECH_END) break
                val packets = synthSentence(s)
                if (g != audioGen || abortAudio) break
                playQ.put(SpeechChunk(s, packets))
            }
        } catch (_: InterruptedException) {
        }
        try {
            playQ.put(playEnd)
        } catch (_: InterruptedException) {
        }
    }

    /**
     * Stage 2 — pace: emit each sentence's bubble when its audio starts, then
     * push the Opus at the packet's own TOC duration with a small lead for the
     * cube's jitter buffer. Re-anchors after a pause so a late sentence is not
     * dumped into the queue at full speed.
     */
    private fun paceLoop(g: Int) {
        val prime = 180L
        var due = 0L
        try {
            while (true) {
                if (g != audioGen || abortAudio) break
                val item = try {
                    playQ.poll(2500, java.util.concurrent.TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    break
                }
                if (g != audioGen || abortAudio) break
                if (item == null) continue
                if (item === playEnd) break
                val chunk = item as SpeechChunk
                if (chunk.packets.isNotEmpty() && !speechStarted) {
                    speechStarted = true
                    sendTtsStart()
                }
                sendSentenceBubble(chunk.text)
                if (chunk.packets.isNotEmpty()) realStarted = true
                due = pacePackets(chunk.packets, due, prime, g)
            }
        } catch (_: InterruptedException) {
        }
    }

    private fun pacePackets(packets: List<ByteArray>, dueIn: Long, prime: Long, g: Int): Long {
        var due = dueIn
        for (p in packets) {
            if (g != audioGen || abortAudio) break
            val now = android.os.SystemClock.elapsedRealtime()
            if (due == 0L || now > due + 120L) {
                due = now + prime
            }
            sendAudioDown(p)
            due += CoPhoneOpus.packetDurationMs(p)
            val wait = due - android.os.SystemClock.elapsedRealtime()
            if (wait > 0) {
                try {
                    Thread.sleep(wait)
                } catch (_: InterruptedException) {
                }
            }
        }
        return due
    }

    /**
     * Synthesize one sentence to Opus for the cube's 16 kHz downlink: the
     * phone's system TTS first, the configured service's `/audio/speech`
     * second (its Ogg/Opus stream demuxes to raw packets the cube decodes at
     * its own rate), system TTS last when cloud is the preferred engine.
     */
    private fun synthSentence(sentence: String): List<ByteArray> {
        val say = deviceText(sentence).take(400)
        val cloudFirst = repository.getTtsEngine() == TtsEngine.Cloud
        var packets: List<ByteArray>? = null
        if (!cloudFirst) {
            packets = tts.synthesize(say, repository.getTtsSystemVoice(), repository.getTtsRate(), repository.getTtsPitch())
        }
        if (packets.isNullOrEmpty()) {
            val c = CoPhoneCloud.creds(repository)
            if (c != null) {
                val ogg = CoPhoneCloud.ttsOpus(say, c)
                if (ogg != null) {
                    // The cube's downlink slot is 160 bytes per packet.
                    packets = CoPhoneOgg.demux(ogg).filter { it.size <= 160 }
                }
            }
        }
        if (packets.isNullOrEmpty() && cloudFirst) {
            packets = tts.synthesize(say, repository.getTtsSystemVoice(), repository.getTtsRate(), repository.getTtsPitch())
        }
        Log.i(TAG, "tts: ${say.length} chars -> ${packets?.size ?: 0} pkts")
        return packets ?: emptyList()
    }

    // ---- cube-side sessions and history --------------------------------------

    private fun sendSessions() {
        try {
            repository.loadConversations()
            val active = repository.currentConversationId.value ?: ""
            // The heartbeat chat ("Пульс") is a chat like any other here: the
            // runs land in it, and answering one from the cube means switching
            // to it. It used to be filtered out, so the device could never
            // reply into the chat a heartbeat wrote to.
            val chats = repository.savedConversations.value
                .filter { it.type == Conversation.TYPE_CHAT || it.type == Conversation.TYPE_HEARTBEAT }
                .sortedByDescending { it.updatedAt }
                .take(8)
            sessionIds.clear()
            val items = JSONArray()
            chats.forEachIndexed { i, c ->
                sessionIds.add(c.id)
                val title = if (c.type == Conversation.TYPE_HEARTBEAT) {
                    HEARTBEAT_TITLE
                } else {
                    c.title.ifBlank {
                        c.messages.firstOrNull { it.role == "user" }?.content?.take(32) ?: "Чат"
                    }
                }
                items.put(
                    JSONObject()
                        .put("id", i.toString())
                        .put("title", title.take(36))
                        .put("n", c.messages.size),
                )
            }
            // The active id on the wire is the short index too.
            val activeShort = sessionIds.indexOf(active).let { if (it >= 0) it.toString() else "" }
            sendText(
                JSONObject().put("type", "sessions").put("active", activeShort)
                    .put("items", items).toString(),
            )
        } catch (t: Throwable) {
            Log.w(TAG, "sessions failed", t)
        }
    }

    /**
     * An unsolicited message for the cube: a heartbeat run ("Пульс") or a
     * scheduled task's result landed in a chat while nobody was talking. The
     * cube wakes, shows it, and answers into that chat — so the frame carries
     * the chat's short token from a sessions snapshot published right before it,
     * and the text is spoken the same way a dialog reply is.
     *
     * Runs on its own thread: speaking paces the Opus at real time, which is
     * minutes for a long answer, and the caller is the scheduler's coroutine.
     */
    fun pushMessage(title: String, text: String) {
        if (peerMac == null || !prefs.enabled) return
        val body = deviceText(text).take(NOTIFY_MAX_CHARS)
        if (body.isBlank()) return
        Thread { pushMessageNow(title, body) }.apply { isDaemon = true }.start()
    }

    private fun pushMessageNow(title: String, body: String) {
        if (turnRunning) return  // the dialog's own answer is already on its way
        val chat = heartbeatShortId()
        if (chat == null) {
            sendSessions()  // no snapshot yet: publish one, the next message carries a token
            return
        }
        val titleText = title.ifBlank { HEARTBEAT_TITLE }.take(36)
        sendText(
            JSONObject().put("type", "notify").put("chat", chat)
                .put("title", titleText).put("text", body).toString(),
        )
        Log.i(TAG, "notify: ${body.length} chars from $titleText")
        speak(body)
    }

    /**
     * Names the tool the agent is running. The cube maps the name to one of its
     * work pools (web, calendar, contacts, documents, media, code, memory) and
     * the character mimes that task until the answer arrives. Nothing is spoken:
     * this is an animation cue, not a message.
     */
    fun pushTool(name: String) {
        if (name.isBlank()) return
        sendText(JSONObject().put("type", "tool").put("name", name).toString())
    }

    /**
     * The agents this app offers, for the cube's grid (its VOL- menu): one cell
     * per agent plus the device's own Settings cell, exactly as the HerPots
     * plugin's bot picker worked. `active` marks the one answering now.
     *
     * Public because the link calls it as soon as it is authenticated: the grid
     * has to be warm before the owner presses for it, or the first press is a
     * round trip to a menu that is not there yet.
     */
    fun sendRoster() = sendProfiles()

    private fun sendProfiles() {
        val profiles = repository.getAgentProfiles()
        val items = org.json.JSONArray()
        for (p in profiles) {
            items.put(JSONObject().put("id", p.id).put("name", p.name))
        }
        val active = repository.getActiveAgentProfile().id
        sendText(JSONObject().put("type", "profiles").put("profiles", items).put("active", active).toString())
        Log.i(TAG, "profiles: ${profiles.size} offered, active=$active")
    }

    /**
     * The cube picked an agent. The app is the one that owns profiles, so it
     * switches and answers with the outcome; the device shows the greeting or
     * the refusal it gets back.
     */
    private fun selectAgent(id: String) {
        if (id.isBlank()) return
        scope.launch {
            val known = runCatching { repository.getAgentProfiles().any { it.id == id } }.getOrDefault(false)
            if (!known) {
                sendProfileReply(id, error = "unknown")
                Log.i(TAG, "profile.select $id -> unknown")
                return@launch
            }
            // The cube drops the link when a switch goes unanswered for 15 s
            // (kProfileReplyMs), and activating a profile can spend that long
            // reconnecting MCP servers and opening the new chat. The active
            // profile is persisted first, so the answer goes out the moment the
            // app really answers as that agent, and the rest finishes behind it.
            val activation = launch { runCatching { repository.activateAgentProfile(id) } }
            if (!awaitActive(id, activation)) {
                // The cube stopped waiting — but the switch itself may still land.
                // Answering "busy" and then quietly answering as another agent would
                // leave the device showing the agent that stepped aside, so the
                // outcome is checked once more and told late when it did happen.
                withTimeoutOrNull(PROFILE_LATE_MS) { activation.join() }
                val active = runCatching { repository.getActiveAgentProfile()?.id }.getOrNull()
                if (active != id) {
                    sendProfileReply(id, error = "busy")
                    Log.w(TAG, "profile.select $id -> not active in time")
                    return@launch
                }
                Log.i(TAG, "profile.select $id -> switched after the cube's deadline")
            }
            sendProfileReply(id, error = null)
            sendLook()  // the new agent's character, before the slower refresh below
            activation.join()
            // The new agent answers in its own chat: the cube's transcript, its
            // chat list and its grid all follow, or they would keep showing the
            // agent that just stepped aside.
            sendProfiles()
            sendSessions()
            sendHistory()
            Log.i(TAG, "profile.select $id -> switched")
        }
    }

    private fun sendProfileReply(id: String, error: String?) {
        val reply = JSONObject().put("type", "profile")
        if (error == null) reply.put("profile", id) else reply.put("error", error)
        sendText(reply.toString())
    }

    /** True once the app really answers as [id]; the wait is bounded by the cube's own deadline. */
    private suspend fun awaitActive(id: String, activation: Job): Boolean {
        val deadline = System.currentTimeMillis() + PROFILE_ACK_MS
        while (System.currentTimeMillis() < deadline) {
            if (repository.getActiveAgentProfile().id == id) return true
            // The activation finished without switching (a refusal): no point in
            // sitting out the rest of the deadline.
            if (activation.isCompleted) break
            delay(50)
        }
        return repository.getActiveAgentProfile().id == id
    }

    /** The heartbeat chat's token in the current snapshot, publishing one if needed. */
    private fun heartbeatShortId(): String? {
        if (sessionIds.isEmpty()) sendSessions()
        val id = repository.savedConversations.value
            .find { it.type == Conversation.TYPE_HEARTBEAT }?.id ?: return null
        val idx = sessionIds.indexOf(id)
        return if (idx >= 0) idx.toString() else null
    }

    private fun switchSession(shortId: String) {
        val idx = shortId.toIntOrNull() ?: return
        val real = sessionIds.getOrNull(idx) ?: return
        if (turnRunning) {
            // The answer in flight belongs to the chat that is open; switching
            // under it would drop the reply into the wrong chat. Nothing is sent
            // to confirm the pick either — `h_history` would flash "switched" on
            // a switch that did not happen — so the cube's own 10 s wait ends
            // with "no confirmation" while the status line says why.
            sendStatus("Идёт ответ, переключусь после.")
            return
        }
        try {
            if (speechStarted) abortSpeech()  // the old chat's voice stops with the old chat
            repository.loadConversation(real)
            sendHistory()
            // The active row in the cube's list follows the switch. History goes
            // first: it is what confirms the pick on the device, and only then
            // does the fresh snapshot apply.
            sendSessions()
        } catch (t: Throwable) {
            Log.w(TAG, "switch session failed", t)
        }
    }

    /** Mirror the current chat into the cube's transcript window. */
    private fun sendHistory() {
        try {
            val items = JSONArray()
            for (h in repository.chatHistory.value.takeLast(12)) {
                if (h.role != History.Role.USER && h.role != History.Role.ASSISTANT) continue
                val t = deviceText(h.content).take(60)
                if (t.isBlank()) continue
                items.put(
                    JSONObject()
                        .put("r", if (h.role == History.Role.USER) 0 else 1)
                        .put("t", t)
                        .put("s", ""),
                )
            }
            sendText(JSONObject().put("type", "history").put("items", items).toString())
        } catch (t: Throwable) {
            Log.w(TAG, "history failed", t)
        }
    }

    // ---- frames to the cube -------------------------------------------------

    /**
     * The cube screen draws ASCII + Cyrillic only; strip markdown/emoji so the
     * transcript does not turn into boxes.
     */
    private fun deviceText(s: String): String {
        var t = s.replace(Regex("""[*_`#>~|\[\]]+"""), " ")
        val sb = StringBuilder(t.length)
        var i = 0
        while (i < t.length) {
            val cp = t.codePointAt(i)
            val n = Character.charCount(cp)
            val drop = cp in 0x1F000..0x1FAFF || cp in 0x2600..0x27BF ||
                cp == 0xFE0F || cp == 0x200D || cp in 0x1F1E6..0x1F1FF ||
                cp in 0x2190..0x21FF || cp in 0x2B00..0x2BFF
            if (!drop) sb.appendCodePoint(cp)
            i += n
        }
        t = sb.toString().replace(Regex("""\s+"""), " ").trim()
        return t
    }

    private fun sendStt(text: String) {
        for ((index, part) in bubbleParts(deviceText(text)).withIndex()) {
            sendText(JSONObject().put("type", "stt").put("append", index > 0).put("text", part).toString())
        }
    }

    private fun sendFiller(text: String) {
        sendText(JSONObject().put("type", "filler").put("text", text).toString())
    }

    /**
     * A sentence the cube shows as its status line: the reason the chosen STT
     * engine could not run, or a decode failure. It is the stock `notice`
     * message (App::h_notice), which the cube draws in its detail line for a
     * few seconds — the `status` phrase only exists on the thinking screen, so
     * it would be invisible exactly when the utterance is dropped.
     * Never a substitute for a reply and never a silent switch to another engine.
     */
    private fun sendStatus(text: String) {
        sendText(
            JSONObject().put("type", "notice").put("text", deviceText(text).take(160))
                .put("ttl_s", 12).toString(),
        )
    }

    /**
     * Follows `McpGate.pending` while the link is up. Only a request that appears
     * during the voice turn is forwarded; the answer comes back on `onTextUp`
     * and is applied through the gate's own id.
     */
    private fun startConfirmRelay() {
        if (confirmJob == null) {
            confirmJob = scope.launch {
                repository.observeMcpConfirmation().collect { request ->
                    val frame = confirms.onPending(request, turnRunning)
                    if (frame != null) {
                        sendText(frame)
                        Log.i(TAG, "mcp: " + if (request == null) "closed" else "asked ${request.tool}")
                    }
                }
            }
        }
        if (approvalJob == null) {
            approvalJob = scope.launch {
                repository.observeBackendApproval().collect { request ->
                    val frame = approvals.onPending(request, turnRunning)
                    if (frame != null) {
                        sendText(frame)
                        Log.i(TAG, "approval: " + if (request == null) "closed" else "asked ${request.command.take(60)}")
                    }
                }
            }
        }
    }

    private fun stopConfirmRelay() {
        confirmJob?.cancel()
        confirmJob = null
        confirms.reset()
        approvalJob?.cancel()
        approvalJob = null
        approvals.reset()
    }

    private fun sendTtsStart() {
        sendText(JSONObject().put("type", "tts").put("state", "start").toString())
    }

    private fun sendTtsStop() {
        sendText(JSONObject().put("type", "tts").put("state", "stop").toString())
    }

    /** Split a reply into UTF-8-safe transport chunks, preserving whitespace. */
    private fun sendSentenceBubble(s: String) {
        for ((index, part) in bubbleParts(deviceText(s)).withIndex()) {
            sendText(
                JSONObject().put("type", "tts").put("state", "sentence_start")
                    .put("text", if (index == 0) " $part" else part).toString(),
            )
        }
    }

    private fun bubbleParts(text: String): List<String> {
        val parts = mutableListOf<String>()
        var rest = text
        while (rest.isNotEmpty()) {
            // The device's JSON reader has a byte budget, not a character budget.
            var cut = 0
            var bytes = 0
            while (cut < rest.length) {
                val cp = rest.codePointAt(cut)
                val count = Character.charCount(cp)
                val size = String(Character.toChars(cp)).toByteArray(Charsets.UTF_8).size
                if (bytes + size > 60) break
                bytes += size
                cut += count
            }
            val part = rest.substring(0, cut)
            rest = rest.substring(cut)
            if (part.isNotEmpty()) parts.add(part)
        }
        return parts
    }

    /** A whole text-only reply: bubbles then stop. */
    private fun sendTextReply(text: String) {
        sendTtsStart()
        for (s in sentences(text)) sendSentenceBubble(s)
        sendTtsStop()
    }

    /**
     * One TEXT frame to the cube. A dropped frame is retried once: during a long
     * remote turn the link is busy with the cube's own keepalives, and losing a
     * `tts start` there would leave the cube waiting for audio that never comes.
     */
    private fun sendText(json: String) {
        val mac = peerMac ?: return
        val bytes = json.toByteArray(Charsets.UTF_8)
        if (gatt.notify(mac, CoPhoneUuids.TEXT, bytes)) return
        try {
            Thread.sleep(30)
        } catch (_: InterruptedException) {
            return
        }
        if (!gatt.notify(mac, CoPhoneUuids.TEXT, bytes)) {
            Log.w(TAG, "text notify failed: ${json.take(40)}")
        }
    }

    private fun sendAudioDown(opusPacket: ByteArray) {
        val mac = peerMac ?: return
        gatt.notify(mac, CoPhoneUuids.AUDIO_DOWN, opusPacket)
    }

    private fun sentences(text: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        for (ch in text) {
            cur.append(ch)
            if ((ch == '.' || ch == '!' || ch == '?' || ch == '\n') && cur.length > 24) {
                val s = cur.toString().trim()
                if (s.isNotEmpty()) out.addAll(splitSentence(s))
                cur.clear()
            }
        }
        val tail = cur.toString().trim()
        if (tail.isNotEmpty()) out.addAll(splitSentence(tail))
        return out
    }

    private fun splitSentence(text: String): List<String> = text.chunked(400)

    // ---- teardown -----------------------------------------------------------

    private fun resetAudioState() {
        audioGen++
        dialogOpen = false
        abortAudio = false
        turnRunning = false
        turns.invalidate()  // a transcription still in flight starts no turn
        confirms.reset()
        runCatching { turnJob?.cancel() }
        turnJob = null
        runCatching { speechQ.clear() }
        runCatching { playQ.clear() }
        runCatching { synchronized(opus) { opus.clear() } }
        reapAudioThreads()
    }

    private fun reapAudioThreads() {
        val st = synthThread
        val pt = paceThread
        synthThread = null
        paceThread = null
        if (st == null && pt == null) return
        Thread {
            try {
                st?.join(2000)
            } catch (_: InterruptedException) {
            }
            try {
                pt?.join(2000)
            } catch (_: InterruptedException) {
            }
        }.apply { isDaemon = true }.start()
    }

    fun shutdown() {
        resetAudioState()
        stopConfirmRelay()
        peerMac = null
        if (live === this) live = null
        tts.shutdown()
    }

    companion object {
        private const val TAG = "CoPhoneDialog"
        private const val MAX_FRAMES = 6000
        private const val SPEECH_END = "\u0000"
        private const val HEARTBEAT_TITLE = "Пульс"
        private const val NOTIFY_MAX_CHARS = 400

        /**
         * How long the answer to `profile.select` may wait for the app to
         * really answer as the new agent. The cube closes the link after 15 s
         * without an answer (`kProfileReplyMs`), so this stays inside it.
         */
        private const val PROFILE_ACK_MS = 12_000L
        /** How long a switch that missed the cube's deadline may still be waited for. */
        private const val PROFILE_LATE_MS = 30_000L

        /**
         * The bridge that is currently wired to a cube, if any. Background runs
         * (a heartbeat, a scheduled task) reach the device through it — they
         * have no reference to the companion controller, only the repository.
         */
        @Volatile
        var live: CoPhoneDialog? = null
    }
}
