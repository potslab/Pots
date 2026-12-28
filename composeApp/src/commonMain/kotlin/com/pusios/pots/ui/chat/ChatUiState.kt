@file:OptIn(ExperimentalUuidApi::class, ExperimentalEncodingApi::class)

package com.pusios.pots.ui.chat

import androidx.compose.runtime.Immutable
import com.pusios.pots.adb.AdbConfirmRequest
import com.pusios.pots.data.AgentProfile
import com.pusios.pots.data.Attachment
import com.pusios.pots.data.BackendApprovalRequest
import com.pusios.pots.data.FallbackStatus
import com.pusios.pots.data.ReasoningRequestMode
import com.pusios.pots.data.ServiceEntry
import com.pusios.pots.data.SharedJson
import com.pusios.pots.data.SmsDraft
import com.pusios.pots.data.TurnMetrics
import com.pusios.pots.data.UiSubmission
import com.pusios.pots.data.miniapp.MiniAppSummary
import com.pusios.pots.network.UiError
import com.pusios.pots.network.dtos.gemini.GeminiChatRequestDto
import com.pusios.pots.network.dtos.openaicompatible.OpenAICompatibleChatRequestDto
import com.pusios.pots.ui.potsik.PotsikLook
import io.github.vinceglb.filekit.PlatformFile
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jetbrains.compose.resources.StringResource
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

private fun String.isTextMimeType(): Boolean = startsWith("text/") || this == "application/json" || this == "application/xml" ||
    this == "application/javascript" || this == "application/x-yaml" || this == "application/yaml"

/**
 * Splits attachments into the text that should be prepended to the user's message
 * (decoded text files with filename headers) and the remaining binary attachments
 * (images, PDFs) that become standalone content blocks in provider-specific formats.
 */
private data class AttachmentSplit(
    val textPrefix: String,
    val binaries: List<Attachment>,
)

private fun List<Attachment>.splitForMessage(): AttachmentSplit {
    if (isEmpty()) return AttachmentSplit("", emptyList())
    val prefix = StringBuilder()
    val binaries = mutableListOf<Attachment>()
    for (att in this) {
        if (att.mimeType.isTextMimeType()) {
            val decoded = Base64.decode(att.data).decodeToString()
            if (att.fileName != null) prefix.append("--- ${att.fileName} ---\n")
            prefix.append(decoded).append("\n\n")
        } else {
            binaries.add(att)
        }
    }
    return AttachmentSplit(prefix.toString(), binaries)
}

@Immutable
data class ConversationSummary(
    val id: String,
    val title: String,
    val updatedAt: Long,
    val isHeartbeat: Boolean = false,
    val isInteractive: Boolean = false,
)

