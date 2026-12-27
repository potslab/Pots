package com.pusios.pots.overlay

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.PowerManager
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.pusios.pots.LocalAppLanguageCode
import com.pusios.pots.assistant.AssistInvocationAction
import com.pusios.pots.assistant.assistInvocationAction
import com.pusios.pots.assistant.questionWithScreenContext
import com.pusios.pots.data.AppLanguage
import com.pusios.pots.data.AppSettings
import com.pusios.pots.data.DataRepository
import com.pusios.pots.data.ThemeMode
import com.pusios.pots.handsfree.HandsFreeController
import com.pusios.pots.handsfree.HandsFreeStatus
import com.pusios.pots.handsfree.RecordingPhase
import com.pusios.pots.handsfree.SpeechToTextError
import com.pusios.pots.handsfree.createSessionRoutedSpeechToText
import com.pusios.pots.handsfree.joinDictation
import com.pusios.pots.pinsession.PinModel
import com.pusios.pots.pinsession.PinRunPhase
import com.pusios.pots.pinsession.PinRunState
import com.pusios.pots.pinsession.PinSessionController
import com.pusios.pots.pinsession.PinSessionStore
import com.pusios.pots.shared.R
import com.pusios.pots.tools.AppPermission
import com.pusios.pots.tools.PermissionController
import com.pusios.pots.ui.DarkColorScheme
import com.pusios.pots.ui.LightColorScheme
import com.pusios.pots.ui.potsik.PotsikCloudAsker
import com.pusios.pots.ui.potsik.PotsikCloudCapsule
import com.pusios.pots.ui.potsik.PotsikCloudDraft
import com.pusios.pots.ui.potsik.PotsikCloudPhase
import com.pusios.pots.ui.potsik.PotsikCloudQuestion
import com.pusios.pots.ui.potsik.PotsikCloudState
import com.pusios.pots.ui.potsik.PotsikCloudTrouble
import com.pusios.pots.ui.potsik.PotsikCloudVoice
import com.pusios.pots.ui.potsik.PotsikPinAction
import com.pusios.pots.ui.potsik.PotsikPinUi
import com.pusios.pots.ui.potsik.PotsikScreenMode
import com.pusios.pots.ui.potsik.PotsikScreenPhase
import com.pusios.pots.ui.potsik.PotsikScreenStep
import com.pusios.pots.ui.potsik.PotsikShot
import com.pusios.pots.ui.potsik.PotsikShotAction
import com.pusios.pots.ui.potsik.PotsikShotFlow
import com.pusios.pots.ui.potsik.PotsikShotStep
import com.pusios.pots.ui.potsik.PotsikShotUi
import com.pusios.pots.ui.potsik.PotsikVoiceAction
import com.pusios.pots.ui.potsik.PotsikVoiceFold
import com.pusios.pots.ui.potsik.PotsikVoiceOutcome
import com.pusios.pots.ui.potsik.PotsikVoiceTail
import com.pusios.pots.ui.potsik.isScreenTrouble
import com.pusios.pots.ui.potsik.potsikCloudInputTop
import com.pusios.pots.ui.potsik.potsikCloudInputsEnabled
import com.pusios.pots.ui.potsik.potsikCloudPlacement
import com.pusios.pots.ui.potsik.potsikCloudSendEnabled
import com.pusios.pots.ui.potsik.potsikCloudShowsVoiceBubble
import com.pusios.pots.ui.potsik.potsikCloudWindowSize
import com.pusios.pots.ui.potsik.potsikScreenshotCaption
import com.pusios.pots.ui.potsik.potsikScreenshotSizeLabel
import com.pusios.pots.ui.potsik.potsikScreenshotVisionSupported
import com.pusios.pots.ui.potsik.potsikVoiceBubblePlacement
import com.pusios.pots.ui.potsik.potsikVoiceOutcome
import com.pusios.pots.ui.tts.DEFAULT_PIPER_VOICE_ID
import com.pusios.pots.ui.tts.PotsTextToSpeech
import com.pusios.pots.ui.tts.createPiperTextToSpeech
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The «облачко»: the capsule that opens on a double tap on the character while
 * he stands on somebody else's screen.
 *
 * It is its own window, not a bigger character window, and that is a platform
 * fact rather than a preference: the old trick of one full-screen transparent
 * window with `FLAG_NOT_TOUCHABLE` stopped working on Android 12 (untrusted
 * touch, the 0.8 opacity threshold), so a window that only needs a capsule is a
 * window exactly the capsule's size. The character's window keeps eating only
 * the taps meant for him.
 *
 * The window is [WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY], which
 * the system always draws below the status bar and below the keyboard — which
 * is why the text field's window is kept in the top half of the screen rather
 * than being lifted by insets an overlay never receives.
 *
 * Everything that decides *what* the cloud shows lives in commonMain
 * ([PotsikCloudState], [potsikCloudPlacement], [PotsikCloudCapsule]); this file
 * is the window, the microphone and the lifetime.
 */
