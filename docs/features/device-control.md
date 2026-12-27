# Device Control (Pots 3.26)

**Last verified:** 2026-12-27

"Device control" lets one Pots installation (the phone in the owner's pocket) control other
machines on the local network: Windows, Linux and Android (phone/tablet/TV). Every target
runs a **Pots Device Agent** — an MCP server that speaks the stateless `2026-07-28` revision over
Streamable HTTP, wrapped in mutually authenticated TLS 1.3. An agent is bound to exactly one Pots
installation (the *controller*): another Pots installation neither sees it nor can manage it.
macOS is deferred: the protocol keeps its wire value, but the UI (OS picker, guide, package
sharing) does not offer it yet.

Scope of 3.26: **LAN only**. The identity model (controller key pair, controller-signed client
certificates, pinned agent certificates, signed provisioning) is the part a future relay must
reuse unchanged; no relay, OAuth 2.1 profile or outbound tunnel is implemented here.

## Status on this branch (3.26)

Implemented and covered by `:composeApp:desktopTest`:

| Area | State |
|---|---|
| MCP `2026-07-28` client (`McpClient`) | dual-era: stateless requests + legacy `initialize` fallback; `-32602` on 400 is a legacy signal |
| Controller identity (P-256 key, controller CA cert, `controller_id`) | done, file store with `0600` permissions |
| Provisioning block (signed, TTL, nonce) + manifest (signed, SHA-256 of artifact) | done, verification rejects tampering and expiry |
| Agent enrolment (`DeviceAgentProvisioning.enroll` + `AgentIdentityStore`) | done: the incoming block is always verified in full (signature, anchor, TTL); a repeat from the same controller keeps `did`/`fp`, a valid block from a new controller re-enrols with a fresh identity, and an expired/forged block is rejected without touching the stored identity |
| Pinned mTLS transport (TLS 1.3, client certificate, certificate pin) | done |
| Device Agent MCP endpoint (dual-era, headers, `resultType`, `Origin`, audit) | done; legacy clients sending `MCP-Protocol-Version` are routed by the header's value; a legacy session expires 30 min after `initialize` (absolute TTL, not idle-refreshed) |
| Desktop agent server (mTLS HttpsServer around the endpoint) | done, LAN-only bind/client guard (`DeviceLanGuard`) |
| Desktop tool set | `device_info`, `exec`, `files_list`, `files_read`, `process_list`, `network_info` |
| Controller-side manager (`DesktopDeviceControlManager`) | done: discovery over pinned mTLS probes, persisted device registry (`~/.pots/device-control`) including the last known tool list per device, enable/disable, forget, tool calls |
| Agent tool integration (`DeviceControlTools` in `buildAgentToolSet`) | done: master toggle `device_control` (off by default), admin tools, and `device_<name>_<tool>` per enabled device whose tool list is known — `discover()` warms that list and the registry persists it, so the remote tools exist right after discovery and still after a restart; destructive tools go through the owner confirmation gate |
| Device sharing server (`DevicePackageServer`) + manifest verifier | done: one-time LAN package with signed manifest and embedded `provisioning.json`; wired to the Settings section via `DeviceControlBridge.shareInstaller(os)`; `DeviceProvisionedPackage` wraps the real catalogued installer with a freshly signed provisioning block (Android: APK as-is) |
| Artifact catalog (`DeviceArtifactStore`, `scripts/package-device-agent.sh`) | done: `manifest.json` (os/arch/filename/size/sha256/kind/primary), every read re-checks size and SHA-256 |
| Settings UI «Контроль устройств» | done: new Settings tab (RU/EN) with guide, OS picker (Windows, Linux, Android; macOS deferred), link + QR, share/copy/stop, device list with search/status/capabilities/privilege/enable/forget; platforms without a bridge (iOS/wasm) show only the honest unsupported card |
| QR code of the download link | done: pure-Kotlin encoder (`ui/qr/QrCode.kt`, byte mode, ECC M, versions 1–10, no native dependency), verified against a reference encoder module for module |
| Master toggle `device_control` in Settings → Tools | done: off by default, added to `getPlatformToolDefinitions()` on desktop; gating covered by a test over the real `buildAgentToolSet` |
| Discovery | pinned TLS probe + concurrent address scan; mDNS query (`DeviceMdnsQuerier`) first when scanning without an explicit host list; mDNS query runs on `Dispatchers.IO` |
| mDNS advertisement/query (`_pots-agent._tcp.local`) | codec (`MdnsCodec`) + JVM responder/querier; `DeviceAgentRuntime` starts the responder on a LAN bind |
| Standalone agent module (`:device-agent`) | done: same agent sources compiled without Compose/Ktor into a tiny JVM dist; bundled jlink runtime; `--provisioning FILE`/env |
| Linux packages | done and built locally: tar.gz + .deb with bundled runtime, `install.sh`/`uninstall.sh`, systemd user/system units; tar.gz preserves exec bits |
| Windows package | self-contained zip (bundled Windows jlink runtime + `install.ps1`/`uninstall.ps1`, Scheduled Task autostart); built via cross-jlink; execution checked only in the CI job |
| Android package | the APK built by the Android slice (`t_24e74e19` + full Android agent) is catalogued and served as-is (universal arch); not installed on a device here |
| Android agent (enrolment, foreground service, mTLS socket server, tools, TV entry, boot restore) | done in `androidMain`; initial read-only + root-only `exec` slice accepted; `t_987500c2` adds consent-gated screen/input/apps/clipboard (decision B) — verified by JVM unit tests and loopback mTLS tests, not yet on a physical device |
| Android controller bridge (`createDeviceControlBridge()`) | done: the shared `DeviceControlManager` over the app's files directory; installer sharing stays desktop-only |
| Rate limits and hardening (request/call budgets, response cap, concurrent-call cap, destructive audit) | done on the shared agent core and the controller manager, covered by unit tests |
| macOS packages | deferred (not built, not offered in UI/catalog) |

## Phase 0 findings

- The `2026-07-28` revision was checked against the published specification pages
  (`server/discover`, `basic/versioning`, `basic/transports/streamable-http`, `server/tools`):
  stateless per-request `_meta` (`protocolVersion` and `clientCapabilities` required;
  `clientInfo` recommended), mirrored HTTP headers (`MCP-Protocol-Version`, `Mcp-Method`, and
  `Mcp-Name` on `tools/call`, base64 sentinel for unsafe values), `resultType` mandatory in
  results with absent = `complete` for old servers, `-32020` `HeaderMismatch`,
  `-32022` `UnsupportedProtocolVersionError` listing `supported`, `-32021`
  `MissingRequiredClientCapabilityError`, unknown method → 404 + `-32601`, and server-side
  `Origin` validation (`403`).
- Era detection on HTTP mirrors the spec: try a modern request; a `400`/`404`/`405` **without** a
  recognized modern JSON-RPC error means legacy — fall back to `initialize`; a `400` **with** one
  is modern (follow `supported` on `-32022`). A legacy server answering `server/discover` with
  HTTP 200 and `-32601` is treated as legacy too.
- Agent language: the specification suggested Go; the build host has no Go toolchain, so the
  agent core is implemented in Kotlin on the JVM (shared `McpClient`, shared protocol models,
  same tests as the app). A standalone cross-compiled binary and its installers remain a
  packaging task for a later phase; nothing in the protocol depends on the implementation
  language.
- Key material is ECDSA P-256 (`secp256r1`) rather than Ed25519: P-256 is available from every
  JCA provider on the JVM and on Android without a custom provider for TLS certificates, and the
  spec allows it. TLS certificates are issued with BouncyCastle (`bcpkix`) because `keytool` is
  not available inside an app.

## Identity and trust model

1. On first use the controller generates a random `installation_id` and a P-256 key pair `C`,
   plus a self-signed **controller certificate** (`CN=pots-controller-<first 32 hex of cid>`,
   `CA:true`). `controller_id` (`cid`) = SHA-256 of the public key encoding. Stored in
   `ControllerIdentityStore` (JSON, mode `0600`, never exported). On Android the file lives in
   the app-private files directory (`files/device-control/`); wrapping the controller key with
   Android Keystore is still open, the agent key is already wrapped (see below).
2. A **provisioning block** (`DeviceProvisioning`) carries `installation_id`, `cid`, `C_pub`,
   the controller certificate, `issued_at`, `expires_at` (default 30 min), a random `nonce` and an
   ECDSA signature over the canonical JSON without the signature field. It contains no private
   key material.
3. An installer manifest (`DeviceArtifactManifest`) adds OS/arch/filename/size/SHA-256 of the
   artifact and is signed by the same controller key, so the artifact hash cannot be swapped.
4. On first start (enrolment) the agent verifies the provisioning block in full (version, expiry,
   future skew, `cid == SHA-256(C_pub)`, certificate ↔ key, signature), generates its own P-256 key
   pair and self-signed **server certificate** (`CN=pots-device-<did>`), sees its own `did` and
   computes `fp = SHA-256(certificate DER)`, then stores the key, certificate, accepted block and
   announcement fields in `agent-identity.json` (`0600`). Later starts reload that file and only
   re-check the anchor: the 30-minute provisioning TTL gates the first acceptance, not every restart
   (re-checking it used to stop a healthy agent 30 minutes after install and lose its pin on
   restart).
5. The agent's TLS trust anchor is the controller certificate from its provisioning; the server
   requires client authentication and accepts TLS 1.3 only. The controller presents a client
   certificate signed by `C`; the controller trusts the agent only when the presented server
   certificate hashes to the pinned `fp`.
6. Announcement (`DeviceAnnouncement`, in mDNS TXT and `_meta["io.pots/device"]`): `cid`, `did`,
   `fp`, `os`, `name`, `privilege`, `agent`, `proto`. No secrets; `cid` is an irreversible tag.

Why another Pots cannot manage an agent: it has a different `C`, so the agent rejects its client
certificate during the TLS handshake; and its `cid` does not match, so discovery and
`_meta["io.pots/device"]` reject the record even if a handshake were somehow reached. Spoofing a
`cid` in an announcement is useless without the controller key behind the certificate.

## MCP endpoint

`https://<device>:<port>/mcp` on the agent.

- Modern (`MCP-Protocol-Version: 2026-07-28` header): `_meta` must carry
  `io.modelcontextprotocol/protocolVersion` and `clientCapabilities` (else `400` + `-32602`);
  `MCP-Protocol-Version`, `Mcp-Method` and (for `tools/call`) `Mcp-Name` must match the body
  (else `400` + `-32020`, base64 sentinel decoded before comparison); an unsupported version is
  `400` + `-32022` with `data.supported`. `server/discover`, `tools/list` and `tools/call` return
  `resultType: "complete"` plus `_meta` with `serverInfo` and `io.pots/device`. Unknown methods
  are `404` + `-32601`.
- Legacy (no `MCP-Protocol-Version` header, or the header names a legacy revision such as
  `2025-11-25`): `initialize` returns a result and an `Mcp-Session-Id`; `notifications/initialized`
  → `202`. Legacy revisions oblige the client to repeat the negotiated version in
  `MCP-Protocol-Version` after `initialize`, so the endpoint routes by the header's **value**:
  a supported modern version or a request with modern `_meta` goes to the modern path, a legacy
  version (or no header) to the legacy path, anything else is `400` + `-32022` with
  `data.supported` listing both eras. Legacy sessions are tracked in a `ConcurrentHashMap` and
  expire 30 minutes after `initialize` (absolute TTL, not idle-refreshed); once a legacy session
  exists, a legacy request without a valid `Mcp-Session-Id` is `400` `-32600`. `tools/list`/`tools/call` legacy results carry no
  `resultType`.
- Guards: `GET` → `405`; any `Origin` header → `403` (native clients send none); bodies over
  1 MiB → `413`; the agent binds only to a LAN/loopback address and answers only clients from a
  private/loopback address (`DeviceLanGuard`; a non-LAN bind host is refused at `start()`).
- Hardening: at most `60` requests per `10` seconds per endpoint (`429`, `Retry-After`, JSON-RPC
  `-32029`); at most `4` concurrent `tools/call` executions (the fifth gets `429` `-32029`); a
  response body over `512 KiB` is replaced by a JSON-RPC `-32603` error instead of being sent.
  Every tool call is audited with a `destructive` flag so shell/destructive calls stand out in
  `audit.jsonl`; the controller still asks the owner before calling a destructive or unannotated
  tool (`DeviceToolPolicy`), and the controller itself caps connect/call attempts at `30` per
  `10` seconds (`DeviceControlRateLimitedException`).
- Tools advertise annotations: `readOnlyHint`, `destructiveHint`, `idempotentHint: false`,
  `openWorldHint: false`. The controller's `DeviceToolPolicy` requires owner confirmation for
  anything marked destructive or not explicitly read-only, and for tools whose annotations are
  missing.
- Every tool call is written to the agent's audit log (`DeviceAuditLog`: time, tool, argument
  summary, ok, duration, error; optional JSONL file).