@Immutable
data class ChatUiState(
    val actions: ChatActions,
    val history: ImmutableList<History> = persistentListOf(),
    val isSpeechOutputEnabled: Boolean = false,
    val isLoading: Boolean = false,
    /** Wall-clock start of the current agent turn, for the live waiting timer. */
    val turnStartedAtMs: Long? = null,
    /** When the first assistant bubble of the current turn appeared; freezes the timer. */
    val turnFirstAnswerAtMs: Long? = null,
    /** History size when the turn started, so the first answer is matched to this turn. */
    val turnStartHistorySize: Int = 0,
    val error: UiError? = null,
    val showFreeProviderSuggestions: Boolean = false,
    val warning: StringResource? = null,
    val supportedFileExtensions: ImmutableList<String> = persistentListOf(),
    val isSpeaking: Boolean = false,
    val isSpeakingContentId: String = "",
    val files: ImmutableList<PlatformFile> = persistentListOf(),
    val availableServices: ImmutableList<ServiceEntry> = persistentListOf(),
    val onboarding: OnboardingState = OnboardingState(),
    val savedConversations: ImmutableList<ConversationSummary> = persistentListOf(),
    val currentConversationId: String? = null,
    val hasUnreadHeartbeat: Boolean = false,
    val smsDrafts: ImmutableList<SmsDraft> = persistentListOf(),
    val snackbarMessage: StringResource? = null,
    val pendingConversationDeletion: String? = null,
    val isInteractiveMode: Boolean = false,
    val fallbackStatus: FallbackStatus? = null,
    val isRestoring: Boolean = true,
    /**
     * A tool approval a non-native backend is waiting on. The chat screen renders it as a dialog;
     * an engine that never asks (Pots) leaves it null, so nothing changes for the native path.
     */
    val pendingBackendApproval: BackendApprovalRequest? = null,
    /**
     * An ADB action waiting for the owner's word: the gate publishes it and blocks the tool until
     * this dialog answers. Null everywhere the ADB gate is not registered (desktop, previews).
     */
    val pendingAdbConfirm: AdbConfirmRequest? = null,
    val installedSkills: ImmutableList<com.pusios.pots.skills.SkillManifest> = persistentListOf(),
    val agentProfiles: ImmutableList<AgentProfile> = persistentListOf(),
    val activeAgentProfileId: String = "default",
    /** How the animated character (Потсик) looks. */
    val potsikLook: PotsikLook = PotsikLook.Default,
    val composerPrefill: String? = null,
    /**
     * Pulse from `ACTION_ASSIST` / the Quick Settings tile: the chat screen
     * starts the hands-free loop once, then calls [ChatActions.consumeStartHandsFree].
     */
    val startHandsFreeRequested: Boolean = false,
    /** Saved mini-apps, newest first. */
    val miniApps: ImmutableList<MiniAppSummary> = persistentListOf(),
    /** The slice the chat toolbar shows. */
    val pinnedMiniApps: ImmutableList<MiniAppSummary> = persistentListOf(),
    /** Id records attach to while a new app is still being built. */
    val miniAppDraftId: String? = null,
    /** Id of the saved app being edited, or null for a new one. */
    val editingMiniAppId: String? = null,
    val editingMiniAppName: String? = null,
    val editingMiniAppDescription: String? = null,
    val editingMiniAppIcon: String? = null,
    /** «Толпа» is on; while it is off the strip, the result cards and the auto turns do not exist. */
    val crowdEnabled: Boolean = false,
    /** Every crowd task the dispatcher knows; the strip derives its visible circles from this. */
    val crowdTasks: ImmutableList<com.pusios.pots.crowd.CrowdTask> = persistentListOf(),
    /** Wall clock the circles' timers and their 10-second fade are computed against. */
    val crowdNowMs: Long = 0L,
) {
    val heartbeatConversationId: String?
        get() = savedConversations.firstOrNull { it.isHeartbeat }?.id
}

@Immutable
data class History(
    val id: String = Uuid.random().toString(),
    val role: Role,
    val content: String,
    val attachments: ImmutableList<Attachment> = persistentListOf(),
    val toolCallId: String? = null,
    val toolName: String? = null,
    val toolCalls: ImmutableList<ToolCallInfo>? = null,
    val isThinking: Boolean = false,
    val isStatusMessage: Boolean = false,
    val fallbackServiceName: String? = null,
    val uiSubmission: UiSubmission? = null,
    // Preserved from a tool-call assistant turn so it can be round-tripped
    // back to providers (e.g. DeepSeek) that require it on the next request.
    val reasoningContent: String? = null,
    // Token and timing metrics of the request that produced this reply. Null for
    // user, tool and status entries, and for replies from before the metrics existed.
    val turnMetrics: TurnMetrics? = null,
    /**
     * Set when the companion (CoPots) dialogue produced this reply and the cube
     * voices it. The phone then neither starts its own speech for it nor offers
     * the local speech button: the two speakers are separate routes, and reading
     * an answer out of both is heard as an echo.
     */
    val spokenOnCompanion: Boolean = false,
    /**
     * Note about a degraded on-device turn — currently "tools were dropped because the runtime
     * rejected the tool-call output". Shown under the reply so a silent fallback is visible.
     * Transient: it describes this turn only and is not persisted with the conversation.
     */
    val localFallbackNote: String? = null,
) {
    enum class Role {
        USER,
        ASSISTANT,
        TOOL_EXECUTING,
        TOOL,

        /**
         * A finished sub-agent's result handed to the main context: its own card in the chat,
         * never a user bubble. Converted to a `user`-role row for every provider — it is data the
         * model reads, not words the assistant said.
         */
        SUBAGENT_RESULT,
    }
}

/** Latest assistant message that should render in the UI (non-empty content, not a thinking-only entry). */
fun List<History>.lastRenderedAssistant(): History? = lastOrNull { it.role == History.Role.ASSISTANT && it.content.isNotEmpty() && !it.isThinking }

/**
 * The reply a hands-free turn ends with, or null while there is none.
 *
 * Only a finished turn has an answer, and only an answer is worth reading out loud: a
 * reasoning-only entry, a tool-call request and the TOOL/TOOL_EXECUTING rows of a turn are
 * intermediate steps, and speaking them makes the agent say tool names and half-written
 * sentences. [turnFinished] is the chat's `!isLoading`.
 */
fun List<History>.finalSpokenReply(turnFinished: Boolean): History? {
    if (!turnFinished) return null
    return lastRenderedAssistant()?.takeIf { it.toolCalls.isNullOrEmpty() }
}

