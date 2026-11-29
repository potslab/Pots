package com.pusios.pots.data

import androidx.compose.runtime.Immutable
import com.pusios.pots.ui.potsik.PotsikLook
import kotlinx.serialization.Serializable

/** Profile-owned agent identity and choices. Credentials, provider/model choices and user data stay global. */
@Serializable
@Immutable
data class AgentProfile(
    val id: String,
    val name: String,
    val personaId: String = AgentPersonaPresets.ASSISTANT,
    val soulText: String = "",
    val toolOverrides: Map<String, Boolean> = emptyMap(),
    val localToolSelection: LocalToolSelection = LocalToolSelection(),
    /** Null preserves the legacy enabled state until the user configures MCPs for this profile. */
    val enabledMcpServerIds: List<String>? = null,
    val enabledSkillIds: List<String> = emptyList(),
    val skillSelectionConfigured: Boolean = false,
    val potsikLook: PotsikLook = PotsikLook.Default,
    /** Default = today's behaviour: a `profile.json` without this key reads as the native engine. */
    val backend: AgentBackend = AgentBackend.POTS,
    /** null for POTS and for a Hermes the app itself started in the sandbox; see BackendConnection. */
    val connection: BackendConnection? = null,
    /** Hermes session this profile continues (`POST /api/sessions`); an id, never a secret. */
    val hermesSessionId: String? = null,
)
