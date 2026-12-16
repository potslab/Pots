# pots-publish-sync — GitHub Release → pots.guru

Server-side publisher for the in-app update channel. The app reads only
`https://pots.guru/apps/manifest.json` (schema 1, `pots-guru`), so this
script is the bridge between a published GitHub release and that manifest.

## What it does

1. Fetches `GET /repos/potslab/Pots/releases/latest` (stable, non-draft,
   non-prerelease only — anything else is refused).
2. Selects the supported assets by exact name (`Pots-<ver>-android.apk`,
   `Pots-<ver>-windows.msi`, `Pots-<ver>-linux.{deb,rpm,AppImage,flatpak}`,
   `Pots-<ver>-linux-x86_64.tar.gz`). macOS/iOS assets are never published.
   The APK, MSI and DEB are required — a partial release is refused whole.
3. Downloads into a staging temp dir, checks the size and the SHA-256 from
   the release `digest` field (GitHub computes it server-side; a mismatch
   aborts before anything is published).
4. Verifies the APK certificate with apksigner against the FOSS release
   certificate `74a50246…969c4d`. Anything else aborts.
5. Publishes under an flock: artifacts and notes first (immutable
   versioned names under `apps/downloads/` and `apps/notes/`), then an
   atomic rename of `manifest.json` (previous manifest copied to
   `/root/backups/potsguru-manifest-live-<ver>-<stamp>.json` first) and
   `release.json`. History is preserved (cap 20, newest first); old
   download files are never deleted or overwritten.
6. Idempotent: a release not newer than the live manifest is a no-op; a
   newer release whose `--version-code` is not greater than the live one is
   refused (`stale --version-code`) instead of being silently skipped.

Any failure leaves the live site byte-identical. Rollback = copy the
backup manifest back over `apps/manifest.json` (artifacts are immutable,
so a stale manifest simply stops offering the new version).

## Install on the VPS (root@141.98.85.74)

### apksigner (required — the APK certificate is checked on every sync)

`apk_cert_sha256` looks for `apksigner` in
`$ANDROID_HOME/build-tools/<latest>/apksigner` (`ANDROID_HOME` defaults to
`$HOME/Android/Sdk` — `/root/Android/Sdk` for root — and the systemd unit
sets it explicitly) and falls back to `apksigner` on `PATH`. Install one of
the two:

Option A — Debian/Ubuntu package (no JDK needed, puts `apksigner` on `PATH`,
e.g. `/usr/bin/apksigner`):

```bash
apt-get update && apt-get install -y apksigner
```

Option B — Android SDK build-tools (needs a JDK for `sdkmanager`):

```bash
install -d /root/Android/Sdk
# download commandlinetools-linux-<ver>_latest.zip from
# https://developer.android.com/studio#command-line-tools-only
unzip commandlinetools-linux-*.zip -d /tmp/cmdline
install -d /root/Android/Sdk/cmdline-tools/latest
mv /tmp/cmdline/cmdline-tools/* /root/Android/Sdk/cmdline-tools/latest/
export ANDROID_HOME=/root/Android/Sdk
yes | "$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" --licenses
"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" "build-tools;36.0.0"
# apksigner path: /root/Android/Sdk/build-tools/36.0.0/apksigner
```

The unit ships `Environment=ANDROID_HOME=/root/Android/Sdk`; adjust it if the
SDK lives elsewhere, or comment it out when using the `apt` package.

### Files and timer

```bash
install -d -m 755 /opt/pots-publish-sync
install -m 755 pots_publish_sync.py /opt/pots-publish-sync/
install -m 644 pots-publish-sync.service pots-publish-sync.timer /etc/systemd/system/
sed -i 's/%VERSION_CODE%/<code>/' /etc/systemd/system/pots-publish-sync.service
systemctl daemon-reload
systemctl enable --now pots-publish-sync.timer
```

`--version-code` is the Android versionCode of the release being synced
(`gradle/libs.versions.toml` → `android-versionCode`). The GitHub tag
carries only the version name; the code cannot be derived from it (wrong
scale — see `AppUpdate.compareVersions`). Update it in the unit at every
release together with the tag bump. If it is left stale, the sync refuses a
newer release with `stale --version-code` instead of reporting success.

## Tests

```bash
python3 scripts/pots-publish-sync/tests/test_pots_publish_sync.py
```

Fixture-driven, no network: full publish, repeat no-op, partial release,
checksum mismatch, bad certificate, download failure, dry-run, metadata.
