package com.pusios.pots.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * When the phone speaks, and — just as important — when it stays silent.
 *
 * The read-aloud setting governs future answers. Flipping it on must not read the
 * last answer again, opening a saved chat must not read its stored answer, and a
 * reply the companion voiced belongs to the cube's route. The regression: the
 * effect was keyed on the setting, so every OFF→ON replayed the last reply.
 */
@OptIn(ExperimentalTestApi::class)
class LocalSpeechEffectTest {

    private fun answer(content: String = "Ответ", companion: Boolean = false) = History(
        role = History.Role.ASSISTANT,
        content = content,
        spokenOnCompanion = companion,
    )

    private data class Screen(
        val chatId: String? = "chat-a",
        val reply: History? = null,
        val enabled: Boolean = true,
        val handsFreeActive: Boolean = false,
    )

    @Test
    fun `turning read-aloud on does not replay the finished answer`() = runComposeUiTest {
        var screen by mutableStateOf(Screen(reply = answer("Готово"), enabled = false))
        val spoken = mutableListOf<String>()

        setContent {
            LocalSpeechEffect(
                reply = screen.reply,
                chatId = screen.chatId,
                enabled = screen.enabled,
                handsFreeActive = screen.handsFreeActive,
                onSpeak = { spoken += it.content },
            )
        }
        waitForIdle()
        assertEquals(emptyList(), spoken, "a muted answer stays muted")

        screen = screen.copy(enabled = true)
        waitForIdle()
        assertEquals(emptyList(), spoken, "enabling the setting must not read the last answer")
    }

    @Test
    fun `opening a saved chat does not read its stored answer`() = runComposeUiTest {
        val stored = answer("Вчерашний ответ")
        val spoken = mutableListOf<String>()

        setContent {
            LocalSpeechEffect(
                reply = stored,
                chatId = "chat-saved",
                enabled = true,
                handsFreeActive = false,
                onSpeak = { spoken += it.content },
            )
        }
        waitForIdle()

        assertEquals(emptyList(), spoken, "a stored answer is not a turn witnessed now")
    }

    @Test
    fun `an answer that arrives in this chat is read exactly once`() = runComposeUiTest {
        var screen by mutableStateOf(Screen(chatId = "chat-a", reply = null, enabled = true))
        val spoken = mutableListOf<String>()

        setContent {
            LocalSpeechEffect(
                reply = screen.reply,
                chatId = screen.chatId,
                enabled = screen.enabled,
                handsFreeActive = screen.handsFreeActive,
                onSpeak = { spoken += it.content },
            )
        }
        waitForIdle()
        assertEquals(emptyList(), spoken)

        val first = answer("Первый")
        screen = screen.copy(reply = first)
        waitForIdle()
        assertEquals(listOf("Первый"), spoken)

        // Toggling the setting after the fact must not replay it (Stop → OFF → ON).
        screen = screen.copy(enabled = false)
        waitForIdle()
        screen = screen.copy(enabled = true)
        waitForIdle()
        assertEquals(listOf("Первый"), spoken, "the setting only governs future answers")

        val second = answer("Второй")
        screen = screen.copy(reply = second)
        waitForIdle()
        assertEquals(listOf("Первый", "Второй"), spoken)
    }

    @Test
    fun `switching chats never reads the loaded history`() = runComposeUiTest {
        var screen by mutableStateOf(Screen(chatId = "chat-a", reply = answer("А"), enabled = true))
        val spoken = mutableListOf<String>()

        setContent {
            LocalSpeechEffect(
                reply = screen.reply,
                chatId = screen.chatId,
                enabled = screen.enabled,
                handsFreeActive = screen.handsFreeActive,
                onSpeak = { spoken += it.content },
            )
        }
        waitForIdle()
        assertEquals(emptyList(), spoken, "the chat that was already open stays silent")

        // A switch lands a whole other history in one state update: chat id and last
        // answer together, which is how ChatUiState carries it.
        screen = Screen(chatId = "chat-b", reply = answer("Б"), enabled = true)
        waitForIdle()
        assertEquals(emptyList(), spoken, "opening another chat must not read its last answer")

        val fresh = answer("Новый ответ")
        screen = screen.copy(reply = fresh)
        waitForIdle()
        assertEquals(listOf("Новый ответ"), spoken, "answers witnessed in this chat are read")
    }

