package com.pusios.pots.ui.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.pusios.pots.media.AudioFlow
import com.pusios.pots.media.MediaCapValue
import com.pusios.pots.media.MediaKind
import com.pusios.pots.media.MediaModel
import com.pusios.pots.media.MediaParamDef
import com.pusios.pots.media.modelDisplayName
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Plan §6.2 / W6 / criterion 6: the model sheet searches over the id, the
 * human name, the note and the task; 200 models stay a lazy list; audio gets
 * its three groups while image/video get none; the selected row says so; and
 * a model switch with parameters resets them out loud.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class MediaModelSheetUiTest {

    private val fixture = MediaStudioVmFixture()
    private val picked = mutableListOf<String>()

    @BeforeTest
    fun setUp() = fixture.setUp()

    @AfterTest
    fun tearDown() = fixture.tearDown()

    private fun ComposeUiTest.sheet(
        models: List<MediaModel>,
        kind: MediaKind = MediaKind.Image,
        audioFlow: AudioFlow = AudioFlow.Tts,
        selectedImageModelId: String = "",
        selectedTtsModelId: String = "",
        selectedMusicModelId: String = "",
    ) {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                MaterialTheme {
                    Box(Modifier.requiredSize(393.dp, 852.dp)) {
                        MediaModelSheetContent(
                            models = models,
                            kind = kind,
                            audioFlow = audioFlow,
                            hasSunoHistory = false,
                            selectedAudioOpts = emptyMap(),
                            selectedImageModelId = selectedImageModelId,
                            selectedVideoModelId = "",
                            selectedTtsModelId = selectedTtsModelId,
                            selectedMusicModelId = selectedMusicModelId,
                            onSelectImage = { picked += "image:$it" },
                            onSelectVideo = { picked += "video:$it" },
                            onSelectAudio = { picked += "audio:$it" },
                            onDismiss = {},
                        )
                    }
                }
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.rowCount(models: List<MediaModel>): Int {
        val titles = models.map { modelDisplayName(it.id) }.toSet()
        return onAllNodes(
            SemanticsMatcher("model row") { node -> nodeDescriptions(node).any { it in titles } },
        ).fetchSemanticsNodes().size
    }

    private val searchModels = listOf(
        MediaModel(id = "alpha-image", kind = MediaKind.Image, note = "быстрый движок"),
        MediaModel(id = "beta-image", kind = MediaKind.Image, task = "text-to-video"),
        MediaModel(id = "gamma-image", kind = MediaKind.Image),
    )

    @Test
    fun `search matches the id the name the note and the task`() = runComposeUiTest {
        sheet(searchModels)
        assertTrue(rowCount(searchModels) >= 3)

        onNodeWithContentDescription("Поиск моделей").performTextInput("alpha")
        waitForIdle()
        assertEquals(setOf(modelDisplayName("alpha-image")), rowTitles())

        onNodeWithContentDescription("Очистить поиск").performClick()
        waitForIdle()
        onNodeWithContentDescription("Поиск моделей").performTextInput("быстрый")
        waitForIdle()
        assertEquals(setOf(modelDisplayName("alpha-image")), rowTitles())

        onNodeWithContentDescription("Очистить поиск").performClick()
        waitForIdle()
        onNodeWithContentDescription("Поиск моделей").performTextInput("text-to-video")
        waitForIdle()
        assertEquals(setOf(modelDisplayName("beta-image")), rowTitles())

        onNodeWithContentDescription("Очистить поиск").performClick()
        waitForIdle()
        onNodeWithContentDescription("Поиск моделей").performTextInput(modelDisplayName("gamma-image"))
        waitForIdle()
        assertEquals(setOf(modelDisplayName("gamma-image")), rowTitles())
    }

    @Test
    fun `a query with no matches says so`() = runComposeUiTest {
        sheet(searchModels)
        onNodeWithContentDescription("Поиск моделей").performTextInput("нет-такой-модели")
        waitForIdle()
        onNodeWithText("Модели не найдены").assertExists()
    }

    @Test
    fun `two hundred models stay a lazy list`() = runComposeUiTest {
        val many = List(200) { index -> MediaModel(id = "img-model-$index", kind = MediaKind.Image) }
        sheet(many)

        val visible = rowCount(many)
        assertTrue(visible in 1..40, "only the visible rows are composed, got $visible")
    }

    @Test
    fun `audio splits into voice music and effects groups`() = runComposeUiTest {
        val voice = listOf(
            MediaModel(id = "eleven-tts-v3", kind = MediaKind.Audio, task = "tts"),
        )
        sheet(voice, kind = MediaKind.Audio, audioFlow = AudioFlow.Tts)
        onNodeWithText("Голос").assertExists()
        onNodeWithText("Музыка").assertDoesNotExist()
        onNodeWithText("Эффекты").assertDoesNotExist()
    }

    @Test
    fun `audio music flow splits into music and effects`() = runComposeUiTest {
        val music = listOf(
            MediaModel(id = "suno", kind = MediaKind.Music, task = "music"),
            MediaModel(id = "elevenlabs-sound-effects-v2", kind = MediaKind.Audio, task = "sfx"),
        )
        sheet(music, kind = MediaKind.Audio, audioFlow = AudioFlow.Music)
        onNodeWithText("Музыка").assertExists()
        onNodeWithText("Эффекты").assertExists()
        onNodeWithText("Голос").assertDoesNotExist()
    }

    @Test
    fun `image sheet has no audio sections`() = runComposeUiTest {
        sheet(searchModels)
        onNodeWithText("Голос").assertDoesNotExist()
        onNodeWithText("Музыка").assertDoesNotExist()
        onNodeWithText("Эффекты").assertDoesNotExist()
    }

    @Test
    fun `the selected model is marked and a click picks another`() = runComposeUiTest {
        sheet(searchModels, selectedImageModelId = "beta-image")

        val selectedNodes = onAllNodesWithContentDescription(modelDisplayName("beta-image")).fetchSemanticsNodes()
        assertTrue(
            selectedNodes.any { node ->
                node.config.contains(SemanticsProperties.Selected) && node.config[SemanticsProperties.Selected]
            },
        )

        onNodeWithContentDescription(modelDisplayName("alpha-image")).performClick()
        waitForIdle()
        assertEquals(listOf("image:alpha-image"), picked)
    }

    @Test
    fun `a model switch that resets parameters says so`() = runComposeUiTest {
        val withQuality = listOf(
            MediaModel(
                id = "alpha-image",
                kind = MediaKind.Image,
                params = listOf(
                    MediaParamDef(key = "quality", label = "Качество", options = listOf(MediaCapValue("high", "Высокое"))),
                ),
            ),
            MediaModel(id = "beta-image", kind = MediaKind.Image),
        )
        fixture.catalog = withQuality
        val vm = fixture.newViewModel(apiKey = "test-key")
        fixture.testDispatcher.scheduler.runCurrent()

        setContent { StudioScreenBox(vm) }
        waitForIdle()

        vm.setParam("quality", "high")
        fixture.testDispatcher.scheduler.runCurrent()
        waitForIdle()

        onNodeWithContentDescription("Выбрать модель").performClick()
        waitForIdle()
        onNodeWithContentDescription(modelDisplayName("beta-image")).performClick()
        waitForIdle()

        assertEquals("beta-image", vm.selectedImageModelId.value)
        assertTrue(vm.params.value.isEmpty(), "the old model's parameters are dropped")
        onNodeWithText("Параметры сброшены под модель").assertExists()
    }

    private fun ComposeUiTest.rowTitles(): Set<String> {
        val titles = searchModels.map { modelDisplayName(it.id) }.toSet()
        return onAllNodes(
            SemanticsMatcher("model row") { node -> nodeDescriptions(node).any { it in titles } },
        ).fetchSemanticsNodes().flatMap { nodeDescriptions(it) }.toSet()
    }

    private fun nodeDescriptions(node: androidx.compose.ui.semantics.SemanticsNode): List<String> = if (node.config.contains(SemanticsProperties.ContentDescription)) {
        node.config[SemanticsProperties.ContentDescription]
    } else {
        emptyList()
    }
}
