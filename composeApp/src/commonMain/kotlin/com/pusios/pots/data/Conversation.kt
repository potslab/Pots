package com.pusios.pots.data

import androidx.compose.runtime.Immutable
import com.pusios.pots.TerminalLine
import com.pusios.pots.ui.chat.History
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/**
 * A single file attachment on a chat message. Used both in-memory on `History` and
 * persisted on `Conversation.Message`. Binary content is base64-encoded.
 */
@Immutable
@Serializable
data class Attachment(
    val data: String,
    val mimeType: String,
    val fileName: String? = null,
)

@Serializable
data class Conversation(
    val id: String,
    val messages: List<Message>,
    val createdAt: Long,
    val updatedAt: Long,
    val title: String = "",
    val type: String = TYPE_CHAT,
    val shellTranscript: List<TerminalLine> = emptyList(),
) {
    companion object {
        const val TYPE_CHAT = "chat"
        const val TYPE_HEARTBEAT = "heartbeat"
        const val TYPE_INTERACTIVE = "interactive"
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    data class Message(
        val id: String,
        val role: String,
        val content: String,
        val attachments: List<Attachment> = emptyList(),
        val uiSubmission: UiSubmission? = null,
        val isThinking: Boolean = false,
        /**
         * The reply was produced by the companion (CoPots) dialogue and voiced by the cube.
         * Persisted so a reloaded conversation still knows the phone must not read it aloud.
         * Skipped when false, keeping the stored blob lean for the common case.
         */
        @EncodeDefault(EncodeDefault.Mode.NEVER)
        val spokenOnCompanion: Boolean = false,
        // Most messages have no reasoning trace; skip the null to keep the persisted blob lean.
        @EncodeDefault(EncodeDefault.Mode.NEVER)
        val reasoningContent: String? = null,
        // Token and timing metrics of the request that produced this reply. Only assistant
        // replies carry them; skipping the null keeps the persisted blob lean.
        @EncodeDefault(EncodeDefault.Mode.NEVER)
        val turnMetrics: TurnMetrics? = null,
        // Legacy single-file fields — retained for reading old persisted conversations.
        // New code writes only `attachments`; these remain null on newly saved messages.
        val mimeType: String? = null,
        val data: String? = null,
        val fileName: String? = null,
    )
}

/**
 * Snapshot of a pots-ui form the user submitted. Attached to the resulting User message so
 * the bubble renders as a frozen form (with the values the user picked) instead of the
 * cryptic "Responded with: ..." text. `sourceContent` holds the assistant message body that
 * originated the form — it's re-parsed at render time.
 */
@Immutable
@Serializable
data class UiSubmission(
    val sourceContent: String,
    val values: Map<String, String> = emptyMap(),
    val pressedEvent: String? = null,
)

@Serializable
data class ConversationsData(
    val version: Int = 2,
    val conversations: List<Conversation>,
)

/**
 * The chat row a persisted message becomes when a conversation is opened.
 *
 * Attachments prefer the modern field; the legacy single-file fields are read for
 * conversations saved before multi-attachment support. The companion origin travels
 * with the row, so a reloaded conversation does not turn the cube's answers back into
 * local ones the phone would read aloud.
 */
fun Conversation.Message.toHistory(): History {
    val rowAttachments = when {
        attachments.isNotEmpty() -> attachments.toImmutableList()

        data != null && mimeType != null ->
            persistentListOf(Attachment(data = data, mimeType = mimeType, fileName = fileName))

        else -> persistentListOf()
    }
    return History(
        id = id,
        role = when (role) {
            "user" -> History.Role.USER
            "tool" -> History.Role.TOOL
            "subagent_result" -> History.Role.SUBAGENT_RESULT
            else -> History.Role.ASSISTANT
        },
        content = content,
        attachments = rowAttachments,
        uiSubmission = uiSubmission,
        isThinking = isThinking,
        spokenOnCompanion = spokenOnCompanion,
        reasoningContent = reasoningContent,
        turnMetrics = turnMetrics,
    )
}
