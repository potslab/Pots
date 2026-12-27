package com.pusios.pots.devicecontrol

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Whether one of Pots' own activities is in front on this device.
 *
 * Android 10+ denies clipboard reads to apps without input focus; the agent serves from a
 * background foreground-service, so its reads are refused unless the owner has Pots open on the
 * device. Tracking resumed activities is the honest signal for that: the capability flag and
 * the tool's error message both follow it instead of pretending the clipboard is readable.
 */
object AndroidAppFocus {
    private val registered = AtomicBoolean(false)
    private val resumed = AtomicInteger(0)

    val foreground: Boolean get() = resumed.get() > 0

    fun ensureRegistered(context: Context) {
        if (!registered.compareAndSet(false, true)) return
        val application = context.applicationContext as? Application
        if (application == null) {
            registered.set(false)
            return
        }
        val callbacks = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                resumed.incrementAndGet()
            }

            override fun onActivityPaused(activity: Activity) {
                resumed.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
            }

            override fun onActivityCreated(
                activity: Activity,
                savedInstanceState: Bundle?,
            ) = Unit

            override fun onActivityStarted(activity: Activity) = Unit

            override fun onActivityStopped(activity: Activity) = Unit

            override fun onActivitySaveInstanceState(
                activity: Activity,
                outState: Bundle,
            ) = Unit

            override fun onActivityDestroyed(activity: Activity) = Unit
        }
        // The callback list is read on the main thread while activities resume: register there.
        Handler(Looper.getMainLooper()).post { application.registerActivityLifecycleCallbacks(callbacks) }
    }
}

/**
 * [AndroidClipboard] over ClipboardManager.
 *
 * `clipboard_set` works from the agent service (writing the clipboard needs no focus);
 * `clipboard_get` is honest about Android 10+: `canRead` is true only while Pots has an activity
 * in the foreground, because the platform denies background reads and there is no root-free
 * way around it.
 */
class AndroidSystemClipboard(private val context: Context) : AndroidClipboard {

    override val canRead: Boolean
        get() = AndroidAppFocus.foreground && context.getSystemService(ClipboardManager::class.java) != null

    override fun getText(): String? {
        val manager = context.getSystemService(ClipboardManager::class.java) ?: return null
        val clip = runCatching { manager.primaryClip }.getOrNull() ?: return null
        if (clip.itemCount == 0) return null
        val text = runCatching { clip.getItemAt(0).coerceToText(context)?.toString() }.getOrNull()
        return text?.takeIf { it.isNotEmpty() }
    }

    override fun setText(text: String) {
        val manager = context.getSystemService(ClipboardManager::class.java)
            ?: throw IllegalStateException("clipboard is unavailable: this device has no ClipboardManager")
        manager.setPrimaryClip(ClipData.newPlainText(CLIPBOARD_LABEL, text))
    }

    private companion object {
        const val CLIPBOARD_LABEL = "Pots Device Agent"
    }
}
