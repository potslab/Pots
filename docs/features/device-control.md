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
| Agent enrolment (`DeviceAgentProvisioning.enroll` + `AgentIdentityStore`) | done: TTL gates the first acceptance only; restarts keep `did`/`fp` and re-check the anchor |
| Pinned mTLS transport (TLS 1.3, client certificate, certificate pin) | done |
| Device Agent MCP endpoint (dual-era, headers, `resultType`, `Origin`, audit) | done; legacy clients sending `MCP-Protocol-Version` are routed by the header's value; a legacy session expires 30 min after `initialize` (absolute TTL, not idle-refreshed) |
| Desktop agent server (mTLS HttpsServer around the endpoint) | done, LAN-only bind/client guard (`DeviceLanGuard`) |
| Desktop tool set | `device_info`, `exec`, `files_list`, `files_read`, `process_list`, `network_info` |
| Controller-side manager (`DesktopDeviceControlManager`) | done: discovery over pinned mTLS probes, persisted device registry (`~/.pots/device-control`) including the last known tool list per device, enable/disable, forget, tool calls |
| Agent tool integration (`DeviceControlTools` in `buildAgentToolSet`) | done: master toggle `device_control` (off by default), admin tools, and `device_<name>_<tool>` per enabled device whose tool list is known — `discover()` warms that list and the registry persists it, so the remote tools exist right after discovery and still after a restart; destructive tools go through the owner confirmation gate |
| Device sharing server (`DevicePackageServer`) + manifest verifier | done: one-time LAN package with signed manifest and embedded `provisioning.json`; wired to the Settings section via `DeviceControlBridge.shareInstaller(os)` |
| Settings UI «Контроль устройств» | done: new Settings tab (RU/EN) with guide, OS picker (Windows, Linux, Android; macOS deferred), link + QR, share/copy/stop, device list with search/status/capabilities/privilege/enable/forget; platforms without a bridge (Android/iOS/wasm) show only the honest unsupported card — no guide or master-toggle hint there |
| QR code of the download link | done: pure-Kotlin encoder (`ui/qr/QrCode.kt`, byte mode, ECC M, versions 1–10, no native dependency), verified against a reference encoder module for module |
| Master toggle `device_control` in Settings → Tools | done: off by default, added to `getPlatformToolDefinitions()` on desktop; gating covered by a test over the real `buildAgentToolSet` |
| Discovery | pinned TLS probe + concurrent address scan; mDNS query (`DeviceMdnsQuerier`) first when scanning without an explicit host list |
| mDNS advertisement/query (`_pots-agent._tcp.local`) | codec (`MdnsCodec`) + JVM responder/querier; `DeviceAgentRuntime` starts the responder on a LAN bind |
| Installers / signing (MSI, pkg, tar.gz, APK) | not in this change (separate packaging cards); the Settings section shares the provisioned package that the installer consumes |
| Android agent (foreground service, Accessibility, MediaProjection, TV) | not in this change |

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
   `ControllerIdentityStore` (JSON, mode `0600`, never exported; Android Keystore wrapping is a
   platform task for the UI phase).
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

## Package sharing (wired to the Settings section)

`DevicePackageServer` and `DeviceManifestVerifier` publish a chosen artifact under a random
one-time token URL with a short TTL and a manifest signed by the controller key;
`DeviceManifestVerifier` checks the provisioning signature, the manifest signature, the artifact
size and its SHA-256, so a tampered artifact is caught even over plain HTTP. One download is
served exactly once (atomic flag; concurrent GETs get one `200` and one `410`), expired or revoked
tokens answer `410`, unknown tokens `404`. `sharePayload(...)` is the variant whose bytes embed the
provisioning block the manifest commits to.

`DesktopDeviceControlManager.shareInstaller(os)` (also reachable through
`DeviceControlBridge`) publishes a ZIP named `pots-device-agent-<os>-<arch>-provisioning.zip`
containing the signed `provisioning.json` and a short README (data directory per OS, first-start
enrolment, expiry). The returned `DeviceInstallerShare.artifactUrl` is the one-time LAN URL shown
as a link and encoded in the QR code; `manifestUrl` is the signed manifest next to it.

What does **not** exist yet: the OS installers themselves (Windows/Linux self-contained package
with a bundled runtime, the Android agent as a self-contained APK with no root or extra apps, and
signing), and the receiver-side flow that unpacks the package and runs the installer
automatically. Those are separate packaging cards; the Settings section already shares the
provisioned package they will consume. macOS is deferred and is not offered in the picker.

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

Android/iOS/wasm have no controller implementation yet (`createDeviceControlBridge()` returns
`null`, the Koin binding falls back to `UnsupportedDeviceControlBridge`); the Settings tab shows
the honest «not available on this platform» card there.

