# System Prompts

**Last verified:** 2026-11-03

Pots has several distinct prompt-construction paths. Each one is built by a **pure function** with explicit inputs (no DI, no suspend, no resource loading, no clocks) and is covered by a unit-test suite so future edits don't silently break unrelated variations.

## Paths

| Path | Builder | Test | Used by |
|---|---|---|---|
| Chat (remote) | `buildChatSystemPrompt(variant = CHAT_REMOTE, …)` | `ChatSystemPromptBuilderTest` | Any remote service (OpenAI, Anthropic, Gemini, etc.) via `RemoteDataRepository.ask()` |
| Chat (on-device) | `buildChatSystemPrompt(variant = CHAT_LOCAL, …)` | `ChatSystemPromptBuilderTest` | LiteRT via `RemoteDataRepository.askWithLocalEngine()` |
| Heartbeat | `buildHeartbeatPrompt(…)` | `HeartbeatPromptBuilderTest` | `TaskScheduler` via `HeartbeatManager.buildHeartbeatPrompt()` — sent as a USER message, not a system prompt |
| Splinterlands LLM picker | `buildLlmPrompt(…)` in `SplinterlandsTeamPicker.kt` | `SplinterlandsTeamPickerPromptTest` | `SplinterlandsBattleRunner` — fully isolated, does not use the chat prompt builder |

The on-device tool set is the user's local tool selection (`LocalToolSelection`, defaulting to `LOCAL_TOOL_ALLOWLIST` in `RemoteDataRepository.kt`). Renaming a tool without updating the defaults silently drops it from the unconfigured on-device path.

## Chat variants

`SystemPromptVariant` in `ChatSystemPromptBuilder.kt` controls the memory budget; feature sections that teach or reference specific tools are instead gated on `toolNames` — the set of tools the request actually carries. The builder's conditionals are the single source of truth for where a section belongs — there is no post-hoc regex stripping.

