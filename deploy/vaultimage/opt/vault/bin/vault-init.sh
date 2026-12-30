#!/bin/sh
# vault-init: create a new vault root.
# POSIX sh: runs in the Alpine container image (busybox ash), no bash.
set -eu
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
V="$ROOT/vault-data"
LABEL="${1:?usage: vault-init <host-label>}"

# Validate label: 1-24 chars, [A-Za-z0-9-] only (POSIX sh, no bash [[ =~ ]])
case "$LABEL" in
  ''|*[!A-Za-z0-9-]*)
    echo "bad label" >&2
    exit 1
    ;;
esac
if [ "$(printf '%s' "$LABEL" | wc -c)" -gt 24 ]; then
  echo "bad label" >&2
  exit 1
fi

[ -e "$V" ] && [ -n "$(ls -A "$V" 2>/dev/null)" ] \
  && { echo "vault already exists, refusing: $V" >&2; exit 1; }

umask 077
mkdir -p "$V/safes" "$V/meta-data/slots" "$V/meta-data/devices"

cat > "$V/meta-data/unlock.conf" <<EOF
NTFY=https://ntfy.sh
TOPIC=fmacha-vault-$(cat /proc/sys/kernel/random/uuid)
IDLE=5m
HOST_LABEL=$LABEL
EOF

echo "empty vault created (label: $LABEL). Next: enroll a device, then safe-init"