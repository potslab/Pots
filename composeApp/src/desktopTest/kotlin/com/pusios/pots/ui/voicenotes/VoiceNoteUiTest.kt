package com.pusios.pots.ui.voicenotes

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.pusios.pots.data.ServiceEntry
import com.pusios.pots.handsfree.ManualPhase
import com.pusios.pots.handsfree.SpeechToTextError
import com.pusios.pots.ui.chat.composables.VoiceNoteRecordingBar
import com.pusios.pots.voicenotes.VoiceNote
import com.pusios.pots.voicenotes.VoiceNoteUiState
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.ic_mic_done
import pots.composeapp.generated.resources.pots_voice_note_cancel_recording
import pots.composeapp.generated.resources.pots_voice_note_delete
import pots.composeapp.generated.resources.pots_voice_note_draft_badge
import pots.composeapp.generated.resources.pots_voice_note_edit
import pots.composeapp.generated.resources.pots_voice_note_hint
import pots.composeapp.generated.resources.pots_voice_note_play
import pots.composeapp.generated.resources.pots_voice_note_stop
import pots.composeapp.generated.resources.pots_voice_note_sync
import pots.composeapp.generated.resources.pots_voice_note_synced_badge
import pots.composeapp.generated.resources.pots_voice_notes_empty
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class VoiceNoteUiTest {

    private fun text(resource: StringResource): String = runBlocking { getString(resource) }

    @Test
    fun `recording bar shows the live transcript and the stop and discard actions`() = runComposeUiTest {
        var stops = 0
        var cancels = 0
        setContent {
            MaterialTheme {
                VoiceNoteRecordingBar(
                    state = VoiceNoteUiState(
                        active = true,
                        finishing = false,
                        phase = ManualPhase.Error,
                        speechError = SpeechToTextError.Failed,
                        transcript = "частичный текст заметки",
                    ),
                    onStop = { stops++ },
                    onCancel = { cancels++ },
                )
            }
        }
        onNodeWithText("частичный текст заметки").assertExists()
        onNodeWithContentDescription(text(Res.string.pots_voice_note_stop)).performClick()
        onNodeWithContentDescription(text(Res.string.pots_voice_note_cancel_recording)).performClick()
        assertEquals(1, stops)
        assertEquals(1, cancels)
    }

    @Test
    fun `recording bar explains the stop command before any speech`() = runComposeUiTest {
        setContent {
            MaterialTheme {
                VoiceNoteRecordingBar(
                    state = VoiceNoteUiState(active = true, finishing = true, transcript = ""),
                    onStop = {},
                    onCancel = {},
                )
            }
        }
        onNodeWithText(text(Res.string.pots_voice_note_hint)).assertExists()
    }

    private fun note(
        id: String,
        text: String,
        isDraft: Boolean = true,
        audioFileName: String? = "rec.wav",
        translatedText: String? = null,
    ) = VoiceNote(
        id = id,
        fileName = "file-$id",
        text = text,
        translatedText = translatedText,
        audioFileName = audioFileName,
        markdownPath = "voice-notes/file-$id.md",
        vaultPath = if (isDraft) null else "Voice Notes/file-$id.md",
        isDraft = isDraft,
        createdAtMs = 1_760_000_000_000L,
        updatedAtMs = 1_760_000_000_000L,
    )

    @Test
    fun `notes list shows text badges translation and exposes crud actions`() = runComposeUiTest {
        val service = ServiceEntry(
            instanceId = "inst-1",
            serviceId = "openai",
            serviceName = "OpenAI",
            modelId = "gpt-4o",
            icon = Res.drawable.ic_mic_done,
        )
        val played = mutableListOf<String>()
        val deleted = mutableListOf<String>()
        val synced = mutableListOf<String>()
        setContent {
            MaterialTheme {
                VoiceNoteListContent(
                    state = VoiceNoteUiState(
                        notes = listOf(
                            note("n1", "купить хлеб", isDraft = true, translatedText = "buy bread"),
                            note("n2", "в vault", isDraft = false, audioFileName = null),
                        ),
                    ),
                    services = listOf(service),
                    onEditText = { _, _ -> },
                    onDelete = { deleted += it },
                    onTranslate = { _, _, _, _ -> },
                    onSync = { synced += it },
                    onPlay = {
                        played += it
                        null
                    },
                )
            }
        }
        onNodeWithText("купить хлеб").assertExists()
        onNodeWithText("buy bread").assertExists()
        onNodeWithText(text(Res.string.pots_voice_note_draft_badge)).assertExists()
        onNodeWithText(text(Res.string.pots_voice_note_synced_badge)).assertExists()

        // The synced note has no audio file, so exactly one play action exists.
        onNodeWithContentDescription(text(Res.string.pots_voice_note_play)).performClick()
        assertEquals(listOf("n1"), played)

        // Edit icon is offered for every note; the dialog itself is covered by the controller.
        val editNodes = onAllNodes(androidx.compose.ui.test.hasContentDescription(text(Res.string.pots_voice_note_edit)))
            .fetchSemanticsNodes()
        assertTrue(editNodes.size == 2, "expected an edit action per note, got ${editNodes.size}")

        // Sync is offered only for the local draft.
        val syncLabel = text(Res.string.pots_voice_note_sync)
        assertEquals(1, onAllNodes(androidx.compose.ui.test.hasText(syncLabel)).fetchSemanticsNodes().size)
        onNodeWithText(syncLabel).performClick()
        assertEquals(listOf("n1"), synced)

        // Delete action per note.
        onAllNodes(androidx.compose.ui.test.hasContentDescription(text(Res.string.pots_voice_note_delete)))
            .fetchSemanticsNodes()
            .let { assertTrue(it.size == 2, "expected a delete action per note, got ${it.size}") }
    }

    @Test
    fun `empty notes list says so`() = runComposeUiTest {
        setContent {
            MaterialTheme {
                VoiceNoteListContent(
                    state = VoiceNoteUiState(),
                    services = emptyList(),
                    onEditText = { _, _ -> },
                    onDelete = {},
                    onTranslate = { _, _, _, _ -> },
                    onSync = {},
                    onPlay = { null },
                )
            }
        }
        onNodeWithText(text(Res.string.pots_voice_notes_empty)).assertExists()
    }
}