| Section | `CHAT_REMOTE` | `CHAT_LOCAL` | Gating input |
|---|:-:|:-:|---|
| Soul | always | always | `soul` param (non-empty) |
| Honesty rule | always | always | baked into `DEFAULT_HONESTY_RULE` constant — one inline sentence ("Do not fabricate tool outputs, file contents, citations, or completed work"). Guards observed regressions where models invented tool output and where pots-ui button labels implied operations the callback couldn't perform. No `##` header — one sentence doesn't earn a section |
| `## Язык и ясность` | always | always | Compact shared rule: answer in clear Russian by default, follow an explicit language request, lead with the useful result, explain jargon and keep caveats proportional |
| `## Tool Use` | when tools available | when tools available | baked into `DEFAULT_TOOL_USE_SECTION` constant — tells the model to reach for tools to resolve ambiguity, check tool availability before declaring a capability unavailable, prefer self-lookup over asking the user, and extract signal from noisy output. Gated on `hasTools`: with every tool disabled (or a model that doesn't support tool calls) the section is dropped rather than telling the model to use tools it doesn't have. Soul customization still can't drop it while tools exist |
| `## When to Act` | always | always | baked into `DEFAULT_ACTING_SECTION` constant — caps clarifying questions at one, only when genuinely blocked; demands recovery after a failed first attempt; mandates seeing work through to a usable result. Always rendered (both variants), same rationale as above |
| Memory instructions (basic) | when memory enabled | when memory enabled | Memory toggle on and the memory-instructions setting non-empty |
| `## Structured Learning` | when memory enabled | when memory enabled and `memory_learn` selected | baked into `DEFAULT_STRUCTURED_LEARNING_SECTION` constant. Gated on `memoryEnabled` and `memory_learn` in `toolNames` — it references `memory_learn` / `memory_reinforce`, which are absent otherwise |
| `## Your Memories` | when list non-empty | when list non-empty (budget-capped) | `generalMemories` |
| `## User Preferences` | when list non-empty | when list non-empty (budget-capped) | `preferenceMemories` |
| `## Learnings` | when list non-empty | when list non-empty (budget-capped) | `learningMemories` (reinforcement count rendered) |
| `## Known Issues & Resolutions` | when list non-empty | when list non-empty (budget-capped) | `errorMemories` |
| `## Automation` | when scheduling enabled | when scheduling enabled and `schedule_task` selected | baked into `DEFAULT_AUTOMATION_SECTION` constant — teaches the AI that all future/recurring/heartbeat-standing behaviour goes through `schedule_task` with one of three triggers (`execute_at`, `cron`, `on_heartbeat`). Heartbeat schedule itself is user-controlled. Gated on `schedulingEnabled` and `schedule_task` in `toolNames` — it references `schedule_task` / `list_tasks` / `cancel_task`, which are absent otherwise |
| `## Email Accounts` | when list non-empty (email enabled) | when list non-empty and `check_email` selected | `emailAccounts` — connected address, unread count, last sync, or last sync error. The section also embeds a multi-sentence "Sending policy" rule instructing the model to draft a message and confirm with the user before invoking `compose_email` or `reply_email`, so the per-account summary is not the only payload |
| `## Scheduled Tasks` | when list non-empty | when list non-empty and a scheduling tool selected | `pendingTasks` (time/cron only; heartbeat-trigger tasks live in the next section) |
| `## Heartbeat Additions` | when list non-empty | when list non-empty and a scheduling tool selected | `heartbeatAdditions` — standing `schedule_task(on_heartbeat=true)` entries the AI can see/reference/cancel |
| `## Active skill: <name>` | when activated | when activated | `activeSkill` param — non-null only when the user prefixed the current turn's message with `/<skill-id>` matching an installed, enabled skill. Emits the skill's instruction body plus a list of any bundled files (available at `~/skills/<id>/` in the sandbox). Zero bytes on every other turn. See [skills.md](skills.md) |
| `## Context` | always | always | `runtime` param (local time with offset + IANA zone, UTC, platform, model, provider). Local time leads so the model anchors on the user's wall clock when computing relative times |
| `## Dynamic UI` | when Dynamic UI is enabled in settings and the model supports tool calls (not in interactive mode) | when `mini_app_data` selected and Dynamic UI is enabled | Dynamic UI setting + model tool support. Recommends short callback buttons for obvious choices/yes-no, draft review and next steps, while clarifying that callbacks only relay a choice and external/irreversible actions still need explicit confirmation |
| `## Interactive UI Mode` | when the conversation is in interactive mode | when `mini_app_data` selected and in interactive mode | Interactive mode flag (takes precedence over Dynamic UI) |

**Memory budget for `CHAT_LOCAL`:** the four memory category sections share a combined char budget (`LOCAL_MEMORY_BUDGET_CHARS`, currently 2000 chars). Entries are appended in order (general → preferences → learnings → errors); the next entry that would push the combined size past the budget is dropped, and all subsequent entries are dropped too. Truncation happens at entry boundaries, never mid-entry. If no entries in a category fit, that category's header is not emitted either.

**Why two variants:**

- `CHAT_REMOTE` — full chat prompt for remote services. No limits.
- `CHAT_LOCAL` — trimmed chat prompt for on-device LiteRT. Small Gemma models (2-4B params) can't coherently attend to the full remote prompt, so memory sections are char-capped and, with the default tool selection, Structured Learning, Automation, Email Accounts, Scheduled Tasks, Heartbeat Additions, and pots-ui sections stay out. Every one of those sections is gated on the tool it references, though: when the user's local tool selection hands the model `schedule_task`, `memory_learn`, email tools, or `mini_app_data`, the matching guidance and data dumps are composed in — a section never references a tool the model was not given. The model still gets soul + basic memory guidance + memories (up to the cap) + runtime Context — memories matter because `memory_store` / `memory_forget` / `memory_reinforce` are all in the default local selection, and a memory might have been learned via a remote model in an earlier turn.

## Ready characters

`AgentPersonaPresets.kt` keeps the built-in character instructions short and in Russian: Researcher, Creative partner, Productivity, Companion, Psychologist, Home health guide, Coach, Потсик, Trader, Coder, SysAdmin, Partner, Mentor, Guru, Professor, Lawyer, Politician, Designer, Musician and Artist. Each preset ships localized RU/EN names and one-line descriptions, and the settings picker shows the description under the dropdown. Assistant uses the localized base soul; Custom keeps user text. The shared language, honesty, tool-use and action rules are composed separately, so a custom soul cannot accidentally remove them. Потсик's persona prefers verification and useful tool work over premature refusal, uses durable memory and installed skills without claiming unsupported self-modification, and keeps a familiar Russian tone. Medical and psychological personas clearly limit diagnosis/treatment claims and surface urgent safety concerns. SysAdmin (`SYSADMIN_SOUL`) is an experienced sysadmin / ethical pentester: shell/SSH/ADB work on networks, sites, servers and Android devices with facts→backup→minimal change→verify→rollback, authorized-only pentest with scope/ROE, incident/IoC analysis via logs and timeline, VirusTotal hash-first with consent, findings saved to Obsidian/memory without secrets, and confirmation before dangerous or irreversible actions. While that persona is active the prompt builder appends `DEFAULT_SYSADMIN_SECTION` every turn (the `/sysadmin` slash command replaces it with the full skill); the network/security tools also add `DEFAULT_SECURITY_TOOLS_SECTION` whenever one of `network_scan`/`network_probe`/`file_reputation` is in the request.

When Dynamic UI is enabled, the prompt recommends buttons only when they shorten a predictable choice (including yes/no, draft review and next step), not on every reply. A callback only sends the selected value back to the agent; the agent must still perform and verify any follow-up tool action. External or irreversible actions require explicit confirmation.

Interactive UI mode is **not** available on on-device services — the pots-ui component schema is too large for small Gemma models to coherently attend to, and in practice the model can't produce valid pots-ui JSON. The "Start interactive mode" button in the empty-state UI is hidden when the primary service is on-device (see `ChatScreen.kt`). If you have LiteRT selected and need interactive UI mode, switch to a remote service first.

## Heartbeat sections

`buildHeartbeatPrompt` has no variant — it's a single shape sent as the user message.

| Section | Gating input |
|---|---|
| Opening prompt | `customOrDefaultPrompt` (custom or `DEFAULT_HEARTBEAT_PROMPT`) |
| `## Heartbeat Additions` | `heartbeatAdditions` non-empty — appended standing instructions from `schedule_task(on_heartbeat=true)` tasks |
| `## Previous Heartbeat Results` | `recentResponses` non-empty |
| `## Pending Tasks` (with optional cron annotation) | `pendingTasks` non-empty |
| `## Email Status` (per-account unread count + last sync) | `emailAccounts` non-empty |
| `## New Emails` (unread header snapshots awaiting triage) | `pendingEmails` non-empty |
| `## New SMS` (unread message snapshots awaiting triage) | `pendingSms` non-empty |
| `## New Notifications` (captured Android notifications awaiting triage, newest first by post time, capped at 20) | `pendingNotifications` non-empty |
| `## Promotion Candidates` (with hit counts + category) | `promotionCandidates` non-empty |

## How to add a new section

1. **Decide which variant(s) need the section.** For the chat builder, that's `CHAT_REMOTE`, `CHAT_LOCAL`, or both. For heartbeat, it's always "present iff gating input is non-empty".
2. **Add the input parameter** to the builder's signature.
3. **Add the `if (variant == …)` block** or conditional in the builder body — composition is explicit, not post-hoc.
4. **Add a focused test** in the corresponding `*BuilderTest` class that verifies the section is present when gated on, absent otherwise.
5. **Update this doc's table** with the new row.
6. **Update the wrapper** (`RemoteDataRepository.getActiveSystemPrompt` or `HeartbeatManager.buildHeartbeatPrompt`) to thread the new input through from `AppSettings` / stores.
7. **Run** `./gradlew :composeApp:desktopTest --tests '*BuilderTest'` to confirm nothing else broke.

## Key files

| File | Purpose |
|---|---|
| `composeApp/src/commonMain/.../data/ChatSystemPromptBuilder.kt` | Pure builder + `SystemPromptVariant` + section helpers + `DEFAULT_STRUCTURED_LEARNING_SECTION` |
| `composeApp/src/commonMain/.../data/HeartbeatPromptBuilder.kt` | Pure heartbeat builder + input data classes |
| `composeApp/src/commonMain/.../data/RemoteDataRepository.kt` | `getActiveSystemPrompt(variant)` wrapper that gathers inputs from `AppSettings` / `MemoryStore` / `TaskStore` and calls the pure builder |
| `composeApp/src/commonMain/.../data/HeartbeatManager.kt` | `buildHeartbeatPrompt()` wrapper that gathers inputs and calls the pure builder |
| `composeApp/src/commonMain/.../data/AppSettings.kt` | `DEFAULT_MEMORY_INSTRUCTIONS` (basic block, used by both variants). The advanced `## Structured Learning` block lives in `ChatSystemPromptBuilder.kt` and renders whenever the model is handed `memory_learn` |
| `composeApp/src/commonMain/.../data/AgentPersonaPresets.kt` | Compact Russian ready-character system instructions and localized labels |
| `composeApp/src/commonMain/.../splinterlands/SplinterlandsTeamPicker.kt` | `buildLlmPrompt` (separate path, independent contract) |
| `composeApp/src/commonTest/.../data/ChatSystemPromptBuilderTest.kt` | Focused + golden tests for every chat variant section |
| `composeApp/src/commonTest/.../data/HeartbeatPromptBuilderTest.kt` | Focused + golden tests for every heartbeat section |
| `composeApp/src/commonTest/.../splinterlands/SplinterlandsTeamPickerPromptTest.kt` | Focused tests for the Splinterlands LLM picker |
