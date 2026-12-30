package com.pusios.pots.ui.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.pusios.pots.media.MediaErrorCategory
import com.pusios.pots.media.MediaErrorInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Plan §6.4 / W4 + W12 / criterion 13: the failed generation is a card on the
 * canvas — what failed, why, the prompt that was sent — with «Повторить»,
 * «Другая модель» and «Скрыть» in 44 dp boxes.
 */
@OptIn(ExperimentalTestApi::class)
class MediaErrorCardUiTest {

    private val calls = mutableListOf<String>()

    private val error = MediaGenerationErrorUi(
        jobId = "local-7",
        modelId = "gpt-image-2",
        info = MediaErrorInfo(
            title = "Генерация не удалась",
            detail = "Сервис вернул ошибку: превышен лимит запросов",
            category = MediaErrorCategory.Limits,
        ),
        promptPreview = "Кот в космическом шлеме",
    )

    private fun card() = @androidx.compose.runtime.Composable {
        CompositionLocalProvider(LocalDensity provides Density(1f)) {
            MaterialTheme {
                Box(Modifier.requiredSize(393.dp, 500.dp)) {
                    MediaCanvasErrorCard(
                        error = error,
                        onRetry = { calls += "retry" },
                        onAnotherModel = { calls += "another" },
                        onDismiss = { calls += "dismiss" },
                    )
                }
            }
        }
    }

    @Test
    fun `the card names the failure the reason and the prompt`() = runComposeUiTest {
        setContent { card()() }
        waitForIdle()

        onNodeWithText("Генерация не удалась").assertExists()
        onNodeWithText("Сервис вернул ошибку: превышен лимит запросов").assertExists()
        onNodeWithText("Лимиты").assertExists()
        onNodeWithText("Кот в космическом шлеме").assertExists()
    }

    @Test
    fun `the three ways out fire their own callbacks`() = runComposeUiTest {
        setContent { card()() }
        waitForIdle()

        onNodeWithText("Повторить").performClick()
        onNodeWithText("Другая модель").performClick()
        onNodeWithText("Скрыть").performClick()
        waitForIdle()

        assertEquals(listOf("retry", "another", "dismiss"), calls)
    }

    @Test
    fun `every button of the card is at least 44 dp tall`() = runComposeUiTest {
        setContent { card()() }
        waitForIdle()

        for (label in listOf("Повторить", "Другая модель", "Скрыть")) {
            val b = onNodeWithText(label).fetchSemanticsNode().boundsInRoot
            assertTrue(b.height >= 44f, "$label height ${b.height}")
        }
    }

    @Test
    fun `an unknown category adds no category line`() = runComposeUiTest {
        val plain = error.copy(info = error.info.copy(category = MediaErrorCategory.Other))
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                MaterialTheme {
                    Box(Modifier.requiredSize(393.dp, 500.dp)) {
                        MediaCanvasErrorCard(
                            error = plain,
                            onRetry = {},
                            onAnotherModel = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }
        waitForIdle()
        onNodeWithText("Лимиты").assertDoesNotExist()
        onNodeWithText("Генерация не удалась").assertExists()
    }

    @Test
    fun `the canvas shows the card only on an otherwise empty board`() = runComposeUiTest {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                MaterialTheme {
                    Box(Modifier.requiredSize(420.dp, 700.dp)) {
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
                            generationError = error,
                            onRetryGeneration = { calls += "retry:$it" },
                            onDismissGenerationError = { calls += "dismiss:$it" },
                            onAnotherModel = { calls += "another" },
                        )
                    }
                }
            }
        }
        waitForIdle()

        onNodeWithText("Генерация не удалась").assertExists()
        onNodeWithText("Скрыть").performClick()
        waitForIdle()
        assertEquals(listOf("dismiss:local-7"), calls, "«Скрыть» passes the card's own job id")
    }

    @Test
    fun `a board with layers keeps the canvas instead of the card`() = runComposeUiTest {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                MaterialTheme {
                    Box(Modifier.requiredSize(420.dp, 700.dp)) {
                        MediaCanvas(
                            layers = listOf(TextLayer(id = "t", text = "Привет")),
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
                            generationError = error,
                        )
                    }
                }
            }
        }
        waitForIdle()
        onNodeWithText("Генерация не удалась").assertDoesNotExist()
        onNodeWithContentDescription("Текст: Текст: Привет").assertExists()
    }
}
