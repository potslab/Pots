# Agent Profiles (Потсы)

**Last verified:** 2026-11-29

A Потс is one named agent setup: its character/system prompt, enabled tools, installed-skill selection, MCP server selection, the engine that answers its chat, and complete Потсик look/behavior. Profiles are selectable from **Settings → Agent** or the person icon in the chat toolbar.

## Profile-owned settings

| Setting | Profile behavior |
|---|---|
| Name | User-provided, editable; one profile is always retained |
| Ready/custom character | Preset id and the profile's own soul text |
| Built-in tool overrides | Enabled/disabled choices are independent per profile |
| Local-model tool selection | Built-in tool and MCP allowlist is independent per profile |
| MCP selection | Server configurations/credentials remain shared; enabled server ids are per profile |
| Skills | Installed globally, selected for each profile; an untouched selection means all installed skills |
| Backend | Engine, address, authorization type, login and the TLS-verification flag are per profile; the key is stored separately (see below) |
| Потсик | Visibility, costume, colors, shades, size, tempo, banter, dragging, placement mode and remembered position |

## Backend

A profile's **Backend** badge on its card opens a sheet with four engines: **Pots** (the native engine, default), **Hermes** (`api_server` over HTTP), **Pi** and **OpenCode**. In 3.22.0 only Pots has an adapter, so every other choice is kept but answered by Pots, and the sheet says so in a banner for as long as the choice is not served — there is no silent fallback. The set of served engines is one value (`SUPPORTED_AGENT_BACKENDS`); the adapter card adds its engine there and the banner disappears by itself. Pots shows no connection fields at all, so an untouched profile looks exactly as it did before 3.22.0.

For a non-native engine the sheet asks for an `http(s)://host:port` address, Bearer or Basic authorization (Basic also needs a login), and the key/password. A plaintext `http://` address outside loopback is accepted with a permanent warning, because that is the owner's deliberate risk on their own LAN.

The connection model also carries `verifyTls` (default true) for the adapter to honour. The sheet shows no switch for it while no adapter reads it: a toggle that changes nothing would be a lie. The adapter card adds the switch together with the confirmation the plan requires for turning verification off.

The key never lives in the profile. It is stored in the protected settings store under `backend_secret_<profileId>`, so it cannot reach `profile.json`, `profile.md`, a settings export or a log; the sheet never reads it back and shows only that one is stored. An empty field on save keeps the existing key. Cloning a profile copies the key; deleting the profile removes it.

**Diagnostics** is a collapsed block with a "Check the connection" button (`GET /v1/capabilities`), the last result and the attempts before it. It saves the draft first and then asks the stored address, so the answer always describes the profile as it is. A 401 reads as a wrong key, not as an unreachable host.

Existing profiles need no migration: the field's default is Pots, so a `profile.json` written before 3.22.0 decodes as the native engine and is written back with `backend` on the next save. Switching the backend keeps the profile id, its name and the local chat history — the history is stored per conversation, not per engine.

## Shared app settings

These remain common when changing profiles: providers, API credentials, models and model context windows; memory and memory instructions; context compression and agent-loop tuning (including reasoning effort); heartbeat and scheduled tasks; file/email/notification/integration access; Obsidian vault; animated background; Dynamic UI; sandbox and platform permissions. MCP server connection details and installed skills are shared resources, while each profile's selection is separate.

## Persistence and switching

The protected settings store contains the profile registry and active profile id. Each profile is mirrored under `agent_profiles/<profile-id>/profile.json` and `profile.md` in the app's files area (the Web target maps these paths to persistent localStorage keys). JSON contains the complete profile configuration; Markdown is a human-readable snapshot. The profile registry remains the recovery source if a mirrored file cannot be written.

Switching profiles stops an in-flight turn, starts a fresh chat session, applies the new soul and tool selection, reconnects the selected MCP servers, and restores that profile's Потсик appearance. The old Потсик waves and exits; the incoming one enters with the selected look. The toolbar shows small, independently animated profile characters and their names.

## Key files

| File | Purpose |
|---|---|
| `composeApp/src/commonMain/kotlin/com/pusios/pots/data/AgentProfile.kt` | Serializable profile model |
| `composeApp/src/commonMain/kotlin/com/pusios/pots/data/AgentBackend.kt` | Backend enum, connection model, address validation and the plaintext warning rule |
| `composeApp/src/commonMain/kotlin/com/pusios/pots/data/BackendProbe.kt` | `GET /v1/capabilities` check behind the Diagnostics button |
| `composeApp/src/commonMain/kotlin/com/pusios/pots/data/AppSettings.kt` | Registry, active profile, migrations, profile-scoped data and JSON/Markdown snapshots |
| `composeApp/src/commonMain/kotlin/com/pusios/pots/data/RemoteDataRepository.kt` | Applies profile activation, starts a fresh session and updates MCP connections |
| `composeApp/src/commonMain/kotlin/com/pusios/pots/ui/settings/AgentSettings.kt` | Create/select/rename profiles, choose skills and edit the profile character |
| `composeApp/src/commonMain/kotlin/com/pusios/pots/ui/settings/AgentBackendSheet.kt` | Backend sheet: engine choice, connection fields, sandbox suggestion, diagnostics |
| `composeApp/src/commonMain/kotlin/com/pusios/pots/ui/chat/composables/AgentProfilesToolbar.kt` | Animated chooser and Потсик handoff |
| `composeApp/src/commonMain/kotlin/com/pusios/pots/ui/potsik/PotsikLook.kt` | Serializable Потсик look and behavior bundle |
