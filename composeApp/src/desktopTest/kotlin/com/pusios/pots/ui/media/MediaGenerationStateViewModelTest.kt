package com.pusios.pots.ui.media

import com.pusios.pots.media.MediaJobState
import com.pusios.pots.media.MediaJobStatus
import com.pusios.pots.media.MediaKind
import com.pusios.pots.media.MediaModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Plan §6.4 / W4 + W12 / criteria 4 and 13: the running-generation status and
 * the failed-generation card, driven by the real repository job stream.
 *
 * The provider is the scripted offline one of the fixture — no request ever
 * leaves the process.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MediaGenerationStateViewModelTest {

    private val fixture = MediaStudioVmFixture()

    @BeforeTest
    fun setUp() {
        fixture.setUp()
        fixture.catalog = listOf(MediaModel(id = "gpt-image-2", kind = MediaKind.Image))
    }

    @AfterTest
    fun tearDown() = fixture.tearDown()

    private val prompt = "Кот в космическом шлеме на фоне Нептуна"

    @Test
    fun `a submitted generation becomes the active generation with its model`() = runTest(fixture.testDispatcher) {
        val vm = fixture.newViewModel(apiKey = "test-key")
        runCurrent()

        vm.generateImage(prompt, emptyMap())
        runCurrent()

        val active = vm.currentActiveGeneration.value
        assertNotNull(active)
        assertEquals("gpt-image-2", active.modelId)
        assertEquals("job-gpt-image-2-1", active.jobId)
        assertTrue(vm.isGenerationBusy())
        assertEquals(1, fixture.submitted.size)
        assertEquals(prompt, fixture.submitted.single().prompt)
    }

    @Test
    fun `a finished job stops the active generation`() = runTest(fixture.testDispatcher) {
        fixture.onPoll = { id -> MediaJobState(jobId = id, status = MediaJobStatus.Success, model = "gpt-image-2") }
        val vm = fixture.newViewModel(apiKey = "test-key")
        runCurrent()
        vm.generateImage(prompt, emptyMap())
        runCurrent()
        assertNotNull(vm.currentActiveGeneration.value)

        advanceTimeBy(3_100)
        runCurrent()

        assertNull(vm.currentActiveGeneration.value)
        assertFalse(vm.isGenerationBusy())
    }

    @Test
    fun `a failed job raises the error card with the prompt preview`() = runTest(fixture.testDispatcher) {
        fixture.onPoll = { id ->
            MediaJobState(
                jobId = id,
                status = MediaJobStatus.Fail,
                model = "gpt-image-2",
                failMsg = "Провайдер вернул ошибку 500",
            )
        }
        val vm = fixture.newViewModel(apiKey = "test-key")
        runCurrent()
        vm.generateImage(prompt, emptyMap())
        runCurrent()
        advanceTimeBy(3_100)
        runCurrent()

        val card = vm.lastGenerationError.value
        assertNotNull(card)
        assertEquals("Генерация не удалась", card.info.title)
        assertEquals("Провайдер вернул ошибку 500", card.info.detail)
        assertEquals("gpt-image-2", card.modelId)
        assertEquals(prompt, card.promptPreview)
        // The card's id is the journal id: «Повторить» and «Скрыть» ride on it.
        val entry = fixture.history.entries.value.first { it.jobId == "job-gpt-image-2-1" }
        assertEquals(entry.localId, card.jobId)
    }

    @Test
    fun `dismissing the error card does not let the next job tick resurrect it`() = runTest(fixture.testDispatcher) {
        fixture.onPoll = { id -> MediaJobState(jobId = id, status = MediaJobStatus.Fail, model = "gpt-image-2", failMsg = "сбой") }
        val vm = fixture.newViewModel(apiKey = "test-key")
        runCurrent()
        vm.generateImage(prompt, emptyMap())
        runCurrent()
        advanceTimeBy(3_100)
        runCurrent()
        val card = vm.lastGenerationError.value
        assertNotNull(card)

        vm.dismissGenerationError(card.jobId)
        assertNull(vm.lastGenerationError.value)

        // A new request rewrites the job map (the failed job stays in it forever).
        vm.generateImage("другой кот", emptyMap())
        runCurrent()

        assertNull(vm.lastGenerationError.value, "the hidden card must not come back on a jobs tick")
    }

    @Test
    fun `a new failure after a dismissal shows a new card`() = runTest(fixture.testDispatcher) {
        fixture.onPoll = { id -> MediaJobState(jobId = id, status = MediaJobStatus.Fail, model = "gpt-image-2", failMsg = "сбой") }
        val vm = fixture.newViewModel(apiKey = "test-key")
        runCurrent()
        vm.generateImage(prompt, emptyMap())
        runCurrent()
        advanceTimeBy(3_100)
        runCurrent()
        val first = vm.lastGenerationError.value
        assertNotNull(first)
        vm.dismissGenerationError(first.jobId)

        vm.generateImage("вторая попытка", emptyMap())
        runCurrent()
        advanceTimeBy(3_100)
        runCurrent()

        val second = vm.lastGenerationError.value
        assertNotNull(second)
        assertTrue(second.jobId != first.jobId, "a new failed job needs its own card")
        assertEquals("вторая попытка", second.promptPreview)
    }

    @Test
    fun `starting a new generation hides the old card for good`() = runTest(fixture.testDispatcher) {
        fixture.onPoll = { id ->
            MediaJobState(
                jobId = id,
                status = if (id.endsWith("-1")) MediaJobStatus.Fail else MediaJobStatus.Success,
                model = "gpt-image-2",
                failMsg = if (id.endsWith("-1")) "сбой" else null,
            )
        }
        val vm = fixture.newViewModel(apiKey = "test-key")
        runCurrent()
        vm.generateImage(prompt, emptyMap())
        runCurrent()
        advanceTimeBy(3_100)
        runCurrent()
        val old = vm.lastGenerationError.value
        assertNotNull(old)

        // No explicit dismiss: the new request clears the card on its own.
        vm.generateImage("новый промпт", emptyMap())
        runCurrent()
        assertNull(vm.lastGenerationError.value)

        // The old failed job is still in the jobs map on the next ticks.
        advanceTimeBy(3_100)
        runCurrent()
        vm.generateImage("ещё промпт", emptyMap())
        runCurrent()
        assertNull(vm.lastGenerationError.value)
    }
}
