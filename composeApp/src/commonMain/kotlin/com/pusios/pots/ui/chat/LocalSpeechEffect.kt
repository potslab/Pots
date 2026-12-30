package com.pusios.pots.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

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
 *
 * Микрофон и озвучка взаимоисключающи: пока [handsFreeActive] ведёт разговор, голос
 * его — ответ озвучивает петля сама (закрывая микрофон до речи), здесь он
 * игнорируется. Пока микрофон пишет заметку ([voiceNoteRecording]), ответ не звучит
 * поверх записи и не теряется: он читается один раз сразу после её конца, если
 * «Озвучка» всё ещё включена.
 */
@Composable
internal fun LocalSpeechEffect(
    reply: History?,
    chatId: String?,
    enabled: Boolean,
    handsFreeActive: Boolean,
    voiceNoteRecording: Boolean = false,
    onSpeak: (History) -> Unit,
) {
    // Recomputed only when the chat changes: the answer that is already there belongs
    // to that chat's stored history, not to a turn the phone just witnessed.
    val storedReplyId = remember(chatId) { reply?.id }
    // Ответ, пришедший во время записи заметки: ждёт освобождения микрофона.
    var deferred by remember(chatId) { mutableStateOf<History?>(null) }
    LaunchedEffect(reply?.id) {
        val message = reply ?: return@LaunchedEffect
        if (message.id == storedReplyId) return@LaunchedEffect
        if (!enabled) return@LaunchedEffect
        if (message.spokenOnCompanion) return@LaunchedEffect
        if (handsFreeActive) return@LaunchedEffect
        if (message.content.isBlank()) return@LaunchedEffect
        if (voiceNoteRecording) {
            deferred = message
            return@LaunchedEffect
        }
        onSpeak(message)
    }
    LaunchedEffect(voiceNoteRecording, deferred, enabled, handsFreeActive) {
        if (voiceNoteRecording) return@LaunchedEffect
        val message = deferred ?: return@LaunchedEffect
        deferred = null
        // Голос петли сильнее отложенного ответа: он его уже не озвучит.
        if (enabled && !handsFreeActive) onSpeak(message)
    }
}