/**
 * The reply the phone may read out itself, or null when the phone must stay silent.
 *
 * Same seam as [finalSpokenReply], plus the origin of the reply: an answer produced by
 * the companion dialogue is voiced by the cube, and echoing it through the phone
 * speaker is the duplicate this rule exists to prevent. The owner's read-aloud
 * setting is *not* applied here — it decides only whether a freshly arrived answer is
 * spoken ([LocalSpeechEffect]), so flipping it can never resurrect an old answer.
 */
fun List<History>.localSpeechReply(turnFinished: Boolean): History? = finalSpokenReply(turnFinished)?.takeIf { !it.spokenOnCompanion }

/**
 * True when the history row should offer the local speech control. A companion reply
 * has no local playback to start or stop, so the button there would only compete with
 * the cube's voice.
 */
fun History.hasLocalSpeechControl(): Boolean = !spokenOnCompanion

@Immutable
data class ToolCallInfo(
    val id: String,
    val name: String,
    val arguments: String,
    val thoughtSignature: String? = null,
)

fun History.toGroqMessageDto(
    reasoningMode: ReasoningRequestMode = ReasoningRequestMode.NONE,
    supportsImages: Boolean = true,
): OpenAICompatibleChatRequestDto.Message = when (role) {
    History.Role.USER -> {
        val split = attachments.splitForMessage()
        // Images become image_url parts; PDFs are dropped (OpenAI-compatible has no native PDF
        // support, matching the prior behavior). Text files get merged into the text prefix.
        // When the target service can't accept content-parts (e.g. the pots proxy whose
        // Groq fallback uses text-only models), drop images and emit a plain string.
        val imageAttachments = if (supportsImages) {
            split.binaries.filter { it.mimeType.startsWith("image/") }
        } else {
            emptyList()
        }
        val fullText = "${split.textPrefix}$content"
        val messageContent: JsonElement = if (imageAttachments.isEmpty()) {
            JsonPrimitive(fullText)
        } else {
            JsonArray(
                buildList {
                    add(
                        buildJsonObject {
                            put("type", "text")
                            put("text", fullText)
                        },
                    )
                    for (att in imageAttachments) {
                        add(
                            buildJsonObject {
                                put("type", "image_url")
                                put(
                                    "image_url",
                                    buildJsonObject {
                                        put("url", "data:${att.mimeType};base64,${att.data}")
                                    },
                                )
                            },
                        )
                    }
                },
            )
        }
        OpenAICompatibleChatRequestDto.Message(role = "user", content = messageContent)
    }

    History.Role.ASSISTANT -> {
        if (toolCalls != null) {
            // When isThinking is true, History.content actually holds the reasoning text
            // (the provider returned no real content). Don't send it as `content`; it will
            // be carried by reasoning_content instead.
            val realContent = if (isThinking || content.isEmpty()) null else JsonPrimitive(content)
            val emittedReasoning = when (reasoningMode) {
                ReasoningRequestMode.REASONING_CONTENT -> reasoningContent
                ReasoningRequestMode.NONE -> null
            }
            OpenAICompatibleChatRequestDto.Message(
                role = "assistant",
                content = realContent,
                tool_calls = toolCalls.map { tc ->
                    OpenAICompatibleChatRequestDto.ToolCall(
                        id = tc.id,
                        function = OpenAICompatibleChatRequestDto.FunctionCall(
                            name = tc.name,
                            arguments = tc.arguments,
                        ),
                    )
                },
                reasoningContent = emittedReasoning,
            )
        } else {
            OpenAICompatibleChatRequestDto.Message(role = "assistant", content = JsonPrimitive(content))
        }
    }

    History.Role.TOOL -> OpenAICompatibleChatRequestDto.Message(
        role = "tool",
        content = JsonPrimitive(content),
        tool_call_id = toolCallId,
    )

    History.Role.TOOL_EXECUTING -> OpenAICompatibleChatRequestDto.Message(role = "assistant", content = JsonPrimitive(content))

    History.Role.SUBAGENT_RESULT -> OpenAICompatibleChatRequestDto.Message(role = "user", content = JsonPrimitive(content))
}

