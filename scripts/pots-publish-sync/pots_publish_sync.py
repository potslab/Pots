#!/usr/bin/env python3
"""Sync the latest published GitHub release of potslab/Pots onto pots.guru.

Runs on the VPS (see pots-publish-sync.service/.timer next to this file):
discovers the newest stable release, downloads the Android/Linux/Windows
assets into a staging dir, verifies size + SHA-256 against the release
digests and the APK certificate, then publishes atomically (artifacts and
notes first, manifest last) under a lock. Any failure leaves the live site
byte-identical; the previous manifest is kept as a timestamped backup.

The manifest schema is the one pots_publish.py has always written:
schema=1, channel=pots-guru, latest + history, immutable old download
names, Android signatureSha256 = the FOSS release certificate.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import urllib.request
from datetime import datetime, timezone

REPO = os.environ.get("POTS_RELEASE_REPO", "potslab/Pots")
API_URL = f"https://api.github.com/repos/{REPO}/releases/latest"
WEBROOT = os.environ.get("POTS_WEBROOT", "/var/www/potsguru/apps")
BACKUP_DIR = os.environ.get("POTS_BACKUP_DIR", "/root/backups")
EXPECTED_CERT = "74a50246d414fca6bb323af8814419c3a8e239ea778be6d0e50f132a8b969c4d"
HISTORY_LIMIT = 20
LOCK_NAME = ".pots-publish.lock"

# name suffix -> (os, arch or None, format). Arch is read from the manifest
# side in the app parser too; the tarball is the only name carrying a token.
SUFFIXES = [
    ("-android.apk", "android", "arm64", "apk"),
    ("-windows.msi", "windows", "x64", "msi"),
    ("-linux-x86_64.tar.gz", "linux", "x64", "tar.gz"),
    ("-linux.deb", "linux", "x64", "deb"),
    ("-linux.rpm", "linux", "x64", "rpm"),
    ("-linux.AppImage", "linux", "x64", "AppImage"),
    ("-linux.flatpak", "linux", "x64", "flatpak"),
]
REQUIRED_PREFIXES = ("Pots-%s-android.apk", "Pots-%s-windows.msi", "Pots-%s-linux.deb")
VERSION_RE = re.compile(r"^\d+\.\d+\.\d+$")


class SyncError(Exception):
    pass


def sha256(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def download(url: str, dest: str) -> None:
    req = urllib.request.Request(url, headers={"User-Agent": "pots-publish-sync/1.0"})
    with urllib.request.urlopen(req, timeout=600) as r, open(dest, "wb") as f:
        shutil.copyfileobj(r, f, 1 << 20)


def log(msg: str) -> None:
    print(f"[pots-publish-sync] {msg}", flush=True)


def select_assets(release: dict, version: str) -> list[dict]:
    """Validate a GitHub release payload; return the supported assets only."""
    if release.get("draft") or release.get("prerelease"):
        raise SyncError("release is draft/prerelease — refused")
    tag = (release.get("tag_name") or "").strip()
    if tag != f"v{version}":
        raise SyncError(f"tag {tag!r} does not match version {version!r}")
    prefix = f"Pots-{version}"
    picked = []
    for a in release.get("assets") or []:
        name = a.get("name") or ""
        if "/" in name or "\\" in name or name.startswith("."):
            raise SyncError(f"unsafe asset name: {name!r}")
        matched = None
        for suffix, os_, arch, fmt in SUFFIXES:
            if name == prefix + suffix:
                matched = (os_, arch, fmt)
                break
        if matched is None:
            continue  # macOS dmg, SHA256SUMS and everything else: not published to pots.guru
        digest = (a.get("digest") or "").strip()
        if not digest.startswith("sha256:") or len(digest) != 7 + 64:
            raise SyncError(f"{name}: no trustworthy sha256 digest in release metadata")
        picked.append({
            "name": name,
            "url": a.get("browser_download_url") or "",
            "expected_sha256": digest[7:].lower(),
            "expected_size": int(a.get("size") or 0),
            "os": matched[0],
            "arch": matched[1],
            "format": matched[2],
        })
    names = {p["name"] for p in picked}
    for req in REQUIRED_PREFIXES:
        if req % version not in names:
            raise SyncError(f"partial release: missing {req % version}")
    for p in picked:
        if not p["url"].startswith("https://"):
            raise SyncError(f"{p['name']}: download url is not https")
    return picked


def apk_cert_sha256(path: str) -> str:
    """Certificate SHA-256 of an APK via apksigner (VPS) — injected in tests."""
    sdk = os.environ.get("ANDROID_HOME") or os.path.expanduser("~/Android/Sdk")
    bt = os.path.join(sdk, "build-tools")
    apksigner = None
    if os.path.isdir(bt):
        versions = sorted(os.listdir(bt), key=lambda v: [int(x) for x in re.findall(r"\d+", v)])
        if versions:
            apksigner = os.path.join(bt, versions[-1], "apksigner")
    if not apksigner or not os.path.isfile(apksigner):
        apksigner = shutil.which("apksigner")
    if not apksigner:
        raise SyncError("apksigner not found: install Android build-tools (see README) or apksigner in PATH")
    r = subprocess.run([apksigner, "verify", "--print-certs", path], capture_output=True, text=True)
    m = re.search(r"SHA-256 digest:\s*([0-9a-f]{64})", r.stdout)
    if r.returncode != 0 or not m:
        raise SyncError(f"apksigner could not read certificate:\n{r.stdout}\n{r.stderr}")
    return m.group(1)


def read_manifest(webroot: str) -> dict | None:
    path = os.path.join(webroot, "manifest.json")
    if not os.path.isfile(path):
        return None
    with open(path, encoding="utf-8") as f:
        return json.load(f)


def build_entry(release: dict, version: str, version_code: int, picked: list[dict],
                staged: dict[str, str], cert_of) -> tuple[dict, str]:
    assets = []
    for p in picked:
        path = staged[p["name"]]
        size = os.path.getsize(path)
        if p["expected_size"] and size != p["expected_size"]:
            raise SyncError(f"{p['name']}: size {size} != release size {p['expected_size']}")
        digest = sha256(path)
        if digest != p["expected_sha256"]:
            raise SyncError(f"{p['name']}: sha256 mismatch (got {digest[:16]}…, release says {p['expected_sha256'][:16]}…)")
        asset = {
            "os": p["os"],
            "arch": p["arch"],
            "format": p["format"],
            "name": p["name"],
            "url": f"https://pots.guru/apps/downloads/{p['name']}",
            "sizeBytes": size,
            "sha256": digest,
        }
        if p["format"] == "apk":
            cert = cert_of(path)
            if cert != EXPECTED_CERT:
                raise SyncError(f"APK certificate mismatch: got {cert}, expected {EXPECTED_CERT}")
            asset["signatureSha256"] = cert
        assets.append(asset)
    assets.sort(key=lambda a: (a["os"], a["format"], a["name"]))
    body = (release.get("body") or "").strip()
    first_line = next((ln.strip("# ").strip() for ln in body.splitlines() if ln.strip()), f"Pots v{version}")
    released_at = (release.get("published_at") or "").strip() or datetime.now(timezone.utc).replace(microsecond=0).isoformat().replace("+00:00", "Z")
    return {
        "versionName": version,
        "versionCode": version_code,
        "releasedAt": released_at,
        "notes": first_line[:300],
        "notesUrl": f"https://pots.guru/apps/notes/{version}.md",
        "assets": assets,
    }, body


def _version_tuple(version: str) -> tuple[int, int, int] | None:
    if not VERSION_RE.fullmatch(version or ""):
        return None
    major, minor, patch = (int(part) for part in version.split("."))
    return major, minor, patch


def sync_release(release: dict, version_code: int, downloader, cert_of,
                 webroot: str, dry_run: bool = False, backup_dir: str = BACKUP_DIR) -> dict:
    tag = (release.get("tag_name") or "").strip()
    version = tag[1:] if tag.startswith("v") else tag
    if not VERSION_RE.fullmatch(version):
        raise SyncError(f"bad version in tag: {tag!r}")
    picked = select_assets(release, version)

    old = read_manifest(webroot)
    old_latest = (old or {}).get("latest") or {}
    old_latest_code = old_latest.get("versionCode") or 0
    old_version = old_latest.get("versionName") or ""
    if old_latest_code >= version_code:
        if old_version != version:
            release_ver, live_ver = _version_tuple(version), _version_tuple(old_version)
            if release_ver is not None and live_ver is not None and release_ver > live_ver:
                raise SyncError(
                    f"stale --version-code {version_code}: live manifest is {old_version}/{old_latest_code}, "
                    f"release {version} needs a greater versionCode"
                )
        log(f"already current: live {old_latest_code} >= release {version_code}")
        return {"status": "already-current", "version": version}

    with tempfile.TemporaryDirectory(prefix="pots-sync-") as stage:
        staged = {}
        for p in picked:
            dest = os.path.join(stage, p["name"])
            log(f"download {p['name']}")
            try:
                downloader(p["url"], dest)
            except SyncError:
                raise
            except Exception as e:  # network, HTTP, disk
                raise SyncError(f"download failed for {p['name']}: {e}") from e
            staged[p["name"]] = dest

        entry, body = build_entry(release, version, version_code, picked, staged, cert_of)
        history = [h for h in (old or {}).get("history", []) if h.get("versionCode") != version_code]
        history.insert(0, entry)
        history = sorted(history, key=lambda h: h.get("versionCode", 0), reverse=True)[:HISTORY_LIMIT]
        manifest = {
            "schema": 1,
            "channel": "pots-guru",
            "generatedAt": entry["releasedAt"],
            "latest": entry,
            "history": history,
        }
        compat = {
            "tag_name": f"v{version}",
            "html_url": "https://pots.guru/apps/",
            "body": body,
            "published_at": entry["releasedAt"],
            "assets": [
                {"name": a["name"], "browser_download_url": a["url"], "size": a["sizeBytes"]}
                for a in entry["assets"]
            ],
        }
        if dry_run:
            log(f"dry-run: would publish {version} ({version_code}) with {len(entry['assets'])} assets")
            return {"status": "dry-run", "version": version, "entry": entry}

        downloads = os.path.join(webroot, "downloads")
        notes = os.path.join(webroot, "notes")
        os.makedirs(downloads, exist_ok=True)
        os.makedirs(notes, exist_ok=True)
        # artifacts + notes first (immutable names), manifest last (atomic rename)
        for name, path in staged.items():
            target = os.path.join(downloads, name)
            if os.path.exists(target):
                if sha256(target) != sha256(path):
                    raise SyncError(f"{name}: a different file already lives under the immutable name")
                continue
            shutil.copy2(path, target + ".part")
            os.replace(target + ".part", target)
        with open(os.path.join(notes, f"{version}.md"), "w", encoding="utf-8") as f:
            f.write(body + "\n")
        with open(os.path.join(notes, f"{version}.json"), "w", encoding="utf-8") as f:
            json.dump(entry, f, indent=2, ensure_ascii=False)
            f.write("\n")
        # backup previous manifest, then atomic swap
        os.makedirs(backup_dir, exist_ok=True)
        stamp = datetime.now(timezone.utc).strftime("%Y%m%d%H%M%S")
        mpath = os.path.join(webroot, "manifest.json")
        if os.path.isfile(mpath):
            shutil.copy2(mpath, os.path.join(backup_dir, f"potsguru-manifest-live-{version}-{stamp}.json"))
        tmp_m = os.path.join(webroot, f".manifest.{os.getpid()}.tmp")
        with open(tmp_m, "w", encoding="utf-8") as f:
            json.dump(manifest, f, indent=2, ensure_ascii=False)
            f.write("\n")
        os.replace(tmp_m, mpath)
        tmp_r = os.path.join(webroot, f".release.{os.getpid()}.tmp")
        with open(tmp_r, "w", encoding="utf-8") as f:
            json.dump(compat, f, indent=2, ensure_ascii=False)
            f.write("\n")
        os.replace(tmp_r, os.path.join(webroot, "release.json"))
    log(f"published {version} ({version_code}): {len(entry['assets'])} assets")
    return {"status": "published", "version": version, "entry": entry}


def fetch_latest_release() -> dict:
    req = urllib.request.Request(API_URL, headers={
        "User-Agent": "pots-publish-sync/1.0",
        "Accept": "application/vnd.github+json",
    })
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            return json.loads(r.read().decode("utf-8"))
    except Exception as e:
        raise SyncError(f"cannot fetch {API_URL}: {e}") from e


def version_code_of(release: dict, override: int | None) -> int:
    if override:
        return override
    tag = (release.get("tag_name") or "").lstrip("v")
    parts = tag.split(".")
    if len(parts) != 3 or not all(p.isdigit() for p in parts):
        raise SyncError(f"cannot derive versionCode from tag {tag!r}; pass --version-code")
    # The Android versionCode is published in the release name/body by the
    # release notes convention only when the publisher pins it; the
    # workflow tags v<versionName> and gradle assigns the code. The sync
    # must therefore be told the code (see --version-code) — guessing from
    # the name puts it on the wrong scale (see AppUpdate.compareVersions).
    raise SyncError(f"versionCode for {tag} is not derivable from the tag; pass --version-code (see gradle/libs.versions.toml)")


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--version-code", type=int, help="Android versionCode of the release (required)")
    ap.add_argument("--release-json", help="read the GitHub release payload from a file (tests/offline)")
    ap.add_argument("--webroot", default=WEBROOT)
    ap.add_argument("--dry-run", action="store_true")
    a = ap.parse_args(argv)

    import fcntl
    lock_path = os.path.join(a.webroot, LOCK_NAME)
    os.makedirs(a.webroot, exist_ok=True)
    lock_f = open(lock_path, "w")
    try:
        fcntl.flock(lock_f, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except BlockingIOError:
        log("another sync is running — exiting")
        return 0
    try:
        if a.release_json:
            with open(a.release_json, encoding="utf-8") as f:
                release = json.load(f)
        else:
            release = fetch_latest_release()
        code = version_code_of(release, a.version_code)
        out = sync_release(release, code, download, apk_cert_sha256, a.webroot, dry_run=a.dry_run)
        print(json.dumps({"status": out["status"], "version": out.get("version")}))
        return 0
    except SyncError as e:
        log(f"ERROR: {e}")
        return 1
    finally:
        fcntl.flock(lock_f, fcntl.LOCK_UN)
        lock_f.close()


if __name__ == "__main__":
    sys.exit(main())
