# App update and onboarding replay

**Last verified:** 2026-12-16

Two deliberate, one-shot actions live in **Settings → Services**, in the card directly under
PotsGame: replaying the first-launch wizard and updating Pots from its own update channel.
Neither runs on its own — an idle settings screen never touches the network and never
downloads anything.

## Where the buttons are

The section is the last card of the Services tab, right after the PotsGame club card. It holds
the «Онбординг» button, the «Обновить приложение» button and, once an update is in flight, the
progress area for that update. Under the update button sits the «Страница релиза» link, which
opens the release page in the browser.

## Onboarding replay

«Онбординг» reopens the first-launch wizard from its first step, whether the user finished it,
skipped it or never saw it. The action reuses the wizard's existing persistence — the same
`DONE` / `STEP` / `FINISHED_STEP` flags the wizard itself writes — so there is no second source
of truth about onboarding state. Because the wizard renders in the empty-chat slot, pressing the
button starts a fresh chat and navigates back to it; the previous conversation stays in history.

## Update source

The channel is the manifest `pots_publish.py` (and the newly added server-side `pots_publish_sync.py`) rewrites on every publish:
`https://pots.guru/apps/manifest.json`. It carries the newest release under `latest` —
`versionName`, the build's own `versionCode`, `notes`, `notesUrl` and one entry per published
file (`os`, `arch`, `format`, `name`, `url`, `sizeBytes`, `sha256`, and `signatureSha256` for
the APK) — plus a `history` tail the app does not read. The notes themselves are not shown in
the app: the «Страница релиза» link under the update button opens the page behind `notesUrl`,
and points at `https://pots.guru/apps/` until a check has found an update to download.

GitHub's `GET /repos/potslab/Pots/releases/latest` is kept only as a fallback and is requested
solely after the manifest request failed (no answer, 404, 5xx, or a body that is not a
manifest). GitHub Releases stopped at v3.21.4: the repository is still up, but new builds are
published on `pots.guru/apps` only, so the fallback is a stale mirror and the manifest is always
the preferred answer. When both channels fail the app reports the manifest's error.

### Version comparison

The comparison is numeric, never lexical: `3.9.0` sorts below `3.13.0`, which a string
comparison gets backwards.

The version names decide first, encoded through the same scheme on both sides —
`major * 1_000_000 + minor * 1_000 + patch`, with minor and patch required to stay below 1000 —
because the release numbering is monotonic and is the one scale both sides always carry. Only
when the names are equal can a build number settle it: the manifest's `versionCode` is compared
with the installed package's own `versionCode` (read through `PackageManager` on Android), which
is what makes a rebuild of the same version name an update. A GitHub tag publishes no build
number, so a fallback release never compares its name-derived stand-in (`3.21.5` → 3021005)
against the APK's real number (234) — that would call every release newer than the app. On
desktop there is no installed build number to read, so the name decides alone.

A local version string that cannot be encoded (a development build, for example) refuses to
compare instead of guessing, and the update reports an unreadable-version error.

### Asset selection

Selection picks one asset for the running OS and CPU family. `os` and `arch` are read from the
manifest entry; for a channel that publishes only file names (GitHub) they are read from the
release job's naming — `Pots-<version>-<os>.<ext>`, plus `Pots-<version>-linux-<arch>.tar.gz`
for the tarball, which carries an architecture token between the OS and the extension. The
container format is ranked from the file name in both cases:

- Android → `.apk`
- Windows → `.msi`
- macOS → `.dmg`
- Linux → the distro's own package first when `/etc/os-release` names the family — `.deb` on
  Debian/Ubuntu, `.rpm` on Fedora/RHEL/openSUSE — then `.AppImage` as the portable fallback,
  then `.flatpak`, `.tar.gz`; on an unrecognised distro (Arch, for example) the order is the
  neutral `.AppImage`, `.deb`, `.rpm`, `.flatpak`, `.tar.gz`. The per-host list comes from
  `hostFormatPreference` (`UpdatePlatform.jvmShared.kt`) feeding `linuxFormatPreference`
  (`AppUpdate.kt`), covered by `LinuxFormatPreferenceTest`.

An asset built for another CPU family is dropped rather than ranked, so an arm64 host never
receives the x86_64 tarball. Names without an architecture token are treated as
architecture-neutral, which matches how the `.deb`, `.rpm`, `.AppImage` and `.flatpak` builds are
published. A release with no build for the running platform reports that instead of falling back
to a foreign container.

