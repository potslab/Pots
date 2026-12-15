package com.pusios.pots.overlay

/**
 * The window flags both overlay windows (the character and the cloud) share.
 *
 * A pure decision, next to the desktop build for the same reason as
 * [foregroundTypes]: `compileAndroidMain` only proves the code compiles, and
 * the flags are what decide whether taps reach the app underneath.
 *
 * NOT_TOUCH_MODAL is the one that matters here. FLAG_NOT_FOCUSABLE implies it
 * while the window is unfocusable, but the cloud drops FLAG_NOT_FOCUSABLE for
 * its text field ([withInputFocus]) — at that moment the implication is gone,
 * the window turns modal and swallows every tap on the screen, including the
 * ones beside the capsule. Spelling NOT_TOUCH_MODAL out keeps the pass-through
 * regardless of focus.
 *
 * The constants are the platform's own numbers rather than
 * `WindowManager.LayoutParams`'s, because this source set is compiled for the
 * desktop too, where the Android SDK is not on the classpath. Every value is
 * the documented `WindowManager.LayoutParams.FLAG_*` bit.
 */
internal fun overlayWindowFlags(): Int = WINDOW_FLAG_NOT_FOCUSABLE or
    WINDOW_FLAG_NOT_TOUCH_MODAL or
    WINDOW_FLAG_WATCH_OUTSIDE_TOUCH or
    WINDOW_FLAG_LAYOUT_NO_LIMITS or
    WINDOW_FLAG_SECURE

/**
 * Takes or returns the keyboard focus without disturbing the other flags.
 *
 * Focusable exactly while the cloud's text field is up; every other phase must
 * let the app underneath keep the keyboard and the back key. NOT_TOUCH_MODAL is
 * not touched, so dropping NOT_FOCUSABLE never makes the window modal.
 */
internal fun withInputFocus(flags: Int, focused: Boolean): Int = if (focused) {
    flags and WINDOW_FLAG_NOT_FOCUSABLE.inv()
} else {
    flags or WINDOW_FLAG_NOT_FOCUSABLE
}

/** `WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE` */
internal const val WINDOW_FLAG_NOT_FOCUSABLE = 0x00000008

/** `WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL` */
internal const val WINDOW_FLAG_NOT_TOUCH_MODAL = 0x00000020

/** `WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS` */
internal const val WINDOW_FLAG_LAYOUT_NO_LIMITS = 0x00000200

/** `WindowManager.LayoutParams.FLAG_SECURE` */
internal const val WINDOW_FLAG_SECURE = 0x00002000

/** `WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH` */
internal const val WINDOW_FLAG_WATCH_OUTSIDE_TOUCH = 0x00040000
