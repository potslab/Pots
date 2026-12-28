# ADB Agent

**Last verified:** 2026-12-28

Pots can drive Android devices in the local network over ADB: run shell
commands, install and uninstall APKs. It works without root, without a bundled
`adb` binary and without a computer — the pairing handshake (SPAKE2 + TLS) is
implemented in the app itself (`libadb-android`).

Two surfaces exist, and they are deliberately separate:

- **Settings → ADB devices** (Android only) — add, pair, trust and remove
  devices. This is the only place a pairing code is entered.
- **Agent tools** — seven `adb_*` tools the model may call on devices the owner
  has already added. Off by default.

## Turning it on

1. Enable wireless debugging on the target device and open
   «Pair device with pairing code» — the dialog shows a six-digit code, an
   address and a *pairing* port.
2. In Pots: Settings → ADB devices → «Добавить устройство». Enter the connect
   address (`host:port` from the wireless-debugging screen), the pairing port
   from the code dialog, and the six-digit code. «Сопряжение и подключение»
   pairs, marks the device **trusted** and connects.
3. Enable the master switch in Settings → Tools → **ADB devices**. The agent
   now sees the seven tools.

For a TV, a Fire TV, or an Android 10 device without «Wireless debugging» there
is no pairing at all: connect it once over USB from a computer and run
`adb tcpip 5555`. After that the device answers at `host:5555` until it reboots;
add it in Pots by `host:5555` and press «Подключить». Old OS versions that
cannot do this are not supported — there is no fallback path.

Two different «trust» switches exist and must not be confused:

- **«Всегда разрешать с этого компьютера» on the TV** is the TV's own adbd
  accepting this phone's host key. It is answered on the TV and only means the
  TV will not ask again for this key.
- **The «Доверять» switch in Settings → ADB devices** is Pots' flag for whether
  the device may receive changing commands (after the per-action chat
  confirmation). A successful connect — the device accepted our key, by the TV
  «Allow» button or because it already knew the key — sets that flag to trusted
  automatically. A failed connect leaves it untrusted. The switch stays for
  revoking or granting trust by hand.

## What happens on «Подключить»

Every attempt starts with a probe: one `CNXN` on a throwaway socket, three seconds.
A probe never presents a key, so it cannot put a dialog on the device's screen; it
only tells the cases apart — port closed, no route, port open but not ADB, a daemon
waiting for its owner, a daemon that already trusts this phone. The verdict is
logged and shown, so a failure says which one it was instead of «нет связи».

The deadline then follows the verdict. A device that already holds our key gets
15 s; a device that answered `A_AUTH` (it is showing «Allow debugging?») gets two
minutes, because the answer is a person reaching for the remote, not a network
round trip. While that wait runs the device row says «Ждём подтверждения на
устройстве» and a «Отмена» button appears next to «Подключить»; cancelling closes
the transport, which is what takes the prompt off the device's screen. The button
is tied to a live attempt: a «Диагностика» can leave the row in the waiting state,
but nothing is waiting there, so it offers no cancel. A verdict that arrives after
«Отмена» — the blocking socket read cannot be interrupted — belongs to an attempt
nobody is waiting for and is discarded instead of replacing the cancellation.

One attempt at a time, and no automatic retry: AOSP keeps a single prompt in
flight and queues the rest, so a retry while the first dialog is still up only
gives the owner two dialogs to dismiss.

