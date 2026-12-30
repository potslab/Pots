package com.pusios.pots.ui.media

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type

/**
 * Desktop: Escape inside a sheet or dialog closes that overlay.
 *
 * The sheet lives in its own popup root, and the screen's root key handler
 * sits in the window's root — once a sheet holds focus, keys never reach it.
 * Each host wraps its content with this modifier, so Escape there is the same
 * «close only the top frame» as Back (plan §6.1, W1).
 */
internal fun Modifier.overlayEscape(onClose: () -> Unit): Modifier = onPreviewKeyEvent { event ->
    if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
        onClose()
        true
    } else {
        false
    }
}

/**
 * The modal surfaces of the studio. One enum, one stack: every modal overlay
 * (sheet, dialog, full-screen editor, lightbox) is an entry of [MediaOverlayStack],
 * so Back/Escape and dismissal have a single source of truth (plan §6.1, §7 inv. 1).
 *
 * [TextEditor] is the text formatting panel in the bottom bar: it can live in
 * the stack only alone, and a modal that opens on top of it replaces it.
 */
enum class MediaOverlay {
    TextEditor,
    ImageEditor,
    VideoEditor,
    AudioEditor,
    Sequence,
    AudioClip,
    Lightbox,
    Export,
    CanvasPrompt,
    Projects,
    History,
    Models,
    Prompt,
    Voice,
    VoiceClone,
    Param,
    Aspect,
}

/** One frame of the overlay stack; [arg] is the layer/element id where relevant. */
data class OverlayFrame(val overlay: MediaOverlay, val arg: String? = null)

/**
 * Pure overlay stack (commonMain, no Compose): the rules are pinned in
 * [MediaOverlayStackTest]:
 * - push on an empty stack opens it;
 * - a modal replaces a non-empty stack (depth stays 1), except the one nested
 *   pair [MediaOverlay.Export] → [MediaOverlay.CanvasPrompt];
 * - [MediaOverlay.TextEditor] never coexists with a modal: pushing it over a
 *   modal is a no-op, pushing a modal over it replaces it;
 * - pop(expected) is idempotent and removes only the expected top frame.
 */
data class MediaOverlayStack(val frames: List<OverlayFrame> = emptyList()) {

    val top: OverlayFrame? get() = frames.lastOrNull()

    fun contains(overlay: MediaOverlay): Boolean = frames.any { it.overlay == overlay }

    fun push(overlay: MediaOverlay, arg: String? = null): MediaOverlayStack {
        val frame = OverlayFrame(overlay, arg)
        val current = top
        if (current == null) return MediaOverlayStack(listOf(frame))
        if (overlay == MediaOverlay.CanvasPrompt) {
            return when (current.overlay) {
                // The only nested pair: asking the model about the canvas from Export.
                MediaOverlay.Export -> MediaOverlayStack(listOf(current, frame))

                MediaOverlay.CanvasPrompt -> this

                // Over anything else the prompt is the only frame.
                else -> MediaOverlayStack(listOf(frame))
            }
        }
        if (overlay == MediaOverlay.TextEditor && current.overlay != MediaOverlay.TextEditor) {
            // A modal is open: the text editor stays closed.
            return this
        }
        // Any other overlay replaces the whole stack: a modal over a modal (or
        // over Export → CanvasPrompt) leaves one frame.
        return MediaOverlayStack(listOf(frame))
    }

    fun pop(expected: MediaOverlay? = null): MediaOverlayStack {
        val current = top ?: return this
        if (expected != null && current.overlay != expected) return this
        return MediaOverlayStack(frames.dropLast(1))
    }
}