## Update flow

The phases the UI reports, in order:

1. **Checking** — the release request. Nothing is downloaded yet.
2. **Downloading** — the asset streams to disk in chunks, with a percentage and a byte/second
   rate. The transfer can be cancelled at any point; a cancelled or failed download deletes its
   partial file.
3. **Unpacking** — only for archive containers (`.tar.gz`, `.zip`, `.flatpak`). The container
   header is validated here, so the app never hands a proxy error page to an installer.
4. **Installing** — the file is handed to the platform installer: the APK package installer on
   Android, the OS handler for `.dmg`/`.msi`/`.deb`/`.rpm`/`.AppImage` on desktop.
5. **Done** — the update needs a restart. When no handler is registered for the container, the
   app says so and points at the saved file instead of pretending the install started.

iOS and the web build cannot self-update — iOS installs through the App Store and the web build
has no filesystem — so the button is disabled there with a one-line explanation.

Before a byte is requested the app checks free space on the target volume, keeping a fixed
headroom above the download size so a full disk cannot swallow the database. A transfer that
lands fewer bytes than the release declares is rejected as incomplete.

## Integrity

What landed on disk is checked against what the channel published, and a file that fails any
check is deleted instead of being handed to the installer:

- the container header must match the file type its name promises, so a proxy error page saved
  as an APK never reaches the package installer;
- the file's SHA-256 must equal the manifest's `sha256` — hashed while streaming, so the file is
  never assembled in memory;
- an APK whose manifest entry carries `signatureSha256` must be signed with the same certificate
  the installed package is signed with (`PackageManager.GET_SIGNING_CERTIFICATES`). A different
  key cannot be installed over this app, and an unreadable local certificate is refused rather
  than trusted.

A GitHub fallback release publishes no checksum, so only the header check applies there.

## Errors

Every failure ends with a concrete next step rather than an exception name: no connection, the
update server limiting requests (wait, or download from pots.guru/apps), release not found,
server error, unreadable response, not enough space, interrupted transfer, corrupted container,
checksum mismatch, APK signed with another key, no build for this platform, and self-update
unsupported. A failed run can be retried from the same button.

## Key Files

| File | Purpose |
|---|---|
| `composeApp/src/commonMain/.../update/AppUpdate.kt` | Manifest and GitHub parsing, numeric version encoding, version comparison, Linux distro format preference (`linuxFormatPreference`), asset selection, container header checks, error taxonomy |
| `composeApp/src/commonMain/.../update/AppUpdateManager.kt` | Channel order (manifest, then GitHub), release check, chunked download with progress, speed, disk-space guard, checksum and signature checks, cancellation |
| `composeApp/src/commonMain/.../update/Sha256.kt` | Streaming SHA-256 in common code, so the manifest checksum works on every target |
| `composeApp/src/commonMain/.../update/UpdatePlatform.kt` | Platform contract: update file sink, host architecture, installed versionCode and signing certificate, installer hand-off |
| `composeApp/src/jvmShared/.../update/UpdatePlatform.jvmShared.kt` | Android/desktop sink, architecture detection, `hostFormatPreference` (reads `/etc/os-release` on Linux) |
| `composeApp/src/desktopMain/.../update/UpdatePlatform.desktop.kt` | No installed build number or certificate on desktop |
| `composeApp/src/androidMain/.../update/UpdatePlatform.android.kt` | Installed `versionCode` and APK signing certificate through `PackageManager` |
| `composeApp/src/desktopMain/.../update/UpdateInstaller.desktop.kt` | Hands the file to the desktop OS handler |
| `composeApp/src/androidMain/.../update/UpdateInstaller.android.kt` | Hands the APK to the package installer through the existing FileProvider opener |
| `composeApp/src/commonMain/.../ui/settings/AppUpdateUiState.kt` | Update phases, the state the settings section renders, and the page the release link opens |
| `composeApp/src/commonMain/.../ui/settings/ServicesSettings.kt` | `AppMaintenanceSection` — the two buttons, the release-page link and the progress area |
| `composeApp/src/commonMain/.../ui/settings/SettingsViewModel.kt` | Drives the check, the download and the installer hand-off |
| `composeApp/src/commonMain/.../ui/chat/ChatViewModel.kt` | `restartOnboarding()` — reopens the wizard on a fresh chat |
| `composeApp/src/commonTest/.../update/` | Mock-HTTP tests: manifest and GitHub parsing, version order, asset selection, channel fallback, checksums, signatures, every error branch |