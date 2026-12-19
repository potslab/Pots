package com.pusios.pots.data.miniapp

import com.pusios.pots.data.AppSettings
import com.pusios.pots.data.TaskStore
import com.pusios.pots.data.miniAppTaskPrefix
import com.pusios.pots.ui.miniapp.agentNeeds
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MiniAppRepositoryTest {

    private fun repository(): MiniAppRepository {
        val settings = AppSettings(MapSettings())
        return MiniAppRepository(settings, SettingsMiniAppPersistence(settings))
    }

    private fun draft(
        id: String = "app-1",
        name: String = "Tracker",
        source: String? = null,
        screens: List<MiniAppScreen> = listOf(MiniAppScreen("s1", "Home", "{}")),
    ) = MiniAppDraft(
        id = id,
        name = name,
        description = "A tiny tracker",
        screens = screens,
        sourceConversationId = source,
    )

    @Test
    fun saveCreatesFirstVersionAndUpdatesTree() {
        val repository = repository()
        repository.saveDraft(draft())
        repository.saveDraft(draft(name = "Tracker 2"))

        val app = assertNotNull(repository.get("app-1"))
        assertEquals("Tracker 2", app.name)
        val versions = repository.versions("app-1")
        assertEquals(listOf(2, 1), versions.map { it.version })
        assertEquals(null, versions.last().parentVersion)
        assertEquals(1, versions.first().parentVersion)
        assertEquals(2, repository.versionCount("app-1"))
    }

    @Test
    fun recordsFromDraftConversationMoveToTheSavedApp() {
        val repository = repository()
        repository.putRecord(
            "conversation-1",
            "tasks",
            "r1",
            buildJsonObject { put("title", JsonPrimitive("Buy milk")) },
        )

        repository.saveDraft(draft(id = "app-1", source = "conversation-1"))

        val records = repository.records("app-1", "tasks")
        assertEquals(1, records.size)
        assertEquals("Buy milk", records.first().value["title"]?.toString()?.trim('"'))
    }

    @Test
    fun resavingDoesNotOverwriteNewerAppRecordsWithOldConversationData() {
        val settings = AppSettings(MapSettings())
        val persistence = SettingsMiniAppPersistence(settings)
        val repository = MiniAppRepository(settings, persistence)
        persistence.upsertRecord(MiniAppRecord("conversation", "tasks", "one", buildJsonObject { put("title", JsonPrimitive("old")) }, updatedAt = 10))
        repository.saveDraft(draft(id = "app-1", source = "conversation"))
        persistence.upsertRecord(MiniAppRecord("app-1", "tasks", "one", buildJsonObject { put("title", JsonPrimitive("new")) }, updatedAt = 20))
        repository.saveDraft(draft(id = "app-1", source = "conversation"))
        assertEquals(JsonPrimitive("new"), repository.records("app-1", "tasks").single().value["title"])
    }

    @Test
    fun resavingDoesNotResurrectDeletedConversationRecords() {
        val repository = repository()
        repository.putRecord("conversation", "tasks", "one", buildJsonObject { put("title", JsonPrimitive("old")) })
        repository.saveDraft(draft(id = "app-1", source = "conversation"))
        repository.deleteRecord("app-1", "tasks", "one")
        repository.saveDraft(draft(id = "app-1", source = "conversation"))
        assertTrue(repository.records("app-1", "tasks").isEmpty())
    }

    @Test
    fun collectionsDeclaredOnADraftSurviveSave() {
        val repository = repository()
        repository.setDraftCollections(
            "conversation-1",
            listOf(MiniAppCollection("tasks", listOf(MiniAppField("title")))),
        )
        repository.saveDraft(draft(id = "app-1", source = "conversation-1"))

        assertEquals(listOf("tasks"), repository.get("app-1")!!.collections.map { it.name })
    }

    @Test
    fun conversationDeclarationsMergeIntoExistingEditorDraft() {
        val repository = repository()
        repository.setDraftCollections("editor", listOf(MiniAppCollection("old")))
        repository.setDraftCollections("conversation", listOf(MiniAppCollection("new")))
        repository.saveDraft(draft(id = "editor", source = "conversation"))
        assertEquals(setOf("old", "new"), repository.get("editor")!!.collections.map { it.name }.toSet())
    }

    @Test
    fun editingForkKeepsCollectionsAndDataIndependent() {
        val repository = repository()
        repository.setDraftCollections("original", listOf(MiniAppCollection("tasks", listOf(MiniAppField("title")))))
        repository.saveDraft(draft(id = "original"))
        repository.putRecord("original", "tasks", "one", buildJsonObject { put("title", JsonPrimitive("Original")) })

        assertTrue(repository.forkToDraft("original", "copy"))
        repository.putRecord("copy", "tasks", "one", buildJsonObject { put("title", JsonPrimitive("Edited")) })
        repository.saveDraft(draft(id = "copy"))

        assertEquals(listOf("tasks"), repository.get("copy")!!.collections.map { it.name })
        assertEquals(JsonPrimitive("Original"), repository.records("original", "tasks").single().value["title"])
        assertEquals(JsonPrimitive("Edited"), repository.records("copy", "tasks").single().value["title"])
        assertEquals(1, repository.versionCount("original"))
    }

    @Test
    fun exportImportRoundTripsScreensAndData() {
        val repository = repository()
        repository.saveDraft(draft())
        repository.putRecord("app-1", "tasks", "r1", buildJsonObject { put("title", JsonPrimitive("One")) })
        val exported = assertNotNull(repository.export("app-1"))

        val other = repository()
        val imported = other.import(exported).getOrThrow()
        assertEquals("app-1", imported.id)
        assertEquals("Tracker", imported.name)
        assertEquals(1, other.records("app-1", "tasks").size)
        assertEquals(1, other.versionCount("app-1"))
    }

    @Test
    fun importingTheSameIdAgainGetsANewId() {
        val repository = repository()
        repository.saveDraft(draft())
        val exported = assertNotNull(repository.export("app-1"))

        val imported = repository.import(exported).getOrThrow()
        assertNotEquals("app-1", imported.id)
        assertEquals(2, repository.apps.value.size)
    }

    @Test
    fun toolbarSelectionPersistsAndPinnedAppsFollowIt() {
        val settings = AppSettings(MapSettings())
        val repository = MiniAppRepository(settings, SettingsMiniAppPersistence(settings))
        repository.saveDraft(draft(id = "a", name = "A"))
        repository.saveDraft(draft(id = "b", name = "B"))

        repository.setToolbarIds(listOf("b"))
        assertEquals(listOf("b"), repository.pinnedApps().map { it.id })

        val reopened = MiniAppRepository(settings, SettingsMiniAppPersistence(settings))
        assertEquals(listOf("b"), reopened.toolbarIds.value)
    }

    @Test
    fun pinToToolbarAddsTheAppToAnExplicitSelection() {
        val repository = repository()
        repository.saveDraft(draft(id = "a", name = "A"))
        repository.saveDraft(draft(id = "b", name = "B"))
        repository.setToolbarIds(listOf("a"))

        repository.pinToToolbar("b")

        assertEquals(listOf("a", "b"), repository.pinnedApps().map { it.id })
    }

    @Test
    fun pinToToolbarIsANoOpWithoutAnExplicitSelection() {
        val repository = repository()
        repository.saveDraft(draft(id = "a", name = "A"))

        // null selection means "show every visible app", so pinning must not
        // convert it into a one-app selection.
        repository.pinToToolbar("a")

        assertNull(repository.toolbarIds.value)
        assertEquals(listOf("a"), repository.pinnedApps().map { it.id })
    }

    @Test
    fun pinningAnAlreadyPinnedAppDoesNotDuplicateIt() {
        val repository = repository()
        repository.saveDraft(draft(id = "a", name = "A"))
        repository.setToolbarIds(listOf("a"))

        repository.pinToToolbar("a")

        assertEquals(listOf("a"), repository.toolbarIds.value)
    }

    @Test
    fun menuLaunchesTheLatestSavedVersion() {
        val repository = repository()
        repository.saveDraft(draft(name = "Tracker v1"))
        repository.saveDraft(draft(name = "Tracker v2"))

        assertEquals("Tracker v2", repository.launchTarget("app-1")?.name)

        // Restoring an older version writes a new one on top; the menu then
        // launches that new version, and the whole history stays readable.
        repository.restoreVersion("app-1", 1)

        assertEquals("Tracker v1", repository.launchTarget("app-1")?.name)
        assertEquals(listOf(3, 2, 1), repository.versions("app-1").map { it.version })
        assertEquals("Restored v1", repository.versions("app-1").first().message)
        assertEquals(2, repository.versions("app-1").first().parentVersion)
    }

    @Test
    fun restoreKeepsTheCurrentVisibilityAndCreationTime() {
        val repository = repository()
        repository.saveDraft(draft(name = "Tracker"))
        val created = repository.get("app-1")!!.createdAt
        repository.setVisible("app-1", false)

        repository.restoreVersion("app-1", 1)

        val restored = assertNotNull(repository.get("app-1"))
        assertFalse(restored.visible)
        assertEquals(created, restored.createdAt)
    }

    @Test
    fun launchTargetSeesDataDeclaredAfterTheLastSave() {
        val repository = repository()
        repository.saveDraft(draft(name = "Tracker"))

        // Chat and editor declarations for an already saved app land in the app
        // row and do not append a version, yet a launch must show them: the
        // runner builds its "needs the agent" state from the launch target.
        repository.setDraftCapabilities("app-1", listOf("llm"))
        repository.addAutomation("app-1", MiniAppAutomation(id = "a1", title = "Daily check", prompt = "Check"))
        repository.declareCollection("app-1", MiniAppCollection(name = "tasks"))

        val launch = assertNotNull(repository.launchTarget("app-1"))
        assertEquals(listOf("llm"), launch.capabilities)
        assertEquals(listOf("Daily check"), launch.automations.map { it.title })
        assertEquals(listOf("tasks"), launch.collections.map { it.name })
        assertEquals(
            listOf("capability: llm", "automation: Daily check"),
            agentNeeds(launch).map { it.reason },
        )
        // Declarations rewrite app-level metadata only, so the version tree is
        // untouched and the screens still come from the saved snapshot.
        assertEquals(1, repository.versionCount("app-1"))
        assertEquals(listOf("Home"), launch.screens.map { it.title })
    }

    @Test
    fun droppingADeclaredCapabilityDropsTheAgentBanner() {
        val repository = repository()
        repository.saveDraft(draft(name = "Tracker"))
        repository.setDraftCapabilities("app-1", listOf("llm"))

        repository.setDraftCapabilities("app-1", emptyList())

        val launch = assertNotNull(repository.launchTarget("app-1"))
        assertTrue(launch.capabilities.isEmpty())
        assertTrue(agentNeeds(launch).isEmpty())
    }

    @Test
    fun recordsSurviveARestartOfTheRepository() {
        val settings = AppSettings(MapSettings())
        val repository = MiniAppRepository(settings, SettingsMiniAppPersistence(settings))
        repository.saveDraft(draft())
        repository.putRecord("app-1", "tasks", "r1", buildJsonObject { put("title", JsonPrimitive("Buy milk")) })

        // A launch after a restart reads the store, not the old in-memory state.
        val restarted = MiniAppRepository(settings, SettingsMiniAppPersistence(settings))
        assertEquals("Buy milk", restarted.records("app-1", "tasks").single().value["title"]?.toString()?.trim('"'))
        assertEquals("Tracker", restarted.launchTarget("app-1")?.name)
    }

    @Test
    fun deleteRemovesAppHistoryAndData() = runTest {
        val repository = repository()
        repository.saveDraft(draft())
        repository.putRecord("app-1", "tasks", null, JsonObject(emptyMap()))
        repository.delete("app-1")

        assertNull(repository.get("app-1"))
        assertTrue(repository.versions("app-1").isEmpty())
        assertTrue(repository.records("app-1", "tasks").isEmpty())
    }

    @Test
    fun deleteRemovesTheAppsScheduledTasks() = runTest {
        val settings = AppSettings(MapSettings())
        val taskStore = TaskStore(settings)
        val repository = MiniAppRepository(settings, SettingsMiniAppPersistence(settings), taskStore)
        repository.saveDraft(draft())

        // The sync that runs when a mini-app with automations is saved.
        taskStore.addTask(
            description = "${miniAppTaskPrefix("app-1")} Check the things",
            prompt = "Check",
            scheduledAtEpochMs = 0L,
            cron = "0 9 * * *",
        )
        // An unrelated task that must survive the deletion.
        val other = taskStore.addTask(
            description = "Water the flowers",
            prompt = "Water",
            scheduledAtEpochMs = 1700000000000,
        )

        repository.delete("app-1")

        assertEquals(listOf(other.id), taskStore.getAllTasks().map { it.id })
    }
}
