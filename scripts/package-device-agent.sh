#!/usr/bin/env bash
# Builds the Pots Device Agent distributions and writes the artifact catalog the app's
# DeviceArtifactStore reads (manifest.json: os, arch, filename, size, sha256).
#
#   scripts/package-device-agent.sh [--win-jdk PATH] [--android-apk PATH|--skip-android]
#                                    [--out DIR] [--skip-build]
#
# Linux tar.gz/.deb and the Windows zip are built by Gradle (:device-agent). The Windows zip needs
# a Windows JDK's jmods for the bundled runtime: pass an extracted Temurin JDK 21 via --win-jdk /
# POTS_AGENT_WIN_JDK, or run the script on Windows where the local JDK is used. The Android APK is
# built by the Android slice (t_24e74e19) and copied in from --android-apk / POTS_ANDROID_APK.
set -euo pipefail

REPO=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
OUT="$REPO/dist/device-agent"
WIN_JDK="${POTS_AGENT_WIN_JDK:-}"
ANDROID_APK="${POTS_ANDROID_APK:-}"
SKIP_ANDROID=0
SKIP_BUILD=0

while [ $# -gt 0 ]; do
    case "$1" in
        --win-jdk) WIN_JDK="$2"; shift 2 ;;
        --android-apk) ANDROID_APK="$2"; shift 2 ;;
        --skip-android) SKIP_ANDROID=1; shift ;;
        --skip-build) SKIP_BUILD=1; shift ;;
        --out) OUT="$2"; shift 2 ;;
        -h|--help) sed -n '2,12p' "$0"; exit 0 ;;
        *) echo "package-device-agent.sh: unknown argument: $1" >&2; exit 2 ;;
    esac
done

VERSION=$(sed -n 's/.*const val PACKAGE_VERSION = "\([^"]*\)".*/\1/p' \
    "$REPO/composeApp/src/desktopMain/kotlin/com/pusios/pots/devicecontrol/DeviceAgentRuntime.kt")
[ -n "$VERSION" ] || { echo "package-device-agent.sh: PACKAGE_VERSION not found" >&2; exit 1; }

if [ "$SKIP_BUILD" = "0" ]; then
    GRADLE_ARGS=(:device-agent:assembleAgentDistribution)
    if [ -n "$WIN_JDK" ]; then GRADLE_ARGS+=("-PwinJdk=$WIN_JDK"); fi
    (cd "$REPO" && ./gradlew "${GRADLE_ARGS[@]}")
fi

DIST_SRC="$REPO/device-agent/build/agent-dist"
mkdir -p "$OUT"
cp -f "$DIST_SRC/pots-device-agent-$VERSION-linux-amd64.tar.gz" "$OUT/"
cp -f "$DIST_SRC/pots-device-agent-$VERSION-linux-amd64.deb" "$OUT/"

WINDOWS_ZIP="$DIST_SRC/pots-device-agent-$VERSION-windows-amd64.zip"
HAVE_WINDOWS=0
if [ -f "$WINDOWS_ZIP" ]; then
    cp -f "$WINDOWS_ZIP" "$OUT/"
    HAVE_WINDOWS=1
else
    echo "package-device-agent.sh: Windows zip not built (pass --win-jdk / POTS_AGENT_WIN_JDK)" >&2
fi

HAVE_ANDROID=0
ANDROID_NAME="pots-device-agent-android.apk"
if [ "$SKIP_ANDROID" = "0" ]; then
    if [ -z "$ANDROID_APK" ]; then
        # Prefer the Android slice worktree: a plain `assembleFossDebug` in this packaging worktree
        # produces an APK from the base branch that does NOT contain the Android agent.
        for candidate in \
            "$REPO/../pots-326-dc-android/androidApp/build/outputs/apk/foss/debug/androidApp-foss-debug.apk" \
            "$REPO/androidApp/build/outputs/apk/foss/debug/androidApp-foss-debug.apk"; do
            if [ -f "$candidate" ]; then ANDROID_APK="$candidate"; break; fi
        done
    fi
    if [ -n "$ANDROID_APK" ] && [ -f "$ANDROID_APK" ]; then
        cp -f --reflink=auto "$ANDROID_APK" "$OUT/$ANDROID_NAME"
        HAVE_ANDROID=1
    else
        echo "package-device-agent.sh: Android APK not found (t_24e74e19); catalog will have no android entry" >&2
    fi
fi

sha_of() { sha256sum "$1" | cut -d' ' -f1; }
size_of() { stat -c%s "$1"; }

record() {
    # record OS ARCH FILENAME KIND PRIMARY NOTE [comma-separated, appended by caller]
    local os="$1" arch="$2" filename="$3" kind="$4" primary="$5" note="$6"
    local path="$OUT/$filename"
    printf '    {"os": "%s", "arch": "%s", "filename": "%s", "size": %s, "sha256": "%s", "kind": "%s", "primary": %s, "note": "%s"}' \
        "$os" "$arch" "$filename" "$(size_of "$path")" "$(sha_of "$path")" "$kind" "$primary" "$note"
}

MANIFEST="$OUT/manifest.json"
{
    echo "{"
    echo '  "schema": 1,'
    echo "  \"version\": \"$VERSION\","
    echo "  \"generatedAt\": \"$(date -u +%Y-%m-%dT%H:%M:%SZ)\","
    echo '  "artifacts": ['
    first=1
    emit() {
        if [ "$first" = "1" ]; then first=0; else printf ',\n'; fi
        record "$@"
    }
    emit linux amd64 "pots-device-agent-$VERSION-linux-amd64.tar.gz" tar.gz true "self-contained tar.gz with bundled JRE; install.sh (systemd user/system)"
    emit linux amd64 "pots-device-agent-$VERSION-linux-amd64.deb" deb false "Debian package with bundled JRE and systemd unit; provisioning.json copied in by the share wrapper"
    if [ "$HAVE_WINDOWS" = "1" ]; then
        emit windows amd64 "pots-device-agent-$VERSION-windows-amd64.zip" zip true "self-contained zip with bundled Windows JRE and PowerShell installer (Scheduled Task autostart)"
    fi
    if [ "$HAVE_ANDROID" = "1" ]; then
        emit android universal "$ANDROID_NAME" apk true "Android agent APK from the Android slice (t_24e74e19); sideload, no root"
    fi
    echo ""
    echo "  ]"
    echo "}"
} > "$MANIFEST"

echo "Artifacts in $OUT:"
for f in "$OUT"/pots-device-agent-*; do
    [ -f "$f" ] || continue
    printf '  %-52s %12s bytes  sha256 %s\n' "$(basename "$f")" "$(size_of "$f")" "$(sha_of "$f")"
done
echo "Catalog: $MANIFEST"
