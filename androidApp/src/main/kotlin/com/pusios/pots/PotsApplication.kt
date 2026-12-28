package com.pusios.pots

import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Bundle
import com.pusios.pots.adb.ADB_DIRECTORY
import com.pusios.pots.adb.AdbMasterSwitch
import com.pusios.pots.adb.FileAdbLogMirror
import com.pusios.pots.adb.PotsAdbLog
import com.pusios.pots.adb.adbModule
import com.pusios.pots.data.TaskScheduler
import com.pusios.pots.overlay.PotsAppForeground
import com.pusios.pots.overlay.PotsOverlayService
import com.pusios.pots.overlay.PotsikScreenCaptureActivity
import com.pusios.pots.overlay.PotsikTextInputActivity
import com.pusios.pots.sandbox.sandboxModule
import com.pusios.pots.shared.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.android.ext.android.inject
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin

class PotsApplication : Application() {
    companion object {
        lateinit var instance: PotsApplication
            private set
    }

    private val taskScheduler: TaskScheduler by inject()

    private val adbMasterSwitch: AdbMasterSwitch by inject()

    /** How many of the app's own screens are started right now. */
    private var startedActivities: Int = 0

    /**
     * The overlay's helper screens live in the app's process but are not the app
     * being open: the consent activity is a transparent frame around the system
     * MediaProjection dialog, and the text field is a transparent frame around
     * a field. Counting them as «приложение на переднем плане» is how the
     * screenshot flow lost its own window: the consent dialog kept the process
     * "foreground" for its whole lifetime, the PixelTag rule hid the pet and
     * closed the cloud (ending the screen mode), and the frame that came back
     * from the dialog had nobody left to show it to — «после выбора ничего не
     * происходит».
     */
    private val transientActivities = setOf(
        PotsikScreenCaptureActivity::class.java,
        PotsikTextInputActivity::class.java,
    )

    override fun onCreate() {
        super.onCreate()
        com.pusios.pots.PotsAppContext.application = this
        startKoin {
            androidContext(this@PotsApplication)
            modules(appModule, sandboxModule, adbModule)
        }
        // The ADB step log survives a process restart in filesDir/adb/adb-log.txt: the in-memory
        // ring alone is gone when Android kills the app, which is exactly the session an owner
        // wants to read after a failed TV connection.
        PotsAdbLog.attachMirror(FileAdbLogMirror(java.io.File(filesDir, "$ADB_DIRECTORY/adb-log.txt")))
        // The pet's notification channel is made here, up front, never inside
        // onStartCommand: a channel built late is exactly how a foreground
        // service gets killed with ForegroundServiceDidNotStartInTime.
        ensureOverlayChannel()
        // Switching the ADB tools off must also drop the sockets they opened; the tools
        // themselves vanish from the agent's set on the next request.
        adbMasterSwitch.start(CoroutineScope(SupervisorJob() + Dispatchers.Default))
        // Track app foreground state so the scheduler only pushes a heartbeat notification
        // when the in-app banner isn't visible. ViewModel lifecycle is the wrong signal —
        // it survives backgrounding and only clears on Activity destruction.
        //
        // Counted over the app's own activities rather than ProcessLifecycleOwner:
        // the process starts for the overlay's transparent helpers too, and those
        // must not flip the PixelTag rule. onActivityStarted is also the one place
        // a foreground service may legally be started (Android 12+ forbids it from
        // the background), so the reconcile that can start the pet's service lives
        // here, and the flip below only shows/hides.
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                if (isTransient(activity)) return
                startedActivities++
                if (startedActivities == 1) onAppForegroundChanged(foreground = true)
            }

            override fun onActivityStopped(activity: Activity) {
                if (isTransient(activity)) return
                startedActivities = (startedActivities - 1).coerceAtLeast(0)
                if (startedActivities == 0) onAppForegroundChanged(foreground = false)
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    private fun isTransient(activity: Activity): Boolean = transientActivities.any { it.isInstance(activity) }

    private fun onAppForegroundChanged(foreground: Boolean) {
        taskScheduler.appInForeground = foreground
        PotsAppForeground.set(foreground)
        PotsOverlayService.onAppForeground()
        if (foreground) PotsOverlayService.reconcile(this)
    }

    private fun ensureOverlayChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                PotsOverlayService.CHANNEL,
                getString(R.string.potsik_overlay_channel_name),
                PotsOverlayService.CHANNEL_IMPORTANCE,
            ),
        )
    }
}
