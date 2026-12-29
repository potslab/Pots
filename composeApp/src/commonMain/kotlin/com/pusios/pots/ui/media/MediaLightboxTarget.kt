package com.pusios.pots.ui.media

import com.pusios.pots.media.MediaHistoryEntry

/** What the lightbox shows: a URL plus which player it needs. */
internal data class LightboxTarget(val url: String, val isVideo: Boolean, val isAudio: Boolean)

private const val HISTORY_LIGHTBOX_PREFIX = "history:"

/**
 * The stack arg of a lightbox opened from the journal: `history:<localId>:<track>`.
 * Element ids are UUIDs, so the prefixed form cannot collide with them.
 */
internal fun historyLightboxArg(localId: String, trackIndex: Int): String = "$HISTORY_LIGHTBOX_PREFIX$localId:$trackIndex"

/**
 * Resolves a lightbox frame argument (plan W1): either a canvas layer id or a
 * journal arg from [historyLightboxArg]. A layer that is gone or a journal
 * entry that disappeared resolves to null — the frame closes instead of
 * showing a black box.
 */
internal fun lightboxTarget(
    arg: String?,
    elements: List<CanvasLayer>,
    historyEntries: List<MediaHistoryEntry>,
): LightboxTarget? {
    if (arg.isNullOrEmpty()) return null
    if (arg.startsWith(HISTORY_LIGHTBOX_PREFIX)) {
        val rest = arg.removePrefix(HISTORY_LIGHTBOX_PREFIX)
        val localId = rest.substringBefore(':')
        val track = rest.substringAfter(':', "0").toIntOrNull() ?: 0
        val entry = historyEntries.firstOrNull { it.localId == localId } ?: return null
        val source = entry.trackSource(track) ?: return null
        return LightboxTarget(url = source, isVideo = entry.isVideo, isAudio = entry.isAudio)
    }
    val element = elements.firstOrNull { it.id == arg } as? MediaLayer ?: return null
    // Local copy first: it carries the real extension (the signed URL has none and expires).
    val url = element.localPath ?: element.url ?: return null
    return LightboxTarget(url = url, isVideo = element is VideoLayer, isAudio = element is AudioLayer)
}
