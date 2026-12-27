# Device Control (Pots 3.26)

**Last verified:** 2026-12-27

"Device control" lets one Pots installation (the phone in the owner's pocket) control other
machines on the local network: Windows, Linux, macOS and Android (phone/tablet/TV). Every target
runs a **Pots Device Agent** — an MCP server that speaks the stateless `2026-07-28` revision over
Streamable HTTP, wrapped in mutually authenticated TLS 1.3. An agent is bound to exactly one Pots
installation (the *controller*): another Pots installation neither sees it nor can manage it.

Scope of 3.26: **LAN only**. The identity model (controller key pair, controller-signed client
certificates, pinned agent certificates, signed provisioning) is the part a future relay must
reuse unchanged; no relay, OAuth 2.1 profile or outbound tunnel is implemented here.

## Status on this branch (3.26)

Implemented and covered by `:composeApp:desktopTest`:

| Area | State |
|---|---|
| MCP `2026-07-28` client (`McpClient`) | dual-era: stateless requests + legacy `initialize` fallback |
| Controller identity (P-256 key, controller CA cert, `controller_id`) | done, file store with `0600` permissions |
| Provisioning block (signed, TTL, nonce) + manifest (signed, SHA-256 of artifact) | done, verification rejects tampering and expiry |
| Pinned mTLS transport (TLS 1.3, client certificate, certificate pin) | done |
| Device Agent MCP endpoint (dual-era, headers, `resultType`, `Origin`, audit) | done |
| Desktop agent server (mTLS HttpsServer around the endpoint) | done |
| Desktop tool set | `device_info`, `exec`, `files_list`, `files_read`, `process_list`, `network_info` |
| Package sharing (one-time token URL + signed manifest, TTL, revoke after download) | done |
| Discovery | TLS probe + concurrent address scan (fallback path); see "Not implemented yet" |
| Settings UI «Контроль устройств» | not in this change |
| Installers / signing (MSI, pkg, tar.gz, APK) | not in this change |
| Android agent (foreground service, Accessibility, MediaProjection, TV) | not in this change |
| mDNS multicast advertisement (`_pots-agent._tcp.local`) | not in this change |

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
4. On first start the agent verifies the provisioning block (version, expiry, future skew,
   `cid == SHA-256(C_pub)`, certificate ↔ key, signature), generates its own P-256 key pair and
   self-signed **server certificate** (`CN=pots-device-<did>`), sees its own `did` and computes
   `fp = SHA-256(certificate DER)`.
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
- Legacy (no `MCP-Protocol-Version` header): `initialize` returns a result and an
  `Mcp-Session-Id`; `notifications/initialized` → `202`; `tools/list`/`tools/call` results carry
  no `resultType`. Unknown session ids are rejected once a legacy session exists.
- Guards: `GET` → `405`; any `Origin` header → `403` (native clients send none); bodies over
  1 MiB → `413`.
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

## Package sharing

`DevicePackageServer` serves a chosen installer to the owner's other device over the LAN: a
random token URL, a short TTL, the signed manifest and the artifact. The manifest is downloaded
first and verified (`DeviceManifestVerifier`: provisioning signature, manifest signature, artifact
size and SHA-256), so a tampered artifact is caught even though the LAN hop is plain HTTP. The
download is one-time and the whole share is revoked after it (`410`); expired tokens answer `410`,
unknown tokens `404`. The QR code in the UI encodes the artifact URL.

## Discovery

`DeviceDiscovery.probe(host, port)` performs a TLS handshake with the controller client
certificate and an accepting trust manager that captures the presented fingerprint, calls
`server/discover`, reads `_meta["io.pots/device"]`, and accepts the record only when `cid` is this
controller's and the captured fingerprint equals the announced (and pinned) `fp`.
`DeviceDiscovery.scan(hosts, port)` probes a list of addresses concurrently — the fallback for
networks where multicast is filtered.

## Not implemented yet (follow-up phases)

- **Settings section** «Контроль устройств»: description, guide, OS dropdown, link + QR, device
  list/search/revoke, enable switch. Not in this change (UI design belongs to the designer role).
- **mDNS multicast** (`_pots-agent._tcp.local`): the TXT model (`DeviceAnnouncement.toTxt` /
  `fromTxt`) and the announcement fields exist; the responder/querier on Android NSD and desktop
  is not written here — until then discovery uses the TLS probe/scan fallback.
- **Installers and signing**: MSI/EXE, pkg/dmg, tar.gz + systemd/LaunchAgent, APK; Authenticode /
  Apple notarization / Android signing; SHA-256 manifest is in place.
- **Android agent** (foreground service, AccessibilityService, MediaProjection, TV build).
- **mTLS enrollment storage on Android**: `ControllerIdentityStore` is a 0600 file on the JVM;
  wrapping the key in Android Keystore belongs to the UI/platform phase.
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
| `composeApp/src/commonMain/.../devicecontrol/DeviceToolPolicy.kt` | Confirmation policy from tool annotations |
| `composeApp/src/jvmShared/.../devicecontrol/DeviceCrypto.kt` | P-256 keys, ECDSA sign/verify, X.509 certificate issuance, SHA-256, SSL context |
| `composeApp/src/jvmShared/.../devicecontrol/ControllerIdentity.kt` | Controller identity, client certificate, key store, provisioning/manifest signing, 0600 store |
| `composeApp/src/jvmShared/.../devicecontrol/DeviceProvisioningVerifier.kt` | Provisioning and manifest verification rules |
| `composeApp/src/jvmShared/.../devicecontrol/PinnedMtlsTransport.kt` | TLS 1.3 mTLS HTTP transport with certificate pinning |
| `composeApp/src/desktopMain/.../devicecontrol/DeviceAgentServer.kt` | Agent identity, mTLS HTTPS server, provisioning entry point |
| `composeApp/src/desktopMain/.../devicecontrol/DeviceMcpEndpoint.kt` | MCP core: `server/discover`, `tools/list`, `tools/call`, legacy `initialize`, header validation, `resultType` |
| `composeApp/src/desktopMain/.../devicecontrol/DeviceTools.kt` | Tool registry, desktop tools, audit log |
| `composeApp/src/desktopMain/.../devicecontrol/DevicePackageServer.kt` | One-time provisioned installer sharing over LAN |
| `composeApp/src/desktopMain/.../devicecontrol/DeviceDiscovery.kt` | Pinned TLS probe/scan and `DeviceMcpConnector` |
| `composeApp/src/desktopTest/.../devicecontrol/DeviceProvisioningTest.kt` | Signing, expiry, foreign key, store round trip and permissions |
| `composeApp/src/desktopTest/.../devicecontrol/DeviceMcpEndpointTest.kt` | Wire-level endpoint rules, annotations, audit, legacy handshake |
| `composeApp/src/desktopTest/.../devicecontrol/DeviceControlPocTest.kt` | Phase 0 PoC: own controller finds and drives the agent; foreign controller and wrong pin are refused |
| `composeApp/src/desktopTest/.../devicecontrol/DevicePackageServerTest.kt` | Manifest verification, one-time download, expiry |
| `composeApp/src/desktopTest/.../mcp/McpStatelessClientTest.kt` | Client wire shape and era fallback against a loopback stub server |
