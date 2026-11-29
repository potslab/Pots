package com.pusios.pots.handsfree

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * Speech recognition for the hands-free dialogue loop, backed by Android's
 * [android.speech.SpeechRecognizer].
 *
 * A **new** recognizer instance is created for every session and the previous
 * one is destroyed first. Keeping one instance across sessions is the bug the
 * owner hit as «первый запрос работает, второй не включает микрофон»:
 * `cancel()` only asks the recognition service to stop, so a `startListening()`
 * issued right after it lands on a service that is still tearing the previous
 * session down and answers `ERROR_RECOGNIZER_BUSY`. A fresh instance costs one
 * binder call and removes the race.
 *
 * Every failure is logged with its numeric code: the mapped enum cannot tell
 * "busy" from "no permission" from "service died", and the device's logcat is
 * the only place that distinction can be read later.
 *
 * The system recognizer ends a session on its own after a pause in speech; its
 * silence thresholds are implementation-defined and cannot be configured from
 * the app. That is a property of the engine, not of the loop: the loop never
 * cuts a session while it is still reporting speech.
 */
class AndroidSpeechToText(
    private val context: Context,
) : SpeechToText {

    private var recognizer: SpeechRecognizer? = null

    /**
     * True when the device has a speech recognition service.
     *
     * The microphone permission is *not* part of this: the button must stay visible even
     * before the permission was granted, otherwise the user could never ask for it.
     */
    override val isAvailable: Boolean
        get() = SpeechRecognizer.isRecognitionAvailable(context)

    /**
     * The profile is accepted and ignored: the platform recognizer has its own
     * lifecycle, ends a session on its own and cannot report fragments. The
     * continuous session never runs on it — it may need the network, and a
     * session must work in airplane mode.
     */
    override fun start(
        listener: SpeechToTextListener,
        profile: RecognitionProfile,
    ) {
        if (!hasRecordPermission()) {
            Log.w(TAG, "start refused: RECORD_AUDIO is not granted")
            listener.onError(SpeechToTextError.PermissionDenied)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            Log.w(TAG, "start refused: no recognition service on this device")
            listener.onError(SpeechToTextError.Unavailable)
            return
        }

        // The old instance is destroyed before the new one exists: a session
        // that is still running would otherwise answer the next start with
        // ERROR_RECOGNIZER_BUSY.
        release()
        val instance = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = instance

        instance.setRecognitionListener(
            object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    // The one callback that means the microphone really opened:
                    // a session that never reaches it is a session that will
                    // time out, and this line is where that is visible.
                    Log.i(TAG, "onReadyForSpeech")
                }

                override fun onBeginningOfSpeech() {
                    // Speech began: the loop's inactivity watchdog must not count
                    // this stretch of talking as silence.
                    listener.onSpeechStart()
                }

                override fun onRmsChanged(rmsdB: Float) {
                    // The system reports the level in dB, not 0..1, so the scale
                    // is normalised here once for both the wave and the
                    // watchdog's speech threshold.
                    listener.onLevel(((rmsdB - RMS_MIN_DB) / RMS_RANGE_DB).coerceIn(0f, 1f))
                }

                override fun onBufferReceived(buffer: ByteArray?) = Unit

                override fun onEndOfSpeech() {
                    // The engine is done listening and is finalising: the result
                    // arrives in onResults, and the indicator freezes its timer
                    // meanwhile instead of looking like it is still recording.
                    listener.onFinalising()
                }

                override fun onError(error: Int) {
                    // The numeric code is the only way to tell "busy" from
                    // "no permission" from "service died" after the fact.
                    Log.w(TAG, "onError code=$error (${error.errorName()})")
                    listener.onError(error.toSpeechToTextError())
                }

                override fun onResults(results: Bundle?) {
                    val transcript = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    Log.i(TAG, "onResults length=${transcript.length}")
                    if (transcript.isEmpty()) {
                        listener.onError(SpeechToTextError.NoMatch)
                    } else {
                        listener.onResult(transcript)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (partial.isNotEmpty()) {
                        listener.onPartial(partial)
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            },
        )

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
            )
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        }

        try {
            instance.startListening(intent)
            Log.i(TAG, "startListening")
        } catch (t: Exception) {
            Log.w(TAG, "startListening threw ${t.javaClass.simpleName}", t)
            listener.onError(SpeechToTextError.Failed)
        }
    }

    override fun stop() {
        runCatching { recognizer?.stopListening() }
    }

    override fun cancel() {
        // A dead recognition service throws from cancel() (DeadObjectException,
        // block 8) — the controller must always be able to reach Idle.
        runCatching { recognizer?.cancel() }
    }

    /** Releases the underlying recognizer. */
    override fun release() {
        runCatching { recognizer?.destroy() }
        recognizer = null
    }

    private fun hasRecordPermission(): Boolean = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.RECORD_AUDIO,
    ) == PackageManager.PERMISSION_GRANTED

    private companion object {
        /** The logcat tag the owner can filter on: `adb logcat -s PotsStt`. */
        const val TAG = "PotsStt"

        /**
         * `onRmsChanged` reports roughly −2 dB (silence) .. 10 dB (loud speech).
         * The scale is normalised here, once, for both the wave and the
         * watchdog's speech threshold.
         */
        const val RMS_MIN_DB = -2f
        const val RMS_RANGE_DB = 12f
    }
}

/**
 * Maps the Android error codes onto the platform-independent ones.
 *
 * The distinction is the one the user sees: a missing service, an unreachable
 * service, nothing heard, or the session failing for another reason are four
 * different sentences and four different next steps.
 */
private fun Int.toSpeechToTextError(): SpeechToTextError = when (this) {
    // Its own case, not Failed: «нет доступа к микрофону» is what the strip has
    // to say when the system refuses the recording, not «не расслышал».
    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> SpeechToTextError.PermissionDenied

    // The service could not be reached at all — its own reason, so the strip can
    // say «сервис распознавания недоступен» instead of «ничего не расслышал»
    // or, worse, «нет распознавания на устройстве»: the engine is there, the
    // network or the vendor's server is not.
    SpeechRecognizer.ERROR_NETWORK,
    SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
    SpeechRecognizer.ERROR_SERVER,
    -> SpeechToTextError.ServiceUnavailable

    // Silence is not a failure: the user simply did not say anything in time.
    SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
    SpeechRecognizer.ERROR_NO_MATCH,
    -> SpeechToTextError.NoMatch

    SpeechRecognizer.ERROR_AUDIO,
    SpeechRecognizer.ERROR_CLIENT,
    SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
    -> SpeechToTextError.Failed

    else -> SpeechToTextError.Failed
}

/** The code as a readable name, for the logcat line. */
private fun Int.errorName(): String = when (this) {
    SpeechRecognizer.ERROR_AUDIO -> "ERROR_AUDIO"
    SpeechRecognizer.ERROR_CLIENT -> "ERROR_CLIENT"
    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "ERROR_INSUFFICIENT_PERMISSIONS"
    SpeechRecognizer.ERROR_NETWORK -> "ERROR_NETWORK"
    SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "ERROR_NETWORK_TIMEOUT"
    SpeechRecognizer.ERROR_NO_MATCH -> "ERROR_NO_MATCH"
    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "ERROR_RECOGNIZER_BUSY"
    SpeechRecognizer.ERROR_SERVER -> "ERROR_SERVER"
    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "ERROR_SPEECH_TIMEOUT"
    else -> "ERROR_UNKNOWN"
}
