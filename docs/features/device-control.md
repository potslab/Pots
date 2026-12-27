# Device Control (Pots 3.26)

**Last verified:** 2026-12-27

"Device control" lets one Pots installation (the phone in the owner's pocket) control other
machines on the local network: **Windows, Linux and Android** (phone/tablet/TV). macOS is not
packaged in 3.26 — the protocol still knows the wire value, but no macOS artifact, UI choice or
guide is offered. Every target runs a **Pots Device Agent** — an MCP server that speaks the
stateless `2026-07-28` revision over Streamable HTTP, wrapped in mutually authenticated TLS 1.3.
An agent is bound to exactly one Pots installation (the *controller*): another Pots installation
neither sees it nor can manage it.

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
| Device sharing server (`DevicePackageServer`) + manifest verifier | done; `DeviceProvisionedPackage` wraps the real catalogued installer with a signed provisioning block |
| Artifact catalog (`DeviceArtifactStore`, `scripts/package-device-agent.sh`) | done: `manifest.json` (os/arch/filename/size/sha256), every read re-checks size and SHA-256 |
| Discovery | pinned TLS probe + concurrent address scan; mDNS query (`DeviceMdnsQuerier`) first when scanning without an explicit host list |
| mDNS advertisement/query (`_pots-agent._tcp.local`) | codec (`MdnsCodec`) + JVM responder/querier; `DeviceAgentRuntime` starts the responder on a LAN bind |
| Standalone agent module (`:device-agent`) | done: same agent sources compiled without Compose/Ktor into a tiny JVM dist; bundled jlink runtime; `--provisioning FILE`/env |
| Linux packages | done and built locally: tar.gz + .deb with bundled runtime, `install.sh`/`uninstall.sh`, systemd user/system units |
| Windows package | self-contained zip (bundled Windows jlink runtime + `install.ps1`/`uninstall.ps1`, Scheduled Task autostart); built via cross-jlink, execution verified only in the CI job |
| Android package | the APK built by the Android slice t_24e74e19 is catalogued and served as-is (universal arch); not installed on a device here |
| macOS packages | deferred (not built, not offered in UI/catalog) |
| Settings UI «Контроль устройств» | separate card t_9363d62b; this branch adds the `DeviceInstallerShare`/`shareInstaller(os)` bridge API it calls and `DeviceOs.selectable` (Windows/Linux/Android) |
| Android agent (foreground service, Accessibility, MediaProjection, TV) | separate card t_24e74e19 |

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
  same tests as the app). The packaging answer is a separate `:device-agent` Gradle module that
  compiles the same Kotlin sources against only kotlinx-serialization and BouncyCastle and ships
  a `jlink` runtime image, so no Java has to be installed on the target machine.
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

The agent reports the privilege level it actually has (`root` for `user == root`, `admin` when the
Windows token is elevated or the process runs as SYSTEM, otherwise `user`) and never claims a
capability it does not expose. On Windows elevation is probed locale-independently — `fltmc`
exit code (`0` elevated, `5` denied), then `net session` (`0` vs `2`), then PowerShell
`IsInRole(Administrator)` (`True`/`False`) — because the attribute text of `whoami /groups`
("Group used for deny only") is localized; when no probe answers the agent reports `user`.
Screen capture, input injection, power and installer tools are not advertised until their OS
hooks exist.

## Package sharing (real artifacts, signed on the wire)

`DevicePackageServer` and `DeviceManifestVerifier` publish a chosen artifact under a random one-time
token URL with a short TTL and a manifest signed by the controller key;
`DeviceManifestVerifier` checks the provisioning signature, the manifest signature, the artifact size
and its SHA-256, so a tampered artifact is caught even over plain HTTP. One download is served
exactly once (atomic flag; concurrent GETs get one `200` and one `410`), expired or revoked tokens
answer `410`, unknown tokens `404`.

`DeviceArtifactStore` reads the packages shipped next to the app
(`~/.pots/device-control/artifacts`, overridable with `POTS_DEVICE_ARTIFACTS_DIR`): `manifest.json`
lists `os`, `arch`, `filename`, `size`, `sha256`, `kind` (`tar.gz`, `deb`, `zip`, `apk`), `primary`
and a note. `find(os)` picks the primary artifact for the OS (`universal` matches any arch, which is
how the Android APK is catalogued); `read()` re-checks size and SHA-256 before any byte is served, so
a half-copied or swapped file fails the share instead of reaching the device.