## Tools in this phase

| Tool | Kind | Notes |
|---|---|---|
| `device_info` | read-only | OS, version, arch, host, user, privilege (`user`/`admin`/`root`), capabilities, agent/protocol versions, `did`, `cid` |
| `exec` | destructive | shell command with the agent user's privileges; output (stdout+stderr merged) capped at 64 KiB; timeout 1–60 s; `timed_out`/`truncated` reported honestly |
| `files_list` | read-only | directory listing, ≤ 500 entries |
| `files_read` | read-only | UTF-8 text, ≤ 64 KiB, truncation flag |
| `process_list` | read-only | `ProcessHandle` view, ≤ 500 entries |
| `network_info` | read-only | hostname + interfaces/addresses |

The agent reports the privilege level it actually has (`root` for `user.name == root`, otherwise
`user`; Windows elevation detection arrives with the Windows installer phase) and never claims a
capability it does not expose. Screen capture, input injection, power and installer tools are not
advertised until their OS hooks exist.

### Android tool set (phone / tablet / TV)

The Android agent offers `device_info`, `network_info`, `files_list`, `files_read`,
`process_list` and `exec`, with the same MCP names/annotations as the desktop set — but bounded by
what Android actually allows and honest about it:

| Tool | Android behavior |
|---|---|
| `device_info` | `os: "android"`, release, `sdk_int`, manufacturer/model, arch, host name, `privilege` (`user` unless `su` exists; `user` reports `root` only when `su` does), `capabilities`, and `capabilities_detail` (files sandbox, processes scope, `screen_capture`/`input_control`/`accessibility`/`media_projection` all `false`) |
| `network_info` | hostname + `NetworkInterface` list, same shape as desktop |
| `files_list` / `files_read` | **Scoped Storage**: only the agent's dedicated sandbox `files/device-agent/shared/`; relative paths resolve against that sandbox. Everything else under the app's files directory — `files/device-control/controller-identity.json` (this Pots installation's private key), `files/device-agent/agent-identity.json`, `files/adb/`, `files/vault/` — is refused with the same «Scoped Storage» error; canonical-path check closes `..` traversal, symlink escapes and sibling prefixes |
| `process_list` | own app process plus whatever `/proc` exposes to the app uid; result carries `restricted: true` and a `scope` note |
| `exec` | **only when `su` is present** (`root`); otherwise `capabilities` omits `exec`, `capabilities_detail.exec = false` and a call fails with a clear error telling the owner the agent has no root and ADB is not reachable from inside the app. When root exists: bounded output (64 KiB), timeout 1–60 s, `timed_out`/`truncated` reported |

AccessibilityService input, MediaProjection screen capture, `app_*` and clipboard tools are not
implemented in the initial read-only slice; card `t_987500c2` (decision B) adds them as
consent-gated tools and updates `capabilities_detail` truthfully (true only when the user granted
the consent / enabled the service on the device).

## Package sharing (real artifacts, signed on the wire)

`DevicePackageServer` and `DeviceManifestVerifier` publish a chosen artifact under a random one-time
token URL with a short TTL and a manifest signed by the controller key;
`DeviceManifestVerifier` checks the provisioning signature, the manifest signature, the artifact size
and its SHA-256, so a tampered artifact is caught even over plain HTTP. One download is served
exactly once (atomic flag; concurrent GETs get one `200` and one `410`), expired or revoked tokens
answer `410`, unknown tokens `404`. `sharePayload(...)` is the variant whose bytes embed the
provisioning block the manifest commits to.

`DeviceArtifactStore` reads the packages shipped next to the app
(`~/.pots/device-control/artifacts`, overridable with `POTS_DEVICE_ARTIFACTS_DIR`): `manifest.json`
lists `os`, `arch`, `filename`, `size`, `sha256`, `kind` (`tar.gz`, `deb`, `zip`, `apk`), `primary`
and a note. `find(os)` picks the primary artifact for the OS (`universal` matches any arch, which is
how the Android APK is catalogued); `read()` re-checks size and SHA-256 before any byte is served.

`DesktopDeviceControlManager.shareInstaller(os) -> Result<DeviceInstallerShare>` (through
`DeviceControlBridge`) takes the catalogued package and wraps it with a freshly signed provisioning
block through `DevicePackageServer.sharePayload`:

- **Linux / Windows**: `DeviceProvisionedPackage` builds a ZIP named
  `pots-device-agent-<os>-<arch>-<version>-provisioned.zip` with the unchanged installer payload,
  `provisioning.json`, `README.txt` and a one-step wrapper (`install-from-package.sh` /
  `install-from-package.ps1`) that runs the payload's installer with `--provisioning` /
  `-ProvisioningFile`. The signed manifest commits to the ZIP's SHA-256.
- **Android**: the catalogued APK is served as-is (`os=android`, `arch=universal`) with the
  provisioning block in the signed manifest; the device enrols through the
  `potsdevice://provision?data=...` deep link.
- **macOS**: no artifact is catalogued and `shareInstaller(DeviceOs.MacOS)` fails with a clear
  message; macOS is deferred.

`scripts/package-device-agent.sh` builds the packages, copies them into `dist/device-agent/`,
hashes them and writes `manifest.json`. A live share keeps the artifact bytes in memory until
download or expiry.

## Pots Device Agent distribution (Linux, Windows, Android)

`:device-agent` is a plain Kotlin/JVM module compiling the *same* agent sources as the desktop app
(`DeviceAgentServer`, `DeviceMcpEndpoint`, `DeviceTools`, `DeviceMdns`, `DeviceAgentRuntime`,
`DeviceCrypto`, `DeviceProvisioningVerifier`, `ControllerIdentity`, models) — no copy, no drift.
Its runtime dependencies are kotlin-stdlib, kotlinx-serialization-json, BouncyCastle and a `jlink`
image of `java.base,java.logging,jdk.httpserver,jdk.crypto.ec` (~52 MiB unpacked). **No Java,
Python, Node or VC++ redistributable is required on the target** — the runtime is bundled.

| OS | File | Contents / install |
|---|---|---|
| Linux | `pots-device-agent-<v>-linux-amd64.tar.gz` | `bin/pots-device-agent`, `lib/*.jar`, `runtime/` (jlink), `install.sh`, `uninstall.sh`, systemd units, README/LICENSE; exec bits preserved in the archive |
| Linux | `pots-device-agent-<v>-linux-amd64.deb` | same payload under `/opt/pots-device-agent`, `/usr/bin` symlink, systemd unit, maintainer scripts, `Depends: libc6` |
| Windows | `pots-device-agent-<v>-windows-amd64.zip` | `bin/pots-device-agent.cmd`, `lib/*.jar`, `runtime/` (Windows jlink image), `install.ps1`, `uninstall.ps1`, README/LICENSE; Scheduled Task autostart (SYSTEM or per-user logon) |
| Android | APK from the Android slice (catalogued as `pots-device-agent-android.apk`) | sideload, no root; foreground service + boot receiver + `LEANBACK_LAUNCHER` + `potsdevice://` intent; all dependencies inside the APK |
| macOS | — | deferred in 3.26 (no LaunchAgent/pkg, no catalog entry, not offered in UI) |

- **Linux install**: `./install.sh [--user|--system] [--provisioning FILE] [--prefix DIR] ...`
  installs the bundled runtime, systemd unit (system for root → `privilege=root`, `systemd --user`
  for a normal user → `privilege=user`), never calls sudo; `uninstall.sh [--purge]` removes it.
- **Windows install**: `install.ps1 [-ProvisioningFile FILE] [-User|-System] ...` installs the
  bundled runtime, registers a Scheduled Task at startup/logon and (elevated mode) a firewall rule
  for TCP 47100 on the Private profile; it never elevates itself. In user mode Windows Defender
  Firewall prompts on first start; without the rule the LAN endpoint is unreachable. No mDNS/UDP
  5353 on Windows — discovery uses the `/24` TCP 47100 scan.
- **Android APK**: opt-in foreground service started after a provisioning link is opened; autostart
  after reboot restored only when enrolled and enabled; no root, no external apps/services.
- **Verified locally (Linux host, JDK 21)**: `:device-agent:test` (CLI provisioning, `--version`,
  staged launcher on the bundled runtime, tar.gz exec-bit/plain extraction, loopback run of the
  packaged agent with pinned mTLS `server/discover` + `tools/call device_info`, audit, SIGTERM);
  targeted desktop tests for the catalog, tampered artifacts, provisioned ZIPs and package server;
  Linux tar.gz/deb built and tar.gz installed/extracted/uninstalled in a scratch prefix.
  **Not verified**: Windows execution (zip built via cross-jlink; CI job
  `.github/workflows/device-agent.yml` on `windows-latest` is the native check), real Android
  device/TV behaviour, and `dpkg -i` (dpkg-deb absent on the host; `ar`/control/unit checked).
- **Signing**: unsigned Windows/Linux builds with SHA-256 manifest; catalogued Android APK is the
  debug-signed build; Authenticode / release-key signing is a follow-up (open question 1).

## Settings section «Контроль устройств»

The section is a new Settings tab (`SettingsTab.DeviceControl`, RU/EN strings), available in the
desktop app today and visible everywhere with an honest state:

- Intro card: what the mode does, the three-step guide, and a note that the agent tools stay
  inactive until the master toggle `device_control` is switched on in Settings → Tools.
- Platforms without a bridge (Android, iOS, wasm today): only the «Not available on this platform
  yet» card and no controls — no guide, no toggle hint, no fake list or button that would fail.
- Install the agent card: OS picker (Windows / Linux / Android; macOS is deferred and not offered
  — no macOS hint, string or picker entry), per-OS privilege hint,
  «Show link and QR code» → `shareInstaller(os)` starts the LAN share and the card shows the link,
  the QR code, «Copy link» and «Stop sharing». A link too long for the encoder (over the version-10
  capacity) still shows the link with a clear note instead of a broken QR.
- Devices card: «Find devices on the network» runs `discover()`, a search field filters the
  registry by name/OS/address/privilege/device id, and every row shows name, OS, address,
  privilege, status (enabled / off / tools unknown) and tool count, an enable switch
  (`setEnabled`), expandable details (tool names = capabilities, agent version, fingerprint) and
  «Forget device» (`forget`). Empty registry and empty search results have their own notes.
- Leaving the section stops the current share.

The state helpers `deviceControlDeviceRow(entry)` and `filterDeviceControlRows(rows, query)` are
pure and live in `DeviceControlSettingsState.kt`; the composable content takes plain values and
callbacks (`DeviceControlSettingsContent`), so behaviour tests need neither Koin nor a device.

### Master toggle in Settings → Tools

`DeviceControlTools.toolDefinitions` declares the master toggle `device_control` (off by default,
like ADB) plus the admin tools `device_control_list`, `device_control_discover`,
`device_control_forget` (not separately toggleable, declared for chat name lookup). The desktop
platform adds these definitions to `getPlatformToolDefinitions()`, so the Tools tab draws one
switch with a description and the chat resolves names. `buildAgentToolSet` keeps gating the whole
set — admin tools and every `device_<device>_<tool>` — on
`AppSettings.isToolEnabled(DeviceControlTools.MASTER_ID, defaultEnabled = false)`, so switching the
toggle off removes the remote device tools from the agent as well. `DeviceControlToolsGatingTest`
covers off-by-default, on, off again, an unavailable bridge with the toggle on, and the Tools-tab
definition shape through the real `buildAgentToolSet`.

### QR code

The project had no QR dependency and the task forbids heavy native libraries, so the QR code is a
small pure-Kotlin encoder (`commonMain/.../ui/qr/QrCode.kt`): UTF-8 byte mode, error correction M,
versions 1–10, automatic smallest version and lowest-penalty mask, plus an optional fixed mask for
tests. `QrCodeTest` checks the finder/timing/dark-module structure, the version growth and an exact
module-for-module match against the reference encoder (python `qrcode`) for versions 1, 4, 7 and
10. The link always points at the local `DevicePackageServer` (LAN address, one-time token) — no
internet service is involved.

## Controller side in the app

`DeviceControlBridge` (common) is the seam; `DesktopDeviceControlManager` (JVM) implements it:
it owns the controller identity (`~/.pots/device-control/controller-identity.json`, `0600`), the
device registry (`devices.json`, public fields only), LAN discovery over pinned TLS probes
(default: loopback plus the `/24` of every private IPv4 address, capped at 512 hosts), per-call
pinned mTLS connections, enable/disable and forget. The registry stores the last `tools/list` of
each device (public tool metadata: name, description, input schema, annotations) and `toolsFor`
falls back to it, so the agent's device tools survive an app restart; `discover()` loads the tool
list of every enabled device that has none yet, which is what makes `device_<name>_<tool>` appear
right after the agent runs `device_control_discover`.

`DeviceControlTools` exposes this to the agent through `buildAgentToolSet`, behind the master
toggle `device_control` (off by default, like ADB): administration tools `device_control_list`,
`device_control_discover`, `device_control_forget` (forget asks the owner), plus every tool of every
enabled device as `device_<device>_<tool>`. `DeviceToolPolicy` decides from the agent's own
annotations whether a call needs confirmation: read-only tools run directly, destructive or
unannotated tools ask the owner through `McpGate` and never reach the device when declined. The
device tools are grouped under the `devices` category in `ToolCatalog`. The `device_control`
master toggle lives in `AppSettings.isToolEnabled(DeviceControlTools.MASTER_ID, defaultEnabled =
false)` and is the switch in Settings → Tools (see above).

iOS and wasm have no controller implementation yet (`createDeviceControlBridge()` returns
`null`, the Koin binding falls back to `UnsupportedDeviceControlBridge`); the Settings tab shows
the honest «not available on this platform» card there. Android returns the
shared `DeviceControlManager` stored under the app's files directory (`files/device-control/`):
discovery uses the same mDNS query (best effort — Android needs a Wi-Fi multicast lock, which
this bridge does not hold yet) and falls back to the pinned TLS address scan, the registry and
tool cache are the same code as desktop. The Android bridge does **not** expose
`shareInstaller`: `DevicePackageServer` is built on the JDK HTTP server; sharing installers from
Android is a follow-up.

## Agent runtime and entry point (desktop JVM)

`DeviceAgentRuntime` is the agent's process body: first start reads `provisioning.json` from the
data directory (written by `DeviceAgentRuntime.writeProvisioning` — the installer payload), enrols
the device and stores `agent-identity.json`; later starts reload the identity and re-check the
provisioning anchor only. It then opens the mTLS MCP endpoint, appends tool calls to
`audit.jsonl` and (on a LAN bind) answers mDNS queries. `DeviceAgentMain` is the CLI wrapper:
`pots-device-agent [--data-dir DIR] [--host 0.0.0.0] [--port 47100] [--name NAME] [--no-mdns]`;
the default data directory follows the OS (`%LOCALAPPDATA%\pots-agent`,
`~/Library/Application Support/pots-agent`, `~/.local/share/pots-agent`).

## Android agent (phone / tablet / TV)

The Android agent runs inside the Pots app (`androidMain`, package
`com.pusios.pots.devicecontrol`); the MCP core is the same shared JVM code as desktop — only the
HTTP carrier differs, because Android has no `com.sun.net.httpserver`. `DeviceAgentSocketServer`
serves the identical `DeviceMcpEndpoint` over an `SSLServerSocket` (TLS 1.3, `needClientAuth`,
controller certificate as trust anchor, LAN-only client address check, `Connection: close`).

- **Enrolment**: `AndroidDeviceAgent.enroll(context, input)` accepts the provisioning block as raw
  JSON (a file) or as a `potsdevice://provision?data=<base64url>` link (`DeviceProvisioningLink`;
  QR codes encode the same link). The link is routed by the `potsdevice` intent-filter on
  `MainActivity`, verified off the main thread and enrolled once (`DeviceAgentProvisioning.enroll`).
  The incoming block is **always** verified in full (signature, controller anchor, TTL) before
  anything else: re-opening the same controller's link keeps the stored identity, a valid block
  from a **different** controller re-enrols the device with a fresh identity (lost phone or a
  reinstalled Pots), and an expired or forged block is refused, leaves the stored identity alone
  and lands in `AndroidDeviceAgent.lastError`.
- **Identity storage**: `agent-identity.json` lives in the app-private `files/device-agent/`
  directory. The P-256 private key is sealed with an Android Keystore AES-GCM key
  (`AndroidKeystoreSecretBox`, alias `pots_device_agent_wrap`) before it is written; the sealed
  value carries `sealed:v1:`. Losing the file loses the device identity (re-provision from the
  phone). The device id and TLS fingerprint survive app restarts and the 30-minute provisioning
  TTL (only the anchor is re-checked). The file tools never reach this file: their only root is
  the separate `files/device-agent/shared/` sandbox.
- **Foreground service**: `DeviceAgentService` (`foregroundServiceType="specialUse"`, permission
  `FOREGROUND_SERVICE`, permanent notification in the agent channel, RU/EN strings) starts only
  when an enrolled, enabled identity exists and the device is Android 10+ (TLS 1.3). It binds
  `0.0.0.0:47100`, falls back to an ephemeral port if 47100 is taken, and starts the mDNS
  responder when a LAN IPv4 address exists (holding a Wi-Fi multicast lock). Stopping the service
  closes the port and the responder. Every start command compares the enrolment on disk with the
  one the running server was built for (`agentServingNeedsRestart`: `did`, `fp`, provisioning);
  on a mismatch (re-enrolment to another controller) it stops the old socket server, mDNS
  responder and multicast lock and rebuilds them from the new identity, so a running service
  never keeps serving the previous controller's trust anchor or announcement.
- **Boot restore**: `DeviceAgentBootReceiver` (permission `RECEIVE_BOOT_COMPLETED`) restarts the
  same foreground service on `BOOT_COMPLETED` / `MY_PACKAGE_REPLACED`, only when the agent is
  enrolled and enabled; nothing is escalated.
- **TV**: the manifest declares `android.software.leanback` and `android.hardware.touchscreen` as
  `required="false"` and adds the `LEANBACK_LAUNCHER` category, so the same APK installs and
  appears on an Android TV home screen; the agent is controlled over LAN with no TV keyboard.
- **State for the Settings UI**: `AndroidDeviceAgent.status(context)` returns `DeviceAgentStatus`
  (enrolled, enabled, running, device name, controller id, fingerprint, port, privilege,
  lastError), and `start`/`stop`/`setEnabled`/`forget` are the controls the UI card can call.
- **Not verified on a device**: everything above is covered by JVM unit tests, a loopback mTLS
  round trip of `DeviceAgentSocketServer`, and manifest/string checks; the Keystore wrapping, the
  foreground-service wake-up and boot restore need a real device run.

### Owner's guide (Android)

1. On the controller phone open **Settings → Контроль устройств**, pick **Android** and get the
   provisioning link (QR or shared text) for this Pots installation.
2. On the Android device that should become the agent, install the same Pots APK, open the link
   (or scan the QR): the provisioning block is verified and the device enrols; the persistent
   notification «Агент устройства запущен» confirms the agent is serving.
3. On the controller phone run discovery: the device appears only for the Pots installation that
   issued the link (another Pots installation is refused at TLS). Read-only tools (`device_info`,
   `files_list`, `files_read`, `process_list`, `network_info`) are available directly; `exec`
   requires the owner's confirmation and works only on a rooted device. The file tools see only
   the agent's sandbox `files/device-agent/shared/` (relative paths resolve there); the app's own
   keys and data are never readable.
4. If the controller phone is lost or Pots is reinstalled, issue a new provisioning link from the
   new installation and open it on the agent device: the agent verifies the new block, re-enrols
   with a fresh identity, and the running foreground service rebuilds its server, trust anchor
   and mDNS announcement for that identity. From that point the old installation loses access
   (it no longer holds the controller certificate the agent trusts, and the agent's pinned
   fingerprint changed) — there is no window in which the old controller keeps managing the
   device after the re-enrolment is reported as successful.
5. To revoke the device, forget it on the controller and, on the device, turn the agent off /
   forget it in Settings (or uninstall the app).

## Discovery

`DeviceDiscovery.probe(host, port)` performs a TLS handshake with the controller client
certificate and an accepting trust manager that captures the presented fingerprint, calls
`server/discover`, reads `_meta["io.pots/device"]`, and accepts the record only when `cid` is this
controller's and the captured fingerprint equals the announced (and pinned) `fp`.
`DeviceDiscovery.scan(hosts, port)` probes a list of addresses concurrently — the fallback for
networks where multicast is filtered.

`Discovery` on the desktop manager: without an explicit host list it first sends an mDNS PTR query
for `_pots-agent._tcp.local` (`DeviceMdnsQuerier`, 800 ms), skips records whose `cid` is not ours,
and probes each announced `host:port` with the announced `fp` pinned. If mDNS yields nothing it
falls back to the address scan (loopback plus the `/24` of every private IPv4 address, capped at
512 hosts). `DeviceMdnsResponder` answers PTR queries with PTR + SRV + TXT + A records (no
secrets) and is started by `DeviceAgentRuntime` when the agent binds to a LAN address; the codec
is covered by tests, the socket loop itself is best effort (a host without multicast falls back to
the address scan).

## Not implemented yet (follow-up phases)

- **mDNS responder in a packaged agent**: `MdnsCodec` + `DeviceMdnsResponder`/`DeviceMdnsQuerier`
  exist, the codec is tested and `DeviceAgentRuntime` starts the responder on a LAN bind; the
  responder's socket loop itself is not exercised by `desktopTest` (no guaranteed multicast in
  the test host). Android NSD is part of the Android card.
