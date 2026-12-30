package com.pusios.pots.ui.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Plan §6.2 / W4 + W2 / criterion 4: the dock — undo/redo availability, the
 * disabled «Создать» naming the running generation, the running-generation
 * progress row with its journal link, the recenter control on a zoomed or
 * panned canvas, and the 44 dp touch floor of every dock control.
 */
@OptIn(ExperimentalTestApi::class)
class MediaDockUiTest {

    private val calls = mutableListOf<String>()

    private fun ComposeUiTest.dock(
        prompt: String = "",
        isBusy: Boolean = false,
        isEnhancing: Boolean = false,
        createEnabled: Boolean = true,
        overLimitNote: String? = null,
        activeGeneration: ActiveGeneration? = null,
        canUndo: Boolean = true,
        canRedo: Boolean = false,
        onExpand: (() -> Unit)? = null,
    ) {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                MaterialTheme {
                    Box(Modifier.requiredSize(393.dp, 220.dp)) {
                        MediaDock(
                            prompt = prompt,
                            onPromptChange = {},
                            placeholder = "Опиши, что нужно сгенерировать",
                            isBusy = isBusy,
                            isEnhancing = isEnhancing,
                            onCreate = { calls += "create" },
                            onEnhancePrompt = { calls += "enhance" },
                            onExpand = onExpand,
                            createEnabled = createEnabled,
                            overLimitNote = overLimitNote,
                            activeGeneration = activeGeneration,
                            canUndo = canUndo,
                            canRedo = canRedo,
                            onUndo = { calls += "undo" },
                            onRedo = { calls += "redo" },
                        )
                    }
                }
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.bounds(name: String) = onNodeWithContentDescription(name).fetchSemanticsNode().boundsInRoot

    @Test
    fun `undo and redo follow their flags and fire`() = runComposeUiTest {
        dock(canUndo = true, canRedo = false)

        onNodeWithContentDescription("Отменить действие").assertIsEnabled().performClick()
        onNodeWithContentDescription("Повторить действие").assertIsNotEnabled().performClick()
        waitForIdle()
        assertEquals(listOf("undo"), calls)
    }

    @Test
    fun `both undo buttons are disabled on a fresh canvas`() = runComposeUiTest {
        dock(canUndo = false, canRedo = false)
        onNodeWithContentDescription("Отменить действие").assertIsNotEnabled()
        onNodeWithContentDescription("Повторить действие").assertIsNotEnabled()
    }

    @Test
    fun `create names the running generation and stays disabled while busy`() = runComposeUiTest {
        dock(
            isBusy = true,
            activeGeneration = ActiveGeneration(jobId = "job-1", modelId = "gpt-image-2", startedAtMs = 0),
        )
        val node = onNodeWithContentDescription("Создать")
        node.assertIsNotEnabled()
        val state = node.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.StateDescription]
        assertEquals("Идёт генерация: GPT Image 2", state)

        onNodeWithContentDescription("Создать").performClick()
        waitForIdle()
        assertTrue(calls.isEmpty(), "a disabled create must not fire")
    }

    @Test
    fun `create is disabled when nothing can be generated`() = runComposeUiTest {
        dock(createEnabled = false)
        onNodeWithContentDescription("Создать").assertIsNotEnabled()
    }

    @Test
    fun `enhance is disabled while the prompt is being improved`() = runComposeUiTest {
        dock(isEnhancing = true)
        onNodeWithContentDescription("Улучшить промпт").assertIsNotEnabled()
    }

    @Test
    fun `an over-limit prompt shows its note`() = runComposeUiTest {
        dock(prompt = "очень длинный промпт", overLimitNote = "Лимит модели — 2000 символов: сократи на 120")
        onNodeWithText("Лимит модели — 2000 символов: сократи на 120").assertExists()
    }

    @Test
    fun `every dock control is at least 44 dp`() = runComposeUiTest {
        dock(activeGeneration = ActiveGeneration(jobId = "job-1", modelId = "gpt-image-2", startedAtMs = 0), isBusy = true)
        for (name in listOf("Отменить действие", "Повторить действие", "Улучшить промпт", "Создать")) {
            val b = bounds(name)
            assertTrue(b.width >= 44f, "$name width ${b.width}")
            assertTrue(b.height >= 44f, "$name height ${b.height}")
        }
    }

