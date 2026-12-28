# Skills

**Last verified:** 2026-12-28

Pots supports installable **skills**: reusable instruction bundles, modeled on Anthropic's [SKILL.md](https://github.com/anthropics/skills) format (now an open standard at [agentskills.io](https://agentskills.io)). A skill packages a name, a description, a body of instructions, and optional bundled files.

User-installed skills live **in the Linux sandbox**: each is a folder at `~/skills/<id>/` (its `SKILL.md` plus any files). There is no separate copy of those folders in app settings. Because of this, the Skills UI is **Android-only** (the only platform with a sandbox) and requires the sandbox to be installed first. The user browses a curated set of skill marketplaces (or installs from any GitHub repo) and triggers a skill in chat by starting a message with its slash command.

In addition, Pots ships a set of **built-in skills** (currently `create-skill`, `mini-app-authoring`, `obsidian-vault`, `media-generation`, and the seven sysadmin skills — `sysadmin`, `net-admin`, `pentest-lab`, `threat-analysis`, `file-reputation`, `live-camera`, `android-tv-debloat`) loaded from app compose resources. Built-ins appear in the Skills list once the sandbox is installed, are labeled as built-in, and are not removable through the UI. If a user installs a sandbox skill with the same id, the sandbox copy takes precedence over the built-in. `create-skill` guides the model through writing a new `~/skills/<id>/SKILL.md` via the shell; after a turn that used it, the skill list is rescanned so the new skill shows up in the slash menu and Settings without a restart. `media-generation` is always enabled for agent profiles and teaches the agent when to use `generate_image`/`generate_video`/`generate_music`/`generate_speech`/`list_media_models`/`enhance_prompt`, that provider and model come from Settings, and that quality/price stay minimal unless the user explicitly asks for more.