- **Code signing**: the SHA-256 manifest chain is in place (catalog hashes + controller-signed
  per-share manifest); Authenticode, Apple notarization and release-key Android signing are not —
  the APK in the catalog is the debug-signed build, Windows/Linux builds are unsigned (open
  question 1).
- **Windows MSI/EXE**: 3.26 ships the self-contained zip + `install.ps1` (Scheduled Task autostart).
  An MSI wrapper is not produced yet; `.github/workflows/device-agent.yml` is the native Windows
  check.
- **macOS packages** (`pkg`/LaunchAgent/notarization): deferred out of 3.26.
- **Android agent** accessibility / screen / input tools: the initial read-only slice does not
  include them; card `t_987500c2` (decision B) adds consent-gated `screen_capture` (MediaProjection),
  `input_control` (AccessibilityService), `app_list`/`app_launch`, `clipboard` and truthful
  capabilities. `system_power` and app installation remain follow-ups unless explicitly verified.
- **Android package sharing**: `DevicePackageServer` is desktop-only (JDK HTTP server); serving a
  provisioned APK from a phone and the QR/download UI are not wired.
- **Android controller identity in Keystore**: the controller key is an app-private file on
  Android; wrapping it with Android Keystore (as the agent key already is) is open.
- **Android mDNS via NSD**: the shared `DeviceMdnsQuerier`/`Responder` use multicast sockets; on
  Android they are best effort (the agent service holds a multicast lock, the controller bridge
  does not yet). NSD is the planned Android-native path.
