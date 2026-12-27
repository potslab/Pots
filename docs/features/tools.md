# Tools

**Last verified:** 2026-12-27

Pots's tools feature allows the AI to execute external functions during conversations — web search, notifications, calendar events, shell commands, memory operations, and more. Tools are defined with a schema, executed with safety guards, and managed through per-tool toggles in settings.

## Concepts

### Tool

An executable function the AI can invoke during a conversation. Each tool declares a schema (name, description, parameters), a timeout (default 30 seconds), and an execute method that receives parsed arguments and returns a result.

### Tool Schema

The machine-readable definition sent to the AI provider so it knows which tools are available and how to call them. Contains the tool name, a natural-language description, and a map of parameter definitions (type, description, required flag).

### Tool Info

Display metadata used in the settings UI. Contains an id, human-readable name and description (with optional localized string resources), the current enabled state, and a flag for whether the tool gets its own switch in the Tools tab. Returned by the platform layer for all tools regardless of whether they are currently enabled.

Every tool a platform can execute must have a definition, including tools no per-tool switch controls. Chat resolves a tool's display name by looking its id up in this list, so a missing definition surfaces the raw id (`check_notifications`) instead of a name. Tools whose availability is decided elsewhere — a master toggle in Settings → Agent, or a platform capability — are marked as not user-toggleable at their declaration, which is what keeps them out of the Tools tab without hiding them from the name lookup.

### Tool Executor

The component that looks up a tool by name, parses JSON arguments into a typed map, runs the tool with its declared timeout, catches errors, and truncates oversized results. Acts as the bridge between raw AI tool-call JSON and the typed tool implementations.

An argument explicitly sent as JSON `null` is treated as not provided, so the tool falls back to its default instead of receiving the text "null". Failures (unknown tool, unparseable arguments, timeout, exception) come back to the AI as a JSON object with `success: false` and an `error` message, built as proper JSON so messages containing quotes or newlines stay valid.

## Available Tools

### Common (cross-platform)

| Tool | Description | Default |
|---|---|---|
| `web_search` | Search the web for current information | Enabled |
| `get_local_time` | Get the current local date and time | Enabled |
| `get_location_from_ip` | Get estimated location from IP address | Enabled |
| `open_url` | Open a URL, link, or local file on the device | Enabled |
| `potsik` | Control Потсик, the character on the chat screen: list his animations, play one, move him, resize him. Off by default. See [potsiki.md](potsiki.md) | Disabled |
| `fetch_url` | Fetch an http(s) URL and return the response body to the agent (GET, POST, HEAD). Blocks loopback, private, link-local and CGNAT addresses (including IPv4-mapped IPv6 and numeric shorthands like `2130706433`), checked again on every redirect hop (GET/HEAD follow up to 5 redirects; POST never redirects). Hostnames that only resolve to private addresses are not detected. Reads at most 512 KB of the body, which is then subject to the global 20K tool-result truncation. Used for reading pages and acting on links from emails (e.g. RFC 8058 one-click unsubscribe). | Enabled |
| `generate_image` | Start an async image generation with the configured media provider (PlusVibeAPI first). Returns `jobId`, `status`, `model`, `costRub`, `resultUrls` and markdown. Uses the image model chosen in Settings → Services → Media; quality/price default to the cheapest catalog options unless the user explicitly asked for more (unknown/unsupported opts are rejected before submit). Pass `reference_image` (`"attachment"` for the photo the user attached in this chat, a public `https://` URL, or an app-storage path) to edit an existing image; the selected image model is kept — if it cannot accept a reference the call fails with a clear error instead of switching models. See [media-studio.md](media-studio.md) | Enabled |
| `generate_video` | Start an async video generation with the configured media provider. Returns `jobId`, `status`, `model`, `costRub`, `resultUrls` and markdown. Uses the video model chosen in Settings → Services → Media; quality/resolution/duration default to the cheapest catalog options unless the user explicitly asked for more | Enabled |
| `generate_music` | Generate music, a song or a sound effect with the configured media provider. Uses the music model from Settings → Services → Media (falls back to the legacy shared audio selection and the catalog default). Returns `jobId`, `status`, `model`, `costRub`, `resultUrls` and markdown. Minimal tier/version/duration by default; `style`/`lyrics`/`instrumental`/`title`/`version` are sent only when the model supports them and the user explicitly asked | Enabled |
| `generate_speech` | Synthesize speech (TTS) from `text` (or `prompt`) with the configured media provider. Uses the TTS model from Settings → Services → Media (falls back to the legacy selection and the catalog default). Returns `jobId`, `status`, `model`, `costRub`, `resultUrls` and markdown. Minimal engine/quality by default; `voice`/`quality`/`engine` only when explicitly requested and supported | Enabled |
| `list_media_models` | List image, video, audio, music and TTS models with prices (`fromRub`, per-variant `priceRub`), parameter keys and task hints from the public provider catalog; filter by `kind` (`image`/`video`/`audio`/`music`/`tts`/`sfx`) and `query` | Enabled |
| `enhance_prompt` | Build a deterministic, offline prompt template for `target=image\|video\|music\|tts` (the final rewrite is done by the agent/chat model). Adds no invented quality/price words | Enabled |
| `network_scan` | Discover live hosts and open TCP ports on the **local network only**: one IPv4 address, a private IPv4 CIDR (10/8, 172.16/12, 192.168/16, 127/8, 169.254/16 — link-local is the direct L2 segment, never routed) or `localhost`. Public/mixed ranges and hostnames are refused before any connection; IPv6 is refused. Plain TCP connect, no payloads/banners/exploits, cancellable; bounded by `max_hosts` (≤1024), ports (≤64), `timeout_ms` (≤5000), `concurrency` (≤128) and 4096 probes per scan. Returns open hosts grouped with their open ports. Filed under `network` in the tool index | Enabled |
| `network_probe` | Read-only check of a host, site or server: DNS A/AAAA, TCP ports (default URL port or 443+80), TLS certificate (subject/issuer/SAN/notBefore/notAfter/version/expired/daysLeft, SNI = host, inspector reads the presented cert without validating the chain), HTTP status, redirect chain (up to 5 hops, never into non-http(s)), key headers, security headers and missing ones (HSTS, CSP, X-Content-Type-Options, X-Frame-Options, Referrer-Policy, Permissions-Policy, COOP, X-XSS-Protection). URLs with credentials are rejected; the response body is not read. JSON report | Enabled |
| `file_reputation` | VirusTotal v3 lookup for exactly one of `file_hash` (SHA-256), `path` (local file — SHA-256 computed locally first; JVM reads at most 64 MB and refuses bigger files before reading, whether or not `upload` is set), `url`, `domain`, `ip`. `file_hash` report is requested before any upload; an unknown hash is uploaded only when `upload=true` **and** `confirm_upload=true` (≤32 MB `POST /api/v3/files`, larger files via one-time `GET /api/v3/files/upload_url`, ≤650 MB), then `GET /api/v3/analyses/{id}` is polled up to 3 times, 2 s apart (~4 s of waiting inside the 90 s tool timeout). URL flow: `POST /api/v3/urls` → analysis → `GET /api/v3/urls/{url_id}`. Returns stats (malicious/suspicious/harmless/undetected), detection names, verdict, link and ids, plus a privacy warning that every submitted file/URL/IoC becomes part of the public VirusTotal dataset. 401/429/no-key/network errors come back as clear codes; the API key is read from the encrypted settings store (Settings → Tools → VirusTotal) and never appears in the result. The HTTP surface sits behind the `ReputationClient` interface (`VtClient` is the first implementation) | Enabled |

