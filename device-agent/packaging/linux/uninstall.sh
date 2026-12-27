#!/usr/bin/env bash
# Removes a Pots Device Agent installation made by install.sh.
set -euo pipefail

MODE="auto"
PREFIX=""
DATA_DIR=""
UNIT_DIR=""
PURGE=0

while [ $# -gt 0 ]; do
    case "$1" in
        --user) MODE="user"; shift ;;
        --system) MODE="system"; shift ;;
        --prefix) PREFIX="$2"; shift 2 ;;
        --data-dir) DATA_DIR="$2"; shift 2 ;;
        --unit-dir) UNIT_DIR="$2"; shift 2 ;;
        --purge) PURGE=1; shift ;;
        *) echo "uninstall.sh: unknown argument: $1" >&2; exit 2 ;;
    esac
done

if [ "$MODE" = "auto" ]; then
    if [ "$(id -u)" = "0" ]; then MODE="system"; else MODE="user"; fi
fi

if [ "$MODE" = "system" ]; then
    : "${PREFIX:=/opt/pots-device-agent}"
    : "${DATA_DIR:=/var/lib/pots-device-agent}"
    : "${UNIT_DIR:=/etc/systemd/system}"
else
    : "${PREFIX:=${XDG_DATA_HOME:-$HOME/.local/share}/pots-device-agent}"
    : "${DATA_DIR:=${XDG_DATA_HOME:-$HOME/.local/share}/pots-agent}"
    : "${UNIT_DIR:=${XDG_CONFIG_HOME:-$HOME/.config}/systemd/user}"
fi

SYSTEMD_DEFAULT_UNIT_DIR=0
if [ "$MODE" = "system" ] && [ "$UNIT_DIR" = "/etc/systemd/system" ]; then SYSTEMD_DEFAULT_UNIT_DIR=1; fi
if [ "$MODE" = "user" ] && [ "$UNIT_DIR" = "${XDG_CONFIG_HOME:-$HOME/.config}/systemd/user" ]; then SYSTEMD_DEFAULT_UNIT_DIR=1; fi

if [ "$SYSTEMD_DEFAULT_UNIT_DIR" = "1" ] && command -v systemctl >/dev/null 2>&1 && [ -d /run/systemd/system ]; then
    if [ "$MODE" = "system" ]; then
        systemctl disable --now pots-device-agent.service || true
        systemctl daemon-reload || true
    else
        systemctl --user disable --now pots-device-agent.service || true
        systemctl --user daemon-reload || true
    fi
fi

rm -f "$UNIT_DIR/pots-device-agent.service"
rm -rf "$PREFIX"
echo "removed $PREFIX and $UNIT_DIR/pots-device-agent.service"

if [ "$PURGE" = "1" ]; then
    rm -rf "$DATA_DIR"
    echo "purged $DATA_DIR (agent identity and provisioning removed)"
else
    echo "kept $DATA_DIR (identity, provisioning, audit); pass --purge to delete it"
fi
