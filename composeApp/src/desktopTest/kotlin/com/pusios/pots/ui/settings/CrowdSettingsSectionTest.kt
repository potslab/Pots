// Настройки → Общие → «Толпа»: the switch is the only thing a user sees while the mode is off,
// the knobs appear when it is switched on, and every control writes the value it promises.

package com.pusios.pots.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.pusios.pots.crowd.CrowdSettings
import com.pusios.pots.data.AgentProfile
import com.pusios.pots.data.AgentTuning
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.settings_agent_max_iterations
import pots.composeapp.generated.resources.settings_crowd
import pots.composeapp.generated.resources.settings_crowd_description
import pots.composeapp.generated.resources.settings_crowd_limits_title
import pots.composeapp.generated.resources.settings_crowd_max_concurrent
import pots.composeapp.generated.resources.settings_crowd_sub_prompt
import pots.composeapp.generated.resources.settings_crowd_sub_prompt_reset
import pots.composeapp.generated.resources.settings_crowd_timeout
import pots.composeapp.generated.resources.settings_crowd_timeout_value
import pots.composeapp.generated.resources.settings_crowd_use_profiles
import pots.composeapp.generated.resources.settings_crowd_use_profiles_description
import pots.composeapp.generated.resources.settings_crowd_use_profiles_empty
import pots.composeapp.generated.resources.settings_soul_save
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class CrowdSettingsSectionTest {

    private fun text(resource: StringResource, vararg args: Any): String = runBlocking { getString(resource, *args) }

    private val profiles = listOf(
        AgentProfile(id = "default", name = "Потсик"),
        AgentProfile(id = "coder", name = "Инженер"),
    )

    @Test
    fun `switched off the section shows only the switch and its description`() = runComposeUiTest {
        setContent {
            MaterialTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    CrowdSettingsSection(
                        settings = CrowdSettings(enabled = false),
                        profiles = profiles,
                        baseTuning = AgentTuning.Default,
                        onChange = {},
                        onResetSubPrompt = {},
                    )
                }
            }
        }
        onNodeWithText(text(Res.string.settings_crowd)).assertIsDisplayed()
        onNodeWithText(text(Res.string.settings_crowd_description)).assertIsDisplayed()
        // no knobs while the mode is off
        onAllNodesWithText(text(Res.string.settings_crowd_max_concurrent)).assertCountEquals(0)
        onAllNodesWithText(text(Res.string.settings_crowd_timeout)).assertCountEquals(0)
        onAllNodesWithText(text(Res.string.settings_crowd_sub_prompt)).assertCountEquals(0)
        onAllNodesWithText(text(Res.string.settings_crowd_limits_title)).assertCountEquals(0)
    }

    @Test
    fun `switched on the section shows the timeout, limits, sub-prompt and the profile list`() = runComposeUiTest {
        setContent {
            MaterialTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    CrowdSettingsSection(
                        settings = CrowdSettings(enabled = true),
                        profiles = profiles,
                        baseTuning = AgentTuning.Default,
                        onChange = {},
                        onResetSubPrompt = {},
                    )
                }
            }
        }
        onNodeWithText(text(Res.string.settings_crowd_max_concurrent)).assertExists()
        onNodeWithText(text(Res.string.settings_crowd_timeout)).assertExists()
        onNodeWithText(text(Res.string.settings_crowd_timeout_value, 600)).assertExists()
        onNodeWithText(text(Res.string.settings_crowd_sub_prompt)).assertExists()
        onNodeWithText(text(Res.string.settings_crowd_limits_title)).assertExists()
        onNodeWithText(text(Res.string.settings_agent_max_iterations)).assertExists()
        // the profile explanation names the profiles the main agent may pick from
        onNodeWithText(
            text(Res.string.settings_crowd_use_profiles_description, "Потсик, Инженер"),
        ).assertExists()
        onNodeWithText(text(Res.string.settings_crowd_use_profiles)).assertExists()
    }

    @Test
    fun `with no profiles configured the section explains it instead of offering a switch`() = runComposeUiTest {
        setContent {
            MaterialTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    CrowdSettingsSection(
                        settings = CrowdSettings(enabled = true, useProfiles = true),
                        profiles = emptyList(),
                        baseTuning = AgentTuning.Default,
                        onChange = {},
                        onResetSubPrompt = {},
                    )
                }
            }
        }
        onNodeWithText(text(Res.string.settings_crowd_use_profiles)).assertExists()
        onNodeWithText(
            text(
                Res.string.settings_crowd_use_profiles_description,
                text(Res.string.settings_crowd_use_profiles_empty),
            ),
        ).assertExists()
        // only the master switch row is clickable; the profile row is plain text with nothing to pick
        onNodeWithText(text(Res.string.settings_crowd)).assert(hasClickAction())
        onNodeWithText(text(Res.string.settings_crowd_use_profiles))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
    }

    @Test
    fun `the master switch reports the new value`() = runComposeUiTest {
        var changes = mutableListOf<CrowdSettings>()
        setContent {
            MaterialTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    CrowdSettingsSection(
                        settings = CrowdSettings(enabled = false),
                        profiles = profiles,
                        baseTuning = AgentTuning.Default,
                        onChange = { changes += it },
                        onResetSubPrompt = {},
                    )
                }
            }
        }
        onNodeWithText(text(Res.string.settings_crowd)).performClick()
        assertEquals(true, changes.last().enabled)
    }

    @Test
    fun `the plus of the concurrency stepper raises the maximum by one`() = runComposeUiTest {
        var changes = mutableListOf<CrowdSettings>()
        setContent {
            MaterialTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    CrowdSettingsSection(
                        settings = CrowdSettings(enabled = true, maxConcurrent = 2),
                        profiles = profiles,
                        baseTuning = AgentTuning.Default,
                        onChange = { changes += it },
                        onResetSubPrompt = {},
                    )
                }
            }
        }
        // the concurrency stepper is the first one in the section
        onAllNodesWithText("+")[0].performClick()
        assertEquals(3, changes.last().maxConcurrent)
        assertEquals(true, changes.last().enabled)
    }

    @Test
    fun `saving the sub-prompt sends the edited text and the reset button asks for the default`() = runComposeUiTest {
        var changes = mutableListOf<CrowdSettings>()
        var resets = 0
        setContent {
            MaterialTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    CrowdSettingsSection(
                        settings = CrowdSettings(enabled = true, subPrompt = "старый промпт"),
                        profiles = profiles,
                        baseTuning = AgentTuning.Default,
                        onChange = { changes += it },
                        onResetSubPrompt = { resets++ },
                    )
                }
            }
        }
        val field = onAllNodes(hasSetTextAction())[0]
        field.performTextClearance()
        field.performTextInput("новый промпт")
        // typing alone stores nothing: the save button is what writes the prompt
        assertTrue(changes.isEmpty())

        onNodeWithText(text(Res.string.settings_crowd_sub_prompt_reset))
            .assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, resets)
        assertTrue(changes.isEmpty())

        onNodeWithText(text(Res.string.settings_soul_save)).performScrollTo()
            .assertHeightIsAtLeast(48.dp).performClick()
        assertEquals("новый промпт", changes.last().subPrompt)
        assertEquals(true, changes.last().enabled)
    }
}
