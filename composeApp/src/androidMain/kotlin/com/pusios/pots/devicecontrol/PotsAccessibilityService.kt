package com.pusios.pots.devicecontrol

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The AccessibilityService behind the agent's `input_control` tool.
 *
 * Android only lets the owner switch an accessibility service on, in the system settings; the
 * app cannot enable it and the agent does not try. While the service is off (or not connected)
 * `capabilities_detail.accessibility` / `input_control` are `false` and the tool fails with a
 * clear error.
 *
 * What it performs is the public accessibility API and nothing else: `dispatchGesture` for
 * taps and swipes (`canPerformGestures`), `performGlobalAction` for the system keys, and
 * `ACTION_SET_TEXT` / the IME enter action on the focused input field. Window content is
 * retrieved only for that focused field; events are not collected and the screen tree is never
 * reported back to the controller.
 */
class PotsAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        bound = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        clear()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        clear()
        super.onDestroy()
    }

    private fun clear() {
        if (bound === this) bound = null
    }

    /** A tap: a one-point stroke, long enough for Android to read it as a press. */
    fun performTap(
        x: Int,
        y: Int,
    ): Boolean {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        return performGesture(path, TAP_DURATION_MS)
    }

    fun performSwipe(
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        durationMs: Long,
    ): Boolean {
        val path = Path().apply {
            moveTo(x1.toFloat(), y1.toFloat())
            lineTo(x2.toFloat(), y2.toFloat())
        }
        return performGesture(path, durationMs)
    }

    private fun performGesture(
        path: Path,
        durationMs: Long,
    ): Boolean {
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceAtLeast(1L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val latch = CountDownLatch(1)
        val completed = AtomicBoolean(false)
        val dispatched = runCatching {
            dispatchGesture(
                gesture,
                object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        completed.set(true)
                        latch.countDown()
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        latch.countDown()
                    }
                },
                null,
            )
        }.getOrDefault(false)
        if (!dispatched) return false
        if (!latch.await(GESTURE_TIMEOUT_MS, TimeUnit.MILLISECONDS)) return false
        return completed.get()
    }

    fun performKey(key: AndroidInputKey): Boolean = when (key) {
        AndroidInputKey.BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
        AndroidInputKey.HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
        AndroidInputKey.RECENTS -> performGlobalAction(GLOBAL_ACTION_RECENTS)
        AndroidInputKey.NOTIFICATIONS -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
        AndroidInputKey.QUICK_SETTINGS -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
        AndroidInputKey.LOCK_SCREEN -> performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
        AndroidInputKey.ENTER -> pressImeEnter()
    }

    /** Enter on the focused field: the IME action arrived in Android 11 (API 30). */
    private fun pressImeEnter(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val focused = focusedInput() ?: return false
        return focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
    }

    fun setInputText(value: String): Boolean {
        val focused = focusedInput() ?: return false
        val arguments = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
        }
        return focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
    }

    private fun focusedInput(): AccessibilityNodeInfo? = runCatching {
        rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
    }.getOrNull()

    companion object {
        private const val TAP_DURATION_MS = 60L
        private const val GESTURE_TIMEOUT_MS = 3_000L

        @Volatile
        private var bound: PotsAccessibilityService? = null

        /** True only while Android has the service bound (the owner switched it on). */
        val connected: Boolean get() = bound != null

        internal fun instance(): PotsAccessibilityService? = bound

        /** True when the owner enabled Pots' service in Android → Settings → Accessibility. */
        fun isEnabledInSettings(context: Context): Boolean {
            val manager = context.getSystemService(AccessibilityManager::class.java) ?: return false
            val ownPackage = context.packageName
            val serviceName = PotsAccessibilityService::class.java.name
            return manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any { info ->
                val service = info.resolveInfo?.serviceInfo
                service != null && service.packageName == ownPackage && service.name == serviceName
            }
        }
    }
}

/**
 * [AndroidInputController] over [PotsAccessibilityService]: the tool set only talks to this
 * object, so its `connected` flag is the real service state at the moment of the call and every
 * refusal (gesture cancelled, no focused field, field rejects text, Android 10 without the IME
 * enter action) comes back as an honest [IllegalStateException].
 */
object AndroidAccessibilityInput : AndroidInputController {

    override val connected: Boolean get() = PotsAccessibilityService.connected

    override fun tap(
        x: Int,
        y: Int,
    ) {
        val service = service()
        if (!service.performTap(x, y)) {
            throw IllegalStateException(
                "tap at ($x, $y) was not performed: the system cancelled the gesture " +
                    "(another gesture in flight, or the screen is off/locked)",
            )
        }
    }

    override fun swipe(
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        durationMs: Long,
    ) {
        val service = service()
        if (!service.performSwipe(x1, y1, x2, y2, durationMs)) {
            throw IllegalStateException(
                "swipe from ($x1, $y1) to ($x2, $y2) was not performed: the system cancelled the gesture " +
                    "(another gesture in flight, or the screen is off/locked)",
            )
        }
    }

    override fun key(key: AndroidInputKey) {
        val service = service()
        if (key == AndroidInputKey.ENTER && Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            throw IllegalStateException("key 'enter' needs Android 11 or newer: the IME enter action arrived in API 30")
        }
        if (!service.performKey(key)) {
            throw IllegalStateException(
                "key '${key.wire}' was refused by the system: no focused input field accepts it, " +
                    "or this device's accessibility service cannot perform it",
            )
        }
    }

    override fun text(value: String) {
        val service = service()
        if (!service.setInputText(value)) {
            throw IllegalStateException(
                "text was not entered: no editable field is focused on the device, " +
                    "or the field refuses accessibility text (password fields do)",
            )
        }
    }

    private fun service(): PotsAccessibilityService = PotsAccessibilityService.instance()
        ?: throw IllegalStateException(AndroidDeviceTools.INPUT_UNAVAILABLE_MESSAGE)
}
