"""Tests for pots_publish_sync: fixture GitHub releases, in a temp webroot.

No network, no VPS: the downloader is injected, the publisher writes into a
temp dir that mimics /var/www/potsguru/apps.
"""
import hashlib
import json
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

import pots_publish_sync as pub


def sha(b: bytes) -> str:
    return hashlib.sha256(b).hexdigest()


def asset(name: str, content: bytes, size=None, url=None):
    return {
        "name": name,
        "size": len(content) if size is None else size,
        "browser_download_url": url or f"https://github.com/potslab/Pots/releases/download/v3.22.12/{name}",
        "digest": f"sha256:{sha(content)}",
    }


def release_json(tag="v3.22.12", assets=None, draft=False, prerelease=False, body="## v3.22.12\n\n- fix"):
    return {
        "tag_name": tag,
        "draft": draft,
        "prerelease": prerelease,
        "published_at": "2026-12-14T10:00:00Z",
        "body": body,
        "assets": assets or [],
    }


FULL_FILES = {
    "Pots-3.22.12-android.apk": b"PK\x03\x04apk-bytes",
    "Pots-3.22.12-windows.msi": b"\xd0\xcf\x11\xe0msi-bytes",
    "Pots-3.22.12-linux.deb": b"!<arch>\ndeb-bytes",
    "Pots-3.22.12-linux.rpm": b"\xed\xab\xeeredebytes",
    "Pots-3.22.12-linux.AppImage": b"\x7fELFappimage",
    "Pots-3.22.12-linux-x86_64.tar.gz": b"\x1f\x8btarbytes",
    "Pots-3.22.12-linux.flatpak": b"flatpakbytes",
    "Pots-3.22.12-macos.dmg": b"dmgbytes",
    "SHA256SUMS.txt": b"fake sums file",
}


def full_release():
    return release_json(assets=[asset(n, c) for n, c in FULL_FILES.items()])


class FakeDownloader:
    def __init__(self, files=None, fail_names=()):
        self.files = files if files is not None else FULL_FILES
        self.fail_names = set(fail_names)
        self.calls = []

    def __call__(self, url, dest):
        name = os.path.basename(url)
        self.calls.append(name)
        if name in self.fail_names:
            raise pub.SyncError(f"download failed: {name}")
        with open(dest, "wb") as f:
            f.write(self.files.get(name, b"x"))


def fake_cert(path):
    return pub.EXPECTED_CERT


def broken_cert(path):
    return "0" * 64


def make_env(tmp):
    root = os.path.join(tmp, "apps")
    os.makedirs(os.path.join(root, "downloads"))
    os.makedirs(os.path.join(root, "notes"))
    return root


def write_manifest(root, version="3.22.11", code=255):
    entry = {
        "versionName": version,
        "versionCode": code,
        "releasedAt": "2026-12-10T08:33:05Z",
        "notes": "v3.22.11",
        "notesUrl": f"https://pots.guru/apps/notes/{version}.md",
        "assets": [{
            "os": "android", "arch": "arm64", "format": "apk",
            "name": f"pots-{version}.apk",
            "url": f"https://pots.guru/apps/downloads/pots-{version}.apk",
            "sizeBytes": 216736730,
            "sha256": "fd92f3fb8055027975f7b80921784de3538239dff3d570e469e35c493dff4c89",
            "signatureSha256": pub.EXPECTED_CERT,
        }],
    }
    manifest = {"schema": 1, "channel": "pots-guru", "generatedAt": entry["releasedAt"],
                "latest": entry, "history": [entry]}
    with open(os.path.join(root, "manifest.json"), "w") as f:
        json.dump(manifest, f, indent=2)
    return manifest


