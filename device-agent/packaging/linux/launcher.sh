#!/bin/sh
# Pots Device Agent launcher. Runs the JRE image bundled next to this script, so the target
# machine needs no Java installation. All arguments are forwarded to DeviceAgentMain.
set -eu

SELF="$0"
# Resolve symlinks (e.g. /usr/bin/pots-device-agent -> /opt/pots-device-agent/bin/pots-device-agent).
while [ -L "$SELF" ]; do
    LINK=$(readlink "$SELF")
    case "$LINK" in
        /*) SELF="$LINK" ;;
        *) SELF="$(dirname "$SELF")/$LINK" ;;
    esac
done
DIR=$(CDPATH= cd -- "$(dirname -- "$SELF")/.." && pwd)
JAVA="$DIR/runtime/bin/java"
if [ ! -x "$JAVA" ]; then
    echo "pots-device-agent: bundled runtime not found at $JAVA (reinstall the package)" >&2
    exit 127
fi
# POTS_AGENT_JAVA_OPTS lets the service wrapper tune the JVM without editing this file.
exec "$JAVA" ${POTS_AGENT_JAVA_OPTS:-} -cp "$DIR/lib/*" com.pusios.pots.devicecontrol.DeviceAgentMain "$@"