`file_reputation` has no offline fallback besides local hashing / URL-id computation when no key is configured — without a key it returns `no_api_key` with the locally computed SHA-256 or `url_id`. The suite mocks the VirusTotal HTTP API with Ktor `MockEngine`; no real request, key or file upload is performed in tests.

#### open_url platform behavior

The `open_url` tool accepts both web URLs and `file://` URIs. Each platform opens URLs using its native mechanism:

- **Android** — Uses `ACTION_VIEW` intents. `file://` URIs are limited to the Linux sandbox's `/root` (e.g. `file:///root/site/index.html`) and resolved exactly like `open_file`, then served through FileProvider so the file opens in the appropriate app (e.g. `.html` files open in the browser). Any other local path is refused, so the model can't hand app-private files (settings, databases) to another app.
- **Desktop** — Uses `java.awt.Desktop.browse()`.
- **iOS** — Uses `UIApplication.openURL()`.
- **Web** — Uses `window.open()` with `_blank` target.

### Memory

| Tool | Description |
|---|---|
| `memory_store` | Store or update a memory with a descriptive key |
| `memory_forget` | Delete a stored memory by its exact key |
| `memory_learn` | Store a structured learning with a category |
| `memory_reinforce` | Reinforce a stored memory by incrementing its hit count |

Memory tools cannot be individually disabled. They are available whenever the memory feature is enabled (the default). See [memories.md](memories.md).

### Scheduling & Heartbeat

Scheduling tools and heartbeat tools are available when the scheduling feature is enabled (the default). See [tasks.md](tasks.md) and [heartbeat.md](heartbeat.md).

| Tool | Description |
|---|---|
| `schedule_task` | Schedule a prompt to run later, on a recurring schedule, or on every heartbeat |
| `list_tasks` | List scheduled tasks with their ids and status |
| `cancel_task` | Cancel a scheduled task by id |
| `promote_learning` | Append a well-reinforced memory to the soul/system prompt and remove the memory. Callable from any conversation, not only heartbeat runs |

### Email

Email tools are available whenever the email feature is enabled (the default) on Android, iOS, and desktop — including before any account is connected, so the assistant can connect one from chat. The web build has no email tools.

| Tool | Description |
|---|---|
| `setup_email` | Connect an email account (auto-detects server settings for common providers) |
| `check_email` | List emails that arrived since Pots last surfaced new mail |
| `read_email` | Read the full body of an email |
| `search_email` | Search the whole inbox by sender, subject, or date |
| `reply_email` | Reply to an email with proper threading |
| `compose_email` | Compose and send a new email |

Tools that operate on a specific account accept either the internal account ID or the account's email address, and the account reference can be omitted entirely when only one account is connected. When a reference doesn't match any connected account, the error lists the connected accounts so the assistant can correct itself instead of concluding that no account is set up.

After a reply or a newly composed email is sent, a copy of the outgoing message is saved to the account's Sent folder on the mail server so sent mail stays auditable from any mail client. The folder is resolved in order: the folder configured during account setup, the Sent mailbox the server itself advertises (which also covers localized folder names), then common Sent folder names. If none exists — typical for freshly created mailboxes — the folder is created and the copy saved there. Gmail accounts are skipped because Gmail stores sent messages itself. Saving the copy is best-effort — if it fails, the send still succeeds and the tool result carries a warning instead.

### SMS and notifications (Android, FOSS build only)

SMS tools (`check_sms`, `read_sms`, `search_sms`, `send_sms`, `reply_sms`) and notification tools (`check_notifications`, `read_notification`, `search_notifications`) exist only on the FOSS Android build. They follow their opt-in toggles in Settings → Agent plus the matching system permission or listener access, and have no per-tool switches. See [sms.md](sms.md) and [notifications.md](notifications.md).

### Saving generated content (Android and Desktop)

Three tools hand the user a real file instead of a wall of text in the chat; their descriptions tell the model to pass the finished content to `save_to_downloads`/`save_to_notes` and not to paste the whole file into the conversation. Naming rules live in `tools/ContentSave.kt` and are identical on both platforms: directories are stripped from a supplied name, anything that is not a letter, digit, dot, dash or underscore becomes an underscore, runs of dots collapse, and an empty or dangerous name becomes `pots-<timestamp>.<ext>`. A name that is already taken is never overwritten — the save picks `-1`, then `-2`.