`DesktopDeviceControlManager.shareInstaller(os) -> Result<DeviceInstallerShare>` (reserved in
`DeviceControlBridge` for the Settings screen of t_9363d62b) takes the catalogued package and wraps
it with a freshly signed provisioning block through `DevicePackageServer.sharePayload`:

- **Linux / Windows**: `DeviceProvisionedPackage` builds a ZIP named
  `pots-device-agent-<os>-<arch>-<version>-provisioned.zip` with the unchanged installer payload,
  `provisioning.json`, a `README.txt` and a one-step wrapper (`install-from-package.sh` /
  `install-from-package.ps1`) that runs the payload's own installer with `--provisioning` /
  `-ProvisioningFile`, so installing and autostart stay automatic. The signed manifest commits to
  the ZIP's SHA-256.
- **Android**: the catalogued APK is served as-is (`os=android`, `arch=universal`, size/SHA-256 of the
  APK) with the provisioning block in the signed manifest; the device enrols through the existing
  `potsdevice://provision?data=...` deep link of the Android agent.
- **macOS**: no artifact is catalogued and `shareInstaller(DeviceOs.MacOS)` fails with a clear
  message; macOS is deferred.

`scripts/package-device-agent.sh` is the packaging step: it runs the Gradle tasks, copies the
built files into `dist/device-agent/`, hashes them and writes the `manifest.json` catalog. The
per-share manifest is signed by the controller at runtime (`ControllerIdentity.signManifest`); the
catalog itself carries only checksums of files produced by this repository's build.

A live share keeps the artifact bytes in memory until it is downloaded or expires; the desktop
controller has the headroom for the ~250 MiB Android APK, while an Android controller that shares
large files should stream them (Android slice t_24e74e19).

## Pots Device Agent distribution (Linux, Windows, Android)

`:device-agent` is a plain Kotlin/JVM module that compiles the *same* agent sources as the desktop
app (`DeviceAgentServer`, `DeviceMcpEndpoint`, `DeviceTools`, `DeviceMdns`, `DeviceAgentRuntime`,
`DeviceCrypto`, `DeviceProvisioningVerifier`, `ControllerIdentity`, models) by pointing its source
set at `composeApp` — no copy, no drift. Its only runtime dependencies are kotlin-stdlib,
kotlinx-serialization-json, BouncyCastle (`bcprov`/`bcpkix`/`bcutil`) and a `jlink` image of
`java.base,java.logging,jdk.httpserver,jdk.crypto.ec` (~52 MiB unpacked). No Java, Python, Node or
VC++ redistributable is required on the target.

Artifacts (version from `DeviceAgentRuntime.PACKAGE_VERSION`, currently 3.26.0):

| OS | File | Contents / install |
|---|---|---|
| Linux | `pots-device-agent-<v>-linux-amd64.tar.gz` | `bin/pots-device-agent` launcher, `lib/*.jar`, `runtime/` (jlink), `install.sh`, `uninstall.sh`, `systemd/pots-device-agent{,.user}.service`, README/LICENSE |
| Linux | `pots-device-agent-<v>-linux-amd64.deb` | same payload under `/opt/pots-device-agent`, `/usr/bin/pots-device-agent` symlink, systemd unit, `postinst`/`prerm`/`postrm`, `Depends: libc6` |
| Windows | `pots-device-agent-<v>-windows-amd64.zip` | `bin/pots-device-agent.cmd`, `lib/*.jar`, `runtime/` (Windows jlink image with `java.exe`/`javaw.exe`), `install.ps1`, `uninstall.ps1`, README/LICENSE |
| Android | APK from t_24e74e19 (catalogued as `pots-device-agent-android.apk`) | sideload, no root; foreground service + boot receiver + `LEANBACK_LAUNCHER` + `potsdevice://` intent |

### Installation, autostart, privileges

