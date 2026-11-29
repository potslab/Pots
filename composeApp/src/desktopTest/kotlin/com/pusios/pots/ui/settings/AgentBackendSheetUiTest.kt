// The three things the backend sheet must show rather than hide (3.22.0 review): a stored key is
// announced under the field (an M3 placeholder is invisible while the field is empty and
// unfocused), an engine this build cannot serve says so, and the diagnostics log does not repeat
// the current result. Behaviour, not pixels: the goldens cover the layout.

package com.pusios.pots.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import com.pusios.pots.build.SandboxHermesState
import com.pusios.pots.data.AgentBackend
import com.pusios.pots.data.BackendProbeFailure
import com.pusios.pots.data.BackendProbeResult
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.settings_agent_backend_check_rejected
import pots.composeapp.generated.resources.settings_agent_backend_check_unreachable
import pots.composeapp.generated.resources.settings_agent_backend_sandbox_install
import pots.composeapp.generated.resources.settings_agent_backend_sandbox_not_installed
import pots.composeapp.generated.resources.settings_agent_backend_secret_hint
import pots.composeapp.generated.resources.settings_agent_backend_secret_keep
import pots.composeapp.generated.resources.settings_agent_backend_unsupported
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class AgentBackendSheetUiTest {

    private fun text(resource: StringResource): String = runBlocking { getString(resource) }

    private val hermesDraft = AgentBackendDraft(
        profileId = "p",
        backend = AgentBackend.HERMES,
        baseUrl = "http://127.0.0.1:8642",
    )

    @Composable
    private fun sheet(
        draft: AgentBackendDraft,
        hasStoredSecret: Boolean,
        probe: AgentBackendProbeUiState,
        sandbox: SandboxHermesState = SandboxHermesState.Unavailable,
    ) {
        AgentBackendSheetContent(
            draft = draft,
            hasStoredSecret = hasStoredSecret,
            sandbox = sandbox,
            probe = probe,
            onDraftChange = {},
            onCheck = {},
            onSave = {},
            onDismiss = {},
            diagnosticsExpanded = true,
        )
    }

    @Test
    fun `a stored key is announced under the field`() = runComposeUiTest {
        val keep = text(Res.string.settings_agent_backend_secret_keep)
        val hint = text(Res.string.settings_agent_backend_secret_hint)

        setContent { MaterialTheme { sheet(hermesDraft, hasStoredSecret = true, probe = AgentBackendProbeUiState()) } }

        onNodeWithText(keep).assertIsDisplayed()
        onAllNodesWithText(hint).assertCountEquals(0)
    }

    @Test
    fun `without a stored key the length hint is visible`() = runComposeUiTest {
        val keep = text(Res.string.settings_agent_backend_secret_keep)
        val hint = text(Res.string.settings_agent_backend_secret_hint)

        setContent { MaterialTheme { sheet(hermesDraft, hasStoredSecret = false, probe = AgentBackendProbeUiState()) } }

        onNodeWithText(hint).assertIsDisplayed()
        onAllNodesWithText(keep).assertCountEquals(0)
    }

    @Test
    fun `an engine this build cannot serve says so`() = runComposeUiTest {
        val unsupported = text(Res.string.settings_agent_backend_unsupported)

        setContent {
            MaterialTheme {
                sheet(hermesDraft.copy(backend = AgentBackend.PI), hasStoredSecret = false, probe = AgentBackendProbeUiState())
            }
        }

        onNodeWithText(unsupported).assertExists()
    }

    @Test
    fun `the native engine shows no warning`() = runComposeUiTest {
        val unsupported = text(Res.string.settings_agent_backend_unsupported)

        setContent {
            MaterialTheme {
                sheet(AgentBackendDraft(profileId = "p"), hasStoredSecret = false, probe = AgentBackendProbeUiState())
            }
        }

        onAllNodesWithText(unsupported).assertCountEquals(0)
    }

    @Test
    fun `the sandbox card says Hermes is not installed instead of a connection error`() = runComposeUiTest {
        val notInstalled = text(Res.string.settings_agent_backend_sandbox_not_installed)
        val install = text(Res.string.settings_agent_backend_sandbox_install)

        setContent {
            MaterialTheme {
                sheet(
                    draft = hermesDraft,
                    hasStoredSecret = false,
                    probe = AgentBackendProbeUiState(),
                    sandbox = SandboxHermesState.NotInstalled,
                )
            }
        }

        onNodeWithText(notInstalled).assertExists()
        onNodeWithText(install).assertExists()
    }

    @Test
    fun `the diagnostics log does not repeat the current result`() = runComposeUiTest {
        val rejected = text(Res.string.settings_agent_backend_check_rejected)
        val unreachable = text(Res.string.settings_agent_backend_check_unreachable)

        setContent {
            MaterialTheme {
                sheet(
                    draft = hermesDraft,
                    hasStoredSecret = false,
                    probe = AgentBackendProbeUiState(
                        result = BackendProbeResult.Rejected,
                        attempts = persistentListOf(
                            BackendProbeResult.Failed(BackendProbeFailure.UNREACHABLE),
                            BackendProbeResult.Rejected,
                        ),
                    ),
                )
            }
        }

        // Unmerged: the block's clickable Surface merges every child into one node, so a merged
        // query collapses the current result and its copy in the log into a single match and
        // stays green while the result is printed twice.
        onAllNodesWithText(rejected, useUnmergedTree = true).assertCountEquals(1)
        onAllNodesWithText(unreachable, useUnmergedTree = true).assertCountEquals(1)
    }
}