The sysadmin skills are the out-of-the-box toolset of the «Сисадмин» character (`AgentPersonaPresets.SYSADMIN`): `sysadmin` (main method: tool choice, diagnostics, shell/SSH/ADB, the inventory→backup→minimal change→verify→rollback checklist, report format, secrets), `net-admin` (LAN/DNS/TCP/TLS/HTTP, ports, certificates, security headers, router/TV/ADB, config edits with backups), `pentest-lab` (authorized scope/ROE, enumeration, safe lab PoC, report, cleanup; strict bans on other people's systems, destructive payloads, DDoS, malware and hidden persistence), `threat-analysis` (logs, network artifacts, IoC, timeline, MITRE ATT&CK framing, containment recommendations), `file-reputation` (VirusTotal: hash → report → upload only with explicit confirmation, interpretation and privacy), `live-camera` (frame readings from the Hands-Free live camera, retake/limit policy, when not to claim something was seen) and `android-tv-debloat` (Android TV / Google TV cleanup over the ADB tools: plan by risk tier → owner confirmation → `pm disable-user --user 0` only, never `pm uninstall --user 0`; HOME and `TvInputService` checks, screensaver repointing, 5555 plaintext decision, before/after report; the Xiaomi / Mi TV package reference is inlined in the same `SKILL.md` because built-ins load only that file). The full ids are listed in `BuiltInSkills.IDS`; both `SkillManager` (what loads) and `AppSettings.isActiveProfileSkillEnabled` (what every profile may use) read that one list, so built-ins need no sandbox install and no manual selection — switching a profile's persona to `sysadmin` also merges the seven ids into a configured skill selection. While the `sysadmin` persona is active, the chat prompt carries a compact copy of its rules (`DEFAULT_SYSADMIN_SECTION`) on every turn (it points at `android-tv-debloat` for TVs); a `/sysadmin` slash command replaces that copy with the full skill body, and the niche skills stay reachable as `/net-admin`, `/pentest-lab`, `/threat-analysis`, `/file-reputation`, `/live-camera`, `/android-tv-debloat` and in the slash autocomplete.

## Concepts

### Skill

Most skills are a folder `~/skills/<id>/` in the sandbox containing a `SKILL.md` (and any other files). The `SKILL.md` frontmatter provides a `name` (the slash-command id) and a `description`; the markdown after the frontmatter is the instruction body. Pots keeps an in-memory cache of installed sandbox skills plus any built-ins that are not overridden by a same-id sandbox folder; the cache is reloaded after every install/uninstall and once the sandbox becomes installed. On platforms without a sandbox the file ops are no-ops, so the cache is simply always empty — skills never appear off-Android.

A skill has an id (lowercase letters, digits, and hyphens; ≤ 64 chars), a display name derived from the id, the instruction body, and the list of its other top-level file names (surfaced in the prompt). Installation is global, while each Pots profile can select which installed skills are available to its slash-command flow. New profiles start with the active profile's selections; an untouched selection means all installed skills are enabled. Uninstall deletes the sandbox folder for user-installed skills; built-ins have no remove action.

### Slash command

In chat, a message whose first token is `/<skill-id>` activates that skill for that single turn. The id must match an installed skill enabled for the active Pots profile (case-insensitive). The user's message text is sent **verbatim** — it is not rewritten or stripped — so the conversation visibly reflects what was typed. The skill's instructions in the system prompt tell the model how to interpret any arguments after the slash command. Slash commands are opt-in: a message that doesn't match an available skill behaves like any normal message.

### Active skill section

When a turn activates a skill, the skill's body is appended to the system prompt under an "Active skill" heading for that turn only. On every other turn the section adds zero bytes to the prompt. If the skill's folder has other files, their names are listed with a note that they live at `~/skills/<id>/` in the Linux sandbox, where the model reads them via `execute_shell_command`. Nothing is materialized at chat time — the files are already in the sandbox.

### Marketplace

A marketplace is a public GitHub repo of skills. The browse list aggregates a small **curated, vetted** set of marketplaces — skills bundle scripts that run in the sandbox, so the suggested set favors trusted sources over breadth. Current sources:

- **Anthropic** ([anthropics/skills](https://github.com/anthropics/skills)) — a curated subset of the official repo that works well in Pots: document/data (pdf, docx, xlsx, pptx) and creative (algorithmic-art, slack-gif-creator). The Claude.ai/Claude-Code-oriented ones that don't translate to a mobile assistant (mcp-builder, skill-creator, theme-factory, web-artifacts-builder, webapp-testing, internal-comms, frontend-design, doc-coauthoring, canvas-design, brand-guidelines, claude-api) are excluded via the marketplace's `exclude` set.
- **Superpowers** ([obra/superpowers](https://github.com/obra/superpowers)) — the most popular Claude-skills repo, but a software-dev methodology, so only its broadly-useful "how to work" skills are surfaced via an allowlist (brainstorming, writing-plans); the Claude-Code-internal or coding-flow ones (git worktrees, code review, subagent dispatch, debugging, verification) are excluded.

A marketplace is read via the [Claude Code plugin-marketplace standard](https://github.com/anthropics/skills): an explicit per-source skill **allowlist** wins when set; otherwise a `.claude-plugin/marketplace.json`, when present, provides the authoritative skill list (and grouping); otherwise the registry falls back to scanning skill folders under the marketplace's `root` (default `skills/`). Any folder named in the source's **exclude** set is then dropped. In all cases a single recursive git-tree call per repo enumerates paths, and each `SKILL.md` is then fetched from `raw.githubusercontent.com` to keep within GitHub's unauthenticated API rate limit.

## Installing a Skill

The "Skills" section lives in the Tools tab of settings (Android only, between the MCP servers section and the native tool toggles).

- **If the sandbox isn't installed**, the section shows a notice and a "Set up sandbox" button that jumps to the Sandbox tab. No skills can be added until the sandbox is installed.
- Otherwise, **"Add Skill"** opens a bottom sheet where the user can either paste a GitHub reference (`owner/repo`, `owner/repo/path/to/skill`, a full `https://github.com/owner/repo` URL, or a `.../tree/<ref>/path` URL) or **browse** the curated marketplaces. The browse list is fetched automatically when the dialog opens, is searchable (filter by id, description, or source), shows each entry's source name, and marks already-installed entries.

Both paths install the same way: a browsed entry carries its full repo coordinates and installs through the same GitHub fetch as a manual install. Installing downloads the raw `SKILL.md` plus its sibling files (including nested ones; binaries and files over 256 KB are skipped) and writes them into `~/skills/<id>/`, replacing any existing folder, then reloads the cache. Install errors (invalid frontmatter, missing `SKILL.md`, unrecognized URL) are surfaced inline in the dialog.

## Skill Management

Each skill card shows the slash command (`/<id>`) and the description; expanding a **user-installed** skill reveals a remove button. Removal is deferred with a snackbar "Undo" option before the folder is deleted, matching the MCP and service flows. Built-in skills show a Built-in badge and omit the remove action.

## Chat Autocomplete

While the user is typing the first token of a message and it starts with `/`, a dropdown of installed skills appears above the composer, filtered by the typed query. Selecting an entry rewrites the leading token to the canonical `/<id> ` and positions the cursor for follow-up arguments. The dropdown only triggers when the cursor is within the leading slash token.

## Limitations

- Android only — user-installed skills live in the Linux sandbox, which other platforms don't have. The Skills section is hidden off-Android.
- The sandbox must be installed before user-installed skills can be added and before the slash menu updates; bundled built-ins load from compose resources without a sandbox install and are always enabled for every profile.
- Pending upload/upload_url paths of `file_reputation` are covered only by mocked HTTP tests; no real VirusTotal call is made in the suite.
- Only text files are stored for GitHub installs; binaries and files over 256 KB are skipped.
- The skill body is appended verbatim to the system prompt, so very large skills consume prompt budget for the turn they're active.
- GitHub browsing/installation requires network access and uses the unauthenticated GitHub API (subject to its rate limits).
- Built-in skills are not sandbox folders unless the user installs an override with the same id.

## Key Files

| File | Purpose |
|---|---|
| `composeApp/src/commonMain/.../skills/SkillManifest.kt` | `SkillManifest` (in-memory view of an installed skill), `DownloadedSkill`, `RegistrySkillEntry`, `SkillSource` |
| `composeApp/src/commonMain/.../skills/SkillMarketplaces.kt` | `SkillMarketplace` model + the curated, vetted marketplace list |
| `composeApp/src/commonMain/.../skills/SkillFrontmatterParser.kt` | SKILL.md frontmatter parser and id validation |
| `composeApp/src/commonMain/.../skills/SkillRegistry.kt` | Browses marketplaces (`.claude-plugin/marketplace.json`, git-tree discovery, raw SKILL.md fetch) and downloads a skill's files |
| `composeApp/src/commonMain/.../skills/SkillManager.kt` | Reads/installs/uninstalls skills in the sandbox (`~/skills/`), in-memory cache, GitHub URL parsing |
| `composeApp/src/commonMain/.../skills/BuiltInSkills.kt` | The single list of bundled skill ids (`IDS`) and the sysadmin profile set (`SYSADMIN_SKILL_IDS`) |
| `composeApp/src/commonMain/composeResources/files/skills/sysadmin/SKILL.md` | Built-in `sysadmin` skill body |
| `composeApp/src/commonMain/composeResources/files/skills/net-admin/SKILL.md` | Built-in `net-admin` skill body |
| `composeApp/src/commonMain/composeResources/files/skills/pentest-lab/SKILL.md` | Built-in `pentest-lab` skill body |
| `composeApp/src/commonMain/composeResources/files/skills/threat-analysis/SKILL.md` | Built-in `threat-analysis` skill body |
| `composeApp/src/commonMain/composeResources/files/skills/file-reputation/SKILL.md` | Built-in `file-reputation` skill body |
| `composeApp/src/commonMain/composeResources/files/skills/live-camera/SKILL.md` | Built-in `live-camera` skill body |
| `composeApp/src/commonMain/composeResources/files/skills/android-tv-debloat/SKILL.md` | Built-in `android-tv-debloat` skill body, with the Xiaomi / Mi TV specifics inlined |
| `composeApp/src/commonMain/.../data/ChatSystemPromptBuilder.kt` | Appends the active-skill section to the system prompt |
| `composeApp/src/commonMain/.../data/AgentProfile.kt` | Stores each profile's enabled skill ids |
| `composeApp/src/commonMain/.../data/RemoteDataRepository.kt` | Per-turn active-skill resolution (no materialization — files already in the sandbox); rescans skills after a `create-skill` turn |
| `composeApp/src/commonMain/.../ui/chat/ChatViewModel.kt` | Parses the leading slash command into a skill id |
| `composeApp/src/commonMain/.../ui/chat/composables/QuestionInput.kt` | Detects the slash query while typing |
| `composeApp/src/commonMain/.../ui/chat/composables/SkillAutocomplete.kt` | Slash-command dropdown above the composer |
| `composeApp/src/commonMain/.../ui/settings/SkillsSection.kt` | Skill cards, sandbox-install prompt, and add-skill bottom sheet (GitHub + marketplace browse) |
| `composeApp/src/commonMain/.../ui/settings/SettingsViewModel.kt` | Skill install/uninstall and browse UI state |
| `composeApp/src/commonMain/.../ui/settings/ToolsSettings.kt` | Places the Skills section in the Tools tab, shown only when the sandbox is available (Android) |
| `composeApp/src/commonMain/.../ui/settings/SettingsScreen.kt` | Passes the Android/sandbox-installed state from the sandbox view model to the Tools tab |
| `composeApp/src/commonMain/composeResources/files/skills/create-skill/SKILL.md` | Built-in `create-skill` skill |
| `composeApp/src/commonMain/composeResources/files/skills/media-generation/SKILL.md` | Built-in `media-generation` skill (media tools, Settings model/provider, minimal price/quality rules) |