- **Android multi-user / verified boot / foreground-service exemptions**: battery-optimisation
  exemption prompt for the agent is not implemented yet (the app already has the permission for
  the sandbox).
- **Server-side denial-of-service guards**: request body (1 MiB), response body (512 KiB), request
  rate (60/10 s), concurrent tool calls (4) and controller call rate (30/10 s) are in place with
  tests. Per-client (per certificate) buckets and per-tool server-side timeouts are not: `exec`
  has its own 1–60 s timeout and 64 KiB output cap, the other tools are bounded by their list/read
  limits.
- **Relay** (out of 3.26): OAuth 2.1 profile per MCP `2026-07-28`, outbound tunnel, E2E payload
  encryption; the identity model above is the invariant it must preserve.

## Open questions (raised on the 3.26 card)

1. Code-signing certificates (Authenticode / Apple Developer) for 3.26 — default until answered:
   unsigned builds with a warning, SHA-256 manifest only. The Windows package works unsigned
   (SmartScreen warning); the catalogued Android APK is debug-signed.
2. Android agent: APK + Accessibility + MediaProjection without root — **decision B** (Archi):
   3.26 Android-агент полноценный, самодостаточный APK без root и внешних приложений:
   `screen_capture` (MediaProjection с явным согласием), `input_control` (AccessibilityService,
   включается пользователем), `app_list`/`app_launch`, `clipboard`; capability true только после
   согласия/включения сервиса, иначе false. Реализация — карта `t_987500c2`; начальный срез
   read-only + root-only `exec` остаётся основой.
