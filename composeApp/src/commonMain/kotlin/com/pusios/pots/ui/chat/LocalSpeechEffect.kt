package com.pusios.pots.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember

/**
 * Drives the phone's own read-aloud for the chat that is on screen.
 *
 * [reply] is the finished answer of the current chat ([finalSpokenReply]), never the
 * decision whether to speak it: the decision lives here, because it depends on the
 * owner's setting and on where the answer came from. Both of those are checked
 * *inside* the effect — putting them in its key re-ran it whenever the setting
 * flipped, and the phone read the last finished answer again.
 *
 * The effect fires only for an answer that arrived while this chat was on screen.
 * The first answer of a chat is that chat's stored history: opening a saved chat (or
 * switching to another one) must stay silent, so it is remembered as already seen.
 */
@Composable
internal fun LocalSpeechEffect(
    reply: History?,
    chatId: String?,
    enabled: Boolean,
    handsFreeActive: Boolean,
    onSpeak: (History) -> Unit,
) {
    // Recomputed only when the chat changes: the answer that is already there belongs
    // to that chat's stored history, not to a turn the phone just witnessed.
    val storedReplyId = remember(chatId) { reply?.id }
    LaunchedEffect(reply?.id) {
        val message = reply ?: return@LaunchedEffect
        if (message.id == storedReplyId) return@LaunchedEffect
        if (!enabled) return@LaunchedEffect
        if (message.spokenOnCompanion) return@LaunchedEffect
        if (handsFreeActive) return@LaunchedEffect
        if (message.content.isBlank()) return@LaunchedEffect
        onSpeak(message)
    }
}