| Tool | Description | Default |
|---|---|---|
| `save_to_downloads` | Save generated text with `content` + `filename` (HTML landing page, Markdown, JSON, CSV, code — UTF-8, MIME from the extension, 8 MB cap), or copy an existing file with `path`. Android writes through MediaStore into Download/Pots; the desktop writes `~/Downloads/Pots`. Returns `success`, `filename`, `bytes` and `path`/`uri`. | Enabled |
| `save_to_notes` | Write a note into the vault configured in Settings → Tools: `filename`, `content`, `mode` (`create` default, `overwrite`, `append`) and optional `folder`. `.md` is added when the name has no extension; `create` refuses to clobber an existing note and answers `note_exists`, asking for `overwrite` or `append`. Any path that would climb out of the vault is refused. Without a vault it answers `notes_not_configured` and points at `save_to_downloads`. | Enabled |
| `download_file_to_downloads` | Fetch an http(s) URL into the same Downloads folder: 30 s timeout per request, hand-rolled redirects with the same private-address refusal as `fetch_url`, 25 MB cap, name from `Content-Disposition` (RFC 5987 included) or the URL's last segment, extension from the content type when the name has none. The URL is never logged or echoed back — download links routinely carry tokens, so a failed download reports only the diagnosis (or a fixed "timed out" text) with any link and query credentials stripped. | Enabled |

None of the three needs the Linux sandbox or a permission prompt: Android writes through MediaStore (Android 10+) and the SAF vault, the desktop through plain files. `list_downloads` (Android) still lists what landed in Download/Pots.

### Platform-specific (Android)

| Tool | Description | Default |
|---|---|---|
| `send_notification` | Send a push notification to the device | Enabled |
| `create_calendar_event` | Create a calendar event on the device | Enabled |
| `list_calendar_events` | List the calendar events of a time window, or search them by title, notes or location | Enabled |
| `update_calendar_event` | Change the time, title, notes, location or all-day flag of an existing event | Enabled |
| `delete_calendar_event` | Remove an event from the device calendar | Enabled |
| `set_alarm` | Set an alarm or countdown timer | Enabled |
| `execute_shell_command` | Execute a shell command in the Linux sandbox | Follows the sandbox switch; no switch of its own |
| `manage_process` | Manage background shell processes (list, log, kill, remove) | Follows the sandbox switch; no switch of its own |
| `ssh_configure_host` | Register a named SSH host alias for the Linux sandbox so subsequent shell calls can use `ssh <alias>`. Rides along whenever the sandbox is installed and enabled. SSH multiplexing (ControlMaster) is intentionally not enabled — Android blocks the `link()` syscall OpenSSH uses for control sockets, so every `ssh` call does a full TCP and authentication handshake. | Follows the sandbox switch; no switch of its own |
| `open_file` | Open a file from the sandbox in an Android app (browser, image viewer, etc.) | Enabled |
| `ask_sandbox_agent` | Hand a task to a coding agent installed in the sandbox — OpenCode (`opencode run`), Pi (`pi -p`) or Hermes (`hermes -z`) — and return what it printed. The run is one-shot and non-interactive, on the provider Pots itself is configured with, so it spends the user's tokens: the tool description tells the model to call it only on an explicit request, never on its own initiative or in a loop. An agent that is not installed is reported by name and never substituted. | Follows the sandbox switch; no switch of its own |
| `vector_search_storage` | Semantic search over the on-device index of photos and documents | Enabled |

#### Linux Sandbox (Android)

When the Linux Sandbox is set up and enabled, `execute_shell_command` routes commands through proot into a Debian or Alpine rootfs instead of running them in Android's native shell. This provides:

- A full Linux userland with bash, coreutils, and standard utilities
- Package management via `apt` (Debian) or `apk` (Alpine)
- Optional Python installation (`python3`, pip)
- Network access (shares the host network stack)

The tool's description is composed per distribution, so the model is told the right package manager, the right distribution name and the right pre-installed set. Handing it "Alpine" and an `apk add` example while a Debian rootfs is mounted costs turns on commands that do not exist.

**Setup flow:** The sandbox requires a one-time setup that downloads a rootfs — Debian (~150 MB, the default and the one Pots Build shares) or Alpine (~4 MB). Proot is bundled in the APK as a native library. After setup, users can optionally install the extra package bundle. The distribution can be changed at any time afterwards; each keeps its own install, so switching re-points the tool rather than reinstalling anything, and the tool's description follows the newly selected system.

**Mirror fallback (Alpine):** The downloader tries the primary Alpine CDN first, then falls back through a list of official mirrors (kernel.org, RWTH Aachen, ETH Zürich, Waterloo, Tsinghua) so setup succeeds in regions where the primary CDN is unreachable. The same mirror list is also used to pick `/etc/apk/repositories` during setup — `apk update` is retried against each mirror until one succeeds, so later `apk add` calls resolve through a reachable mirror. Debian resolves a single architecture-matched URL from the Linux Containers image index.

**Architecture:** Proot is a user-space chroot implementation that intercepts syscalls via ptrace. No root access is required. The rootfs and tmp directory live in the app's internal files directory — one directory per distribution, which is what lets both exist and be switched between — and `/root` is part of the rootfs so binaries installed into the home directory can actually be executed. `/root/projects` is bind-mounted from the externally-visible app directory. FileProvider is configured for both areas, so `open_file` works anywhere in the tree. Sandboxes installed before the Debian option existed keep their older layout, with the whole of `/root` bound in from external storage.

**Settings:** The sandbox section appears in Settings > Linux Sandbox on Android and contains a single card — titled with the installed distribution, or the one about to be installed — with a distribution picker (before install only), the install / install-basic-packages / uninstall actions and the "use sandbox vs native shell" toggle. Day-to-day usage (terminal, file browser, packages) is **not** in Settings — it lives behind the chat-bar shortcut.

