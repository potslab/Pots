// The row policy of one non-native chat turn (3.22.0), kept apart from RemoteDataRepository so a
// test can drive it: the repository has 22 collaborators, this needs a backend, the chat rows and
// the save hook.

package com.pusios.pots.data

import com.pusios.pots.ui.chat.History
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update

/**
 * Writes one backend turn into the same chat rows the native engine writes: the assistant bubble
 * grows with every [BackendEvent.Text], reasoning rides its thinking block, tool events become
 * TOOL_EXECUTING rows that settle into TOOL, and an approval becomes a pending request the chat
 * screen renders.
 *
 * A turn that dies leaves no half-made state: the pending approval is dropped, the indicators this
 * turn created are removed and an empty bubble is deleted — so a stop or a broken stream never
 * leaves a spinner or a blank message behind. A turn that finished keeps its settled TOOL rows:
 * they are already part of the saved conversation, and the native path keeps them too.
 */
internal class HermesTurnRunner(
    private val backend: AgentChatBackend,
    private val rows: MutableStateFlow<List<History>>,
    private val pendingApproval: MutableStateFlow<BackendApprovalRequest?>,
    private val saveConversation: suspend () -> Unit,
    /**
     * The turn was asked by the companion dialogue and the cube voices its answer.
     * The flag is stamped on the answer row at creation, so the chat never sees the
     * reply as a local one to read aloud.
     */
    private val spokenOnCompanion: Boolean = false,
) {

    suspend fun run(message: String, images: List<String> = emptyList()) {
        val toolRowIds = mutableListOf<String>()
        val openToolRows = mutableMapOf<String, MutableList<String>>()
        var assistantRow: History? = null
        var finished = false
        // A failure is an event, and this runner is the only place that turns it into an
        // exception: throwing from inside collect would bounce back through the backend's own
        // `emit` and break the flow's exception transparency, so it waits until the stream ends.
        var failure: BackendError? = null

        fun ensureAssistantRow() {
            if (assistantRow != null) return
            val row = History(
                role = History.Role.ASSISTANT,
                content = "",
                spokenOnCompanion = spokenOnCompanion,
            )
            rows.update { it + row }
            assistantRow = row
        }

        fun updateAssistant(transform: (History) -> History) {
            val id = assistantRow?.id ?: return
            rows.update { current -> current.map { if (it.id == id) transform(it) else it } }
        }

        try {
            backend.send(message, images).collect { event ->
                when (event) {
                    is BackendEvent.Text -> {
                        ensureAssistantRow()
                        updateAssistant { it.copy(content = it.content + event.delta) }
                    }

                    is BackendEvent.Reasoning -> {
                        ensureAssistantRow()
                        updateAssistant { it.copy(reasoningContent = (it.reasoningContent ?: "") + event.delta) }
                    }

                    is BackendEvent.ToolCall -> when (event.phase) {
                        ToolPhase.STARTED -> {
                            val row = History(
                                role = History.Role.TOOL_EXECUTING,
                                content = event.name,
                                toolName = event.name,
                            )
                            toolRowIds += row.id
                            openToolRows.getOrPut(event.name) { mutableListOf() } += row.id
                            rows.update { it + row }
                        }

                        ToolPhase.COMPLETED, ToolPhase.FAILED -> {
                            val rowId = openToolRows[event.name]?.removeFirstOrNull() ?: return@collect
                            rows.update { current ->
                                current.map {
                                    if (it.id == rowId) {
                                        it.copy(role = History.Role.TOOL, content = event.preview.ifBlank { event.name })
                                    } else {
                                        it
                                    }
                                }
                            }
                        }
                    }

                    is BackendEvent.ApprovalRequest -> pendingApproval.value = BackendApprovalRequest(
                        requestId = event.requestId,
                        command = event.command,
                        description = event.description,
                        choices = event.choices,
                    )

                    is BackendEvent.Finished -> {
                        finished = true
                        if (event.content.isNotBlank()) {
                            ensureAssistantRow()
                            updateAssistant { it.copy(content = event.content) }
                        }
                        saveConversation()
                    }

                    is BackendEvent.Failed -> failure = event.error
                }
            }
            failure?.let { throw BackendChatException(it) }
        } finally {
            pendingApproval.value = null
            // A finished turn keeps its settled TOOL rows — they are already saved into the
            // conversation, and dropping them here made them vanish from a live chat while a
            // reload brought them back. A dead turn leaves nothing behind: that is what removes a
            // spinner. Only this turn's rows are touched, so a background run keeps its own.
            if (toolRowIds.isNotEmpty()) {
                rows.update { current ->
                    current.filterNot { it.id in toolRowIds && (!finished || it.role == History.Role.TOOL_EXECUTING) }
                }
            }
            assistantRow?.let { row ->
                val current = rows.value.firstOrNull { it.id == row.id }
                if (current != null && current.content.isEmpty() && current.reasoningContent.isNullOrEmpty()) {
                    rows.update { list -> list.filterNot { it.id == row.id } }
                }
            }
        }
    }
}

/**
 * The text a Hermes turn posts. Hermes keeps the conversation on its side, so `regenerate()` —
 * which only trims our local rows — arrives as a null question: resending the last user turn's
 * text is what the button means, and an empty `message` is not a turn the endpoint accepts. Null
 * when there is nothing to resend.
 */
internal fun hermesTurnMessage(question: String?, history: List<History>): String? = question ?: history.lastOrNull {
    it.role == History.Role.USER && !it.content.startsWith(com.pusios.pots.camera.CameraObservationBuilder.HEADER)
}?.content?.takeIf { it.isNotBlank() }