class Base(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp(prefix="pubtest-")
        self.root = make_env(self.tmp)
        self.old = write_manifest(self.root)
        self.old_manifest_text = open(os.path.join(self.root, "manifest.json")).read()
        with open(os.path.join(self.root, "downloads", "pots-3.22.11.apk"), "wb") as f:
            f.write(b"old-apk")

    def manifest(self):
        with open(os.path.join(self.root, "manifest.json")) as f:
            return json.load(f)

    def run_sync(self, rel=None, downloader=None, cert_fn=fake_cert, **kw):
        kwargs = dict(
            release=rel or full_release(),
            version_code=256,
            downloader=downloader or FakeDownloader(),
            cert_of=cert_fn,
            webroot=self.root,
            dry_run=False,
            backup_dir=os.path.join(self.tmp, "backups"),
        )
        kwargs.update(kw)
        return pub.sync_release(**kwargs)


class TestSelectAssets(unittest.TestCase):
    def test_maps_supported_assets_and_skips_rest(self):
        picked = pub.select_assets(full_release(), "3.22.12")
        names = sorted(a["name"] for a in picked)
        self.assertEqual(names, sorted([
            "Pots-3.22.12-android.apk",
            "Pots-3.22.12-windows.msi",
            "Pots-3.22.12-linux.deb",
            "Pots-3.22.12-linux.rpm",
            "Pots-3.22.12-linux.AppImage",
            "Pots-3.22.12-linux-x86_64.tar.gz",
            "Pots-3.22.12-linux.flatpak",
        ]))

    def test_asset_metadata(self):
        by_name = {a["name"]: a for a in pub.select_assets(full_release(), "3.22.12")}
        apk = by_name["Pots-3.22.12-android.apk"]
        self.assertEqual((apk["os"], apk["arch"], apk["format"]), ("android", "arm64", "apk"))
        msi = by_name["Pots-3.22.12-windows.msi"]
        self.assertEqual((msi["os"], msi["arch"], msi["format"]), ("windows", "x64", "msi"))
        tar = by_name["Pots-3.22.12-linux-x86_64.tar.gz"]
        self.assertEqual((tar["arch"], tar["format"]), ("x64", "tar.gz"))
        deb = by_name["Pots-3.22.12-linux.deb"]
        self.assertEqual((deb["os"], deb["arch"], deb["format"]), ("linux", "x64", "deb"))

    def test_rejects_prerelease_and_draft(self):
        with self.assertRaises(pub.SyncError):
            pub.select_assets(release_json(prerelease=True), "3.22.12")
        with self.assertRaises(pub.SyncError):
            pub.select_assets(release_json(draft=True), "3.22.12")

    def test_rejects_wrong_version_in_name(self):
        rel = release_json(assets=[asset("Pots-3.22.11-android.apk", b"x")])
        with self.assertRaises(pub.SyncError):
            pub.select_assets(rel, "3.22.12")

    def test_rejects_path_traversal_name(self):
        rel = release_json(assets=[asset("../../evil-android.apk", b"x")])
        with self.assertRaises(pub.SyncError):
            pub.select_assets(rel, "3.22.12")


class TestSync(Base):
    def test_full_publish(self):
        out = self.run_sync()
        self.assertEqual(out["status"], "published")
        m = self.manifest()
        self.assertEqual(m["schema"], 1)
        self.assertEqual(m["channel"], "pots-guru")
        latest = m["latest"]
        self.assertEqual((latest["versionName"], latest["versionCode"]), ("3.22.12", 256))
        self.assertEqual(latest["notesUrl"], "https://pots.guru/apps/notes/3.22.12.md")
        names = sorted(a["name"] for a in latest["assets"])
        self.assertIn("Pots-3.22.12-android.apk", names)
        self.assertIn("Pots-3.22.12-windows.msi", names)
        self.assertIn("Pots-3.22.12-linux.deb", names)
        self.assertNotIn("Pots-3.22.12-macos.dmg", names)
        # history keeps the old entry
        self.assertEqual([h["versionCode"] for h in m["history"]], [256, 255])
        apk = [a for a in latest["assets"] if a["format"] == "apk"][0]
        self.assertEqual(apk["signatureSha256"], pub.EXPECTED_CERT)
        self.assertEqual(apk["sha256"], sha(FULL_FILES["Pots-3.22.12-android.apk"]))
        self.assertEqual(apk["sizeBytes"], len(FULL_FILES["Pots-3.22.12-android.apk"]))
        # files on disk
        for n in ("Pots-3.22.12-android.apk", "Pots-3.22.12-windows.msi", "pots-3.22.11.apk"):
            self.assertTrue(os.path.exists(os.path.join(self.root, "downloads", n)), n)
        self.assertTrue(os.path.exists(os.path.join(self.root, "notes", "3.22.12.md")))
        self.assertTrue(os.path.exists(os.path.join(self.root, "release.json")))

    def test_repeat_is_noop(self):
        self.run_sync()
        before = open(os.path.join(self.root, "manifest.json")).read()
        out = self.run_sync()
        self.assertEqual(out["status"], "already-current")
        self.assertEqual(open(os.path.join(self.root, "manifest.json")).read(), before)

    def test_partial_release_refused(self):
        rel = release_json(assets=[asset("Pots-3.22.12-android.apk", FULL_FILES["Pots-3.22.12-android.apk"])])
        with self.assertRaises(pub.SyncError):
            self.run_sync(rel=rel)
        self.assertEqual(open(os.path.join(self.root, "manifest.json")).read(), self.old_manifest_text)

    def test_checksum_mismatch_refused(self):
        bad = dict(FULL_FILES)
        bad["Pots-3.22.12-linux.deb"] = b"tampered"
        rel = release_json(assets=[asset(n, FULL_FILES[n]) for n in FULL_FILES])  # digests of good bytes
        out_downloader = FakeDownloader(files=bad)
        with self.assertRaises(pub.SyncError):
            self.run_sync(rel=rel, downloader=out_downloader)
        self.assertEqual(open(os.path.join(self.root, "manifest.json")).read(), self.old_manifest_text)

    def test_bad_cert_refused(self):
        with self.assertRaises(pub.SyncError):
            self.run_sync(cert_fn=broken_cert)
        self.assertEqual(open(os.path.join(self.root, "manifest.json")).read(), self.old_manifest_text)

    def test_download_failure_keeps_site_intact(self):
        dl = FakeDownloader(fail_names={"Pots-3.22.12-windows.msi"})
        with self.assertRaises(pub.SyncError):
            self.run_sync(downloader=dl)
        self.assertEqual(open(os.path.join(self.root, "manifest.json")).read(), self.old_manifest_text)
        self.assertTrue(os.path.exists(os.path.join(self.root, "downloads", "pots-3.22.11.apk")))

    def test_dry_run_writes_nothing(self):
        out = self.run_sync(dry_run=True)
        self.assertEqual(out["status"], "dry-run")
        self.assertEqual(open(os.path.join(self.root, "manifest.json")).read(), self.old_manifest_text)
        self.assertFalse(os.path.exists(os.path.join(self.root, "downloads", "Pots-3.22.12-android.apk")))

    def test_older_release_is_noop(self):
        write_manifest(self.root, version="3.23.0", code=257)
        before = open(os.path.join(self.root, "manifest.json")).read()
        out = self.run_sync(version_code=256)
        self.assertEqual(out["status"], "already-current")
        self.assertEqual(open(os.path.join(self.root, "manifest.json")).read(), before)

    def test_newer_release_with_stale_code_is_refused(self):
        with self.assertRaises(pub.SyncError) as cm:
            self.run_sync(version_code=255)
        self.assertIn("stale --version-code 255", str(cm.exception))
        self.assertEqual(open(os.path.join(self.root, "manifest.json")).read(), self.old_manifest_text)


if __name__ == "__main__":
    unittest.main(verbosity=2)
