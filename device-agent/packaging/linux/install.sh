#!/usr/bin/env bash
# Installs the Pots Device Agent from this unpacked distribution.
#
# Defaults are honest about privileges: run as a normal user for a per-user install (agent runs
# with that user's rights), run as root for a system install (agent runs as root and can use
# systemd's system manager). The script never asks for sudo and never elevates itself.
set -euo pipefail

HERE=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
MODE="auto"
PREFIX=""
DATA_DIR=""
UNIT_DIR=""
PROVISIONING=""
NO_START=0

usage() {
    cat <<EOF
Usage: $(basename "$0") [options]

  --user                 install for the current user (systemd --user, ~/.local/share)
  --system               install system-wide (requires root; /opt + systemd system unit)
  --prefix DIR           install directory (default: mode dependent)
  --data-dir DIR         agent data directory (default: mode dependent)
  --unit-dir DIR         where the systemd unit file is written
  --provisioning FILE    provisioning.json from Pots; copied into the data directory
  --no-start             install files and unit only; do not enable/start the service
  -h, --help             this help

Without --user/--system the mode follows the effective uid (root -> system, otherwise user).
EOF
}

while [ $# -gt 0 ]; do
    case "$1" in
        --user) MODE="user"; shift ;;
        --system) MODE="system"; shift ;;
        --prefix) PREFIX="$2"; shift 2 ;;
        --data-dir) DATA_DIR="$2"; shift 2 ;;
        --unit-dir) UNIT_DIR="$2"; shift 2 ;;
        --provisioning) PROVISIONING="$2"; shift 2 ;;
        --no-start) NO_START=1; shift ;;
        -h|--help) usage; exit 0 ;;
        *) echo "install.sh: unknown argument: $1" >&2; usage >&2; exit 2 ;;
    esac
done

if [ "$MODE" = "auto" ]; then
    if [ "$(id -u)" = "0" ]; then MODE="system"; else MODE="user"; fi
fi

if [ "$MODE" = "system" ]; then
    if [ "$(id -u)" != "0" ]; then
        echo "install.sh: --system needs root; run as root or use --user" >&2
        exit 1
    fi
    : "${PREFIX:=/opt/pots-device-agent}"
    : "${DATA_DIR:=/var/lib/pots-device-agent}"
    : "${UNIT_DIR:=/etc/systemd/system}"
    UNIT_TEMPLATE="pots-device-agent.service"
    WANTED_BY="multi-user.target"
    SERVICE_NAME="pots-device-agent.service"
else
    if [ "$(id -u)" = "0" ]; then
        echo "install.sh: refusing a --user install as root (use --system for root privileges)" >&2
        exit 1
    fi
    : "${PREFIX:=${XDG_DATA_HOME:-$HOME/.local/share}/pots-device-agent}"
    : "${DATA_DIR:=${XDG_DATA_HOME:-$HOME/.local/share}/pots-agent}"
    : "${UNIT_DIR:=${XDG_CONFIG_HOME:-$HOME/.config}/systemd/user}"
    UNIT_TEMPLATE="pots-device-agent.user.service"
    WANTED_BY="default.target"
    SERVICE_NAME="pots-device-agent.service"
fi

echo "Pots Device Agent installer"
echo "  mode:     $MODE (privilege: $(id -un))"
echo "  install:  $PREFIX"
echo "  data dir: $DATA_DIR"

# 1. Copy the payload (runtime included) unless we are already running from the target prefix.
if [ "$HERE" != "$PREFIX" ]; then
    mkdir -p "$PREFIX"
    cp -R "$HERE/bin" "$HERE/lib" "$HERE/runtime" "$PREFIX/"
    cp "$HERE/README.txt" "$PREFIX/" 2>/dev/null || true
    cp "$HERE/LICENSE.txt" "$PREFIX/" 2>/dev/null || true
fi
chmod 0755 "$PREFIX/bin/pots-device-agent" "$PREFIX/runtime/bin/java"

# 2. Data directory is private to the agent user (keys and provisioning live there, 0600).
mkdir -p "$DATA_DIR"
chmod 0700 "$DATA_DIR"
if [ -n "$PROVISIONING" ]; then
    if [ ! -f "$PROVISIONING" ]; then
        echo "install.sh: provisioning file not found: $PROVISIONING" >&2
        exit 1
    fi
    cp "$PROVISIONING" "$DATA_DIR/provisioning.json"
    chmod 0600 "$DATA_DIR/provisioning.json"
    echo "  provisioning: installed into $DATA_DIR/provisioning.json"
fi

# 3. Render the systemd unit for this prefix/data dir.
mkdir -p "$UNIT_DIR"
UNIT_DEST="$UNIT_DIR/$SERVICE_NAME"
sed -e "s|@PREFIX@|$PREFIX|g" -e "s|@DATA_DIR@|$DATA_DIR|g" "$HERE/systemd/$UNIT_TEMPLATE" > "$UNIT_DEST"
chmod 0644 "$UNIT_DEST"
echo "  unit:     $UNIT_DEST"

if [ "$NO_START" = "1" ]; then
    echo "  --no-start: service not enabled; start later with:"
    if [ "$MODE" = "system" ]; then
        echo "    systemctl daemon-reload && systemctl enable --now $SERVICE_NAME"
    else
        echo "    systemctl --user daemon-reload && systemctl --user enable --now $SERVICE_NAME"
    fi
    exit 0
fi

# Only talk to the real systemd manager; a custom --unit-dir is a staging/test install.
SYSTEMD_DEFAULT_UNIT_DIR=0
if [ "$MODE" = "system" ] && [ "$UNIT_DIR" = "/etc/systemd/system" ]; then SYSTEMD_DEFAULT_UNIT_DIR=1; fi
if [ "$MODE" = "user" ] && [ "$UNIT_DIR" = "${XDG_CONFIG_HOME:-$HOME/.config}/systemd/user" ]; then SYSTEMD_DEFAULT_UNIT_DIR=1; fi

if [ "$SYSTEMD_DEFAULT_UNIT_DIR" = "1" ] && command -v systemctl >/dev/null 2>&1 && [ -d /run/systemd/system ]; then
    if [ "$MODE" = "system" ]; then
        systemctl daemon-reload
        systemctl enable --now "$SERVICE_NAME"
    else
        systemctl --user daemon-reload
        systemctl --user enable --now "$SERVICE_NAME"
    fi
    echo "  service:  enabled and started"
else
    echo "  systemd is not running on this host; start the agent manually:"
    echo "    $PREFIX/bin/pots-device-agent --data-dir \"$DATA_DIR\""
fi