- **Linux tar.gz**: `./install.sh [--user|--system] [--provisioning FILE] [--prefix DIR]
  [--data-dir DIR] [--unit-dir DIR] [--no-start]`. Without flags the mode follows the effective
  uid: root installs to `/opt/pots-device-agent` with `/var/lib/pots-device-agent` and the system
  unit (`WantedBy=multi-user.target`, runs as root → `privilege=root`); a normal user installs to
  `${XDG_DATA_HOME:-~/.local/share}/pots-device-agent` with data in `pots-agent` and a
  `systemd --user` unit (`WantedBy=default.target`, runs as that user → `privilege=user`). The
  script refuses a `--user` install as root and never calls sudo. `--provisioning FILE` copies the
  block to `<data-dir>/provisioning.json` (`0600`); re-running "enable --now" restarts the agent.
  `uninstall.sh` stops/removes the unit and payload and keeps the data dir unless `--purge` is
  passed. On a host without systemd (or a custom `--unit-dir`) it only stages files and prints how
  to start the agent.
- **Linux .deb**: installs the payload, symlink and system unit; `postinst` enables and starts the
  service only when `/var/lib/pots-device-agent/provisioning.json` already exists, otherwise it
  prints the two commands (copy provisioning, enable). The share wrapper delivers the tar.gz with
  provisioning embedded; the standalone .deb is for manual installs.
- **Windows zip**: `install.ps1 [-ProvisioningFile FILE] [-InstallDir DIR] [-DataDir DIR] [-User]
  [-System] [-NoStart]`. Elevated PowerShell → machine-wide install to
  `%ProgramFiles%\PotsDeviceAgent`, data in `%ProgramData%\pots-agent` (ACL restricted to SYSTEM +
  Administrators), a Scheduled Task `PotsDeviceAgent` at startup running as SYSTEM, and an inbound
  firewall rule for TCP 47100 on the Private profile. Normal user → per-user install under
  `%LOCALAPPDATA%\Programs\pots-device-agent`, data in `%LOCALAPPDATA%\.pots-agent`, Scheduled
  Task at logon running with limited rights (dashboard hidden by `javaw.exe`). The script never
  elevates itself; `-User`/`-System` force the mode when needed. In user mode no firewall rule
  can be added, so the first start of `javaw.exe` triggers the Windows Defender Firewall prompt
  and the LAN endpoint stays unreachable until the user allows it on Private networks. On Windows
  no mDNS/UDP 5353 is opened in either mode (the default profile blocks it): `Pots` discovers LAN
  agents through the `/24` subnet scan on TCP 47100. `uninstall.ps1 [-Purge]` removes the task,
  firewall rule and payload (data kept unless `-Purge`).
- **Android APK**: sideloaded APK; the agent is an opt-in foreground service started after a
  provisioning link is opened; autostart after reboot is restored by `DeviceAgentBootReceiver` only
  when enrolled and enabled. No root, no external apps or services.
- **macOS**: deferred in 3.26 (no LaunchAgent/pkg, no catalog entry, not offered in the picker).

### What was verified locally and what was not

Verified on the build host (Linux, JDK 21) during this change:

- `:device-agent:test` — 10 tests (6 `DeviceAgentCliTest` + 4 `DevicePrivilegeTest`): CLI
  provisioning import/enrolment rules, `--version`, the staged launcher running on the bundled
  `jlink` runtime, the shipped tar.gz carrying exec bits on `install.sh`/`uninstall.sh`/
  `bin/pots-device-agent`/`runtime/bin/*`/`runtime/lib/jspawnhelper` (a plain `tar xzf` yields a
  runnable `./install.sh --help`), and a full loopback run of the **packaged** agent (enrols from
  `--provisioning`, pinned mTLS `server/discover` + `tools/call device_info`, `audit.jsonl`
  written, clean SIGTERM). Privilege rules are exercised through injected platform/elevation
  seams (Unix root/user, Windows elevated/not, SYSTEM account, unverifiable probe → `user`), so
  the suite does not depend on the host OS or on an elevated test runner.
