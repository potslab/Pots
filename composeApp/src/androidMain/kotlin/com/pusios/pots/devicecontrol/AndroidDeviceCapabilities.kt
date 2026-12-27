package com.pusios.pots.devicecontrol

/*
 * Seams between the Android tool set and the OS hooks that need the owner's consent.
 *
 * The hooks are plain interfaces so the tool logic — argument validation, honest error messages
 * and capability flags — is unit-tested on the JVM with fakes, while the Android bindings live
 * in [AndroidDeviceScreenCapture], [PotsAccessibilityService], [AndroidPackageApps] and
 * [AndroidSystemClipboard]. A capability is reported `true` only while its hook answers `true`
 * at the moment of the call: `capabilities_detail` never claims a consent or a service the
 * device does not actually have right now.
 */

/** One captured screen frame, already encoded and bounded to fit the agent's response budget. */
class AndroidScreenFrame(
    val format: String,
    val width: Int,
    val height: Int,
    val bytes: ByteArray,
)

/** What the agent asks a capture for: the format and how large the frame may be. */
data class AndroidScreenCaptureRequest(
    /** `jpeg` or `png`. */
    val format: String,
    /** Longest side of the returned frame, in pixels. */
    val maxSide: Int,
    /** Hard upper bound for the encoded bytes; the frame must fit or the capture fails. */
    val maxBytes: Int,
)

/**
 * Screen capture hook (MediaProjection). `active` is true only while the owner granted screen
 * capture on this device and the capture foreground service is mirroring the screen; a revoked
 * or never-granted session answers false, and [capture] then throws with the reason.
 */
interface AndroidScreenCapture {
    val active: Boolean

    fun capture(request: AndroidScreenCaptureRequest): AndroidScreenFrame
}

/** Keys `input_control` can send; every one is a documented Accessibility action, not a hack. */
enum class AndroidInputKey(val wire: String) {
    BACK("back"),
    HOME("home"),
    RECENTS("recents"),
    NOTIFICATIONS("notifications"),
    QUICK_SETTINGS("quick_settings"),
    LOCK_SCREEN("lock_screen"),
    ENTER("enter"),
    ;

    companion object {
        fun fromWire(value: String): AndroidInputKey? = entries.firstOrNull { it.wire == value.lowercase() }

        /** Keys an AccessibilityService performs as global actions (enter is an IME action instead). */
        val wireNames: List<String> = entries.map { it.wire }
    }
}

/**
 * Input injection hook (AccessibilityService the owner enabled in system settings). `connected`
 * is true only while that service is bound by the system; the agent never enables it itself.
 */
interface AndroidInputController {
    val connected: Boolean

    fun tap(
        x: Int,
        y: Int,
    )

    fun swipe(
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        durationMs: Long,
    )

    fun key(key: AndroidInputKey)

    fun text(value: String)
}

/** One launchable app as the agent reports it. */
data class AndroidAppEntry(
    val packageName: String,
    val label: String,
)

/** PackageManager hook: launcher apps and launching one of them. */
interface AndroidAppCatalog {
    fun listLaunchable(): List<AndroidAppEntry>

    /** Starts the app's launcher activity; throws [IllegalStateException] when it cannot. */
    fun launch(packageName: String)
}

/**
 * Clipboard hook. On Android 10+ a background app cannot read the clipboard at all, so
 * [canRead] is true only while Pots itself has an activity in the foreground on this device;
 * writing through [setText] needs no focus.
 */
interface AndroidClipboard {
    val canRead: Boolean

    /** Current clipboard text, or null when the clipboard is empty or holds no text. */
    fun getText(): String?

    fun setText(text: String)
}

/** JPEG qualities the screen capture tries in order before giving up on the frame size. */
val ANDROID_SCREEN_JPEG_QUALITIES: List<Int> = listOf(85, 70, 55, 40, 30, 20)

/**
 * Walks [qualities] in order and returns the first encoding that fits [maxBytes], or null when
 * even the lowest quality overshoots. Pure on purpose: the frame encoder is Android `Bitmap`
 * code, and this selection rule — the reason a phone screen fits under the agent's 512 KiB
 * response cap — is checked by a JVM unit test.
 */
fun androidScreenEncodeWithinBudget(
    maxBytes: Int,
    qualities: List<Int>,
    encode: (Int) -> ByteArray,
): Pair<Int, ByteArray>? {
    for (quality in qualities) {
        val bytes = encode(quality)
        if (bytes.size <= maxBytes) return quality to bytes
    }
    return null
}