    @Test
    fun `a companion answer is never read on the phone`() = runComposeUiTest {
        var screen by mutableStateOf(Screen(chatId = "chat-a", reply = null, enabled = true))
        val spoken = mutableListOf<String>()

        setContent {
            LocalSpeechEffect(
                reply = screen.reply,
                chatId = screen.chatId,
                enabled = screen.enabled,
                handsFreeActive = screen.handsFreeActive,
                onSpeak = { spoken += it.content },
            )
        }
        waitForIdle()

        screen = screen.copy(reply = answer("Ответ куба", companion = true))
        waitForIdle()

        assertEquals(emptyList(), spoken, "the cube voices its own reply")
    }

    @Test
    fun `hands-free keeps the phone silent`() = runComposeUiTest {
        var screen by mutableStateOf(Screen(chatId = "chat-a", reply = null, enabled = true, handsFreeActive = true))
        val spoken = mutableListOf<String>()

        setContent {
            LocalSpeechEffect(
                reply = screen.reply,
                chatId = screen.chatId,
                enabled = screen.enabled,
                handsFreeActive = screen.handsFreeActive,
                onSpeak = { spoken += it.content },
            )
        }
        waitForIdle()

        screen = screen.copy(reply = answer("Ответ"))
        waitForIdle()

        assertEquals(emptyList(), spoken, "the hands-free loop owns the voice while it runs")
    }

    /**
     * Заметка пишет микрофоном: ответ, пришедший в это время, не звучит поверх
     * записи и не теряется — он читается один раз сразу после её конца.
     */
    @Test
    fun `an answer arriving while a voice note records waits for the recording to end`() = runComposeUiTest {
        var screen by mutableStateOf(Screen(chatId = "chat-a", reply = null, enabled = true))
        var noteRecording by mutableStateOf(true)
        val spoken = mutableListOf<String>()

        setContent {
            LocalSpeechEffect(
                reply = screen.reply,
                chatId = screen.chatId,
                enabled = screen.enabled,
                handsFreeActive = screen.handsFreeActive,
                voiceNoteRecording = noteRecording,
                onSpeak = { spoken += it.content },
            )
        }
        waitForIdle()

        screen = screen.copy(reply = answer("Ответ"))
        waitForIdle()
        assertEquals(emptyList(), spoken, "the microphone is capturing the note")

        noteRecording = false
        waitForIdle()
        assertEquals(listOf("Ответ"), spoken, "the answer is read once the microphone is released")

        // Toggling the setting afterwards must not replay the deferred answer.
        screen = screen.copy(enabled = false)
        waitForIdle()
        screen = screen.copy(enabled = true)
        waitForIdle()
        assertEquals(listOf("Ответ"), spoken, "one answer — one reading")
    }

    @Test
    fun `a deferred answer is dropped when read-aloud is switched off while recording`() = runComposeUiTest {
        var screen by mutableStateOf(Screen(chatId = "chat-a", reply = null, enabled = true))
        var noteRecording by mutableStateOf(true)
        val spoken = mutableListOf<String>()

        setContent {
            LocalSpeechEffect(
                reply = screen.reply,
                chatId = screen.chatId,
                enabled = screen.enabled,
                handsFreeActive = screen.handsFreeActive,
                voiceNoteRecording = noteRecording,
                onSpeak = { spoken += it.content },
            )
        }
        waitForIdle()

        screen = screen.copy(reply = answer("Ответ"))
        waitForIdle()
        screen = screen.copy(enabled = false)
        waitForIdle()
        noteRecording = false
        waitForIdle()

        assertEquals(emptyList(), spoken, "read-aloud off at release time means silence")
    }

    @Test
    fun `a deferred answer yields to the hands-free loop that took the voice`() = runComposeUiTest {
        var screen by mutableStateOf(Screen(chatId = "chat-a", reply = null, enabled = true))
        var noteRecording by mutableStateOf(true)
        val spoken = mutableListOf<String>()

        setContent {
            LocalSpeechEffect(
                reply = screen.reply,
                chatId = screen.chatId,
                enabled = screen.enabled,
                handsFreeActive = screen.handsFreeActive,
                voiceNoteRecording = noteRecording,
                onSpeak = { spoken += it.content },
            )
        }
        waitForIdle()

        screen = screen.copy(reply = answer("Ответ"))
        waitForIdle()
        noteRecording = false
        screen = screen.copy(handsFreeActive = true)
        waitForIdle()

        assertEquals(emptyList(), spoken, "the loop owns the voice once it runs")
    }
}