- `:composeApp:desktopTest` targeted filters — `DeviceArtifactStoreTest` (catalog, tampered
  artifact, Android share, Linux/Windows provisioned ZIPs verified through
  `DeviceManifestVerifier`), `DeviceAgentRuntimeTest`, `DevicePackageServerTest`,
  `DesktopDeviceControlManagerTest`.
- Linux tar.gz and .deb were built (~32 MiB each); the tar.gz was extracted, installed with
  `install.sh --user --no-start` into a scratch prefix, the installed launcher started the agent
  (enrolled identity `0600`, listening on loopback), and `uninstall.sh` / `--purge` removed it.
  The .deb's `ar` members, control fields, maintainer script syntax (`sh -n`), unit and extracted
  `/opt` launcher were checked with `ar`/`tar`/`sh -n`; `dpkg-deb` is not installed on the host,
  so a real `dpkg -i` was **not** run.
- Windows zip was **built** on Linux by cross-linking a Windows JDK 21's `jmods` (contains
  `java.exe`/`javaw.exe`, the jars, `install.ps1`/`uninstall.ps1`); it was not executed — no
  Windows host here. `.github/workflows/device-agent.yml` builds it on `windows-latest` and runs
  the installer smoke there when triggered manually.
- Android APK: taken from the t_24e74e19 worktree build (the script prefers
  `../pots-326-dc-android` because an APK built from this packaging branch's base has no
  `DeviceAgentService`). Badging and manifest checked with `aapt2` (minSdk 26, `DeviceAgentService`,
  `DeviceAgentBootReceiver`, `LEANBACK_LAUNCHER`, `potsdevice` scheme, `FOREGROUND_SERVICE_SPECIAL_USE`,
  `RECEIVE_BOOT_COMPLETED`, native libs bundled); signature checked with `apksigner` (APK Signature
  Scheme v2, Android Debug key — unsigned release build per open question 1). Not installed on a
  real device/emulator here.
