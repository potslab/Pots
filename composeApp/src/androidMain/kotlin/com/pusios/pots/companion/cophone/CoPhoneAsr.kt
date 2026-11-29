package com.pusios.pots.companion.cophone

import android.util.Log
import com.pusios.pots.speech.vosk.VoskModels
import org.json.JSONObject
import org.vosk.Recognizer

/**
 * Offline speech recognition for the cube dialog, fed the cube's decoded PCM.
 *
 * Model management (install from the bundled asset or download, load, delete)
 * lives in [VoskModels] and is shared with the hands-free recognizer; this
 * object is only the batch transcription of one decoded utterance. Nothing
 * degrades silently: [transcribe] returns null when the model is not loaded or
 * heard nothing, and the caller reports that to the cube — it does not fall
 * back to another engine or to the cloud endpoint.
 */
internal object CoPhoneAsr {
    private const val TAG = "CoPhoneAsr"

    /** Human-readable state for a diagnostic line (mirrors [VoskModels.status]). */
    val status: String
        get() = VoskModels.status

    /**
     * Transcribe 16 kHz mono PCM with the given model.
     *
     * [modelId] is the model the app's own settings name (`getSttVoskModel()`),
     * not a companion-local alias. Returns null when the model is unavailable,
     * the text is empty, or recognition failed — the caller reports that to the
     * cube and does not reach for another engine.
     */
    fun transcribe(pcm16: ShortArray, modelId: String): String? {
        val model = VoskModels.loadedModel(modelId) ?: return null
        if (pcm16.isEmpty()) return null
        var rec: Recognizer? = null
        return try {
            rec = Recognizer(model, 16000f)
            val bytes = CoPhoneOpus.pcmToBytes(pcm16)
            rec.acceptWaveForm(bytes, bytes.size)
            val json = JSONObject(rec.finalResult)
            val text = json.optString("text").trim()
            text.ifBlank { null }
        } catch (t: Throwable) {
            Log.w(TAG, "recognize failed", t)
            null
        } finally {
            try {
                rec?.close()
            } catch (_: Throwable) {
            }
        }
    }
}
