// Backend sheet screenshots (3.22.0): the five states the section can be in — Pots with no extra
// fields, Hermes filled from the sandbox, a plaintext remote address, a backend the app cannot
// serve yet, and the diagnostics block open on a rejected key. The body composes without a
// ViewModel: a draft, a probe state and ignored callbacks.

@file:OptIn(ExperimentalResourceApi::class)

package com.pusios.pots.screenshots

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.pusios.pots.build.SandboxHermesState
import com.pusios.pots.data.AgentBackend
import com.pusios.pots.data.BackendAuth
import com.pusios.pots.data.BackendConnection
import com.pusios.pots.data.BackendProbeFailure
import com.pusios.pots.data.BackendProbeResult
import com.pusios.pots.ui.DarkColorScheme
import com.pusios.pots.ui.LightColorScheme
import com.pusios.pots.ui.Theme
import com.pusios.pots.ui.settings.AgentBackendDraft
import com.pusios.pots.ui.settings.AgentBackendProbeUiState
import com.pusios.pots.ui.settings.AgentBackendSheetContent
import kotlinx.collections.immutable.persistentListOf
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.setResourceReaderAndroidContext
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class AgentBackendSheetScreenshotTest {

    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig.PIXEL_9A.copy(softButtons = false),
        showSystemUi = true,
        maxPercentDifference = 0.1,
    )

    @Before
    fun setup() {
        setResourceReaderAndroidContext(paparazzi.context)
    }

    private fun snap(colorScheme: ColorScheme, content: @Composable () -> Unit) {
        val theme = if (colorScheme == DarkColorScheme) {
            "android:Theme.Material.NoActionBar"
        } else {
            "android:Theme.Material.Light.NoActionBar"
        }
        paparazzi.unsafeUpdateConfig(theme = theme)
        paparazzi.snapshot {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                Theme(colorScheme = colorScheme) {
                    content()
                }
            }
        }
    }

    private val sandbox = SandboxHermesState.Ready(BackendConnection(baseUrl = "http://127.0.0.1:8642"))

    private val potsDraft = AgentBackendDraft(profileId = "default")

    private val hermesDraft = AgentBackendDraft(
        profileId = "default",
        backend = AgentBackend.HERMES,
        baseUrl = "http://127.0.0.1:8642",
    )

    private val basicDraft = hermesDraft.copy(auth = BackendAuth.BASIC, username = "pots")

    private val remoteDraft = hermesDraft.copy(baseUrl = "http://192.168.1.10:8642")

    private val piDraft = hermesDraft.copy(backend = AgentBackend.PI)

    @Composable
    private fun Sheet(
        draft: AgentBackendDraft,
        hasStoredSecret: Boolean = false,
        sandbox: SandboxHermesState = SandboxHermesState.Unavailable,
        probe: AgentBackendProbeUiState = AgentBackendProbeUiState(),
        diagnosticsExpanded: Boolean = false,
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
            diagnosticsExpanded = diagnosticsExpanded,
        )
    }

    @Test
    fun agentBackendSheet_pots_dark() {
        snap(DarkColorScheme) { Sheet(potsDraft) }
    }

    @Test
    fun agentBackendSheet_hermesSandbox_dark() {
        snap(DarkColorScheme) {
            Sheet(draft = basicDraft, hasStoredSecret = true, sandbox = sandbox)
        }
    }

    @Test
    fun agentBackendSheet_plaintextRemote_dark() {
        snap(DarkColorScheme) { Sheet(remoteDraft) }
    }

    @Test
    fun agentBackendSheet_unsupportedBackend_dark() {
        snap(DarkColorScheme) { Sheet(piDraft) }
    }

    @Test
    fun agentBackendSheet_diagnostics_dark() {
        snap(DarkColorScheme) {
            Sheet(
                draft = hermesDraft,
                probe = AgentBackendProbeUiState(
                    result = BackendProbeResult.Rejected,
                    attempts = persistentListOf(
                        BackendProbeResult.Failed(BackendProbeFailure.UNREACHABLE),
                        BackendProbeResult.Rejected,
                    ),
                ),
                diagnosticsExpanded = true,
            )
        }
    }

    @Test
    fun agentBackendSheet_pots_light() {
        snap(LightColorScheme) { Sheet(potsDraft) }
    }
}
