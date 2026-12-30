package com.pusios.pots.ui.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.pusios.pots.media.AudioFlow
import com.pusios.pots.media.MediaHistoryEntry
import com.pusios.pots.media.MediaHistoryStatus
import com.pusios.pots.media.MediaKind
import com.pusios.pots.media.MediaModel
import com.pusios.pots.media.MediaProjectMeta
import com.pusios.pots.media.modelDisplayName
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Plan §6.6 / W9 / criterion 9: the sheet and dialog contents render inside a
 * sized box on 320×480, 393×852, 852×393 and 800×1280, at font scale 1.5 too:
 * the header stays, the list scrolls to the last row, and the key buttons are
 * inside the bounds.
 */
@OptIn(ExperimentalTestApi::class)
class MediaStudioAdaptiveUiTest {

    private data class Size(val w: Int, val h: Int, val fontScale: Float = 1f)

    private val sizes = listOf(
        Size(320, 480),
        Size(393, 852),
        Size(852, 393),
        Size(800, 1280),
        Size(320, 480, fontScale = 1.5f),
    )

    private val verticalList = hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)

    private fun ComposeUiTest.host(size: Size, content: @Composable () -> Unit) {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, size.fontScale)) {
                MaterialTheme {
                    Box(Modifier.requiredSize(size.w.dp, size.h.dp)) { content() }
                }
            }
        }
        waitForIdle()
    }

    private fun projects(count: Int) = List(count) { index ->
        MediaProjectMeta(
            id = "p-$index",
            name = "Проект ${index + 1}",
            updatedAtMs = 1_700_000_000_000 + index,
            elementCount = index,
        )
    }

    private fun history(count: Int) = List(count) { index ->
        MediaHistoryEntry(
            localId = "local-$index",
            createdAtMs = 1_700_000_000_000 + index,
            isVideo = false,
            model = "gpt-image-2",
            prompt = "промпт $index",
            status = MediaHistoryStatus.Success,
            jobId = "job-$index",
            resultUrl = "https://example.invalid/$index.png",
        )
    }

    @Test
    fun `project sheet content scrolls to the last project on every size`() {
        for (size in sizes) {
            runComposeUiTest {
                host(size) {
                    MediaProjectSheetContent(
                        projects = projects(12),
                        activeProjectId = "p-0",
                        projectCovers = emptyMap(),
                        onSaveCopy = {},
                        onNewProject = {},
                        onImport = {},
                        onOpen = {},
                        onExport = {},
                        onDuplicate = {},
                        onRename = {},
                        onDelete = {},
                        onExportCurrent = {},
                        onDismiss = {},
                    )
                }
                onNodeWithText("Проекты").assertExists()
                onNodeWithText("Сохранить копию").assertExists()
                onNode(verticalList).performScrollToNode(hasContentDescription("Проект Проект 12"))
                onNodeWithContentDescription("Проект Проект 12").assertExists()
            }
        }
    }

    @Test
    fun `history sheet content scrolls to the last entry on every size`() {
        for (size in sizes) {
            runComposeUiTest {
                host(size) {
                    MediaHistorySheetContent(
                        entries = history(10),
                        onOpen = { _, _ -> },
                        onSave = { _, _ -> },
                        onRepeat = {},
                        onPlaceOnCanvas = { _, _ -> },
                        onDelete = {},
                        onRequestClear = {},
                    )
                }
                onNodeWithText("Журнал генераций").assertExists()
                onNode(verticalList).performScrollToNode(hasText("промпт 9", substring = true))
                onNodeWithText("промпт 9").assertExists()
            }
        }
    }

    @Test
    fun `model sheet content keeps its header and search on every size`() {
        val models = List(40) { index -> MediaModel(id = "img-model-$index", kind = MediaKind.Image) }
        for (size in sizes) {
            runComposeUiTest {
                host(size) {
                    MediaModelSheetContent(
                        models = models,
                        kind = MediaKind.Image,
                        audioFlow = AudioFlow.Tts,
                        hasSunoHistory = false,
                        selectedAudioOpts = emptyMap(),
                        selectedImageModelId = "img-model-0",
                        selectedVideoModelId = "",
                        selectedTtsModelId = "",
                        selectedMusicModelId = "",
                        onSelectImage = {},
                        onSelectVideo = {},
                        onSelectAudio = {},
                        onDismiss = {},
                    )
                }
                onNodeWithText("Модели").assertExists()
                onNodeWithContentDescription("Поиск моделей").assertExists()
                onNode(verticalList).performScrollToNode(
                    SemanticsMatcher("last model") { node ->
                        node.config.contains(SemanticsProperties.ContentDescription) &&
                            node.config[SemanticsProperties.ContentDescription].any { it == modelDisplayName("img-model-39") }
                    },
                )
            }
        }
    }

    @Test
    fun `export dialog content keeps its title and buttons inside the box`() {
        for (size in sizes) {
            runComposeUiTest {
                host(size) {
                    MediaExportDialogContent(
                        layers = emptyList(),
                        region = null,
                        loadImageBytes = { null },
                        onSave = {},
                        onAskModel = {},
                        onPickRegion = {},
                        onDismiss = {},
                    )
                }
                onNodeWithText("Экспорт").assertExists()
                val button = onNodeWithText("Сохранить в галерею")
                button.assertExists()
                val bounds = button.fetchSemanticsNode().boundsInRoot
                assertTrue(bounds.bottom <= size.h + 1f, "button below the box: $bounds vs ${size.h}")
                assertTrue(bounds.right <= size.w + 1f, "button right of the box: $bounds vs ${size.w}")
            }
        }
    }
}
