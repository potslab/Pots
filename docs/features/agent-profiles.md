# Agent Profiles (Потсы)

**Last verified:** 2026-11-30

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

A profile's **Backend** badge on its card opens a sheet with four engines: **Pots** (the native engine, default), **Hermes** (`api_server` over HTTP), **Pi** and **OpenCode**. In 3.22.0 Pots and Hermes have adapters; Pi and OpenCode are kept but answered by Pots, and the sheet says so in a banner for as long as the choice is not served — there is no silent fallback. The set of served engines is one value (`SUPPORTED_AGENT_BACKENDS`); a card that adds an adapter adds its engine there and the banner disappears by itself. Pots shows no connection fields at all, so an untouched profile looks exactly as it did before 3.22.0.

For a non-native engine the sheet asks for an `http(s)://host:port` address, Bearer or Basic authorization (Basic also needs a login), and the key/password. A plaintext `http://` address outside loopback is accepted with a permanent warning, because that is the owner's deliberate risk on their own LAN.

The connection model also carries `verifyTls` (default true). No adapter applies it: the sheet shows no switch, the client always verifies certificates, and a profile imported with `false` is verified anyway. The switch arrives together with the confirmation the plan requires for turning verification off.

The key never lives in the profile. It is stored in the protected settings store under `backend_secret_<profileId>`, so it cannot reach `profile.json`, `profile.md`, a settings export or a log; the sheet never reads it back and shows only that one is stored. An empty field on save keeps the existing key. Cloning a profile copies the key; deleting the profile removes it.

A profile can also be pointed at the Hermes Pots itself runs in the sandbox, and that one needs nothing typed. Choosing Hermes with an empty address fills `http://127.0.0.1:<api_server port>` and Bearer from the sandbox's own state; an address already in the field is never rewritten, so an external Hermes on the LAN or the internet keeps what was typed and gets no autofill at all. Saving a profile whose address is the sandbox's copies the generated key into `backend_secret_<profileId>` without the field ever holding it. The card under the fields is the sandbox's state, not a connection error: a sandbox that is not up offers to start it, an installed-but-stopped Hermes offers the same, and a sandbox without Hermes offers the ordinary agent install. See *sandbox.md* for how the port and the key get there.

**Diagnostics** is a collapsed block with a "Check the connection" button (`GET /v1/capabilities`), the last result and the attempts before it. It saves the draft first and then asks the stored address, so the answer always describes the profile as it is. A 401 reads as a wrong key, not as an unreachable host.

Existing profiles need no migration: the field's default is Pots, so a `profile.json` written before 3.22.0 decodes as the native engine and is written back with `backend` on the next save. Switching the backend keeps the profile id, its name and the local chat history — the history is stored per conversation, not per engine.

## Hermes chat

A profile whose backend is Hermes sends its turn to `POST /api/sessions/{id}/chat/stream` and reads the Server-Sent Events it answers with. The chat does not learn which engine replied: the runner writes the same rows the native engine writes — the assistant bubble grows with each text chunk, the model's reasoning lands in the thinking block instead of the answer, and tool events become a `TOOL_EXECUTING` row that settles into `TOOL` when the tool finishes. `assistant.commentary` — the prose the model writes beside its tool calls — is answer text, so it joins the bubble like a delta and is skipped when Hermes already streamed it. Unknown event types are ignored, so a newer Hermes does not break the chat.

The session id is remembered per profile (`hermesSessionId`); a profile with none opens one on its first turn (`POST /api/sessions`) and stores the id. The conversation therefore continues in Hermes across app restarts, while the local chat history stays ours and survives a backend switch in either direction. The id is dropped whenever the address changes, and going back to Pots clears the connection — so a return to Hermes opens a fresh server session and the local history is what carries the conversation across.

A tool that needs the owner's word arrives as a dialog carrying the engine's own command, description and answer choices; the answer is posted to `/v1/runs/{runId}/approval`. Dismissing the dialog sends the engine's `deny` choice, because the run is blocked until it is answered.

Failures are a closed set of codes, each with its own line: wrong key (401/403), session held by another surface (409), too many concurrent runs (429), no answer within the read window, a stream that ended without a terminal event, an unreachable host, a server error, an attachment Hermes cannot take, and a profile with no address. No server or transport text ever reaches the screen — it can quote the request, and the request carries the key. A turn that dies leaves no half-made state: the pending approval is dropped, this turn's tool rows are removed and an empty bubble is deleted, so a broken stream never leaves a spinner or a blank message behind. A turn that finished keeps its settled `TOOL` rows, as the native path does.

Hermes writes a keepalive comment every 10 s; 30 s of silence is treated as a dead connection. Cancelling closes the stream and posts `/v1/runs/{runId}/stop`. Nothing behind the adapter retries: a retried turn would post the same message into the Hermes session twice, and Hermes keeps the history. For the same reason the interactive-mode auto-retry runs only on the native engine, and regenerating a Hermes turn resends the text of the last user message instead of an empty one.

The adapter reads the stream through Ktor's SSE plugin rather than a hand-rolled channel, because a plain request in this Ktor version returns only after the response body has ended. The plugin is installed with reconnection pinned to zero for the same reason — a reconnect would replay the turn.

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
| `composeApp/src/commonMain/kotlin/com/pusios/pots/data/AgentChatBackend.kt` | Chat-turn contract: events, finish statuses, the closed error set |
| `composeApp/src/commonMain/kotlin/com/pusios/pots/data/HermesApiServerBackend.kt` | Hermes `api_server` adapter: SSE stream, session, approval, stop |
| `composeApp/src/commonMain/kotlin/com/pusios/pots/data/HermesTurnRunner.kt` | Writes one backend turn into the chat rows; what a finished and a dead turn leave behind |
| `composeApp/src/commonMain/kotlin/com/pusios/pots/ui/chat/composables/BackendApprovalDialog.kt` | Tool-approval dialog a non-native engine fills |
| `composeApp/src/commonMain/kotlin/com/pusios/pots/data/BackendProbe.kt` | `GET /v1/capabilities` check behind the Diagnostics button |
| `composeApp/src/commonMain/kotlin/com/pusios/pots/build/SandboxHermes.kt` | The sandbox's own `api_server` as the sheet sees it: port, generated key, not-installed/not-running/ready states |
| `composeApp/src/commonMain/kotlin/com/pusios/pots/data/AppSettings.kt` | Registry, active profile, migrations, profile-scoped data and JSON/Markdown snapshots |
| `composeApp/src/commonMain/kotlin/com/pusios/pots/data/RemoteDataRepository.kt` | Applies profile activation, starts a fresh session and updates MCP connections |
| `composeApp/src/commonMain/kotlin/com/pusios/pots/ui/settings/AgentSettings.kt` | Create/select/rename profiles, choose skills and edit the profile character |
| `composeApp/src/commonMain/kotlin/com/pusios/pots/ui/settings/AgentBackendSheet.kt` | Backend sheet: engine choice, connection fields, sandbox suggestion, diagnostics |
| `composeApp/src/commonMain/kotlin/com/pusios/pots/ui/chat/composables/AgentProfilesToolbar.kt` | Animated chooser and Потсик handoff |
| `composeApp/src/commonMain/kotlin/com/pusios/pots/ui/potsik/PotsikLook.kt` | Serializable Потсик look and behavior bundle |