- Not verified: Windows execution, macOS (not built), real Android device/TV behaviour.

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
false)`; the UI switch that flips it arrives with the Settings section.

Android/iOS/wasm have no controller implementation yet (`createDeviceControlBridge()` returns
`null`, the Koin binding falls back to `UnsupportedDeviceControlBridge`).

## Agent runtime and entry point (desktop JVM, shared with :device-agent)

`DeviceAgentRuntime` is the agent's process body: first start reads `provisioning.json` from the
data directory (written by `DeviceAgentRuntime.writeProvisioning` or imported from an installer
payload with `importProvisioning`), enrols the device and stores `agent-identity.json`; later
starts reload the identity and re-check the provisioning anchor only. It then opens the mTLS MCP
endpoint, appends tool calls to `audit.jsonl` and (on a LAN bind) answers mDNS queries.
`DeviceAgentMain` is the CLI wrapper:
`pots-device-agent [--data-dir DIR] [--provisioning FILE] [--host 0.0.0.0] [--port 47100]
[--name NAME] [--no-mdns] [--version]`. The same knobs are read from `POTS_AGENT_DATA_DIR`,
`POTS_AGENT_PROVISIONING`, `POTS_AGENT_HOST`, `POTS_AGENT_PORT`, `POTS_AGENT_NAME`,
`POTS_AGENT_NO_MDNS=1`; the default data directory follows the OS (`%LOCALAPPDATA%\.pots-agent`,
`~/.local/share/pots-agent`; `~/Library/Application Support/pots-agent` remains for the deferred
macOS build). A rejected provisioning block exits with code 2 and one clear stderr line, so the
service manager logs something useful instead of a stack trace. `--provisioning FILE` is imported
only while the data directory has no `agent-identity.json`: an enrolled agent keeps its identity
and pin across reinstall attempts.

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

- **Settings section** «Контроль устройств»: lives in card t_9363d62b (description, guide, OS
  dropdown, QR, device list/search/revoke, enable switch). This branch provides the bridge API it
  consumes (`DeviceInstallerShare`, `shareInstaller(os)`, `stopSharing()`) and `DeviceOs.selectable`
  (Windows/Linux/Android; macOS hidden).
- **mDNS responder in a packaged agent**: `MdnsCodec` + `DeviceMdnsResponder`/`DeviceMdnsQuerier`
  exist, the codec is tested and `DeviceAgentRuntime` starts the responder on a LAN bind; the
  responder's socket loop itself is not exercised by `desktopTest` (no guaranteed multicast in
  the test host). Android NSD is part of the Android card.
- **Code signing**: the SHA-256 manifest chain is in place (catalog hashes + controller-signed
  per-share manifest); Authenticode, Apple notarization and release-key Android signing are not —
  the APK in the catalog is the debug-signed build of t_24e74e19, Windows/Linux builds are
  unsigned (open question 1).
- **Windows MSI/EXE**: 3.26 ships the self-contained zip + `install.ps1` (Scheduled Task
  autostart). An MSI wrapper is not produced yet; `.github/workflows/device-agent.yml` is the
  native Windows check.
- **macOS packages** (`pkg`/LaunchAgent/notarization): deferred out of 3.26.
- **Android agent** internals (AccessibilityService, MediaProjection, TV build) and the
  **Android controller side** (`createDeviceControlBridge()` returns `null` there) are the card
  t_24e74e19; this branch only catalogues and serves its APK.
- **mTLS enrollment storage on Android**: `ControllerIdentityStore` and `AgentIdentityStore` are
  0600 files on the JVM; wrapping keys in Android Keystore belongs to the Android phase.
- **Server-side denial-of-service guards**: request body size (1 MiB) and LAN-only bind/client
  checks exist; per-client rate limiting, concurrent-call caps and per-tool server-side timeouts are
  part of the Android/hardening card. Tool `exec` itself has a 1–60 s timeout and a 64 KiB
  output cap.
- **Relay** (out of 3.26): OAuth 2.1 profile per MCP `2026-07-28`, outbound tunnel, E2E payload
  encryption; the identity model above is the invariant it must preserve.

## Open questions (raised on the 3.26 card)

1. Code-signing certificates (Authenticode / Apple Developer) for 3.26 — default until answered:
   unsigned builds with a warning, SHA-256 manifest only. The Windows installer works unsigned
   (SmartScreen warning), the catalogued Android APK is debug-signed.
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
| `composeApp/src/commonMain/.../devicecontrol/DeviceControlBridge.kt` | Controller-side seam (`DeviceControlBridge`, `DeviceControlEntry`, `UnsupportedDeviceControlBridge`, `createDeviceControlBridge`) |
| `composeApp/src/commonMain/.../devicecontrol/DeviceControlTools.kt` | Agent tools: `device_control_list/discover/forget` + `device_<name>_<tool>` with confirmation policy |
| `composeApp/src/commonMain/.../devicecontrol/DeviceToolPolicy.kt` | Confirmation policy from tool annotations |
| `composeApp/src/jvmShared/.../devicecontrol/DeviceCrypto.kt` | P-256 keys, ECDSA sign/verify, X.509 certificate issuance, SHA-256, SSL context |
| `composeApp/src/jvmShared/.../devicecontrol/ControllerIdentity.kt` | Controller identity, client certificate, key store, provisioning/manifest signing, 0600 store |
| `composeApp/src/jvmShared/.../devicecontrol/DeviceProvisioningVerifier.kt` | Provisioning and manifest verification rules |
| `composeApp/src/jvmShared/.../devicecontrol/PinnedMtlsTransport.kt` | TLS 1.3 mTLS HTTP transport with certificate pinning |
| `composeApp/src/desktopMain/.../devicecontrol/DeviceAgentServer.kt` | Agent identity, mTLS HTTPS server, provisioning entry point, enrolment store (`AgentIdentityStore`), LAN guard |
| `composeApp/src/desktopMain/.../devicecontrol/DeviceMcpEndpoint.kt` | MCP core: `server/discover`, `tools/list`, `tools/call`, legacy `initialize`, header validation, `resultType` |
| `composeApp/src/desktopMain/.../devicecontrol/DeviceTools.kt` | Tool registry, desktop tools, audit log |
| `composeApp/src/desktopMain/.../devicecontrol/DevicePackageServer.kt` | One-time provisioned package sharing over LAN (`share`, `sharePayload`) |
| `composeApp/src/desktopMain/.../devicecontrol/DeviceArtifactStore.kt` | Artifact catalog (`manifest.json`), `find(os)`/`read()` with size+SHA-256 checks |
| `composeApp/src/desktopMain/.../devicecontrol/DeviceProvisionedPackage.kt` | Wraps a catalogued installer with provisioning into the served ZIP; raw APK for Android |
| `composeApp/src/desktopMain/.../devicecontrol/DeviceDiscovery.kt` | Pinned TLS probe/scan and `DeviceMcpConnector` |
| `composeApp/src/desktopMain/.../devicecontrol/DesktopDeviceControlManager.kt` | Controller-side manager: registry, discovery, connect, call, enable/disable, forget, share |
| `composeApp/src/desktopMain/.../devicecontrol/DeviceMdns.kt` | DNS-SD codec, mDNS responder (agent) and querier (controller) |
| `composeApp/src/desktopMain/.../devicecontrol/DeviceAgentRuntime.kt` | Agent process body (`DeviceAgentRuntime`) and CLI entry point (`DeviceAgentMain`) |
| `device-agent/build.gradle.kts` | `:device-agent` module: shared agent sources, jar, jlink runtime, tar.gz/deb/Windows zip tasks |
| `device-agent/packaging/linux/` | Launcher, `install.sh`/`uninstall.sh`, systemd units, `make-deb.sh` |
| `device-agent/packaging/windows/` | `pots-device-agent.cmd`, `install.ps1`, `uninstall.ps1` |
| `device-agent/packaging/README.txt` | End-user install/autostart/provisioning notes shipped inside the packages |
| `device-agent/src/test/.../DeviceAgentCliTest.kt` | CLI provisioning, `--version`, staged launcher, tar.gz exec-bit/plain-extraction check, packaged-agent loopback mTLS run |
| `device-agent/src/test/.../DevicePrivilegeTest.kt` | Privilege rules via injected platform/elevation seams (root/user, Windows elevated vs not, SYSTEM, unverifiable probe); language-independent probe predicate |
| `scripts/package-device-agent.sh` | Builds/copies all artifacts incl. the Android APK and writes `dist/device-agent/manifest.json` |
| `.github/workflows/device-agent.yml` | Manual Linux/Windows runner job (Windows package + installer smoke) |
| `composeApp/src/desktopTest/.../devicecontrol/DeviceArtifactStoreTest.kt` | Catalog, tampered artifact, Android/Linux/Windows shares through `DeviceManifestVerifier` |
| `composeApp/src/desktopTest/.../devicecontrol/DeviceMdnsTest.kt` | mDNS query/response wire format round trip and malformed packets |
| `composeApp/src/desktopTest/.../devicecontrol/DeviceAgentRuntimeTest.kt` | Enrollment from `provisioning.json`, restart after TTL, CLI args |
| `composeApp/src/desktopTest/.../devicecontrol/DeviceProvisioningTest.kt` | Signing, expiry, foreign key, store round trip and permissions |
| `composeApp/src/desktopTest/.../devicecontrol/DeviceAgentEnrollmentTest.kt` | Enrolment, restart after TTL keeps `fp`, LAN guard |
| `composeApp/src/desktopTest/.../devicecontrol/DeviceMcpEndpointTest.kt` | Wire-level endpoint rules, annotations, audit, legacy handshake, legacy header routing, session TTL |
| `composeApp/src/desktopTest/.../devicecontrol/DeviceControlPocTest.kt` | Phase 0 PoC: own controller finds and drives the agent; foreign controller and wrong pin are refused |
| `composeApp/src/desktopTest/.../devicecontrol/DevicePackageServerTest.kt` | Manifest verification, one-time download (also concurrent), expiry |
| `composeApp/src/desktopTest/.../devicecontrol/DesktopDeviceControlManagerTest.kt` | Registry persistence, discovery, connect/call, disable, forget, foreign agent invisible |
| `composeApp/src/desktopTest/.../devicecontrol/DeviceControlToolsTest.kt` | Agent tool names, read-only vs gated calls, forget confirmation |
| `composeApp/src/desktopTest/.../mcp/McpStatelessClientTest.kt` | Client wire shape and era fallback against a loopback stub server |