fun History.toAnthropicContentBlocks(): JsonElement = when (role) {
    History.Role.USER -> {
        val split = attachments.splitForMessage()
        val fullText = "${split.textPrefix}$content"
        if (split.binaries.isEmpty()) {
            JsonPrimitive(fullText)
        } else {
            JsonArray(
                buildList {
                    for (att in split.binaries) {
                        if (att.mimeType == "application/pdf") {
                            add(
                                buildJsonObject {
                                    put("type", "document")
                                    put(
                                        "source",
                                        buildJsonObject {
                                            put("type", "base64")
                                            put("media_type", "application/pdf")
                                            put("data", att.data)
                                        },
                                    )
                                },
                            )
                        } else {
                            add(
                                buildJsonObject {
                                    put("type", "image")
                                    put(
                                        "source",
                                        buildJsonObject {
                                            put("type", "base64")
                                            put("media_type", att.mimeType)
                                            put("data", att.data)
                                        },
                                    )
                                },
                            )
                        }
                    }
                    add(
                        buildJsonObject {
                            put("type", "text")
                            put("text", fullText)
                        },
                    )
                },
            )
        }
    }

    History.Role.ASSISTANT -> {
        if (toolCalls != null) {
            JsonArray(
                buildList {
                    if (content.isNotEmpty()) {
                        add(
                            buildJsonObject {
                                put("type", "text")
                                put("text", content)
                            },
                        )
                    }
                    for (tc in toolCalls) {
                        add(
                            buildJsonObject {
                                put("type", "tool_use")
                                put("id", tc.id)
                                put("name", tc.name)
                                put("input", SharedJson.parseToJsonElement(tc.arguments))
                            },
                        )
                    }
                },
            )
        } else {
            JsonPrimitive(content)
        }
    }

    History.Role.TOOL -> {
        JsonArray(
            listOf(
                buildJsonObject {
                    put("type", "tool_result")
                    put("tool_use_id", toolCallId ?: "")
                    put("content", content)
                },
            ),
        )
    }

    History.Role.TOOL_EXECUTING -> JsonPrimitive(content)

    History.Role.SUBAGENT_RESULT -> JsonPrimitive(content)
}

private val geminiJsonParser = SharedJson

fun History.toGeminiMessageDto(): GeminiChatRequestDto.Content {
    // Gemini uses "user" for tool responses (functionResponse), not "tool"
    val geminiRole = when (role) {
        History.Role.USER -> "user"

        History.Role.TOOL -> "user"

        // A sub-agent's result is data the model reads, delivered on the user side.
        History.Role.SUBAGENT_RESULT -> "user"

        // Tool results are sent as user role with functionResponse
        History.Role.ASSISTANT, History.Role.TOOL_EXECUTING -> "model"
    }
    return GeminiChatRequestDto.Content(
        parts = buildList {
            when (role) {
                History.Role.TOOL -> {
                    // Send tool result as functionResponse
                    // Explicitly convert to LinkedHashMap to avoid serialization issues with JsonObject
                    val responseContent: Map<String, JsonElement> = try {
                        val parsed = geminiJsonParser.parseToJsonElement(content)
                        if (parsed is JsonObject) {
                            LinkedHashMap(parsed)
                        } else {
                            mapOf("result" to JsonPrimitive(content))
                        }
                    } catch (e: Exception) {
                        mapOf("result" to JsonPrimitive(content))
                    }
                    add(
                        GeminiChatRequestDto.Part(
                            functionResponse = GeminiChatRequestDto.FunctionResponse(
                                name = toolName ?: "unknown",
                                response = responseContent,
                            ),
                        ),
                    )
                }

                History.Role.ASSISTANT -> {
                    // Handle assistant messages with tool calls
                    if (toolCalls != null) {
                        for (tc in toolCalls) {
                            // Explicitly convert to LinkedHashMap to avoid serialization issues with JsonObject
                            val args: Map<String, JsonElement>? = try {
                                val parsed = geminiJsonParser.parseToJsonElement(tc.arguments)
                                if (parsed is JsonObject) LinkedHashMap(parsed) else null
                            } catch (e: Exception) {
                                null
                            }
                            add(
                                GeminiChatRequestDto.Part(
                                    functionCall = GeminiChatRequestDto.FunctionCall(
                                        name = tc.name,
                                        args = args,
                                    ),
                                    thoughtSignature = tc.thoughtSignature,
                                ),
                            )
                        }
                    }
                    if (content.isNotEmpty()) {
                        add(GeminiChatRequestDto.Part(text = content))
                    }
                }

                else -> {
                    // Regular user message with potential inline data (images / PDFs)
                    val split = attachments.splitForMessage()
                    for (att in split.binaries) {
                        add(
                            GeminiChatRequestDto.Part(
                                inline_data = GeminiChatRequestDto.InlineData(
                                    mime_type = att.mimeType,
                                    data = att.data,
                                ),
                            ),
                        )
                    }
                    add(GeminiChatRequestDto.Part(text = "${split.textPrefix}$content"))
                }
            }
        },
        role = geminiRole,
    )
}
