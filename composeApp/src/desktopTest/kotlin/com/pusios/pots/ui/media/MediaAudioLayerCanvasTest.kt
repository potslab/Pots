package com.pusios.pots.ui.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Plan §6.4 / W8 / criterion 8: the audio card is a player, not a picture —
 * dragging or pinching it never asks for move/scale/rotate, while the tap
 * still selects it and the eight audio actions stay available.
 */
@OptIn(ExperimentalTestApi::class)
class MediaAudioLayerCanvasTest {

    private val moves = mutableListOf<String>()
    private val scales = mutableListOf<String>()
    private val rotates = mutableListOf<String>()
    private val selects = mutableListOf<String>()
    private val actions = mutableListOf<Pair<String, CanvasAction>>()

    private val audio = AudioLayer(
        id = "a1",
        jobId = "job-audio",
        transform = LayerTransform(x = 250f, y = 350f),
    )

    private fun androidx.compose.ui.test.ComposeUiTest.canvas(selectedId: String? = null) {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                MaterialTheme {
                    Box(Modifier.requiredSize(500.dp, 700.dp)) {
                        MediaCanvas(
                            layers = listOf(audio),
                            selectedId = selectedId,
                            pendingJobs = emptyList(),
                            canvasScale = 1f,
                            canvasOffset = Offset.Zero,
                            onTransform = { _, _ -> },
                            onTapBackground = {},
                            onRecenter = {},
                            onSelect = { selects += it },
                            onMove = { id, _, _ -> moves += id },
                            onRotate = { id, _ -> rotates += id },
                            onScale = { id, _ -> scales += id },
                            onAction = { id, action -> actions += id to action },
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
    }

    @Test
    fun `dragging the card never moves or scales the audio layer`() = runComposeUiTest {
        canvas()
        val card = onNodeWithContentDescription("Аудио-элемент: Аудио 1")
        card.performTouchInput {
            down(center)
            moveBy(Offset(60f, 40f))
            moveBy(Offset(60f, 40f))
            up()
        }
        waitForIdle()

        assertTrue(moves.isEmpty(), "no move: $moves")
        assertTrue(scales.isEmpty(), "no scale: $scales")
        assertTrue(rotates.isEmpty(), "no rotate: $rotates")
    }

    @Test
    fun `a tap selects the audio card`() = runComposeUiTest {
        canvas()
        onNodeWithContentDescription("Аудио-элемент: Аудио 1").performTouchInput { click(center) }
        waitForIdle()

        assertEquals(listOf("a1"), selects)
    }

    @Test
    fun `a selected audio card offers eight actions and duplicate fires`() = runComposeUiTest {
        canvas(selectedId = "a1")

        val labels = listOf(
            "Выше по слоям",
            "Ниже по слоям",
            "Дублировать",
            "Редактировать",
            "Открыть плеер",
            "Сохранить в галерею",
            "Удалить",
        )
        for (label in labels) {
            onNodeWithContentDescription(label).assertExists()
        }
        // «Сделать клип» needs ffmpeg (desktop only) — it is the eighth action here.
        val clip = onAllNodesWithContentDescription("Сделать клип").fetchSemanticsNodes()
        assertTrue(clip.isNotEmpty(), "the clip action is offered on desktop")

        onNodeWithContentDescription("Дублировать").performClick()
        waitForIdle()
        assertEquals(listOf("a1" to CanvasAction.Duplicate), actions)
    }
}
