// Fakes for the consent-gated Android hooks: every test drives the tool set through these
// seams instead of the Android framework, so no device, emulator or MediaProjection dialog is
// needed to check the capability flags, the refusals and the argument validation.

package com.pusios.pots.devicecontrol

class FakeScreenCapture(
    override var active: Boolean = false,
    var frame: AndroidScreenFrame = AndroidScreenFrame("jpeg", 1080, 2400, ByteArray(16) { it.toByte() }),
) : AndroidScreenCapture {
    val requests = ArrayList<AndroidScreenCaptureRequest>()
    var failure: IllegalStateException? = null

    override fun capture(request: AndroidScreenCaptureRequest): AndroidScreenFrame {
        requests += request
        failure?.let { throw it }
        return frame
    }
}

data class FakeSwipe(
    val x1: Int,
    val y1: Int,
    val x2: Int,
    val y2: Int,
    val durationMs: Long,
)

class FakeInput(
    override var connected: Boolean = false,
) : AndroidInputController {
    val taps = ArrayList<Pair<Int, Int>>()
    val swipes = ArrayList<FakeSwipe>()
    val keys = ArrayList<AndroidInputKey>()
    val texts = ArrayList<String>()
    var failure: IllegalStateException? = null

    private fun failIfAsked() {
        failure?.let { throw it }
    }

    override fun tap(
        x: Int,
        y: Int,
    ) {
        failIfAsked()
        taps += x to y
    }

    override fun swipe(
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        durationMs: Long,
    ) {
        failIfAsked()
        swipes += FakeSwipe(x1, y1, x2, y2, durationMs)
    }

    override fun key(key: AndroidInputKey) {
        failIfAsked()
        keys += key
    }

    override fun text(value: String) {
        failIfAsked()
        texts += value
    }
}

class FakeApps(
    var apps: List<AndroidAppEntry> =
        listOf(
            AndroidAppEntry("com.example.notes", "Notes"),
            AndroidAppEntry("org.mozilla.firefox", "Firefox"),
        ),
) : AndroidAppCatalog {
    val launched = ArrayList<String>()
    var failure: IllegalStateException? = null

    override fun listLaunchable(): List<AndroidAppEntry> = apps

    override fun launch(packageName: String) {
        failure?.let { throw it }
        launched += packageName
    }
}

class FakeClipboard(
    override var canRead: Boolean = false,
    var content: String? = "copied text",
) : AndroidClipboard {
    val written = ArrayList<String>()

    override fun getText(): String? = content

    override fun setText(text: String) {
        written += text
        content = text
    }
}