internal class PotsikCloudOverlay(
    private val context: Context,
    private val windowManager: WindowManager,
    /** Where the character's window is right now, or null when it is down. */
    private val petParams: () -> WindowManager.LayoutParams?,
    /** The character's drawn size inside his window, in pixels. */
    private val characterPx: () -> Int,
    /** Told when the cloud goes down, so the service can drop its reference. */
    private val onClosed: () -> Unit,
    /** Told what the cloud shows, so the character's window can react to it. */
    private val onPhase: (PotsikCloudPhase?) -> Unit,
) {

    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * The scope the «Пин» controller and its recorder guard run on.
     *
     * Deliberately NOT [scope]: a session the window finishes while closing
     * lives exactly as long as its analysis, and cancelling this cloud's
     * scope in [close] used to cancel that analysis with it — the recorder's
     * tail-wait guard died, the controller's `analyse()` coroutine was
     * cancelled before it posted, and the session never produced its card.
     * The pin scope outlives the window; its jobs end when the analysis
     * lands, and a session nobody finishes keeps nothing but a collector
     * that exits with the process.
     */
    private val pinScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val settings: AppSettings? = GlobalContext.getOrNull()?.getOrNull()
    private val repository: DataRepository? = GlobalContext.getOrNull()?.getOrNull()

    private val asker = PotsikCloudAsker(scope, repository)

    /**
     * The frame of the screen and the question that spends it.
     *
     * Every entry — the field, the microphone, the pill's tap — asks through
     * this, so «снимок идёт с вопросом, а второй вопрос идёт без него» is
     * decided once, in a class a test can drive without a device.
     */
    private val question = PotsikCloudQuestion(asker) { shot -> potsikShotFile(context, shot) }

    /**
     * The screenshot bubble's decisions: the frame in hand sits in the bubble
     * with four icon actions and nothing is sent until one of them is tapped.
     * The machine lives in commonMain so the rules are tested without a device;
     * this window only carries them out.
     */
    private val shotFlow = PotsikShotFlow()

    /** The double-tap window is the platform's, never a constant of ours. */
    val doubleTapTimeoutMs: Long = ViewConfiguration.getDoubleTapTimeout().toLong()

    private var shell: CloudShell? = null
    private var owner: CloudWindowOwner? = null

    /** A fade-out is running: the window is still there but already leaving. */
    private var fading = false

    /**
     * A question of this window is on its way out.
     *
     * The tap that asks returns at once — the frame's write is off the main
     * thread — so a second tap lands while the first question is still being
     * prepared, and the asker's `cancel()` does not retract a request that has
     * already left. This flag is what makes one tap mean one question: it is
     * raised before the ask and lowered in the coroutine's `finally`, on every
     * path, so a failed send still leaves [Отправить] pressable.
     */
    private var sending = false

    private val speechToText by lazy {
        val engine = settings?.getSttEngine()
        if (engine == null) {
            null
        } else {
            // Re-decides the engine on every session start, so a model
            // downloaded while the pill is up is used without a restart.
            createSessionRoutedSpeechToText(
                engine,
                settings?.getSttVoskModel().orEmpty(),
                settings?.getSttNeuralModel().orEmpty(),
            )
        }
    }

    private val textToSpeech: PotsTextToSpeech? by lazy {
        val voice = settings?.getTtsPiperVoice().orEmpty().ifEmpty { DEFAULT_PIPER_VOICE_ID }
        createPiperTextToSpeech(voice)
    }

    /** False when the device has no recognizer at all: the voice button is drawn dead. */
    val voiceAvailable: Boolean
        get() = speechToText?.isAvailable == true

    private val handsFree: HandsFreeController by lazy {
        HandsFreeController(
            scope = scope,
            textToSpeech = textToSpeech,
            speechToText = speechToText,
            // Every question leaves through here, so the assist snapshot — when
            // there is one — and the frame of the screen go out with whichever
            // question comes first, spoken or typed.
            onSubmit = { spoken -> sendSpoken(spoken) },
            // An overlay window cannot raise the system permission dialog —
            // only an activity can. Without the permission the pill says so
            // and offers [Повторить]; the dialog itself lives in the app.
            requestMicrophonePermission = { hasMicrophone() },
        )
    }

    private val cloudState = mutableStateOf(PotsikCloudState())

    /**
     * The continuous session («Пин»): the recorder, the encrypted store and the
     * analysis behind one controller.
     *
     * It posts its card into the chat and creates nothing itself — the card's own
     * buttons are the only path to the calendar, the tasks and the notes. Null
     * when the process has no session store: the button then does nothing rather
     * than half-starting a session.
     */
    private val pinStore: PinSessionStore? = GlobalContext.getOrNull()?.getOrNull()

    private val pin: PinSessionController? by lazy {
        val store = pinStore ?: return@lazy null
        PinSessionController(
            store = store,
            speechToText = speechToText,
            model = PinModel { system, user -> repository?.askOnce(system, user) },
            scope = pinScope,
            now = { System.currentTimeMillis() },
            engine = settings?.getSttEngine()?.name.orEmpty(),
            postMessage = { block -> repository?.appendAssistantMessage(block) },
        )
    }

    /** The last snapshot of the session: what the bubble draws and what the placement reads. */
    private val pinRun = mutableStateOf(PinRunState())

    /**
     * What the overlay has already moved from the loop's transcript into the
     * field's draft.
     *
     * The loop keeps its transcript after a session ends, so [close] and a
     * bubble action would both fold the same phrase; the memory makes the fold
     * happen once, and stops a reopened window from folding it again.
     */
    private val voiceFold = PotsikVoiceFold()

    /**
     * True when the voice bubble had to go under the character, so its tail
     * points up at him.
     *
     * Written by [place], read by the capsule: which side the window ends up on
     * is the placement's decision, which way the tail points is the picture's.
     */
    private val tailAbove = mutableStateOf(false)

    /** The pill's state; a Compose `State`, so the capsule redraws when it changes. */
    private val state: PotsikCloudState get() = cloudState.value

    /**
     * Flow 3: consent once per mode, a frame per tap.
     *
     * The mode lives as long as the cloud does — the pill is where it says what
     * it is doing, and a projection with no cloud on screen is a status-bar chip
     * nobody asked for. Closing the cloud ends it, which is also why the next
     * double tap asks for consent again.
     */
    private val screenMode = PotsikScreenMode(AndroidScreenProjector(context))

    /**
     * The text of the screen taken at the assist invocation, while it is still
     * owed to the next question.
     *
     * Null when there is none: the cloud was opened by a double tap, the
     * snapshot never arrived, or it has already gone out with a question. It is
     * a single moment of the screen — the platform takes it once — so it is
     * spent, not reused.
     */
    private var assistScreenText: String? = null

    private var watcherJob: Job? = null

    /**
     * The conversation this window answers in, being loaded.
     *
     * The overlay has no `ChatViewModel` behind it: after the process is
     * restarted (the service is `START_STICKY`) the repository's history is
     * empty and its current id is null, so a question asked from the cloud
     * would open a new dialogue and lose the one the user is in. This is the
     * same pair the chat itself calls on start (`ChatViewModel.init`), off the
     * main thread for the same reason — a large persisted conversation is
     * JSON-decoded here.
     */
    private var restoreJob: Job? = null

    val isOpen: Boolean get() = shell != null

    private fun hasMicrophone(): Boolean = runCatching {
        context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    /**
     * True while a phrase is being recorded.
     *
     * A session is not closed out from under the user by a drag, a rotation or a
     * tap beside the window: those are things done *around* the character while
     * talking, and a phrase lost to one of them is the defect this bubble
     * exists to close. The window follows him instead ([onPetMoved]).
     */
    val isRecording: Boolean
        get() = when (handsFree.recording.value?.phase) {
            RecordingPhase.Calibrating, RecordingPhase.Listening,
            RecordingPhase.SpeechDetected, RecordingPhase.Finalising,
            -> true

            else -> false
        } || pinRun.value.isLive

    /** The screen is off or the device is locked: the microphone would not start anyway. */
    private fun screenInteractive(): Boolean = runCatching {
        (context.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
    }.getOrDefault(true)

    /**
     * Loads the conversation the cloud answers in, once per opening.
     *
     * Called when the cloud goes up rather than on a tap: the load is a disk
     * read and a JSON decode, and a question asked from the cloud must land in
     * the conversation the user is in — not in a new one created because the
     * process had been restarted under the overlay.
     */
    private fun restoreConversation() {
        val repository = repository ?: return
        restoreJob?.cancel()
        restoreJob = scope.launch(Dispatchers.IO) {
            runCatching {
                repository.loadConversations()
                repository.restoreCurrentConversation()
            }
        }
    }

    /**
     * A question waits for the restore to land.
     *
     * Without this the first question of a freshly opened cloud could race the
     * load and create the dialogue the restore was about to open.
     */
    private suspend fun awaitConversation() {
        restoreJob?.join()
    }

    // ---- opening and closing -------------------------------------------------

    /**
     * Opens the capsule over the character, or closes it when it is already up.
     *
     * A second double tap is the spec's own "close": the same gesture that
     * opened the cloud takes it away.
     */
    fun toggle() {
        if (isOpen) close() else open()
    }

    fun open() {
        if (isOpen) return
        val params = petParams() ?: return
        cloudState.value = PotsikCloudState()
        // A tap beside the bubble is ignored while a phrase is being recorded:
        // the window is 288×104 dp over somebody else's application, and a stray
        // touch next to it must not throw the phrase away. [×] is the way out.
        val view = CloudShell(context).apply { onOutsideTouch = { if (!isRecording) close() } }
        // The capsule floats over somebody else's screen: its window's own
        // background stays transparent, as with the character's window.
        view.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        val owner = CloudWindowOwner()
        view.attachContent(owner) { PotsikCloudRoot() }
        val windowParams = buildParams(params)
        try {
            windowManager.addView(view, windowParams)
        } catch (_: Throwable) {
            // No window after all (the permission was revoked between the tap
            // and now). The character is told, or he would keep suppressing his
            // own bubbles for a cloud that never appeared — and the cloud's
            // scope goes with the window that never came up.
            owner.destroy()
            scope.cancel()
            onClosed()
            return
        }
        view.windowParams = windowParams
        shell = view
        this.owner = owner
        owner.start()
        // Only now, with the window really up, is the cloud part of the screen.
        onPhase(PotsikCloudPhase.Menu)
        // Opening is the confirmation: the same haptic the app gives a tap.
        view.haptic(HapticFeedbackConstants.CONFIRM)
        watchVoice()
        // The conversation is loaded behind the window: nothing the user does
        // in the first second has to wait for it, and a question does.
        restoreConversation()
    }

    /**
     * The assist gesture: the cloud opens over the pet that is already standing
     * on somebody else's screen, with the text of that screen in hand, and the
     * microphone opens straight away — the same path the microphone button
     * takes.
     *
     * The text is the platform's one-shot snapshot of the top activity taken at
     * invocation time. It may also be null: a secure window, an app that blocks
     * assist, a device that never sends assist data. Then the cloud opens
     * exactly as a double tap opens it, which is the honest degradation — the
     * gesture is not a promise that the screen was readable.
     *
     * A dialogue already in progress keeps the microphone: the gesture then
     * only attaches the snapshot to the next question and leaves the pill
     * showing whatever it is showing. Calling [HandsFreeController.start] on a
     * live loop would `cancel()` a running recognition session and open another
     * on top of it — the asynchronous `cancel()` is exactly what produced
     * `ERROR_RECOGNIZER_BUSY` on the microphone button before. The one
     * exception is a reply being spoken: a person who invokes the assistant
     * wants to be heard, so the answer is cut short and the microphone opens
     * ([HandsFreeController.interruptAndListen]).
     */
    fun onAssistInvocation(screenText: String?) {
        assistScreenText = screenText?.takeIf { it.isNotBlank() }
        when (assistInvocationAction(handsFree.status.value)) {
            // Re-applied, not reset: [setState] keeps the phase it is given,
            // and the snapshot flag is added by it.
            AssistInvocationAction.AttachOnly -> setState(state)

            AssistInvocationAction.StartListening -> {
                // The menu state first, so the note above the capsule is up
                // before the microphone reports its own phase.
                setState(PotsikCloudState())
                onVoice()
            }

            AssistInvocationAction.InterruptAndListen -> {
                setState(PotsikCloudState())
                handsFree.interruptAndListen()
            }
        }
    }

    /**
     * The question as the chat receives it: with the screen's text attached when
     * one is still in hand.
     *
     * The snapshot is spent by the first question — it is a picture of one
     * moment, and a second question asked a minute later is about a different
     * screen. The header is the app's own string, so the person reading the chat
     * sees where the block came from.
     */
    private fun questionWithScreen(question: String): String {
        val screen = assistScreenText ?: return question
        assistScreenText = null
        return questionWithScreenContext(
            question = question,
            screenContext = screen,
            header = context.getString(R.string.assist_screen_context_header),
        )
    }

    /**
     * The pill's [Настройки]: the microphone was refused, and an overlay window
     * cannot raise the system permission dialog — only the app's settings page
     * can. The user grants it there and taps the microphone again.
     */
    fun onOpenSettings() {
        runCatching { PermissionController(AppPermission.RECORD_AUDIO).openAppSettings() }
    }

    /** Takes the window down now — no fade: the caller is a rotation, the app coming back or screen off. */
    fun close() {
        // «Пин» first, and before the recognizer is touched: its recorder ends the
        // session by asking the engine for the last fragment, and the engine here is
        // the one the dialogue shares. handsFree.stop() cancels it, a cancelled
        // recognizer answers nothing, and a finish issued after it would wait for a
        // tail that never comes — no card, and «Пин» refusing to start again. The
        // window going away is «завершить», so this happens even when there is no
        // view left to remove.
        if (pinRun.value.isLive) pin?.finish()
        pinRun.value = PinRunState()
        // The window is going away, so no question of it is «on its way out» any
        // more: a flag left up here would be inherited by the next opening of the
        // cloud, whose window is the same object.
        sending = false
        val view = shell ?: return
        shell = null
        fading = false
        // A snapshot that was never asked about goes with the window: the next
        // cloud is a new invocation with a new moment of the screen.
        assistScreenText = null
        // The screen mode belongs to this window: its listener goes first, so a
        // session that lands after this point has nobody to hand a frame to.
        PotsikScreenProjection.listener = null
        screenMode.exit()
        // A frame nobody sent yet goes with the window: the next cloud is a new
        // moment of the screen, and the bubble's state goes with the frame.
        question.dropShot()
        shotFlow.dropped()
        // A fade that is still running ends here rather than on top of a
        // window that has already been taken down.
        view.animate().cancel()
        watcherJob?.cancel()
        watcherJob = null
        // The conversation restore running in the background is over with the
        // window: a question asked after the reopen starts its own. (The pin
        // scope is deliberately not cancelled here — see its declaration.)
        restoreJob?.cancel()
        restoreJob = null
        // Every other job of this window dies with it: the collectors, the
        // asker, the voice loop's coroutines. Without this they outlived the
        // closed window until the process ended.
        scope.cancel()
        // Whatever was recognised and not sent is not thrown away with the
        // window: it goes into the field's draft, so «ничего не терять» holds on
        // every path that closes the cloud — the app coming back, the screen
        // going off, a double tap on the character. A phrase a bubble action
        // already moved there is not folded a second time: the loop keeps its
        // transcript after the session ends, so the remainder is what close owes.
        voiceFold.remainder(handsFree.transcript.value)?.let { said ->
            PotsikCloudDraft.set(joinDictation(PotsikCloudDraft.text.value, said))
        }
        handsFree.stop()
        PotsikCloudVoice.setActive(false)
        asker.reset()
        // A question nobody will answer now must not leave a marker behind that
        // clears the draft when the same text is asked by voice later.
        PotsikCloudDraft.forgetSent()
        cloudState.value = PotsikCloudState()
        runCatching { windowManager.removeView(view) }
        owner?.destroy()
        owner = null
        onClosed()
    }

    /**
     * Takes the window down with a short fade.
     *
     * Only the drag uses it: a capsule that vanishes in one frame next to a
     * character that is being carried reads as a glitch. Rotation, the app
     * coming back and screen off keep [close] — nobody is watching a fade there.
     */
    fun closeWithFade() {
        val view = shell ?: return
        if (fading) return
        fading = true
        view.animate()
            .alpha(0f)
            .setDuration(CLOUD_FADE_MS)
            .withEndAction {
                fading = false
                close()
            }
            .start()
    }

    /** The character moved: the capsule follows his head. */
    fun onPetMoved() {
        val view = shell ?: return
        val params = view.windowParams ?: return
        val pet = petParams() ?: return
        place(params, pet)
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun buildParams(pet: WindowManager.LayoutParams): WindowManager.LayoutParams {
        val size = potsikCloudWindowSize(state, voiceAvailable, voiceBubble = isVoiceBubble(state))
        val density = context.resources.displayMetrics.density
        val params = WindowManager.LayoutParams(
            (size.widthDp * density).roundToInt(),
            (size.heightDp * density).roundToInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // Focusable toggles with the text field; NOT_TOUCH_MODAL is
            // spelled out so dropping NOT_FOCUSABLE never turns the cloud
            // modal — a tap beside the capsule must reach the app below and
            // arrive here as ACTION_OUTSIDE (which closes it).
            overlayWindowFlags(),
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }
        place(params, pet)
        return params
    }

    /**
     * True when the window holds the voice bubble: a live session, or one that
     * failed and waits for its retry. Both are the plate with its four actions,
     * so both take the bubble's own size and its placement order.
     */
    private fun isVoiceBubble(state: PotsikCloudState): Boolean = potsikCloudShowsVoiceBubble(state, handsFree.recording.value != null) ||
        // The session bubble is as wide as the voice one and never fits beside
        // him either, so it takes the same order — above, then below.
        state.phase == PotsikCloudPhase.PinRecording

    /**
     * True when the window takes the bubble's placement order — above him, and
     * below him when the head is too close to the top edge. The screenshot
     * bubble is tall enough that the menu's «beside him» branch would cover his
     * head at the top edge, exactly like the voice bubble.
     */
    private fun usesBubblePlacement(state: PotsikCloudState): Boolean = isVoiceBubble(state) || state.phase == PotsikCloudPhase.ShotPreview

    private fun place(params: WindowManager.LayoutParams, pet: WindowManager.LayoutParams) {
        val metrics = context.resources.displayMetrics
        // The voice bubble is wider than the pill and never fits beside him, so
        // it has its own order — above, then below, then above clamped — and its
        // tail follows the side it ended up on. A failed session is the same
        // bubble, so it is placed the same way.
        if (usesBubblePlacement(state)) {
            val bubble = potsikVoiceBubblePlacement(
                petX = pet.x,
                petY = pet.y,
                petWidth = pet.width,
                petHeight = pet.height,
                characterPx = characterPx(),
                screenWidth = metrics.widthPixels,
                screenHeight = metrics.heightPixels,
                density = metrics.density,
                bubbleWidthPx = params.width,
                bubbleHeightPx = params.height,
            )
            params.x = bubble.x
            params.y = bubble.y
            tailAbove.value = bubble.tail == PotsikVoiceTail.Up
            return
        }
        tailAbove.value = false
        val placement = potsikCloudPlacement(
            petX = pet.x,
            petY = pet.y,
            petWidth = pet.width,
            petHeight = pet.height,
            characterPx = characterPx(),
            screenWidth = metrics.widthPixels,
            screenHeight = metrics.heightPixels,
            density = metrics.density,
            cloudWidthPx = params.width,
            cloudHeightPx = params.height,
        )
        params.x = placement.x
        params.y = placement.y
        if (state.phase == PotsikCloudPhase.TextInput) {
            // An overlay is drawn below the IME, so a field under the keyboard
            // is a field nobody can see. The window moves up instead of the
            // keyboard moving the window: insets never reach an overlay.
            params.y = potsikCloudInputTop(
                y = params.y,
                windowHeightPx = params.height,
                screenHeightPx = metrics.heightPixels,
            )
        }
    }

    // ---- the state -----------------------------------------------------------

    private fun setState(requested: PotsikCloudState) {
        // The assist snapshot belongs to the cloud, not to one pill state: the
        // voice loop rebuilds the state on every status change, and the note
        // above the capsule must not vanish because the loop moved from
        // Listening to Thinking.
        // The frame attached to the request is the question's own: the bubble's
        // state machine and the question's hand agree on it by construction.
        val next = (if (assistScreenText == null) requested else requested.copy(assistContext = true))
            .copy(shotAttached = question.shot.value != null)
        val previous = cloudState.value
        cloudState.value = next
        if (previous.phase != next.phase) onPhase(next.phase)
        val view = shell ?: return
        val params = view.windowParams ?: return
        val size = potsikCloudWindowSize(next, voiceAvailable, voiceBubble = isVoiceBubble(next))
        val density = context.resources.displayMetrics.density
        val width = (size.widthDp * density).roundToInt()
        val height = (size.heightDp * density).roundToInt()
        val resized = params.width != width || params.height != height
        // The field is the only phase that takes the keyboard; everything else
        // must not steal focus (or the back key) from the app underneath.
        val refocused = applyInputFocus(params, next.phase == PotsikCloudPhase.TextInput)
        if (resized || refocused) {
            // The window's bounds jump; the content crossfades inside them.
            // Animating an overlay's own size stutters, so it is not done.
            params.width = width
            params.height = height
            petParams()?.let { place(params, it) }
            runCatching { windowManager.updateViewLayout(view, params) }
        }
        if (previous.phase == PotsikCloudPhase.TextInput && next.phase != PotsikCloudPhase.TextInput) {
            hideKeyboard()
        }
        if (previous.phase != PotsikCloudPhase.Listening && next.phase == PotsikCloudPhase.Listening) {
            view.haptic(HapticFeedbackConstants.SEGMENT_TICK)
        }
    }

    /**
     * Makes the window focusable exactly while the text field is on it.
     *
     * `FLAG_NOT_FOCUSABLE` is what keeps the capsule from taking the keyboard
     * (and the back key) away from the app underneath while it is a menu or a
     * pill — but a window under that flag never receives the IME either, so the
     * field cannot be typed into. Returns true when the flags changed.
     */
    private fun applyInputFocus(params: WindowManager.LayoutParams, focused: Boolean): Boolean {
        val focusable = params.flags and WINDOW_FLAG_NOT_FOCUSABLE == 0
        if (focusable == focused) return false
        params.flags = withInputFocus(params.flags, focused)
        params.softInputMode = if (focused) {
            // ADJUST_RESIZE is what the platform can offer a window of our own;
            // the keyboard itself is drawn above an overlay, so the field is
            // also kept out of its way in [place].
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
        } else {
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
        }
        return true
    }

    /** Takes the keyboard down with the field. */
    private fun hideKeyboard() {
        runCatching {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(shell?.windowToken, 0)
        }
    }

    /**
     * Follows the voice loop and the chat, and folds them into one pill state.
     *
     * One collector tree, not one per surface: the pill shows exactly one thing
     * at a time, and a state machine spread over unrelated effects is how two
     * of them end up disagreeing.
     */
    private fun watchVoice() {
        watcherJob?.cancel()
        watcherJob = scope.launch {
            launch {
                // The session's own snapshot: the bubble draws from it, and the
                // phase it reports is what the window shows while it runs.
                pin?.state?.collect { run -> onPinRun(run) }
            }
            launch {
                handsFree.status.collect { status ->
                    PotsikCloudVoice.setActive(status != HandsFreeStatus.Idle)
                    setState(
                        when (status) {
                            // A stopped loop does not take the text field down
                            // with it: «вставить в поле» ends the session on
                            // purpose, and the field that opens right after is
                            // where the recognised text was put. An error stays
                            // up too: the loop stopping underneath the pill that
                            // says why it stopped must not turn it into a menu.
                            HandsFreeStatus.Idle -> when (state.phase) {
                                PotsikCloudPhase.TextInput,
                                PotsikCloudPhase.Error,
                                -> state

                                PotsikCloudPhase.Listening,
                                PotsikCloudPhase.Thinking,
                                PotsikCloudPhase.Speaking,
                                -> if (shotFlow.state.value.hasShot) {
                                    PotsikCloudState(phase = PotsikCloudPhase.ShotPreview)
                                } else {
                                    PotsikCloudState(phase = PotsikCloudPhase.Menu)
                                }

                                else -> state
                            }

                            HandsFreeStatus.Listening -> PotsikCloudState(
                                phase = PotsikCloudPhase.Listening,
                                transcript = handsFree.transcript.value,
                            )

                            // A paused session is the same plate with the
                            // microphone closed: the text and the four actions
                            // are still there, and every one of them ends the
                            // session by acting on that text. It is drawn as a
                            // listening bubble because that is what the user
                            // sees — the wave is frozen, the clock stopped.
                            HandsFreeStatus.Paused -> PotsikCloudState(
                                phase = PotsikCloudPhase.Listening,
                                transcript = handsFree.transcript.value,
                            )

                            HandsFreeStatus.Thinking -> PotsikCloudState(
                                phase = PotsikCloudPhase.Thinking,
                                transcript = handsFree.transcript.value,
                            )

                            HandsFreeStatus.Speaking -> PotsikCloudState(
                                phase = PotsikCloudPhase.Speaking,
                                reply = state.reply,
                            )

                            // «Не расслышал, повторите» — its own status, because the
                            // loop reopens the microphone by itself in two seconds.
                            HandsFreeStatus.NoMatch -> PotsikCloudState(
                                phase = PotsikCloudPhase.Error,
                                transcript = handsFree.transcript.value,
                                trouble = PotsikCloudTrouble.NoMatch,
                            )

                            HandsFreeStatus.Error -> PotsikCloudState(
                                phase = PotsikCloudPhase.Error,
                                // What was recognised before the failure stays on
                                // the bubble: the error row replaces only the send.
                                transcript = handsFree.transcript.value,
                                trouble = when (handsFree.error.value) {
                                    SpeechToTextError.PermissionDenied -> PotsikCloudTrouble.PermissionDenied

                                    SpeechToTextError.NoMatch -> PotsikCloudTrouble.NoMatch

                                    // The watchdog fired or the session broke: either way
                                    // the recognizer is not answering.
                                    SpeechToTextError.Timeout,
                                    SpeechToTextError.Failed,
                                    -> PotsikCloudTrouble.ListenTimeout

                                    SpeechToTextError.Unavailable, null -> PotsikCloudTrouble.NoRecognizer

                                    SpeechToTextError.ServiceUnavailable -> PotsikCloudTrouble.ServiceUnavailable
                                },
                            )
                        },
                    )
                }
            }
            launch {
                handsFree.transcript.collect { partial ->
                    // The loop cleared its transcript for a new session: what
                    // the draft already holds is no longer «the current phrase».
                    voiceFold.onTranscript(partial)
                    if (state.phase == PotsikCloudPhase.Listening) {
                        cloudState.value = state.copy(transcript = partial)
                    }
                }
            }
            launch {
                asker.answer.collect { answer ->
                    when (answer) {
                        is PotsikCloudAsker.Answer.Thinking -> setState(
                            PotsikCloudState(phase = PotsikCloudPhase.Thinking, transcript = answer.question),
                        )

                        is PotsikCloudAsker.Answer.Answered -> onAnswered(answer)

                        is PotsikCloudAsker.Answer.Failed -> {
                            // Nothing is lost: the question stays on the pill
                            // marked as not sent, with [Повторить] beside it.
                            handsFree.stop()
                            PotsikCloudVoice.setActive(false)
                            setState(
                                PotsikCloudState(
                                    phase = PotsikCloudPhase.Error,
                                    transcript = answer.question,
                                    trouble = PotsikCloudTrouble.NoNetwork,
                                    unsent = true,
                                ),
                            )
                        }

                        PotsikCloudAsker.Answer.Idle -> Unit
                    }
                }
            }
            // The [Отмена] affordance of the thinking pill appears on the third second.
            launch {
                while (true) {
                    delay(THINKING_CANCEL_MS)
                    if (state.phase == PotsikCloudPhase.Thinking && !state.cancelOffered) {
                        cloudState.value = state.copy(cancelOffered = true)
                    }
                }
            }
        }
    }

    private suspend fun onAnswered(answer: PotsikCloudAsker.Answer.Answered) {
        // Only the field's own question clears the field: a voice or screenshot
        // answer must not throw away what the user typed and left unsent.
        PotsikCloudDraft.clearIfAnswerTo(answer.question)
        setState(PotsikCloudState(phase = PotsikCloudPhase.Speaking, reply = answer.text))
        // A reply is spoken and the microphone reopened only when the voice loop
        // is running: onAssistantReply returns at once otherwise (a typed
        // question leaves it Idle), so the answer just stays on the pill.
        handsFree.onAssistantReply(answer.messageId, answer.text)
    }

    // ---- the actions ---------------------------------------------------------

    fun onVoice() {
        if (!voiceAvailable) return
        // The screenshot bubble's microphone is dictation, not the dialogue
        // loop: the spoken words are a caption for the frame and go out only
        // when the user sends them.
        val captionForShot = state.phase == PotsikCloudPhase.ShotPreview
        // The same rule as «Экран»: a turn in progress is not cut short by a
        // second microphone opening on top of it.
        if (!captionForShot && !potsikCloudInputsEnabled(state.phase)) return
        if (!screenInteractive()) {
            setState(PotsikCloudState(phase = PotsikCloudPhase.Error, trouble = PotsikCloudTrouble.ScreenOff))
            return
        }
        if (!hasMicrophone()) {
            setState(PotsikCloudState(phase = PotsikCloudPhase.Error, trouble = PotsikCloudTrouble.PermissionDenied))
            return
        }
        if (captionForShot) {
            if (!shotFlow.startVoice()) return
            handsFree.startManual()
        } else {
            handsFree.start()
        }
    }

    /**
     * «Пин»: the menu's fourth action — a continuous session instead of one phrase.
     *
     * The same three refusals as the microphone (a turn in progress, the screen
     * off, no permission), because the two share one microphone and a session
     * would fail in exactly the same three ways. What it does not do is start
     * while the loop is listening: [potsikCloudInputsEnabled] already says no.
     */
    fun onPin() {
        val controller = pin ?: return
        if (!voiceAvailable) return
        // The session takes over the microphone and the window: not while a
        // screenshot is waiting for its own four actions.
        if (state.phase == PotsikCloudPhase.ShotPreview) return
        if (!potsikCloudInputsEnabled(state.phase)) return
        if (!screenInteractive()) {
            setState(PotsikCloudState(phase = PotsikCloudPhase.Error, trouble = PotsikCloudTrouble.ScreenOff))
            return
        }
        if (!hasMicrophone()) {
            setState(PotsikCloudState(phase = PotsikCloudPhase.Error, trouble = PotsikCloudTrouble.PermissionDenied))
            return
        }
        controller.start()
    }

    /** The session bubble's two actions: pause/resume and «завершить и разобрать». */
    fun onPinAction(action: PotsikPinAction) {
        val controller = pin ?: return
        when (action) {
            PotsikPinAction.Pause -> controller.pause()
            PotsikPinAction.Resume -> controller.resume()
            PotsikPinAction.Finish -> controller.finish()
        }
    }

    /**
     * Follows the session and folds it into the capsule's state.
     *
     * While it runs, the session owns the microphone and the window: every other
     * entry is closed, and the bubble's own plate is what is drawn. «Разбираю» is
     * a pill, because the result arrives in the chat and not here — and the menu
     * comes back when the analysis has posted its card.
     */
    private fun onPinRun(run: PinRunState) {
        pinRun.value = run
        when (run.phase) {
            PinRunPhase.Listening, PinRunPhase.Paused ->
                if (state.phase != PotsikCloudPhase.PinRecording) {
                    setState(PotsikCloudState(phase = PotsikCloudPhase.PinRecording))
                }

            PinRunPhase.Analysing ->
                if (state.phase != PotsikCloudPhase.PinAnalysing) {
                    setState(PotsikCloudState(phase = PotsikCloudPhase.PinAnalysing))
                }

            // The session is over or was never there. Only a phase this handler
            // put up is taken down: a question of the loop's own is not ours to
            // replace with the menu.
            PinRunPhase.Idle ->
                if (state.phase == PotsikCloudPhase.PinRecording || state.phase == PotsikCloudPhase.PinAnalysing) {
                    setState(PotsikCloudState())
                }
        }
    }

    /**
     * «Текст»: the field opens in the cloud itself, not in the app.
     *
     * The window keeps its place over his head (raised into the top half, where
     * the keyboard cannot reach it) and takes input focus for the phase.
     */
    fun onText() {
        if (!potsikCloudInputsEnabled(state.phase)) return
        // From the screenshot bubble the field opens with the frame already
        // attached; what was typed before the capture is kept.
        if (shotFlow.state.value.hasShot) {
            shotFlow.editDraft(PotsikCloudDraft.text.value)
            if (!shotFlow.openText()) return
        }
        setState(PotsikCloudState(phase = PotsikCloudPhase.TextInput))
    }

    /** [Отправить] on the field: the same asker the voice loop uses, so the answer lands on the same pill. */
    fun onSendText() {
        val draft = PotsikCloudDraft.text.value
        if (!potsikCloudSendEnabled(draft)) return
        // The first tap's question is still on its way out (the frame's write is
        // off this thread): a second tap would ask the same thing again, and the
        // asker's `cancel()` cannot take back a request that has already left.
        if (sending) return
        // With a screenshot in hand the field was opened from the shot bubble:
        // the frame is attached and goes out with this question. The machine
        // decides whether this step allows the send at all, and what is asked.
        val flowState = shotFlow.state.value
        val shot = if (flowState.hasShot) {
            if (flowState.step != PotsikShotStep.Text) return
            flowState.shot
        } else {
            null
        }
        val questionText = if (shot != null) {
            (shotFlow.askText() as? PotsikShotAction.Ask)?.question ?: return
        } else {
            draft
        }
        // The assist snapshot and the frame, if any, go out with this question —
        // and the field is marked with what was actually sent, so the answer to
        // it clears the field and nothing else does.
        //
        // Launched, not called: converting the frame writes a full-screen PNG to
        // the cache, and that write must not be the click's own frame. The
        // question still follows the file — `ask` returns only once it has
        // landed — and nothing but this coroutine touches the pill meanwhile.
        sending = true
        scope.launch {
            try {
                // The conversation the cloud answers in is loaded when the
                // window opens; a question asked before it lands would open a
                // new dialogue instead of continuing this one.
                awaitConversation()
                val outcome = if (shot != null) {
                    question.askAboutShot(shot, questionText, ::questionWithScreen)
                } else {
                    question.ask(draft, ::questionWithScreen)
                }
                when (outcome) {
                    is PotsikCloudQuestion.Outcome.Sent -> {
                        PotsikCloudDraft.markSent(outcome.question)
                        if (shot != null) shotFlow.sent(shot)
                        releaseShot()
                    }

                    // The frame could not be attached: nothing was sent, the draft and
                    // the picture stay where they are, and the pill says why. The
                    // bubble keeps the frame in hand, so the error does not eat it.
                    PotsikCloudQuestion.Outcome.ScreenFailed -> {
                        shotFlow.failed()
                        setState(PotsikCloudState(phase = PotsikCloudPhase.Error, trouble = PotsikCloudTrouble.ScreenCaptureFailed))
                    }

                    // The frame is not in hand any more and this question is not
                    // the reason: a newer capture owns the bubble now, or the
                    // cloud was closed. Nothing was sent.
                    PotsikCloudQuestion.Outcome.FrameLost -> Unit

                    PotsikCloudQuestion.Outcome.Nothing -> Unit
                }
            } finally {
                // Every way out — sent, failed, nothing to ask, thrown — lowers
                // the flag: a stuck `true` would leave [Отправить] dead for the
                // rest of the window's life, and the user owes a retry.
                sending = false
            }
        }
    }

    /**
     * A transcript, on its way to the chat: the same rules as the field — the
     * frame rides with the question, and a frame that cannot be attached stops
     * the turn instead of being dropped quietly.
     *
     * The screenshot bubble's microphone runs the controller in manual mode, so
     * a transcript reaches here only when the user sends it ([PotsikVoiceAction.Send]);
     * it is a caption for the frame and goes out with it.
     */
    private fun sendSpoken(spoken: String) {
        // Same rule as [onSendText]: one question of this window at a time.
        if (sending) return
        val flowState = shotFlow.state.value
        val shot = if (flowState.hasShot) flowState.shot else null
        val questionText = if (shot != null) {
            (shotFlow.askVoice(spoken) as? PotsikShotAction.Ask)?.question ?: return
        } else {
            spoken
        }
        // Same reason as [onSendText]: the frame's write is off the main thread,
        // and the turn only leaves once the file is there.
        sending = true
        scope.launch {
            try {
                awaitConversation()
                val outcome = if (shot != null) {
                    question.askAboutShot(shot, questionText, ::questionWithScreen)
                } else {
                    question.ask(spoken, ::questionWithScreen)
                }
                when (outcome) {
                    is PotsikCloudQuestion.Outcome.Sent -> {
                        if (shot != null) shotFlow.sent(shot)
                        releaseShot()
                    }

                    PotsikCloudQuestion.Outcome.ScreenFailed -> {
                        // The loop is in Thinking for a question that was never sent:
                        // stop it and say why, rather than leaving the pill waiting.
                        handsFree.stop()
                        PotsikCloudVoice.setActive(false)
                        shotFlow.failed()
                        setState(
                            PotsikCloudState(phase = PotsikCloudPhase.Error, trouble = PotsikCloudTrouble.ScreenCaptureFailed),
                        )
                    }

                    // A newer capture or a closed cloud owns the frame now.
                    PotsikCloudQuestion.Outcome.FrameLost -> Unit

                    PotsikCloudQuestion.Outcome.Nothing -> Unit
                }
            } finally {
                sending = false
            }
        }
    }

    /** The frame has gone out with a question: the mode's own copy goes with it, the session stays. */
    private fun releaseShot() {
        screenMode.clearShot()
    }

    /**
     * [×] on the field: back to the shot bubble while the frame is in hand, to
     * the menu otherwise. The draft is kept for the next time.
     */
    fun onCloseText() {
        if (shotFlow.state.value.hasShot) {
            shotFlow.closeText()
            setState(PotsikCloudState(phase = PotsikCloudPhase.ShotPreview))
        } else {
            setState(PotsikCloudState())
        }
    }

    /**
     * «Экран»: a frame for the current conversation — and the bubble that asks
     * what to do with it.
     *
     * The owner's flow is two steps: the frame is taken, then the shot bubble
     * opens over Потсик with the preview and four icon actions (cancel, add
     * text, dictate, send). Nothing is sent by the capture itself; the request
     * is the user's ([PotsikCloudPhase.ShotPreview], [PotsikShotFlow]). The
     * consent dialog still comes first when no session lives; the frame is
     * taken when the dialog answers, not before.
     */
    fun onScreen() {
        // A turn in progress is not interrupted by a capture nobody asked for:
        // the same rule the microphone follows.
        if (!potsikCloudInputsEnabled(state.phase)) return
        // The shot bubble is waiting for its own four actions: a new capture
        // would throw the frame in hand away without asking.
        if (state.phase == PotsikCloudPhase.ShotPreview) return
        val repository = repository
        if (repository == null) {
            // There is no chat to answer into (the app has never been opened):
            // a capture would produce a picture nobody can ask about.
            setState(PotsikCloudState(phase = PotsikCloudPhase.Error, trouble = PotsikCloudTrouble.NoChat))
            return
        }
        if (!potsikScreenshotVisionSupported(repository.supportedFileExtensions())) {
            // The frame would go to a model that cannot look at it: a paid
            // request with nothing to answer. Refused before anything is
            // captured, and the pill names the reason.
            setState(PotsikCloudState(phase = PotsikCloudPhase.Error, trouble = PotsikCloudTrouble.ShotNoVision))
            return
        }
        // A retry after a failed ask may still have the old frame in hand: it
        // is replaced by the new capture, and the mode's own copy goes with it.
        if (shotFlow.state.value.hasShot) {
            question.dropShot()
            shotFlow.dropped()
            screenMode.clearShot()
        }
        PotsikScreenProjection.listener = screenListener
        // The phase goes up before the capture, not after it. The capture
        // suspends — the consent dialog's answer, then a frame off the mirror —
        // and a second tap inside that window would start a second capture for
        // the same request. [PotsikCloudPhase.Capturing] is also what the pill
        // shows: a disabled button with an indicator, not a menu that ignores
        // the tap.
        setState(
            PotsikCloudState(
                phase = if (screenMode.sessionActive) PotsikCloudPhase.Capturing else PotsikCloudPhase.AwaitingConsent,
            ),
        )
        Log.i(TAG, "onScreen: sessionActive=${screenMode.sessionActive}")
        scope.launch {
            when (screenMode.tap()) {
                PotsikScreenStep.AskConsent -> {
                    Log.i(TAG, "onScreen: asking for consent")
                    context.startActivity(potsikScreenConsentIntent(context))
                }

                PotsikScreenStep.Captured -> showScreen(announce = true)
            }
        }
    }

    /**
     * The session's answers. They arrive on the main thread, where the cloud's
     * own state lives, so nothing has to be posted.
     */
    private val screenListener = object : PotsikScreenProjection.Listener {
        override fun onScreenReady() {
            scope.launch {
                // The dialog is gone and the frame is on its way: the pill says
                // so for the length of the capture instead of showing a menu
                // that cannot be used yet.
                setState(PotsikCloudState(phase = PotsikCloudPhase.Capturing))
                screenMode.onConsentGranted()
                showScreen(announce = true)
            }
        }

        override fun onScreenDenied() {
            screenMode.onConsentDenied()
            showScreen()
        }

        override fun onScreenFailed() {
            screenMode.onSessionFailed()
            showScreen()
        }

        override fun onScreenRevoked() {
            screenMode.onRevoked()
            showScreen()
        }
    }

    /**
     * Draws what the screen mode has: the wait, the question about the frame,
     * or the reason it did not work. Every branch of the mode goes through
     * here, so the pill and the state machine cannot disagree about what is
     * happening.
     */
    private fun showScreen(announce: Boolean = false) {
        val screen = screenMode.state.value
        when (screen.phase) {
            PotsikScreenPhase.Shot -> {
                val shot = screen.shot
                if (shot == null) {
                    setState(
                        PotsikCloudState(phase = PotsikCloudPhase.Error, trouble = PotsikCloudTrouble.ScreenCaptureFailed),
                    )
                    return
                }
                // «Снял → облачко»: the frame opens the shot bubble and nothing
                // is sent by itself. The haptic belongs to this moment — the
                // frame is taken, the function worked.
                question.attach(shot)
                shotFlow.editDraft(PotsikCloudDraft.text.value)
                shotFlow.captured(shot)
                if (announce) shell?.haptic(HapticFeedbackConstants.CONFIRM)
                Log.i(TAG, "showScreen: captured ${shot.width}x${shot.height}, bubble opened")
                setState(PotsikCloudState(phase = PotsikCloudPhase.ShotPreview))
            }

            PotsikScreenPhase.AwaitingConsent -> setState(PotsikCloudState(phase = PotsikCloudPhase.AwaitingConsent))

            PotsikScreenPhase.Failed -> setState(
                PotsikCloudState(phase = PotsikCloudPhase.Error, trouble = screen.trouble),
            )

            // Back to the menu: the session is the mode's own business and
            // survives a removed frame.
            PotsikScreenPhase.Off -> setState(PotsikCloudState())
        }
    }

    /**
     * #4 of the shot bubble: send the frame with the default caption.
     *
     * The caption tells the agent it is looking at a screen ([potsikScreenshotCaption]);
     * the chat's send path drops a question with no text, so a captionless
     * screenshot would be lost. [PotsikCloudQuestion] writes the frame to the
     * cache, spends it, and hands the pair to [PotsikCloudAsker], which lands
     * the answer on this pill.
     */
    fun onSendShot() {
        if (sending) return
        val flowState = shotFlow.state.value
        val shot = flowState.shot ?: return
        if (flowState.step != PotsikShotStep.Preview) return
        sending = true
        scope.launch {
            try {
                awaitConversation()
                val caption = potsikScreenshotCaption(repository?.chatHistory?.value.orEmpty())
                val action = shotFlow.askBare(caption)
                if (action !is PotsikShotAction.Ask) return@launch
                Log.i(TAG, "onSendShot: sending bare caption")
                when (question.askAboutShot(shot, action.question, ::questionWithScreen)) {
                    is PotsikCloudQuestion.Outcome.Sent -> {
                        shotFlow.sent(shot)
                        releaseShot()
                    }

                    // The frame could not be written: nothing was sent, the frame
                    // stays in the bubble, and the error names the reason.
                    PotsikCloudQuestion.Outcome.ScreenFailed -> {
                        shotFlow.failed()
                        setState(
                            PotsikCloudState(phase = PotsikCloudPhase.Error, trouble = PotsikCloudTrouble.ShotNotSaved),
                        )
                    }

                    // A newer capture took its place while the conversation was
                    // being restored: the new frame owns the bubble now.
                    PotsikCloudQuestion.Outcome.FrameLost -> Unit

                    PotsikCloudQuestion.Outcome.Nothing -> {
                        shotFlow.failed()
                        setState(PotsikCloudState())
                    }
                }
            } finally {
                sending = false
            }
        }
    }

    /**
     * #1 of the shot bubble: cancel anything to do with this frame and send
     * nothing. The mode's session stays alive (one consent per mode), and the
     * bubble goes back to the menu.
     *
     * The draft is dropped on purpose — cancel clears the whole pending
     * request — and the transcript is folded so [close] does not bring it
     * back as a draft afterwards.
     */
    fun onCancelShot() {
        handsFree.stop()
        PotsikCloudVoice.setActive(false)
        asker.reset()
        voiceFold.folded(handsFree.transcript.value)
        PotsikCloudDraft.forgetSent()
        PotsikCloudDraft.clear()
        question.dropShot()
        shotFlow.cancel()
        screenMode.clearShot()
        Log.i(TAG, "onCancelShot: shot and draft dropped")
        setState(PotsikCloudState())
    }

    /** A tap on the pill: the barge-in while he is talking, a fresh attempt otherwise. */
    fun onPillTap() {
        when (state.phase) {
            PotsikCloudPhase.Speaking, PotsikCloudPhase.Listening ->
                // The voice loop's barge-in — but a reply to a typed question
                // has no loop behind it, and [Стоп] must still dismiss it.
                if (handsFree.isActive) handsFree.interrupt() else setState(PotsikCloudState())

            else -> Unit
        }
    }

    /** [Отмена] / [×] on the pill: the loop stops, the cloud goes back to the menu. */
    fun onCancel() {
        handsFree.stop()
        PotsikCloudVoice.setActive(false)
        asker.reset()
        PotsikCloudDraft.forgetSent()
        // A frame still in hand returns to its bubble: the cancel ended the
        // voice turn, not the screenshot request.
        if (shotFlow.state.value.hasShot) {
            shotFlow.stopVoice()
            setState(PotsikCloudState(phase = PotsikCloudPhase.ShotPreview))
        } else {
            setState(PotsikCloudState())
        }
    }

    /**
     * One tap on the voice bubble.
     *
     * The decision — what stops, what is kept, what is sent — belongs to
     * [potsikVoiceOutcome], in commonMain, where a test proves that «Отмена» and
     * «Вставить в поле без отправки» send nothing. This only carries it out, so
     * the overlay stays a window and not a second copy of the rules.
     */
    fun onVoiceAction(action: PotsikVoiceAction) {
        val outcome = potsikVoiceOutcome(
            action = action,
            transcript = handsFree.transcript.value,
            draft = PotsikCloudDraft.text.value,
        )
        when (outcome) {
            PotsikVoiceOutcome.Nothing -> Unit

            PotsikVoiceOutcome.Restart -> handsFree.restartListening()

            is PotsikVoiceOutcome.KeepText -> {
                outcome.text?.let { text ->
                    PotsikCloudDraft.set(text)
                    shotFlow.editDraft(text)
                }
                // The phrase is in the draft now; close() must not fold it again.
                voiceFold.folded(handsFree.transcript.value)
                handsFree.finishListening()
                // The field is where the text goes. The loop already let go of
                // the microphone, so opening it cannot collide with a session.
                // With a screenshot in hand the field opens with the frame
                // attached, so the dictation became the caption for it.
                shotFlow.voiceToText()
                setState(PotsikCloudState(phase = PotsikCloudPhase.TextInput))
            }

            is PotsikVoiceOutcome.Cancel -> {
                outcome.text?.let { text ->
                    PotsikCloudDraft.set(text)
                    shotFlow.editDraft(text)
                }
                // Same as keep-text: the phrase is in the draft, not pending.
                voiceFold.folded(handsFree.transcript.value)
                onCancel()
            }

            is PotsikVoiceOutcome.Send -> {
                // Dictation for a screenshot is one caption, not a dialogue:
                // the loop must not reopen the microphone after the answer.
                val captionForShot = shotFlow.state.value.hasShot
                handsFree.sendNow(outcome.text)
                if (captionForShot) handsFree.requestStopAfterCurrentReply()
            }

            PotsikVoiceOutcome.Retry -> handsFree.resume()
        }
    }

    fun onRetry() {
        if (state.unsent) {
            // A retry is already in flight: the frame rides with the asker's
            // `lastFiles`, and a second tap would be a second paid request with
            // the same picture. The asker marks the question as thinking
            // synchronously, before its coroutine starts, so this read is enough
            // — the asker's own «a second question replaces the first» rule is
            // left alone.
            if (asker.answer.value is PotsikCloudAsker.Answer.Thinking) return
            asker.retry()
            return
        }
        // A screen failure is retried the way it was started: ask for consent
        // again if the session is gone, take a frame if it is still there.
        if (state.trouble.isScreenTrouble()) {
            onScreen()
            return
        }
        handsFree.resume()
    }

    // ---- drawing -------------------------------------------------------------

    @Composable
    private fun PotsikCloudRoot() {
        val appSettings = settings
        val themeMode by (appSettings?.themeModeFlow ?: remember { MutableStateFlow(ThemeMode.System) }).collectAsState()
        val appLanguage by (appSettings?.appLanguageFlow ?: remember { MutableStateFlow(AppLanguage.System) }).collectAsState()
        val systemInDark = isSystemInDarkTheme()
        val dark = when (themeMode) {
            ThemeMode.System -> systemInDark
            ThemeMode.Light -> false
            ThemeMode.Dark, ThemeMode.OledBlack -> true
        }
        val languageCode = when (appLanguage) {
            AppLanguage.System -> Locale.getDefault().language
            AppLanguage.Russian -> "ru"
            AppLanguage.English -> "en"
        }
        // 120 ms in, per the spec: the content fades and grows inside a window
        // whose bounds were already set.
        val appear = remember { Animatable(0f) }
        LaunchedEffect(Unit) {
            appear.animateTo(1f, tween(durationMillis = OPEN_MS, easing = FastOutSlowInEasing))
        }
        // Every tap inside the cloud is the confirmation the app gives a tap. The
        // capsule lives in commonMain and knows nothing about Android, so the
        // haptic is added here, where the window is: it covers the three buttons
        // and the pill's own [Стоп] / [×], which go through the same callbacks.
        val tapped: (() -> Unit) -> () -> Unit = { action ->
            {
                shell?.haptic(HapticFeedbackConstants.CONFIRM)
                action()
            }
        }
        CompositionLocalProvider(LocalAppLanguageCode provides languageCode) {
            MaterialTheme(colorScheme = if (dark) DarkColorScheme else LightColorScheme) {
                val draft by PotsikCloudDraft.text.collectAsState()
                // The screenshot request: the frame in hand, the step it is in,
                // and the preview decoded for the bubble (once per frame).
                val shotState by shotFlow.state.collectAsState()
                val shotUi = remember(shotState.shot) {
                    shotState.shot?.let { shot ->
                        PotsikShotUi(
                            preview = shot.preview(),
                            label = potsikScreenshotSizeLabel(shot.width, shot.height),
                        )
                    }
                }
                // The live session: the same controller the chat drives, so the
                // bubble's wave is the microphone's own level and not an
                // animation that merely looks like one.
                val liveRecording by handsFree.recording.collectAsState()
                // The session's own numbers: the recorder reports fragments, so the
                // clock is ticked here — a bubble that only moved when a phrase
                // landed would look frozen during a silence.
                val run = pinRun.value
                var elapsed by remember(run.sessionId, run.phase) { mutableStateOf(0L) }
                LaunchedEffect(run.sessionId, run.phase) {
                    if (!run.isLive) return@LaunchedEffect
                    while (true) {
                        elapsed = (System.currentTimeMillis() - run.startedAtMs).coerceAtLeast(0)
                        delay(PIN_TICK_MS)
                    }
                }
                PotsikCloudCapsule(
                    state = state,
                    voiceAvailable = voiceAvailable,
                    draft = draft,
                    shot = shotUi,
                    recording = liveRecording,
                    tailAbove = tailAbove.value,
                    onDraftChange = { text ->
                        if (shotFlow.state.value.step != PotsikShotStep.None) shotFlow.editDraft(text)
                        PotsikCloudDraft.set(text)
                    },
                    onSendText = tapped(::onSendText),
                    onCloseText = tapped(::onCloseText),
                    onVoice = tapped(::onVoice),
                    onText = tapped(::onText),
                    onScreen = tapped(::onScreen),
                    onShotCancel = tapped(::onCancelShot),
                    onShotSend = tapped(::onSendShot),
                    onPillTap = tapped(::onPillTap),
                    onCancel = tapped(::onCancel),
                    onRetry = tapped(::onRetry),
                    onOpenSettings = tapped(::onOpenSettings),
                    // The bubble's actions are taps like the rest: the haptic
                    // is the same confirmation, and the decision is the
                    // overlay's [onVoiceAction].
                    onVoiceAction = { action ->
                        shell?.haptic(HapticFeedbackConstants.CONFIRM)
                        onVoiceAction(action)
                    },
                    // The session: its snapshot while it is live, and the two taps
                    // its bubble offers. A tap is the same confirmation as the rest.
                    pin = if (run.isLive) {
                        PotsikPinUi(
                            elapsedMs = elapsed,
                            segments = run.segments,
                            lastText = run.lastText,
                            level = run.level,
                            speaking = run.phase == PinRunPhase.Listening,
                            paused = run.phase == PinRunPhase.Paused,
                        )
                    } else {
                        null
                    },
                    onPin = tapped(::onPin),
                    onPinAction = { action ->
                        shell?.haptic(HapticFeedbackConstants.CONFIRM)
                        onPinAction(action)
                    },
                    modifier = Modifier.graphicsLayer {
                        alpha = appear.value
                        val scale = 0.92f + 0.08f * appear.value
                        scaleX = scale
                        scaleY = scale
                    },
                )
            }
        }
    }

    private companion object {
        const val TAG = "PotsikCloud"
        const val OPEN_MS = 120
        const val CLOUD_FADE_MS = 90L
        const val THINKING_CANCEL_MS = 3_000L

        /** The session clock's tick: one second, the unit the bubble shows. */
        const val PIN_TICK_MS = 1_000L
    }
}

/**
 * The window's shell: it hosts the Compose content and turns a tap outside the
 * capsule into a close, which is the spec's «тап мимо».
 *
 * `FLAG_WATCH_OUTSIDE_TOUCH` delivers `ACTION_OUTSIDE` here; the capsule itself
 * keeps its own taps.
 */
private class CloudShell(context: Context) : FrameLayout(context) {

    var windowParams: WindowManager.LayoutParams? = null
    var onOutsideTouch: (() -> Unit)? = null

    fun attachContent(owner: CloudWindowOwner, content: @Composable () -> Unit) {
        setViewTreeLifecycleOwner(owner)
        setViewTreeViewModelStoreOwner(owner)
        setViewTreeSavedStateRegistryOwner(owner)
        val compose = ComposeView(context).apply { setContent(content) }
        addView(compose, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    /** A haptic tick from a window that has no activity behind it. */
    fun haptic(constant: Int) {
        runCatching { performHapticFeedback(constant) }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
            onOutsideTouch?.invoke()
            return true
        }
        return super.onTouchEvent(event)
    }
}

/**
 * The lifecycle a ComposeView in a system window asks for — the same three
 * owners the character's window provides, for the same reason: an overlay has
 * no activity behind it.
 */
private class CloudWindowOwner :
    LifecycleOwner,
    ViewModelStoreOwner,
    SavedStateRegistryOwner {

    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry

    private val store = ViewModelStore()
    override val viewModelStore: ViewModelStore get() = store

    private val savedStateController = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    fun start() {
        savedStateController.performRestore(null)
        registry.currentState = Lifecycle.State.STARTED
        registry.currentState = Lifecycle.State.RESUMED
    }

    fun destroy() {
        registry.currentState = Lifecycle.State.DESTROYED
        store.clear()
    }
}

/**
 * The intent that opens [PotsikTextInputActivity] — the standalone text screen.
 *
 * The cloud no longer goes through it: a question about a shot is asked in the
 * capsule itself, so the overlay never leaves the screen the owner is on. The
 * activity stays for the entries that start outside the cloud, and its way in
 * is kept here, next to the rest of its platform glue.
 */
internal fun potsikTextInputIntent(context: Context): Intent = Intent(context, PotsikTextInputActivity::class.java).apply {
    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
}