## Agent runtime and entry point (desktop JVM)

`DeviceAgentRuntime` is the agent's process body: first start reads `provisioning.json` from the
data directory (written by `DeviceAgentRuntime.writeProvisioning` — the installer payload), enrols
the device and stores `agent-identity.json`; later starts reload the identity and re-check the
provisioning anchor only. It then opens the mTLS MCP endpoint, appends tool calls to
`audit.jsonl` and (on a LAN bind) answers mDNS queries. `DeviceAgentMain` is the CLI wrapper:
`pots-device-agent [--data-dir DIR] [--host 0.0.0.0] [--port 47100] [--name NAME] [--no-mdns]`;
the default data directory follows the OS (`%LOCALAPPDATA%\pots-agent`,
`~/Library/Application Support/pots-agent`, `~/.local/share/pots-agent`).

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

- **OS installers** — Windows/Linux self-contained (bundled runtime) and Android as a
  self-contained APK (no root, no extra apps), plus signing (Authenticode, Android signing): the
  Settings section shares the provisioned package (ZIP with `provisioning.json` + README) and the
  signed manifest; producing a real installer that embeds that block and sets up autostart is a
  separate packaging card (`t_a2023b05`). macOS is deferred and not offered in the UI.
- **mDNS responder in a packaged agent**: `MdnsCodec` + `DeviceMdnsResponder`/`DeviceMdnsQuerier`
  exist, the codec is tested and `DeviceAgentRuntime` starts the responder on a LAN bind; the
  responder's socket loop itself is not exercised by `desktopTest` (no guaranteed multicast in
  the test host). Android NSD is part of the Android card.
- **Agent entry point packaging**: `DeviceAgentMain` (JVM) exists (`--data-dir`, `--host`, `--port`,
  `--name`, `--no-mdns`) and reads `provisioning.json` on first start; no launcher script, service
  unit or installer archive is produced yet.
- **Android agent** (foreground service, AccessibilityService, MediaProjection, TV build) and the
  **Android controller side** (`createDeviceControlBridge()` returns `null` there; the Settings tab
  shows the unsupported card and the `device_control` toggle is not offered on Android).
- **mTLS enrollment storage on Android**: `ControllerIdentityStore` and `AgentIdentityStore` are
  0600 files on the JVM; wrapping keys in Android Keystore belongs to the Android phase.
- **Server-side denial-of-service guards**: request body size (1 MiB) and LAN-only bind/client
  checks exist; per-client rate limiting, concurrent-call caps and per-tool server-side timeouts are
  not implemented yet (Phase 3 hardening). Tool `exec` itself has a 1–60 s timeout and a 64 KiB
  output cap.
- **Relay** (out of 3.26): OAuth 2.1 profile per MCP `2026-07-28`, outbound tunnel, E2E payload
  encryption; the identity model above is the invariant it must preserve.

## Open questions (raised on the 3.26 card)

1. Code-signing certificates (Authenticode / Apple Developer) for 3.26 — default until answered:
   unsigned builds with a warning, SHA-256 manifest only.
2. Android agent: APK + Accessibility + MediaProjection without root — default until answered:
   yes, shell only when root/ADB is present, reflected in `device_info.capabilities`.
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
| `composeApp/src/jvmShared/.../devicecontrol/PinnedMtlsTransport.kt` | TLS 1.3 mTLS HTTP transport with certificate pinning |
| `composeApp/src/desktopMain/.../devicecontrol/DeviceAgentServer.kt` | Agent identity, mTLS HTTPS server, provisioning entry point, enrolment store (`AgentIdentityStore`), LAN guard |
| `composeApp/src/desktopMain/.../devicecontrol/DeviceMcpEndpoint.kt` | MCP core: `server/discover`, `tools/list`, `tools/call`, legacy `initialize`, header validation, `resultType` |
| `composeApp/src/desktopMain/.../devicecontrol/DeviceTools.kt` | Tool registry, desktop tools, audit log |
| `composeApp/src/desktopMain/.../devicecontrol/DevicePackageServer.kt` | One-time provisioned installer sharing over LAN |
| `composeApp/src/desktopMain/.../devicecontrol/DeviceDiscovery.kt` | Pinned TLS probe/scan and `DeviceMcpConnector` |
| `composeApp/src/desktopMain/.../devicecontrol/DesktopDeviceControlManager.kt` | Controller-side manager: registry, discovery, connect, call, enable/disable, forget, share |
| `composeApp/src/desktopMain/.../devicecontrol/DeviceMdns.kt` | DNS-SD codec, mDNS responder (agent) and querier (controller) |
| `composeApp/src/desktopMain/.../devicecontrol/DeviceAgentRuntime.kt` | Agent process body (`DeviceAgentRuntime`) and CLI entry point (`DeviceAgentMain`) |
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
