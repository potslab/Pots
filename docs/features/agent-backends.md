# Agent Backends

**Last verified:** 2026-11-30

An agent profile runs on a **backend** — the engine that turns conversation into replies and executes tool calls. A profile is no longer bound to the built-in Pots engine: the profile settings offer a backend picker with four engines — **Pots**, **Hermes**, **Pi** and **OpenCode**.

The default never changes underneath you. Every profile — including ones created before backends existed — runs on Pots until you explicitly pick something else, and a profile file saved before the backend field existed reads as Pots too. Local conversation history belongs to the profile, not the engine: switching backends, restarting the app and coming back keeps the same history.

## Pots

The built-in engine running inside the app sandbox. No connection fields — picking Pots always works with nothing to configure. This is what every profile uses by default.

## Hermes

Pots can talk to a [Hermes](https://hermes-agent.nousresearch.com/docs) agent through its `api_server`. Two ways to point a profile at one:

- **Hermes from the sandbox.** When the on-device Linux sandbox has Hermes installed and running, the connection sheet shows the sandbox state as a card — *Not installed* (with an Install action), *Sandbox not ready*, *Not running* (with a Start action), or *Ready* — and the address field fills itself from the sandbox once it is ready. An address typed by hand is never overwritten. A probe (`GET /v1/capabilities`) decides whether the engine reports *Connected* or *Rejected*.
- **An external Hermes.** Any reachable `api_server` address works; login and password are optional (sent as Bearer/Basic). Pointing at an address outside the local device shows a warning that credentials travel in plaintext — use HTTPS or keep it on the loopback network.

The conversation streams over SSE: assistant deltas appear as text, tool progress as reasoning, commentary as text. Permission questions from the engine open a native dialog with the engine's own choices; dismissing the dialog counts as a denial, so a pending approval never hangs forever, and a run can be cancelled (which also stops it on the engine side). A connection that breaks without a terminal event, or thirty seconds of silence, surface as an honest error instead of a frozen chat.

The Hermes session id is remembered by the profile, so an app restart continues the same conversation on the engine side. Switching a profile to another engine and back keeps the session id as long as the address has not changed — a changed address starts a fresh session, while local history stays in place either way.

## Secrets

A Hermes password is stored in the device's secure settings (`backend_secret_<profileId>`), never in the profile file itself: profile files, settings exports and error reports contain no backend secrets. The password field starts empty and is masked; leaving it empty on save keeps the stored key. API errors map to a closed set of messages — 401/403 become "unauthorized" — with no transport details and no silent fallback to Pots.

## Pi and OpenCode

Selectable in the picker and saved with the profile, but **not supported yet**: the sheet shows a "Not supported yet — Pots is used instead" banner, and the profile keeps running on Pots until support arrives.

