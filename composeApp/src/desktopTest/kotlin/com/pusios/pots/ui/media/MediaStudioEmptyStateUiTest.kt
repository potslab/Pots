package com.pusios.pots.ui.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.test.Test

/**
 * Plan §6.5 / W11 / criterion 11: the canvas placeholder names the mode's own
 * action, so the empty studio never asks an audio user to «описать картинку».
 */
@OptIn(ExperimentalTestApi::class)
class MediaStudioEmptyStateUiTest {

    private fun emptyCanvas(mode: MediaMode, pending: List<com.pusios.pots.media.MediaJobState> = emptyList()) = @androidx.compose.runtime.Composable {
        CompositionLocalProvider(LocalDensity provides Density(1f)) {
            MaterialTheme {
                Box(Modifier.requiredSize(420.dp, 700.dp)) {
                    MediaCanvas(
                        layers = emptyList(),
                        selectedId = null,
                        pendingJobs = pending,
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
                        mode = mode,
                    )
                }
            }
        }
    }

    @Test
    fun `image mode asks for a picture`() = runComposeUiTest {
        setContent { emptyCanvas(MediaMode.Image)() }
        waitForIdle()
        onNodeWithTag("studioEmptyState").assertExists()
        onNodeWithText("Опиши картинку и нажми «Создать»").assertExists()
    }

    @Test
    fun `video mode asks for a clip`() = runComposeUiTest {
        setContent { emptyCanvas(MediaMode.Video)() }
        waitForIdle()
        onNodeWithText("Опиши ролик и нажми «Создать»").assertExists()
    }

    @Test
    fun `audio mode asks for a sound or a script`() = runComposeUiTest {
        setContent { emptyCanvas(MediaMode.Audio)() }
        waitForIdle()
        onNodeWithText("Опиши звук или озвучь текст").assertExists()
    }

    @Test
    fun `a pending generation replaces the placeholder`() = runComposeUiTest {
        val job = com.pusios.pots.media.MediaJobState(
            jobId = "job-1",
            status = com.pusios.pots.media.MediaJobStatus.Processing,
        )
        setContent { emptyCanvas(MediaMode.Image, listOf(job))() }
        waitForIdle()
        onNodeWithTag("studioEmptyState").assertDoesNotExist()
    }
}
