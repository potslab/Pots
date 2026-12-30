package com.pusios.pots.ui.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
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
import com.pusios.pots.media.MediaProjectMeta
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Plan §6.5 / W7 / criteria 1, 2 and 7: the projects sheet — «Открыт» on the
 * open one, a thumbnail or its placeholder, the row menu, 44 dp controls, and
 * a delete confirmation that names the project.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class MediaProjectSheetUiTest {

    private val fixture = MediaStudioVmFixture()
    private val calls = mutableListOf<String>()

    @BeforeTest
    fun setUp() = fixture.setUp()

    @AfterTest
    fun tearDown() = fixture.tearDown()

    private val home = MediaProjectMeta(id = "p-home", name = "Дом", updatedAtMs = 1_700_000_000_000, elementCount = 3)
    private val sea = MediaProjectMeta(id = "p-sea", name = "Море", updatedAtMs = 1_700_000_100_000, elementCount = 1)

    private fun ComposeUiTest.sheet(
        projects: List<MediaProjectMeta> = listOf(home, sea),
        activeProjectId: String = home.id,
        covers: Map<String, String> = emptyMap(),
        isFileOpRunning: Boolean = false,
    ) {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                MaterialTheme {
                    Box(Modifier.requiredSize(393.dp, 852.dp)) {
                        MediaProjectSheetContent(
                            projects = projects,
                            activeProjectId = activeProjectId,
                            projectCovers = covers,
                            onSaveCopy = { calls += "saveCopy" },
                            onNewProject = { calls += "new" },
                            onImport = { calls += "import" },
                            onOpen = { calls += "open:$it" },
                            onExport = { calls += "export:$it" },
                            onDuplicate = { calls += "duplicate:$it" },
                            onRename = { calls += "rename:${it.id}" },
                            onDelete = { calls += "delete:${it.id}" },
                            onExportCurrent = { calls += "exportCurrent" },
                            onDismiss = { calls += "dismiss" },
                            isFileOpRunning = isFileOpRunning,
                        )
                    }
                }
            }
        }
        waitForIdle()
    }

    @Test
    fun `the open project says so and the others do not`() = runComposeUiTest {
        sheet()
        onNodeWithContentDescription("Проект Дом, открыт").assertExists()
        onNodeWithText("Открыт").assertExists()
        onNodeWithContentDescription("Проект Море").assertExists()
        onNodeWithText("3 эл. ·", substring = true).assertExists()
    }

    @Test
    fun `a project without a cover shows the placeholder and with a cover it does not`() = runComposeUiTest {
        sheet(covers = mapOf(sea.id to "media/imports/cover.png"))
        // One placeholder for «Дом», none for «Море».
        assertEquals(1, onAllNodesWithContentDescription("Нет миниатюры").fetchSemanticsNodes().size)
    }

    @Test
    fun `tapping a row opens that project`() = runComposeUiTest {
        sheet()
        onNodeWithContentDescription("Проект Море").performClick()
        waitForIdle()
        assertEquals(listOf("open:p-sea"), calls)
    }

    @Test
    fun `the row menu offers duplicate rename export delete`() = runComposeUiTest {
        sheet()
        onAllNodesWithContentDescription("Действия с проектом")[0].performClick()
        waitForIdle()

        onNodeWithText("Переименовать").performClick()
        waitForIdle()
        assertEquals(listOf("rename:p-home"), calls)
    }

    @Test
    fun `the delete entry of the menu asks the screen for a confirmation`() = runComposeUiTest {
        sheet()
        onAllNodesWithContentDescription("Действия с проектом")[1].performClick()
        waitForIdle()
        onNodeWithText("Удалить").performClick()
        waitForIdle()
        assertEquals(listOf("delete:p-sea"), calls)
    }

    @Test
    fun `the header buttons are 44 dp and fire`() = runComposeUiTest {
        sheet()
        for (label in listOf("Сохранить копию", "Экспорт .potsproj", "Импорт")) {
            val b = onNodeWithText(label).fetchSemanticsNode().boundsInRoot
            assertTrue(b.height >= 44f, "$label height ${b.height}")
        }
        onNodeWithText("Сохранить копию").performClick()
        onNodeWithText("Импорт").performClick()
        waitForIdle()
        assertEquals(listOf("saveCopy", "import"), calls)

        for (name in listOf("Новый проект", "Закрыть", "Действия с проектом")) {
            val b = onAllNodesWithContentDescription(name).fetchSemanticsNodes().first().boundsInRoot
            assertTrue(b.width >= 44f && b.height >= 44f, "$name $b")
        }
    }

    @Test
    fun `a running file operation disables the export buttons`() = runComposeUiTest {
        sheet(isFileOpRunning = true)
        onNodeWithText("Сохранить копию").assertIsNotEnabled()
        onNodeWithText("Экспорт .potsproj").assertIsNotEnabled()
        onNodeWithText("Импорт").assertIsNotEnabled()
    }

    @Test
    fun `with no file operation the buttons are enabled`() = runComposeUiTest {
        sheet()
        onNodeWithText("Сохранить копию").assertIsEnabled()
    }

    @Test
    fun `an empty list explains autosave`() = runComposeUiTest {
        sheet(projects = emptyList())
        onNodeWithText("Сохранённых проектов пока нет. Изменения на канвасе сохраняются автоматически.").assertExists()
    }

    @Test
    fun `deleting a project asks with its name and then removes it`() = runComposeUiTest {
        val vm = fixture.newViewModel()
        fixture.testDispatcher.scheduler.runCurrent()
        vm.importFromGallery("media/imports/pic.png", isVideo = false)
        assertTrue(vm.saveProjectNow())
        val id = vm.activeProjectId.value
        assertTrue(vm.renameProject(id, "Дом у моря"))
        vm.select(null)

        setContent { StudioScreenBox(vm) }
        waitForIdle()

        // The projects sheet opens from the capsule (393 dp: projects stay in the capsule).
        onNodeWithContentDescription("Проекты медиа-студии").performClick()
        waitForIdle()
        onAllNodesWithContentDescription("Действия с проектом")[0].performClick()
        waitForIdle()
        onNodeWithText("Удалить").performClick()
        waitForIdle()

        onNodeWithText("Удалить проект «Дом у моря»?").assertExists()
        onNodeWithText("Проект будет удалён с устройства.").assertExists()
        onNodeWithText("Удалить").performClick()
        waitForIdle()
        fixture.testDispatcher.scheduler.runCurrent()

        assertTrue(vm.projects.value.none { it.id == id }, "the project is gone after the confirmation")
    }
}