3. Default confirmation policy — default until answered: destructive and shell calls need owner
   confirmation on the controller; "trusted device" full control is an opt-in switch, not the
   default.
4. Relay domain/infrastructure — not needed for 3.26.

## Key Files

| File | Purpose |
|---|---|
| `composeApp/src/commonMain/.../mcp/McpClient.kt` | Dual-era MCP client: stateless `2026-07-28` + legacy fallback, `resultType` guard, `discover()` |
| `composeApp/src/commonMain/.../mcp/McpTransport.kt` | `McpTransport` seam, `McpHttpResponse`, Ktor transport |
| `composeApp/src/commonMain/.../devicecontrol/DeviceControlModels.kt` | Protocol constants, `DeviceOs`, `PrivilegeLevel`, `DeviceProvisioning`, `DeviceAnnouncement`, `DeviceRecord`, `DeviceAuditEntry`, `DeviceArtifactManifest`, `CanonicalJson` |
| `composeApp/src/commonMain/.../devicecontrol/DeviceControlBridge.kt` | Controller-side seam (`DeviceControlBridge`, `DeviceControlEntry`, `DeviceInstallerShare`, `UnsupportedDeviceControlBridge`, `createDeviceControlBridge`) |
| `composeApp/src/commonMain/.../devicecontrol/DeviceControlSettingsState.kt` | Pure Settings view: `DeviceControlDeviceRow`, status rules, search filter |
| `composeApp/src/commonMain/.../devicecontrol/DeviceControlTools.kt` | Agent tools: `device_control_list/discover/forget` + `device_<name>_<tool>` with confirmation policy; Tools-tab definitions |
| `composeApp/src/commonMain/.../ui/settings/DeviceControlSettingsScreen.kt` | Settings tab «Контроль устройств»: guide, OS picker, link + QR, share/copy/stop, device list/search/toggle/forget |
| `composeApp/src/commonMain/.../ui/qr/QrCode.kt` | Pure-Kotlin QR encoder (byte mode, ECC M, versions 1–10) for the LAN link |
| `composeApp/src/commonMain/.../devicecontrol/DeviceToolPolicy.kt` | Confirmation policy from tool annotations |
| `composeApp/src/jvmShared/.../devicecontrol/DeviceCrypto.kt` | P-256 keys, ECDSA sign/verify, X.509 certificate issuance, SHA-256, SSL context |
| `composeApp/src/jvmShared/.../devicecontrol/ControllerIdentity.kt` | Controller identity, client certificate, key store, provisioning/manifest signing, 0600 store |
| `composeApp/src/jvmShared/.../devicecontrol/DeviceProvisioningVerifier.kt` | Provisioning and manifest verification rules |
| `composeApp/src/jvmShared/.../devicecontrol/DeviceProvisioningLink.kt` | Provisioning input: raw JSON or `potsdevice://provision?data=<base64url>` link |
| `composeApp/src/jvmShared/.../devicecontrol/PinnedMtlsTransport.kt` | TLS 1.3 mTLS HTTP transport with certificate pinning |
| `composeApp/src/jvmShared/.../devicecontrol/DeviceAgentIdentity.kt` | `AgentIdentity`, `DeviceAgentProvisioning` (enrolment), `AgentIdentityStore` (optional `DeviceSecretBox` sealing), `DeviceLanGuard` |
| `composeApp/src/jvmShared/.../devicecontrol/DeviceMcpEndpoint.kt` | MCP core: `server/discover`, `tools/list`, `tools/call`, legacy `initialize`, header validation, `resultType`, rate/concurrency/response limits |
| `composeApp/src/jvmShared/.../devicecontrol/DeviceToolRegistry.kt` | `DeviceTool`, `DeviceToolRegistry`, `DeviceAuditLog` |
| `composeApp/src/jvmShared/.../devicecontrol/DeviceRateLimiter.kt` | Sliding-window limiter shared by agent endpoint and controller manager |
| `composeApp/src/jvmShared/.../devicecontrol/DeviceAgentSocketServer.kt` | mTLS `SSLServerSocket` carrier of the endpoint for Android (TLS 1.3, pinning, LAN guard) |
| `composeApp/src/jvmShared/.../devicecontrol/DeviceControlManager.kt` | Shared controller manager: registry, discovery, connect, call, controller-side rate limit |
| `composeApp/src/jvmShared/.../devicecontrol/DeviceDiscovery.kt` | Pinned TLS probe/scan and `DeviceMcpConnector` |
| `composeApp/src/jvmShared/.../devicecontrol/DeviceMdns.kt` | DNS-SD codec, mDNS responder (agent) and querier (controller) |
| `composeApp/src/desktopMain/.../devicecontrol/DeviceAgentServer.kt` | Desktop mTLS HTTPS server (JDK `com.sun.net.httpserver`) |
| `composeApp/src/desktopMain/.../devicecontrol/DeviceTools.kt` | Desktop tool registry and desktop `device_info`/`exec`/`files_*`/`process_list`/`network_info` |
| `composeApp/src/desktopMain/.../devicecontrol/DevicePackageServer.kt` | One-time provisioned installer sharing over LAN (desktop) |
| `composeApp/src/desktopMain/.../devicecontrol/DesktopDeviceControlManager.kt` | Desktop controller manager: shared manager plus installer sharing |
| `composeApp/src/desktopMain/.../devicecontrol/DeviceAgentRuntime.kt` | Desktop agent process body (`DeviceAgentRuntime`) and CLI entry point (`DeviceAgentMain`) |
| `composeApp/src/desktopMain/.../devicecontrol/DeviceArtifactStore.kt` | Artifact catalog (`manifest.json`), `find(os)`/`read()` with size+SHA-256 checks |
| `composeApp/src/desktopMain/.../devicecontrol/DeviceProvisionedPackage.kt` | Wraps a catalogued installer with provisioning into the served ZIP; raw APK for Android |
| `device-agent/build.gradle.kts` | `:device-agent` module: shared agent sources, jar, jlink runtime, tar.gz/deb/Windows zip tasks |
| `device-agent/packaging/linux/` | Launcher, `install.sh`/`uninstall.sh`, systemd units, `make-deb.sh` |
| `device-agent/packaging/windows/` | `pots-device-agent.cmd`, `install.ps1`, `uninstall.ps1` |
| `device-agent/packaging/README.txt` | End-user install/autostart/provisioning notes shipped inside the packages |
| `device-agent/src/test/.../DeviceAgentCliTest.kt` | CLI provisioning, `--version`, staged launcher, tar.gz exec-bit/plain-extraction check, packaged-agent loopback mTLS run |
| `device-agent/src/test/.../DevicePrivilegeTest.kt` | Privilege rules via injected platform/elevation seams; language-independent Windows probe predicate |
| `scripts/package-device-agent.sh` | Builds/copies all artifacts incl. the Android APK and writes `dist/device-agent/manifest.json` |
| `.github/workflows/device-agent.yml` | Manual Linux/Windows runner job (Windows package + installer smoke) |
| `composeApp/src/androidMain/.../devicecontrol/AndroidDeviceTools.kt` | Android tool set: Scoped Storage files, restricted processes, root-only `exec`, honest capabilities |
| `composeApp/src/androidMain/.../devicecontrol/AndroidDeviceAgent.kt` | Android enrolment, Keystore AES-GCM key sealing (`AndroidKeystoreSecretBox`), root runner, status/prefs |
| `composeApp/src/androidMain/.../devicecontrol/DeviceAgentService.kt` | Foreground service (`specialUse`) serving the Android agent with mDNS + multicast lock |
| `composeApp/src/androidMain/.../devicecontrol/DeviceAgentBootReceiver.kt` | Restores the enabled/enrolled agent after reboot / package update |
| `composeApp/src/androidMain/.../devicecontrol/DeviceControlBridge.android.kt` | Android controller bridge (`createDeviceControlBridge()` → shared `DeviceControlManager`) |
| `composeApp/src/desktopTest/.../devicecontrol/DeviceMcpHardeningTest.kt` | Rate limit `429`, concurrency cap, response cap, destructive audit |
| `composeApp/src/desktopTest/.../devicecontrol/DeviceRateLimiterTest.kt` | Sliding-window semantics with a fake clock |
| `composeApp/src/desktopTest/.../devicecontrol/DeviceAgentSocketServerTest.kt` | Loopback mTLS round trip of the Android carrier; foreign controller, wrong pin, plain HTTP refused |
| `composeApp/src/desktopTest/.../devicecontrol/DeviceControlManagerRateLimitTest.kt` | Controller-side call budget and window recovery |
| `composeApp/src/desktopTest/.../devicecontrol/DeviceProvisioningLinkTest.kt` | Provisioning link encode/parse and malformed inputs |
| `androidApp/src/test/.../devicecontrol/AndroidDeviceToolsTest.kt` | Android tool behavior, Scoped Storage traversal/symlink refusals, exec capability honesty |
| `androidApp/src/test/.../devicecontrol/AndroidDeviceAgentStoreTest.kt` | Sealed agent key storage, wrong/unconfigured box, TTL/restart semantics, re-enrolment and the service restart decision |
| `androidApp/src/test/.../devicecontrol/AndroidAgentApiLevelTest.kt` | Static API-level guard on `androidMain` device-control code (no API 33+ calls on the Android 10 agent) |
| `androidApp/src/test/.../devicecontrol/DeviceAgentManifestTest.kt` | Manifest service/receiver/intent-filter/TV entries and RU/EN agent strings |
| `composeApp/src/desktopTest/.../devicecontrol/DeviceMdnsTest.kt` | mDNS query/response wire format round trip and malformed packets |
| `composeApp/src/desktopTest/.../devicecontrol/DeviceAgentRuntimeTest.kt` | Enrollment from `provisioning.json`, restart after TTL, CLI args |
| `composeApp/src/desktopTest/.../devicecontrol/DeviceProvisioningTest.kt` | Signing, expiry, foreign key, store round trip and permissions |
| `composeApp/src/desktopTest/.../devicecontrol/DeviceAgentEnrollmentTest.kt` | Enrolment, restart after TTL keeps `fp`, LAN guard |
| `composeApp/src/desktopTest/.../devicecontrol/DeviceMcpEndpointTest.kt` | Wire-level endpoint rules, annotations, audit, legacy handshake, legacy header routing, session TTL |
| `composeApp/src/desktopTest/.../devicecontrol/DeviceControlPocTest.kt` | Phase 0 PoC: own controller finds and drives the agent; foreign controller and wrong pin are refused |
| `composeApp/src/desktopTest/.../devicecontrol/DevicePackageServerTest.kt` | Manifest verification, one-time download (also concurrent), expiry |
| `composeApp/src/desktopTest/.../devicecontrol/DesktopDeviceControlManagerTest.kt` | Registry persistence, discovery, connect/call, disable, forget, foreign agent invisible |
| `composeApp/src/desktopTest/.../devicecontrol/DeviceControlToolsTest.kt` | Agent tool names, read-only vs gated calls, forget confirmation |
| `composeApp/src/desktopTest/.../devicecontrol/DeviceControlToolsGatingTest.kt` | `device_control` master toggle on/off through the real `buildAgentToolSet`, unavailable bridge, Tools-tab definitions |
| `composeApp/src/desktopTest/.../devicecontrol/DeviceControlSettingsStateTest.kt` | Pure rows, status rule, search (multi-word, case-insensitive, empty, no match), unsupported bridge |
| `composeApp/src/desktopTest/.../devicecontrol/DeviceControlInstallerShareTest.kt` | `shareInstaller(os)` end to end: one-time LAN URL, manifest verification, ZIP `provisioning.json`, stop/new token |
| `composeApp/src/desktopTest/.../ui/settings/DeviceControlSettingsUiTest.kt` | Compose behaviour: unsupported state, empty list, rows/search/toggle/forget, OS picker, share card with link + QR, errors |
| `composeApp/src/desktopTest/.../ui/qr/QrCodeTest.kt` | QR structure and module-for-module match against the reference encoder (v1/v4/v7/v10) |
| `composeApp/src/desktopTest/.../mcp/McpStatelessClientTest.kt` | Client wire shape and era fallback against a loopback stub server |
