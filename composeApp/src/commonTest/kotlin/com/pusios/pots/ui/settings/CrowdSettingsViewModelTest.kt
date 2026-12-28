package com.pusios.pots.ui.settings

import app.cash.turbine.test
import com.pusios.pots.DaemonController
import com.pusios.pots.crowd.CrowdSettings
import com.pusios.pots.data.TaskScheduler
import com.pusios.pots.testutil.FakeDataRepository
import com.pusios.pots.tools.AppPermission
import com.pusios.pots.tools.PermissionController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Настройки → Общие → «Толпа»: the section's state is the stored settings, off by default,
 * clamped on save, and the sub-prompt reset touches nothing else.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CrowdSettingsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var fakeRepository: FakeDataRepository
    private lateinit var noOpScheduler: TaskScheduler
    private val fakeDaemonController = object : DaemonController {
        override fun start() {}
        override fun stop() {}
    }
    private val fakeNotificationPermissionController = PermissionController(AppPermission.POST_NOTIFICATIONS)

    @BeforeTest
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        fakeRepository = FakeDataRepository()
        noOpScheduler = TaskScheduler(fakeRepository, enabled = false)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel() = SettingsViewModel(
        fakeRepository,
        fakeDaemonController,
        fakeNotificationPermissionController,
        noOpScheduler,
        testDispatcher,
    )

    @Test
    fun `the crowd block starts switched off with the spec defaults`() = runTest {
        val viewModel = createViewModel()
        viewModel.state.test {
            val crowd = awaitItem().crowdSettings
            assertFalse(crowd.enabled)
            assertEquals(2, crowd.maxConcurrent)
            assertTrue(crowd.useProfiles)
            assertEquals(600, crowd.timeoutSeconds)
            assertEquals(CrowdSettings.DEFAULT_SUB_PROMPT, crowd.subPrompt)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `turning the crowd on persists and shows up in the state`() = runTest {
        val viewModel = createViewModel()
        viewModel.state.test {
            awaitItem()
            viewModel.actions.onChangeCrowdSettings(CrowdSettings(enabled = true, maxConcurrent = 4))
            val saved = awaitItem().crowdSettings
            assertTrue(saved.enabled)
            assertEquals(4, saved.maxConcurrent)
            assertTrue(fakeRepository.getCrowdSettings().enabled)
            assertEquals(4, fakeRepository.getCrowdSettings().maxConcurrent)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `out of range values are clamped before they are stored`() = runTest {
        val viewModel = createViewModel()
        viewModel.state.test {
            awaitItem()
            viewModel.actions.onChangeCrowdSettings(
                CrowdSettings(enabled = true, maxConcurrent = 99, timeoutSeconds = 5),
            )
            val saved = awaitItem().crowdSettings
            assertEquals(CrowdSettings.MAX_MAX_CONCURRENT, saved.maxConcurrent)
            assertEquals(CrowdSettings.MIN_TIMEOUT_SECONDS, saved.timeoutSeconds)
            val stored = fakeRepository.getCrowdSettings()
            assertEquals(CrowdSettings.MAX_MAX_CONCURRENT, stored.maxConcurrent)
            assertEquals(CrowdSettings.MIN_TIMEOUT_SECONDS, stored.timeoutSeconds)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `resetting the sub-prompt restores the built-in one and keeps the other knobs`() = runTest {
        val viewModel = createViewModel()
        viewModel.state.test {
            awaitItem()
            viewModel.actions.onChangeCrowdSettings(
                CrowdSettings(enabled = true, maxConcurrent = 3, timeoutSeconds = 900, subPrompt = "СВОЙ-ПРОМПТ"),
            )
            val custom = awaitItem().crowdSettings
            assertEquals("СВОЙ-ПРОМПТ", custom.subPrompt)

            viewModel.actions.onResetCrowdSubPrompt()
            val reset = awaitItem().crowdSettings
            assertEquals(CrowdSettings.DEFAULT_SUB_PROMPT, reset.subPrompt)
            assertNotEquals("СВОЙ-ПРОМПТ", reset.subPrompt)
            assertTrue(reset.enabled)
            assertEquals(3, reset.maxConcurrent)
            assertEquals(900, reset.timeoutSeconds)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the profile list and the main agent tuning are available to the section`() = runTest {
        val viewModel = createViewModel()
        viewModel.state.test {
            val state = awaitItem()
            assertEquals(listOf("Потсик"), state.agentProfiles.map { it.name })
            assertEquals(fakeRepository.getAgentTuning().maxToolIterations, state.agentTuning.maxToolIterations)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
