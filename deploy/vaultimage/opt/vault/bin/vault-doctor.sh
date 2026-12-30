#!/bin/sh
# vault-doctor: run diagnostics on the vault installation.
set -eu

ROOT=/vault
VAULT="$ROOT"
META="$VAULT/meta-data"
SAFES="$VAULT/safes"
SLOTS="$META/slots"
DEVICES="$META/devices"

ok()   { printf 'ok:   %s\n' "$*"; }
warn() { printf 'warn: %s\n' "$*" >&2; }
fail() { printf 'fail: %s\n' "$*" >&2; exit 1; }

echo "=== vault doctor ==="

# 1. vault root exists and is writable
if [ ! -d "$ROOT" ]; then
  fail "vault root not mounted at $ROOT"
fi
ok "vault root at $ROOT"

# 2. vault data directory
if [ ! -d "$VAULT" ]; then
  warn "vault data not initialized at $VAULT (run: vault-server.sh init <label>)"
else
  ok "vault data at $VAULT"
fi

# 3. unlock.conf
if [ -f "$META/unlock.conf" ]; then
  ok "unlock.conf present"
else
  warn "unlock.conf missing (run: vault-server.sh init <label>)"
fi

# 4. devices
if [ -d "$DEVICES" ]; then
  n=$(find "$DEVICES" -maxdepth 1 -name '*.pub' | wc -l)
  ok "$n device(s) registered in $DEVICES"
else
  warn "no devices directory (run: vault-server.sh device-register ...)"
fi

# 5. safes and slots
if [ -d "$SAFES" ]; then
  ns=$(find "$SAFES" -maxdepth 1 -mindepth 1 -type d | wc -l)
  ok "$ns safe(s) under $SAFES"
else
  warn "no safes directory"
fi

if [ -d "$SLOTS" ]; then
  nsl=$(find "$SLOTS" -maxdepth 1 -name 'slot-*.age' | wc -l)
  ok "$nsl slot file(s) under $SLOTS"
else
  warn "no slots directory"
fi

# 6. required tools
for tool in gocryptfs age age-keygen fusermount3; do
  if command -v "$tool" >/dev/null 2>&1; then
    ok "tool $tool available"
  else
    fail "required tool $tool not found"
  fi
done

# 7. fuse device
if [ -c /dev/fuse ]; then
  ok "/dev/fuse present"
else
  warn "/dev/fuse missing (container needs --device /dev/fuse)"
fi

echo "=== doctor done ==="