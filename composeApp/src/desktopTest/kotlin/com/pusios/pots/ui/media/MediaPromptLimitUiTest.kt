package com.pusios.pots.ui.media

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.pusios.pots.media.AudioFlow
import com.pusios.pots.media.MediaKind
import com.pusios.pots.media.MediaModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Plan §6.7 / W6 / criterion 13: a prompt longer than the model's limit is
 * never truncated silently. The dialog asks once per model change, «Оставить
 * текст» keeps the text as typed, «Обрезать до лимита» cuts it — and the
 * counter in the prompt sheet reads `{введено}/{лимит}`.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class MediaPromptLimitUiTest {

    private val fixture = MediaStudioVmFixture()

    @BeforeTest
    fun setUp() {
        fixture.setUp()
        fixture.catalog = listOf(MediaModel(id = "gpt-image-2", kind = MediaKind.Image, promptLimit = 10))
    }

    @AfterTest
    fun tearDown() = fixture.tearDown()

    private val longPrompt = "Очень длинный промпт для картинки"

    @Test
    fun `a too long prompt asks before cutting and keeping keeps the text`() = runComposeUiTest {
        val vm = fixture.newViewModel(apiKey = "test-key")
        fixture.testDispatcher.scheduler.runCurrent()
        vm.setDraft(MediaMode.Image, AudioFlow.Tts, longPrompt)
        fixture.testDispatcher.scheduler.runCurrent()

        setContent { StudioScreenBox(vm) }
        waitForIdle()

        onNodeWithText("Текст длиннее лимита выбранной модели").assertExists()
        onNodeWithText("Обрезать до лимита").assertExists()
        onNodeWithText("Оставить текст").performClick()
        waitForIdle()

        onNodeWithText("Текст длиннее лимита выбранной модели").assertDoesNotExist()
        assertEquals(longPrompt, vm.drafts.value[mediaDraftKey(MediaMode.Image, AudioFlow.Tts)])
    }

    @Test
    fun `a kept over-limit prompt is not asked again after a mode round trip`() = runComposeUiTest {
        val vm = fixture.newViewModel(apiKey = "test-key")
        fixture.testDispatcher.scheduler.runCurrent()
        vm.setDraft(MediaMode.Image, AudioFlow.Tts, longPrompt)
        fixture.testDispatcher.scheduler.runCurrent()

        setContent { StudioScreenBox(vm) }
        waitForIdle()
        onNodeWithText("Оставить текст").performClick()
        waitForIdle()

        // The same prompt re-enters the effect with the same model: the dialog
        // was already answered for this text, so it must not pop up again.
        vm.selectMode(MediaMode.Video)
        fixture.testDispatcher.scheduler.runCurrent()
        waitForIdle()
        vm.selectMode(MediaMode.Image)
        fixture.testDispatcher.scheduler.runCurrent()
        waitForIdle()

        onNodeWithText("Текст длиннее лимита выбранной модели").assertDoesNotExist()
        assertEquals(longPrompt, vm.drafts.value[mediaDraftKey(MediaMode.Image, AudioFlow.Tts)])
    }

    @Test
    fun `cutting the text writes the limit-length draft`() = runComposeUiTest {
        val vm = fixture.newViewModel(apiKey = "test-key")
        fixture.testDispatcher.scheduler.runCurrent()
        vm.setDraft(MediaMode.Image, AudioFlow.Tts, longPrompt)
        fixture.testDispatcher.scheduler.runCurrent()

        setContent { StudioScreenBox(vm) }
        waitForIdle()

        onNodeWithText("Обрезать до лимита").performClick()
        waitForIdle()

        assertEquals(longPrompt.take(10), vm.drafts.value[mediaDraftKey(MediaMode.Image, AudioFlow.Tts)])
    }

    @Test
    fun `the prompt sheet counts the characters against the limit`() = runComposeUiTest {
        val vm = fixture.newViewModel(apiKey = "test-key")
        fixture.testDispatcher.scheduler.runCurrent()
        vm.setDraft(MediaMode.Image, AudioFlow.Tts, longPrompt)
        fixture.testDispatcher.scheduler.runCurrent()

        setContent { StudioScreenBox(vm) }
        waitForIdle()
        // «Оставить текст» keeps the over-limit draft, then the sheet shows the counter.
        onNodeWithText("Оставить текст").performClick()
        waitForIdle()

        onNodeWithContentDescription("Развернуть промпт").performClick()
        waitForIdle()

        onNodeWithText("${longPrompt.length}/10").assertExists()
    }
}
