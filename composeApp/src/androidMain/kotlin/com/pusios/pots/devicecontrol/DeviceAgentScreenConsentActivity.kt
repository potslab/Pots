package com.pusios.pots.devicecontrol

import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.pusios.pots.overlay.potsikScreenCaptureIntent

/**
 * The consent dialog of the agent's screen capture, as an invisible activity.
 *
 * MediaProjection consent is an `Intent` with a result and only an activity can receive a
 * result, so the agent can never raise the dialog from its background service: the owner opens
 * the agent setup screen on this device and taps «Разрешить захват экрана». A granted answer
 * starts [DeviceAgentScreenService] (which becomes a `mediaProjection` foreground service and
 * only then calls `getMediaProjection`); a refusal or a tap outside the dialog is the same
 * answer and leaves `capabilities_detail.screen_capture` at `false`.
 */
class DeviceAgentScreenConsentActivity : ComponentActivity() {

    private val consent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null) {
            val intent = Intent(this, DeviceAgentScreenService::class.java)
                .putExtra(DeviceAgentScreenService.EXTRA_RESULT_CODE, result.resultCode)
                .putExtra(DeviceAgentScreenService.EXTRA_RESULT_DATA, data)
            runCatching { startForegroundService(intent) }
                .onFailure { AndroidDeviceAgent.recordError(this, it.message ?: "screen capture service did not start") }
        } else {
            AndroidDeviceAgent.recordError(this, "screen capture consent was refused on the device")
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!AndroidDeviceAgent.isEnrolled(this)) {
            AndroidDeviceAgent.recordError(this, "screen capture needs a provisioned device agent")
            finish()
            return
        }
        val manager = getSystemService(MediaProjectionManager::class.java)
        if (manager == null) {
            AndroidDeviceAgent.recordError(this, "screen capture is unavailable: no MediaProjectionManager")
            finish()
            return
        }
        // The same whole-display request the Потсик screen mode asks for: the agent captures the
        // screen, not a single app.
        runCatching { consent.launch(potsikScreenCaptureIntent(manager)) }
            .onFailure {
                AndroidDeviceAgent.recordError(this, it.message ?: "screen capture consent dialog failed")
                finish()
            }
    }
}
