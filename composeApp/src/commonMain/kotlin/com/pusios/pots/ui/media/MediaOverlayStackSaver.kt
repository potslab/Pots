package com.pusios.pots.ui.media

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver

/** Depth cap of the overlay stack: only Export → CanvasPrompt nests (plan §6.1). */
internal const val MEDIA_OVERLAY_MAX_DEPTH = 2

/**
 * Saves the overlay stack through configuration changes: one string per frame,
 * `"<name>|<arg>"`. Unknown names are dropped on restore (a renamed overlay
 * must not break the screen) and the depth is capped at [MEDIA_OVERLAY_MAX_DEPTH].
 */
internal val MediaOverlayStackSaver: Saver<MediaOverlayStack, Any> = listSaver<MediaOverlayStack, String>(
    save = { stack -> stack.frames.map { "${it.overlay.name}|${it.arg.orEmpty()}" } },
    restore = { list ->
        MediaOverlayStack(
            list.mapNotNull { raw ->
                val name = MediaOverlay.entries.firstOrNull { it.name == raw.substringBefore('|') }
                val arg = raw.substringAfter('|', "").ifEmpty { null }
                name?.let { OverlayFrame(it, arg) }
            }.take(MEDIA_OVERLAY_MAX_DEPTH),
        )
    },
)