A successful connect records the device as **trusted** (the device accepted this
phone's key: the owner pressed «Allow» on the TV, or it already knew the key); a
failed connect leaves the flag as it was. That is what lets a legacy TV move
from read-only to gated changing commands without flipping the «Доверять» switch
by hand.

`PotsAdb` is the logcat tag (`adb logcat -s PotsAdb`), and the same lines are kept
in a 200-entry ring buffer shown at the bottom of Settings → ADB devices. The
ring is mirrored to `filesDir/adb/adb-log.txt` (last 200 lines, temp-file
rename) and restored at process start, so the previous session stays readable
after a restart or a logcat ring wrap. The log covers the gate too: `confirm
requested` (tool + masked summary), `confirm allowed/denied/timeout/headless`,
`untrusted refusal` and the connect result (`authorized; trusted=true`). Secrets
and pairing codes are never written to it. To collect it: Settings → ADB devices
→ «Лог ADB», `adb_diagnose`, `adb logcat -s PotsAdb`, or pull
`files/adb/adb-log.txt` from the app's private storage.

## Finding a device on the LAN

«Найти в сети» is mDNS, and the library behind it only reports daemons on this
phone's own addresses — it cannot see a TV. «Сканировать LAN (5555)» probes the
/24 this phone sits in, 32 hosts at a time, 300 ms per host for both the TCP
connect and the reply to `CNXN`, cancellable, one scan at a time, private
addresses only. A host is reported only when it answers as an ADB daemon, so a
random service on 5555 is not offered as a device.

## The seven tools

| Tool | What it does | Confirmation |
| --- | --- | --- |
| `adb_list_devices` | Known devices, address, trusted flag, last seen. No network scan. | — |
| `adb_diagnose` | One `CNXN` probe of a device or any `host:port` plus the last ADB log lines: tells «nothing listens», «not ADB», «waits for the owner», «already trusted» apart. | — |
| `adb_connect` | Connect by `device_id`, or by `endpoint` (`host:port`, private LAN only) — an address already in the list reuses that device as it is (id, model, trust), a new one is stored untrusted and becomes trusted once the device accepts the key. | Adding a new address |
| `adb_disconnect` | Close the connection; the device stays in the list. | — |
| `adb_shell` | One shell command, 30 s deadline, last 8 KB of output. | Any non-read-only command |
| `adb_install` | APK from an http(s) URL (downloaded to the app cache, pushed, `pm install -r`) or a path already on the device. | Always |
| `adb_uninstall` | `pm uninstall <package>`; the package id is validated before a socket opens. | Always |

There is no pairing tool, no screenshot tool and no port forwarding in 3.21.

For TV cleanup on top of these tools the app bundles the `android-tv-debloat` skill
(enabled for the «Сисадмин» persona by default, also reachable as `/android-tv-debloat`):
plan by risk tier → owner confirmation → `pm disable-user --user 0` only (never
`pm uninstall --user 0`), HOME and `TvInputService` checks, screensaver repointing, and a
before/after report. See `docs/features/skills.md`.

## Limits, stated honestly

- **`adb_shell` runs as uid 2000 (`shell`), not root.** Root-only paths and
  some `dumpsys` sections are unavailable; the tool description says so and the
  agent is told not to promise them.
- **Local network only.** `adb_connect` refuses any address outside 10/8,
  172.16/12, 192.168/16, fc00::/7 and loopback; there is no internet relay.
- **Foreground only.** There is no foreground service for ADB: sessions live
  while the app process lives, and nothing runs in the background.
- **Untrusted devices are read-only.** A device whose key was never accepted (a
  new `host:port` before its first successful connect, or one the owner turned
  the «Доверять» switch off for) accepts only commands that pass the read-only
  allowlist (`getprop`, `dumpsys`, `ls`, `cat`, `ps`, `id`, `pm list`,
  `settings get`, `date`, `logcat -d`). Anything else is refused before a byte
  reaches the device, and the refusal is logged. After a successful connect on
  a legacy TV (the owner pressed «Allow» on the TV) the device is trusted, so a
  changing command reaches the chat confirmation instead of the read-only
  refusal.
- **Output is cut to the last 8 KB**, with an explicit marker; the model is told
  what it is missing.
- **The mDNS search is not the agent's.** «Найти в сети» asks for the local
  network permission (Android 17+), and it only shows daemons this phone can
  see over mDNS; «Сканировать LAN (5555)» is the search that finds a TV, and any
  other address is added by `host:port`.
- **Switching the master toggle off drops every open session** — the tools
  disappear from the agent's set on the next request.
- **The confirmation is a dialog in the chat.** `AdbGate` publishes the request
  (`AdbGate.pending`), `ChatViewModel` follows it into `pendingAdbConfirm`, and
  the chat screen renders `AdbConfirmDialog`: the tool name, the one-line summary
  with credential-looking values masked, «Разрешить» / «Отклонить». The tool is
  blocked for up to 120 s; «Разрешить» lets it reach the backend, «Отклонить»
  and closing the dialog (back / outside tap) return `denied by user` at once.
  The dialog works in the regular chat and in the Hands-Free/ADB chat mode,
  because they are the same screen. The gate is registered on Android only
  (Koin `adbModule`), so desktop and previews never show it. Headless runs
  (heartbeat, scheduled task) are still refused without a dialog.

## Security notes

- The ADB host key lives in `filesDir/adb/` and is excluded from Android Auto
  Backup and device-to-device transfer: a key that leaves the device in a backup
  is a key an attacker can inherit.
- The pairing code and the key are never printed in a chat reply; the
  confirmation dialog masks credential-looking values (`token=…`,
  `password: …`) in the command it shows, and the gate masks the summary again
  before it is written to the persistent ADB log.
- `filesDir/adb/adb-log.txt` holds only step lines (endpoints, verdicts, gate
  outcomes) — no commands with secrets, no pairing codes — and lives in the same
  backup-excluded `adb/` directory as the host key.
- Headless runs (heartbeat, scheduled task) cannot confirm anything, so every
  gated action fails there by design.

## Acceptance checklist (owner, on a real device)

1. Pair over loopback or LAN: Settings → ADB devices → pairing port + code →
   «Сопряжение и подключение». The device appears as trusted.
2. Enable the master switch, then ask the agent: «выполни `adb_shell id` на
   устройстве». The output must say `uid=2000(shell)` — not root.
3. Install an APK from a URL, then uninstall it by package id. Both actions ask
   for confirmation first.
4. On the target device press «Revoke USB debugging authorizations» (or forget
   the Pots key), then connect again: the app must offer pairing again
   («Устройство просит сопряжение заново»), not report «нет связи».
5. Turn the screen off and on, then repeat step 2: the session must survive a
   screen cycle and re-connect after a device sleep.
6. Turn the master switch off while a session is open: the next `adb_*` call
   must fail because the tools are gone.
7. On a TV over legacy 5555: press «Подключить» once and leave the phone alone.
   The row must say «Ждём подтверждения на устройстве»; after «Разрешить» (with
   «Всегда разрешать с этого компьютера» ticked) it must switch to «Подключено»
   within a few seconds, the device must show as trusted (its «Доверять» switch
   on), and a second connect must not ask again.
8. With that TV connected and trusted, ask the agent for a changing command (for
   example `adb_shell settings put global window_animation_scale 0.5`). The chat
   must show the ADB confirmation dialog with «Разрешить» / «Отклонить».
   «Разрешить» must run the command on the TV and return its output;
   «Отклонить» (or closing the dialog) must return `denied by user` right away,
   not after two minutes. The same command on an untrusted device must still be
   refused as read-only.
9. Ask the agent for `adb_connect` with the endpoint of that TV
   (`endpoint="<tv-ip>:5555"`): there must be no «add a new device»
   confirmation, the device must stay trusted, and no duplicate entry appears in
   Settings → ADB devices.
10. After a failed connection attempt or a denied/confirmed dialog, open
    Settings → ADB devices → «Лог ADB»: the lines `confirm requested`,
    `confirm allowed` / `confirm denied` / `confirm timeout`, `untrusted
    refusal` and `authorized; trusted=true` must be there. Kill and reopen the
    app: the previous session's lines must still be shown; `adb logcat -s
    PotsAdb` must show the same lines while the app runs.
