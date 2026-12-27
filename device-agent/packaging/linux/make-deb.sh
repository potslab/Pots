#!/usr/bin/env bash
# Builds the .deb for the Pots Device Agent without dpkg-deb (works on hosts that only have ar+tar).
set -euo pipefail

LAYOUT=""
OUTPUT=""
VERSION=""
ARCH="amd64"

while [ $# -gt 0 ]; do
    case "$1" in
        --layout) LAYOUT="$2"; shift 2 ;;
        --output) OUTPUT="$2"; shift 2 ;;
        --version) VERSION="$2"; shift 2 ;;
        --arch) ARCH="$2"; shift 2 ;;
        *) echo "make-deb.sh: unknown argument: $1" >&2; exit 2 ;;
    esac
done

[ -n "$LAYOUT" ] && [ -d "$LAYOUT" ] || { echo "make-deb.sh: --layout must point at the staged distribution" >&2; exit 2; }
[ -n "$OUTPUT" ] || { echo "make-deb.sh: --output is required" >&2; exit 2; }
[ -n "$VERSION" ] || { echo "make-deb.sh: --version is required" >&2; exit 2; }

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
ROOT="$WORK/root"
mkdir -p "$ROOT/DEBIAN" "$ROOT/opt/pots-device-agent" "$ROOT/lib/systemd/system" "$ROOT/var/lib/pots-device-agent"

# Payload: same files as the tar.gz; the shell installer helpers are not needed under /opt.
cp -R "$LAYOUT/bin" "$LAYOUT/lib" "$LAYOUT/runtime" "$ROOT/opt/pots-device-agent/"
cp "$LAYOUT/README.txt" "$ROOT/opt/pots-device-agent/" 2>/dev/null || true
cp "$LAYOUT/LICENSE.txt" "$ROOT/opt/pots-device-agent/" 2>/dev/null || true
chmod 0755 "$ROOT/opt/pots-device-agent/bin/pots-device-agent"
# Convenience entry point on PATH; the launcher resolves its own symlink to find the runtime.
mkdir -p "$ROOT/usr/bin"
ln -s /opt/pots-device-agent/bin/pots-device-agent "$ROOT/usr/bin/pots-device-agent"
chmod 0700 "$ROOT/var/lib/pots-device-agent"

sed -e "s|@PREFIX@|/opt/pots-device-agent|g" -e "s|@DATA_DIR@|/var/lib/pots-device-agent|g" \
    "$LAYOUT/systemd/pots-device-agent.service" > "$ROOT/lib/systemd/system/pots-device-agent.service"
chmod 0644 "$ROOT/lib/systemd/system/pots-device-agent.service"

INSTALLED_SIZE=$(du -sk "$ROOT/opt" | cut -f1)

cat > "$ROOT/DEBIAN/control" <<EOF
Package: pots-device-agent
Version: $VERSION
Section: net
Priority: optional
Architecture: $ARCH
Depends: libc6
Installed-Size: $INSTALLED_SIZE
Maintainer: Pusi <https://github.com/potslab/Pots>
Description: Pots Device Agent - LAN MCP server for remote device control
 Headless MCP server that lets one Pots installation control this machine on
 the local network over mutually authenticated TLS. Ships its own Java runtime;
 the machine needs nothing beyond a base libc.
EOF

cat > "$ROOT/DEBIAN/postinst" <<'EOF'
#!/bin/sh
set -e
if [ "$1" = "configure" ]; then
    if command -v systemctl >/dev/null 2>&1; then
        systemctl daemon-reload || true
        if [ -f /var/lib/pots-device-agent/provisioning.json ]; then
            systemctl enable --now pots-device-agent.service || true
        else
            echo "pots-device-agent: installed. Copy provisioning.json from Pots into"
            echo "  /var/lib/pots-device-agent/ (mode 0600), then run:"
            echo "  systemctl enable --now pots-device-agent.service"
        fi
    fi
fi
EOF

cat > "$ROOT/DEBIAN/prerm" <<'EOF'
#!/bin/sh
set -e
if [ "$1" = "remove" ] || [ "$1" = "upgrade" ] || [ "$1" = "deconfigure" ]; then
    if command -v systemctl >/dev/null 2>&1; then
        systemctl disable --now pots-device-agent.service || true
    fi
fi
EOF

cat > "$ROOT/DEBIAN/postrm" <<'EOF'
#!/bin/sh
set -e
if command -v systemctl >/dev/null 2>&1; then
    systemctl daemon-reload || true
fi
EOF

chmod 0755 "$ROOT/DEBIAN/postinst" "$ROOT/DEBIAN/prerm" "$ROOT/DEBIAN/postrm"
(cd "$ROOT" && find . -path ./DEBIAN -prune -o -type f -print | sed 's|^\./||' | sort | while read -r f; do
    printf '%s  %s\n' "$(md5sum "$ROOT/$f" | cut -d' ' -f1)" "$f"
done) > "$ROOT/DEBIAN/md5sums"
chmod 0644 "$ROOT/DEBIAN/md5sums"

printf '2.0\n' > "$WORK/debian-binary"
tar --owner=0 --group=0 --numeric-owner -czf "$WORK/control.tar.gz" -C "$ROOT" DEBIAN
tar --owner=0 --group=0 --numeric-owner -czf "$WORK/data.tar.gz" -C "$ROOT" --exclude ./DEBIAN .
mkdir -p "$(dirname "$OUTPUT")"
rm -f "$OUTPUT"
(cd "$WORK" && ar rc "$OUTPUT" debian-binary control.tar.gz data.tar.gz)
echo "built $OUTPUT ($(stat -c%s "$OUTPUT") bytes)"