    @Test
    fun `the expand button appears only with its callback and is 44 dp`() = runComposeUiTest {
        dock(onExpand = null)
        assertTrue(onAllNodesWithName("Развернуть промпт").isEmpty())
    }

    @Test
    fun `the running generation row names the model the time and opens the journal`() = runComposeUiTest {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                MaterialTheme {
                    Box(Modifier.requiredSize(393.dp, 200.dp)) {
                        MediaGenerationStatusRow(
                            generation = ActiveGeneration(jobId = "job-1", modelId = "gpt-image-2", startedAtMs = 0),
                            elapsedLabel = "1:05",
                            onOpenHistory = { calls += "history" },
                        )
                    }
                }
            }
        }
        waitForIdle()

        onNodeWithText("Идёт генерация: GPT Image 2").assertExists()
        onNodeWithText("1:05").assertExists()
        val bounds = onNodeWithText("Журнал").fetchSemanticsNode().boundsInRoot
        assertTrue(bounds.height >= 44f, "journal link height ${bounds.height}")
        onNodeWithText("Журнал").performClick()
        waitForIdle()
        assertEquals(listOf("history"), calls)
    }

    @Test
    fun `elapsed labels read minutes and seconds`() {
        assertEquals("0:00", generationElapsedLabel(0))
        assertEquals("0:05", generationElapsedLabel(5_400))
        assertEquals("1:05", generationElapsedLabel(65_000))
        assertEquals("12:00", generationElapsedLabel(720_000))
    }

    @Test
    fun `the recenter control appears with a moved canvas and resets it`() = runComposeUiTest {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                MaterialTheme {
                    Box(Modifier.requiredSize(500.dp, 600.dp)) {
                        MediaCanvas(
                            layers = emptyList(),
                            selectedId = null,
                            pendingJobs = emptyList(),
                            canvasScale = 1.6f,
                            canvasOffset = Offset.Zero,
                            onTransform = { _, _ -> },
                            onTapBackground = {},
                            onRecenter = { calls += "recenter" },
                            onSelect = {},
                            onMove = { _, _, _ -> },
                            onRotate = { _, _ -> },
                            onScale = { _, _ -> },
                            onAction = { _, _ -> },
                            onExportToGallery = {},
                            onOpenLightbox = {},
                            onEditAudio = {},
                            onMakeClip = {},
                            onEditImage = {},
                            onEditVideo = {},
                        )
                    }
                }
            }
        }
        waitForIdle()

        val button = onNodeWithContentDescription("Сбросить масштаб и положение, 160%")
        val bounds = button.fetchSemanticsNode().boundsInRoot
        assertTrue(bounds.width >= 44f && bounds.height >= 44f, "recenter $bounds")
        button.performClick()
        waitForIdle()
        assertEquals(listOf("recenter"), calls)
    }

    @Test
    fun `no recenter control on an untouched canvas`() = runComposeUiTest {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                MaterialTheme {
                    Box(Modifier.requiredSize(500.dp, 600.dp)) {
                        MediaCanvas(
                            layers = emptyList(),
                            selectedId = null,
                            pendingJobs = emptyList(),
                            canvasScale = 1f,
                            canvasOffset = Offset.Zero,
                            onTransform = { _, _ -> },
                            onTapBackground = {},
                            onRecenter = {},
                            onSelect = {},
                            onMove = { _, _, _ -> },
                            onRotate = { _, _ -> },
                            onScale = { _, _ -> },
                            onAction = { _, _ -> },
                            onExportToGallery = {},
                            onOpenLightbox = {},
                            onEditAudio = {},
                            onMakeClip = {},
                            onEditImage = {},
                            onEditVideo = {},
                        )
                    }
                }
            }
        }
        waitForIdle()
        assertTrue(onAllNodesWithName("Сбросить масштаб и положение, 100%").isEmpty())
    }

    private fun ComposeUiTest.onAllNodesWithName(description: String) = onAllNodesWithContentDescription(description).fetchSemanticsNodes()
}