**Chat-bar toggle:** A terminal icon next to the new-chat button in the chat top bar (Android only) toggles the chat body between the conversation view and the inline sandbox view — no navigation, no separate screen. The icon adopts a primary-tinted "selected" pill while the sandbox is open, and the message-input bar is hidden so the terminal/file browser have full vertical space. The other top-bar buttons (settings, history, +, TTS) stay visible and operational; tapping **+** or selecting a saved chat from the history sheet auto-collapses the sandbox view so the user lands on the chat they just chose. When the sandbox is ready the inline view hosts three sub-tabs — **Terminal** (interactive shell, default), **Files** (built-in file browser starting at `/root` — tap files to open in the user's default Android app via the same FileProvider/Intent path as `open_file`, or fall back to a built-in editable text editor with a Save action; the listing refreshes on its own each time the tab becomes visible, so files the assistant created or changed through the shell show up without any user action; an import action copies a file from device storage into the directory on screen, which is the only way to get a file into the sandbox without going through the agent), and **Packages** (search / install / uninstall / upgrade through whichever package manager is installed — see the sandbox doc for the search ranking rules). When the sandbox isn't installed yet, the inline view shows the install button so users don't have to dive into Settings before they can start.

#### Open File (Android)

The `open_file` tool fires an `ACTION_VIEW` Intent for a single file at `path` (relative to `/root`). Browser opens HTML, image viewer opens PNG/JPG, PDF viewer opens PDF, etc. Uses the existing FileProvider declared in the main manifest. Path is rejected if it contains a leading slash or `..` segments; the resolved path is canonicalized and verified to stay under the sandbox home root before the Intent is fired.

The Intent's MIME type is resolved from the file extension. Android's built-in extension table is the primary source, but it is overridden where it is wrong or absent for a Linux sandbox: `.apk` has no entry at all (so the intent used to go out as a wildcard and the package installer never appeared in the chooser), and `.ts` resolves to an MPEG transport stream when in this context it is nearly always TypeScript. Source and config extensions that Android does not know — the bulk of what the sandbox produces — fall back to plain text so a viewer is offered instead of an empty chooser.

Handing an `.apk` to the system package installer additionally requires the "install unknown apps" permission, which Play Store policy restricts to app stores, file managers and browsers. It is therefore declared in the FOSS flavor only, matching how SMS and notification reading are handled. On the Play Store build, opening an apk reports that the build cannot install apps rather than launching an installer that would refuse anyway. On the FOSS build the user still grants the permission once through the system prompt.

`open_file` operates on a single file. FileProvider grants access only to the specific URI in the Intent, so it does not work for multi-file content (e.g. an HTML page that loads sibling `styles.css` / `script.js`). For HTML, write self-contained files with inline CSS and JavaScript; the shell and `open_file` tool descriptions tell the agent to do this.

#### Shell command parameters

Both platforms support these parameters:

| Parameter | Type | Description |
|---|---|---|
| `command` | string (required) | The shell command to execute |
| `timeout` | integer | Timeout in seconds (desktop default 30, max 120; Android default 30, max 60) |
| `working_dir` | string | Working directory for the command |
| `env` | object | Environment variables to set as key-value pairs |
| `background` | boolean | Run in background and return a session_id immediately |
| `fresh` | boolean (Android only) | Run this command in a one-shot proot invocation isolated from the conversation's persistent bash session |

When `background=true`, the command starts asynchronously and returns a `session_id`. The AI then uses the `manage_process` tool to check status, retrieve output, or terminate the process.

#### Persistent bash session (Android)

On Android, each conversation gets its own persistent bash session inside the Linux sandbox. This is the default execution mode for `execute_shell_command`: `cd`, environment variable exports, shell functions, and other in-shell state carry across calls within the same conversation, so the AI can build up working context the same way a human terminal user does. Passing `fresh: true` opts out of the persistent session for a single call — that command runs in a one-shot proot invocation with no shared state, useful when the AI wants a clean environment without disturbing the ongoing session.

The desktop tool dynamically includes the detected OS (macOS/Linux/Windows) and shell in its description so the AI knows the execution context.

On desktop, dangerous environment variables (PATH, LD_PRELOAD, LD_LIBRARY_PATH, DYLD_INSERT_LIBRARIES, DYLD_LIBRARY_PATH, DYLD_FRAMEWORK_PATH) cannot be overridden via the `env` parameter.

#### Process management

The `manage_process` tool is automatically available when the shell command tool is enabled. It supports these actions:

| Action | Description |
|---|---|
| `list` | Show all running and finished background processes |
| `log` | Get output from a process (with offset/limit for paging) |
| `kill` | Terminate a running process |
| `remove` | Remove a finished process from the list |

#### Output handling

Command output uses smart middle truncation: when output exceeds the limit, both the beginning and end are preserved with a truncation marker in the middle. This ensures error messages (typically at the end) are not lost.

Output limits: desktop 30,000 chars per stream, Android 15,000 chars per stream. Final tool results are truncated at 20,000 chars.

### Platform-specific (Desktop)

| Tool | Description | Default |
|---|---|---|
| `execute_shell_command` | Execute a shell command on the host machine | Disabled |
| `manage_process` | Manage background shell processes (list, log, kill, remove) | Follows the shell command toggle; no switch of its own |

## Execution Flow

1. The AI responds with one or more tool calls (name + JSON arguments)
2. For each call, a TOOL_EXECUTING entry is added to chat history (shows a spinning icon in the UI)
3. All tool calls in the response are executed in parallel using coroutine async/await
4. Each execution goes through the tool executor: find tool by name, parse arguments, run with timeout, truncate result
5. TOOL_EXECUTING entries are removed and replaced with TOOL result entries (tool call id, tool name, result string)
6. The updated history (including tool results) is sent back to the AI
7. The AI may respond with more tool calls — repeat from step 1
8. When the AI responds with no tool calls, the final text is returned to the user

Pressing stop cancels in-flight tool executions and removes the executing indicators from the chat; a cancelled tool is not reported to the AI as a failed result.

The loop supports OpenAI-compatible, Gemini, and Anthropic provider formats, with provider-specific serialization of tool calls and results. GPT-family models on OpenAI's own endpoint that require it go through OpenAI's Responses API instead of Chat Completions; the same tool loop drives both.

## Safety Guards

### Iteration limit

The tool loop runs a maximum of 15 iterations. If exceeded, the AI is asked to respond with the best answer it has so far, with tools removed from the request.

### Repeated call detection

Each tool call produces a signature from its name and arguments hash. If the same signature pattern appears 3 consecutive times, the loop is stopped and the AI is asked to respond with what it has.

### Timeout

Each tool has a configurable timeout defaulting to 30 seconds. If execution exceeds the timeout, the call is cancelled and an error is returned as the tool result. The shell tool enforces its own per-call timeout (up to 60 s on Android, 120 s on desktop), so its outer limit sits above that maximum.

Cancelling a shell call — the user pressing stop, or the outer timeout — stops the command instead of abandoning it. On Android the persistent shell interrupts the foreground command (SIGINT → SIGTERM → SIGKILL) and resets the session if that fails, before the next call can start, so a stale command's output never leaks into the next result. On desktop the command's process tree is killed. A desktop command that leaves a background child holding its output open (e.g. `server &`) returns after a short grace with the output collected so far and a hint to use `background=true`.

### Result truncation

Tool results longer than 20,000 characters are truncated with a note indicating the original length.

### Context trimming

Before every tool loop request, the message history sent to the model is trimmed to fit within the model's context window. All three providers (OpenAI-compatible, Gemini, Anthropic) trim per request. Only the outgoing copy is trimmed: the conversation shown in the chat and saved to disk keeps every message. Context window sizes are estimated per model (e.g. Gemini 2.5 = 1M tokens, Claude = 200K, GPT-4o = 128K, small local models = 8–32K) and oldest messages are dropped first while preserving the system prompt.

Trimming preserves the tool-call pairing required by strict OpenAI-compatible providers (e.g. DeepSeek via OpenCode Zen): an assistant turn that requested tool calls is dropped together with the tool responses that answer it, never split. A tool result is never kept without the assistant message that requested it; on Gemini and Anthropic, tool results left at the start of the trimmed history are dropped.

### Tool-call message sanitization (OpenAI-compatible)

Strict OpenAI-compatible providers reject a request when an assistant message carrying `tool_calls` is not immediately followed by one tool response per `tool_call_id`, when a tool response has no preceding `tool_calls`, or when a `tool_calls` entry references a tool that is not also declared in the request's `tools[]` array (HTTP 400). Before every OpenAI-compatible request, the outgoing message list is sanitized to enforce these invariants: each assistant tool-call turn is paired with the tool responses that follow it, any tool call referencing a tool not declared on the current request (e.g. because the user toggled the tool off mid-conversation, or the request makes a final tools-less bailout call) is stripped along with its paired response, any tool call left unanswered (e.g. by an interrupted run or aggressive trimming) is stripped, orphan tool responses are dropped, and an assistant turn left with neither text nor tool calls is removed. Gemini and Anthropic use their own native serialization and are unaffected by this pass.

### Context window overflow protection

When the fallback chain is active, each fallback service is checked before use. If the current conversation exceeds a fallback model's estimated context window, that service is skipped. If no service in the chain has a large enough window, an error message is shown to the user.

### Chat history compaction

When conversation history exceeds 70% of the primary model's context window, an AI-powered compaction runs before the next API call. Older messages are summarized into a single compact entry via a separate LLM call, while the most recent 4 user exchanges are kept verbatim. If the summarization call fails, the history is left intact while it still fits the context window; older messages are dropped only when it no longer fits at all. Stopping the request during compaction never changes the history.

## MCP Servers

See [mcp.md](mcp.md) for the full MCP feature spec.

## Tool Enablement

Tool availability is controlled at multiple levels:

- **Feature-level gates** — memory tools require memory enabled, scheduling/heartbeat tools require scheduling enabled, email tools require email enabled
- **Sandbox install gate (Android)** — `execute_shell_command`, `ask_sandbox_agent`, `manage_process`, and `ssh_configure_host` are surfaced only when the Linux sandbox is actually installed (Ready) *and* the sandbox toggle is on. Until the sandbox is installed these tools are not sent to the model at all; the sandbox toggle itself is hidden until install completes, so there is no state in which they ride along without a working sandbox behind them
- **Per-tool toggles** — individual tools can be enabled or disabled in settings, persisted with a `tool_enabled_` key prefix
- **Default state** — most tools default to enabled; desktop's `execute_shell_command` defaults to disabled, and so does `potsik` — the character is the app's own, and letting the model move it around uninvited is not its business. On Android the shell has no per-tool switch — it follows the sandbox switch, which is on by default once the sandbox is installed
- **Master-toggle-only** — memory, scheduling, heartbeat, email, SMS, and notification tools have no individual per-tool toggle; they are on whenever their master switch in Settings → Agent is on (heartbeat is bundled with the scheduling switch). The Android sandbox tools and desktop's `manage_process` are gated the same way — by the sandbox switch and the shell switch respectively — and likewise carry no switch of their own. The six MCP management tools (`mcp_list_servers`, `mcp_add_server`, `mcp_remove_server`, `mcp_set_enabled`, `mcp_refresh`, `mcp_authorize`) are a master-only group behind `mcp_admin_tools`: they let the agent manage the owner's MCP servers, so every mutating call still goes through a confirmation dialog and headless runs are refused
- **On-device (LiteRT) tool selection** — when the active model is an on-device LiteRT model, the exposed tools come from the user's *local tool selection* (Settings → Local Model). Out of the box this is a small default set: `get_local_time`, `get_location_from_ip`, `web_search`, `open_url`, `memory_store`, `memory_forget`, `memory_reinforce`, and `execute_shell_command` (when the shell tool is enabled). The user can widen it to any tool — calendar, email, scheduling, `mini_app_data`, and MCP server tools included — or switch everything off for a tool-free model; only a selection whose ids match no known tool falls back to the defaults. All normal gates still apply, so a tool can only be selected for the local model if its feature/per-tool switches already let it through. See [on-device-inference.md](on-device-inference.md).

The platform layer assembles the final list of available tools by checking all gates and per-tool settings, and only enabled tools are sent to the AI provider.

## Lazy Tool Delivery

Every enabled tool used to be sent with its full schema on every request: with 60 tools that was ~10K tokens of tool definitions before the first word, whether or not the request needed a tool at all. Above a threshold — more than 8 tools, or more than ~8K estimated tokens — a remote request now carries a compact index instead of the schemas.

What the model gets in that mode:

- **Three meta-tools.** `list_tools` prints the categories, each with a one-line summary and the tool names inside (or one category expanded with parameter signatures). `find_tools` searches names and descriptions and returns the best matches with their signatures. `describe_tool` returns one tool's full JSON schema, wrapped with its `category` and `enabled: true`.
- **The hot set.** `web_search`, `fetch_url`, `get_local_time`, `memory_store` and `open_url` are always sent with full schemas, plus anything already activated in this conversation. The set is capped, so a chatty turn cannot undo the saving.
- **The six `mcp_*` administration tools** (`mcp_list_servers`, `mcp_add_server`, `mcp_remove_server`, `mcp_set_enabled`, `mcp_refresh`, `mcp_authorize`) are also always sent when the platform has them. They are the only way to repair a server that needs authorization, and they are what a user asks for when a server stops working; hiding them behind `find_tools` turned "connect my MCP server" into "Unknown tool". Their category is `mcp`, next to the tools the servers expose.
- **A `## Tool catalogue` section in the system prompt.** One line per category (id, count, summary, names) and the instruction to search and describe before calling. Feature sections (vault, ADB, media, automation) still render from the full enabled set — they describe capabilities that remain reachable through the catalogue, so hiding them would make the prompt lie.

The request and the executor must agree on **one universe of callable names**: the enabled tools plus the three meta-tools, built by `callableTools()` in `MetaTools.kt`. `ToolExecutor`'s default provider is that function, not `getAvailableTools()`. This is not a detail: in 3.21.1 the request carried the meta-tools while the executor looked names up in `getAvailableTools()`, which never contains them, so `list_tools`, `find_tools` and `describe_tool` all answered `Unknown tool` and the lazy path could not be used at all. `ToolCallabilityTest` now asserts the invariant directly — every name a request carries resolves to a runnable tool.

`describe_tool` activates the tool for the rest of the conversation: the executor then accepts the call, and the tool is re-sent with its schema from the next round on. The tool set is re-resolved on every round of the tool loop for exactly this reason — a tool activated mid-turn has to be declared on the very next request, otherwise the message sanitizer strips the model's own call and its result.

A call to a tool that was neither delivered nor described does not run. It comes back as `success: false` with a "was not loaded when this call was made" message, and the refusal also activates the tool: the next round declares it with its schema, so the refusal is not stripped by the message sanitizer and the model can retry successfully instead of seeing its call vanish. That keeps a hallucinated call from reaching a tool the user's request never exposed, while still telling the model what to do next.

Below the threshold nothing changes: the full set goes out exactly as before. The on-device (LiteRT) path always stays eager — the native engine owns its own tool loop and cannot extend the tool list mid-turn, and the user's local tool selection is already the filter there. Tools behind an off master toggle (vault, ADB, media, scheduling, email) are absent from the catalogue entirely, so they cannot be found, described or called.

The token estimate is a plain `characters / 4` over the schema JSON, logged on debug builds as `[Tools] delivery=… enabled=… sent=… tokens≈sent/full`.

### Adding a tool to a category

Categories are derived from the tool's schema name in `composeApp/.../tools/ToolCatalog.kt` (`categoryOf`), not declared per tool: MCP tools are recognised by type, everything else by name family (`vault_*`, `adb_*`, `memory_*`, `*_email`, `*_sms`, anything containing `notification`, and the explicit sets for calendar, media, files, tasks, web and system tools). A new tool lands in the right category automatically when its name follows its family prefix; otherwise it falls into `other` and stays reachable through `find_tools`. Add it to the matching set in that file when the name does not follow a prefix, and cover the discovery path in `ToolDeliveryTest` when the category matters.

## Settings UI

The tools tab in settings displays a responsive grid of toggle cards:

- 3 columns when the screen is at least 800dp wide
- 2 columns when at least 500dp wide
- 1 column on narrow screens

Each card shows the tool name, a short description, and a toggle switch. Clicking anywhere on the card toggles the tool. Cards use a semi-transparent surface variant background (transparent with an outline border in the OLED theme).

The grid sits below the MCP servers section and, on Android, the Skills section (see [skills.md](skills.md)).

Only individually toggleable tools appear in the grid. Tools whose only control is a master toggle in Settings → Agent (memory, scheduling, heartbeat, email, SMS, notifications) are not listed here — they appear and disappear with their feature switch. The same applies to tools gated by a capability rather than a setting: the Android sandbox tools follow the sandbox switch, and desktop's `manage_process` follows the shell switch.

## Chat UI

### Shared pulsing status indicator

The standard chat uses a shared pulsing status indicator that shows:
- A pulsing dot (scale 0.6→1.0, alpha 0.4→1.0, 800ms reverse animation)
- Cycling status text ("Thinking…", "Working…", "Brewing…" rotating every 3 seconds with AnimatedContent fade)
- An optional inline tool summary separated by " · ":
  - **1 tool executing**: shows the tool's display name (e.g., "Thinking… · Learn Memory")
  - **Multiple tools executing**: shows a grouped count (e.g., "Working… · 2 Tools")
  - **No tools**: shows only the cycling status text

The indicator accepts styling parameters (dot size, colors, text style).

### Waiting response row (standard chat)

When loading, a chip appears at the bottom of the chat list containing the pulsing status indicator with surface variant colors, a 16dp dot, and `bodyMedium` text style. The chip uses `animateContentSize` (300ms) for smooth text transitions.

### Interactive mode loading feedback

The interactive-mode top bar shows only the static title — loading is surfaced closer to the user's point of action instead:
- **Clicking a pots-ui action button**: the clicked button keeps its label and pulses (scale/alpha animation) until the response arrives; other buttons in the same message become disabled.
- **First load** (no assistant response yet): a centered waiting row is shown.
- **Typed-and-sent input**: the trailing send icon swaps to a stop icon in the input, as in standard chat.

### Common behavior

- TOOL_EXECUTING entries are not rendered as separate list items
- Completed tool results (TOOL role) are not shown in the UI

## Key Files

| File | Purpose |
|---|---|
| `composeApp/src/commonMain/.../network/tools/Tool.kt` | Tool interface, ToolSchema, ParameterSchema |
| `composeApp/src/commonMain/.../network/tools/ToolInfo.kt` | Display metadata for settings |
| `composeApp/src/commonMain/.../data/ToolExecutor.kt` | Execution, JSON parsing, timeout, truncation |
| `composeApp/src/commonMain/.../data/RemoteDataRepository.kt` | Tool loop (OpenAI-compatible, Responses API, Gemini, Anthropic), parallel execution, context trimming, on-device tool selection |
| `composeApp/src/commonMain/.../data/providers/OpenAIMessages.kt` | OpenAI-compatible message building + tool-call pairing sanitization |
| `composeApp/src/commonMain/.../tools/CommonTools.kt` | Common tool implementations and the cross-platform definition list |
| `composeApp/src/commonMain/.../tools/AgentToolSet.kt` | Shared gating every platform's available-tools list is built from |
| `composeApp/src/commonMain/.../tools/ToolDelivery.kt` | Eager/lazy decision, hot set, token estimate logging |
| `composeApp/src/commonMain/.../tools/ToolCatalog.kt` | Tool categories, `find_tools` ranking, compact catalogue rendering, token estimate |
| `composeApp/src/commonMain/.../tools/MetaTools.kt` | `list_tools`, `find_tools`, `describe_tool` |
| `composeApp/src/commonMain/.../tools/ToolActivation.kt` | Per-conversation delivered/activated sets behind the executor gate |
| `composeApp/src/commonMain/.../data/ChatSystemPromptBuilder.kt` | System prompt sections, including the `## Tool catalogue` index |
| `composeApp/src/commonMain/.../tools/WebSearchTool.kt` | `web_search` |
| `composeApp/src/commonMain/.../tools/FetchUrlTool.kt` | `fetch_url` with private-address and redirect checks |
| `composeApp/src/commonMain/.../tools/ContentSave.kt` | Shared save rules (file names, MIME, note targets, download URL checks) and `download_file_to_downloads` |
| `composeApp/src/androidMain/.../tools/PhotoLibraryTools.kt` | Android `save_to_downloads` (generated content and sandbox copy), `list_downloads`, photo tools |
| `composeApp/src/androidMain/.../tools/DownloadsTools.android.kt` | MediaStore sink shared by the Android save and download tools |
| `composeApp/src/androidMain/.../tools/SaveToNotesTool.kt` | Android `save_to_notes` over the SAF vault |
| `composeApp/src/desktopMain/.../tools/DownloadsTools.desktop.kt` | Desktop `save_to_downloads`, `save_to_notes` and the `~/Downloads/Pots` sink |
| `composeApp/src/commonMain/.../tools/MediaTools.kt` | `generate_image`, `generate_video`, `generate_music`, `generate_speech`, `list_media_models`, `enhance_prompt` |
| `composeApp/src/commonMain/.../media/MediaMinimalDefaults.kt` | Minimal-price/quality opt resolution and route compatibility for the agent media tools |
| `composeApp/src/commonMain/.../tools/SchedulingTools.kt` | `schedule_task`, `list_tasks`, `cancel_task` |
| `composeApp/src/commonMain/.../tools/HeartbeatTools.kt` | `promote_learning` |
| `composeApp/src/commonMain/.../tools/EmailTools.kt` | Email tools |
| `composeApp/src/commonMain/.../tools/SmsTools.kt` | SMS tools (FOSS Android) |
| `composeApp/src/commonMain/.../tools/NotificationTools.kt` | Notification tools (FOSS Android) |
| `composeApp/src/desktopMain/.../Platform.jvm.kt` | Desktop tool gating and definition list |
| `composeApp/src/desktopMain/.../tools/ShellCommandTool.kt` | Desktop host shell tool |
| `composeApp/src/androidMain/.../tools/ShellCommandTool.kt` | Android sandbox shell tool (per-distribution description) |
| `composeApp/src/androidMain/.../tools/SshConfigureHostTool.kt` | `ssh_configure_host` |
| `composeApp/src/androidMain/.../sandbox/PersistentSandboxShell.kt` | Per-conversation persistent bash session and command interruption |
| `composeApp/src/commonMain/.../Platform.kt` | Platform expect declarations for available tools |
| `composeApp/src/androidMain/.../Platform.android.kt` | Android tool gating and the Android definition list |
| `composeApp/src/androidMain/.../tools/SendNotificationTool.kt` | Android notification-posting tool |
| `composeApp/src/androidMain/.../tools/CreateCalendarEventTool.kt` | Android calendar-event tool |
| `composeApp/src/androidMain/.../tools/SetAlarmTool.kt` | Android alarm / countdown-timer tool |
| `composeApp/src/androidMain/.../tools/ContactTools.kt` | `contacts_search`, `contact_create`, `contact_dial` |
| `composeApp/src/commonMain/.../tools/Contacts.kt` | Number normalization, the contact response shape, and the dedup lookup |
| `composeApp/src/androidMain/.../sandbox/LinuxSandboxManager.kt` | Sandbox lifecycle, setup, proot management |
| `composeApp/src/androidMain/.../sandbox/ProotExecutor.kt` | Proot command building and execution |
| `composeApp/src/androidMain/.../linux/` | Shared Linux runtime: distro specs, rootfs download and extraction, installer, proot launcher, guest-path resolution |
| `composeApp/src/commonMain/.../linux/LinuxDistro.kt` | The distributions, their package sets, and their package-manager commands and parsers |
| `composeApp/src/jvmShared/.../tools/ProcessManagerTool.kt` | Process management tool shared by Android and desktop |
| `composeApp/src/desktopMain/.../tools/ProcessManager.kt` | Desktop background process tracking (host processes) |
| `composeApp/src/androidMain/.../tools/ProcessManager.kt` | Android background process tracking (proot sandbox) |
| `composeApp/src/androidMain/.../tools/OpenFileTool.kt` | Open sandbox file in an Android app via FileProvider Intent |
| `composeApp/src/androidMain/.../sandbox/SandboxFiles.kt` | Path translation, MIME resolution, text-vs-binary reads, streamed imports, and the FileProvider open helper — all shared with the file browser |
| `androidApp/src/main/res/xml/file_paths.xml` | FileProvider path config (includes `sandbox-home/`) |
| `composeApp/src/commonMain/.../SandboxController.kt` | Cross-platform sandbox interface |
| `composeApp/src/commonMain/.../ui/sandbox/SandboxTabsContent.kt` | Terminal/Files/Packages sub-tab UI rendered inline inside the chat screen body |
| `composeApp/src/commonMain/.../ui/sandbox/SandboxFileBrowserScreen.kt` | User-facing file browser UI, pointed at either Linux environment |
| `composeApp/src/commonMain/.../ui/sandbox/SandboxFileBrowserViewModel.kt` | State for browsing and editing sandbox files |
| `composeApp/src/commonMain/.../ui/settings/ToolsSettings.kt` | Tools tab: MCP and Skills sections plus the per-tool toggle grid |
| `composeApp/src/androidMain/.../tools/VectorSearchTool.kt` | Android semantic photo/document search tool |
| `composeApp/src/androidMain/.../inference/VectorizationManager.android.kt` | On-device embeddings, incremental photo indexing and private vector storage |
| `composeApp/src/commonMain/.../ui/settings/SandboxSettings.kt` | Linux Sandbox settings card |
| `composeApp/src/commonMain/.../ui/chat/composables/ToolMessage.kt` | Executing/completed UI indicators |
| `composeApp/src/commonMain/.../data/AppSettings.kt` | Tool enabled state persistence |


### Files and photos (Android)

| Tool | Description | Default |
|---|---|---|
| `search_photos` | Search the device photo library by filename | Enabled |
| `import_photo` | Copy a photo from the device library into the sandbox | Enabled |
| `save_to_downloads` | Save generated text (HTML, Markdown, JSON, CSV, code…) or copy a sandbox file into the shared Downloads folder | Enabled |
| `list_downloads` | List files Pots saved to Downloads | Enabled |

These tools use `READ_MEDIA_IMAGES` (or `READ_EXTERNAL_STORAGE` on Android 12 and older) and MediaStore. `save_to_downloads` requires Android 10 or newer.

`vector_search_storage` uses the local embedding model and index described in [vector-search.md](vector-search.md). It returns matching file URIs and similarity scores; the agent should use it first for requests about the user's photos or documents.

### Contacts (Android)

| Tool | Description | Default |
|---|---|---|
| `contacts_search` | Search the phone contacts by a name fragment or a number | Enabled |
| `contact_create` | Create a contact with a name and one number | Enabled |
| `contact_dial` | Open the dialer with a number filled in | Enabled |

All three read and write through `ContactsContract`, which exists since API 5 — well below the app's `minSdk` — so there is no OS-version gate; the runtime `READ_CONTACTS`/`WRITE_CONTACTS` prompt is the only one. The permission row lives in **Settings → Tools**, above the tool list. See [permissions.md](permissions.md).

Privacy rules, enforced by the code rather than by the prompt:

- **No full dumps.** `contacts_search` requires a query (a name fragment or a number) and returns at most 10 matches, each reduced to `id`, `name` and one `phone`. A blank query is refused; there is no "list all contacts" mode. `%` and `_` are escaped in the `LIKE` pattern, so a query made of wildcards matches literal characters instead of the whole address book. When more than 10 contacts match, the answer carries `has_more: true` — the query fetches 11 rows so the flag can actually be raised.
- **Names come from contacts that have a number.** The name search runs over `Phone.CONTENT_URI`, so a contact with no phone number is not found by name. That is deliberate: the tools exist to answer "what is X's number" and to dial.
- **No logging.** Names and numbers are other people's personal data and are never written to logs or error messages.
- **No country guessing.** `+7 (912) 345-67-89`, `8 912 345 67 89` and `89123456789` all normalize to `+79123456789`, but a number without a country code (`9123456789`) is kept as bare digits — guessing a country would store the wrong number.
- **No duplicates.** `contact_create` looks the number up through `PhoneLookup` first; when the contact exists it returns that contact with `created: false` and writes nothing. This is what stops an agent asked three times from leaving three "мама" entries.
- **One batch, not two inserts.** The raw contact and its name/phone rows go through a single `applyBatch`, so a failure can't leave a nameless or numberless contact behind.
- **Dialing is `ACTION_DIAL`.** The number is filled into the system dialer and the call starts only when the user taps it. `CALL_PHONE` is deliberately not declared.

Every tool answers a missing permission with `success: false` and a message the model can act on ("No access to contacts. Ask the user to allow contact access for Pots, then try again.") — after asking for the permission once. A denial never throws.

### Obsidian (Android)

| Tool | Description | Default |
|---|---|---|
| `obsidian_list_notes` | List markdown notes in the configured Obsidian vault | Enabled |
| `obsidian_read_note` | Read a note from the configured Obsidian vault | Enabled |
| `obsidian_write_note` | Create or update a note in the configured Obsidian vault | Enabled |
| `obsidian_search_notes` | Search the vault with a local TF-IDF vector index | Enabled |

The vault is selected in Settings → Tools with the system folder picker, which grants persistent read/write access to that tree. `obsidian_search_notes` builds an in-memory bag-of-words vector index over note chunks and ranks them by cosine similarity; no network or cloud is used. The built-in `obsidian-vault` skill teaches the assistant how to use these tools.
