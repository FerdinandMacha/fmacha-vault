#!/usr/bin/env bash
# sync-vault-image.sh: keep deploy/vaultimage/ in sync with the master prints in source/.
#
# The scripts under source/ are the single source of truth. This script copies them
# into deploy/vaultimage/opt/vault/{bin,lib}/ so the container image (built by
# build-image.sh) always ships the current versions.
#
# Usage:
#   ./deploy/sync-vault-image.sh --check   # report drift, exit 1 if out of sync (CI-friendly)
#   ./deploy/sync-vault-image.sh --apply   # copy source -> deploy and chmod +x bin scripts
#
# Only the files listed in the manifest are synced. Deploy-only files
# (vault-server.sh, vault-doctor) and source-only files (auth-init, pair, tests, ...)
# are intentionally left untouched.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"

MODE="${1:---check}"

# Manifest: "source/path deploy/path". Each source file is the master; deploy is a copy.
MANIFEST=(
  "source/vault-init.sh                 deploy/vaultimage/opt/vault/bin/vault-init.sh"
  "source/vault-doctor.sh               deploy/vaultimage/opt/vault/bin/vault-doctor.sh"
  "source/vault-server.sh               deploy/vaultimage/usr/local/bin/vault-server.sh"
  "source/device-register.py            deploy/vaultimage/opt/vault/bin/device-register.py"
  "source/lock.py                       deploy/vaultimage/opt/vault/bin/lock.py"
  "source/safe-init.py                  deploy/vaultimage/opt/vault/bin/safe-init.py"
  "source/unlock.py                     deploy/vaultimage/opt/vault/bin/unlock.py"
  "source/lib/crypto.py                 deploy/vaultimage/opt/vault/lib/crypto.py"
  "source/lib/mount.py                  deploy/vaultimage/opt/vault/lib/mount.py"
  "source/lib/protocol.py               deploy/vaultimage/opt/vault/lib/protocol.py"
  "source/lib/transport.py              deploy/vaultimage/opt/vault/lib/transport.py"
)

# Scripts that must be executable in the deployed image.
EXECUTABLE=(
  "deploy/vaultimage/opt/vault/bin/vault-init.sh"
  "deploy/vaultimage/opt/vault/bin/vault-doctor.sh"
  "deploy/vaultimage/usr/local/bin/vault-server.sh"
  "deploy/vaultimage/opt/vault/bin/device-register.py"
  "deploy/vaultimage/opt/vault/bin/lock.py"
  "deploy/vaultimage/opt/vault/bin/safe-init.py"
  "deploy/vaultimage/opt/vault/bin/unlock.py"
)

cd "$REPO_ROOT"

drift=0
for entry in "${MANIFEST[@]}"; do
  # shellcheck disable=SC2086
  set -- $entry
  src="$1"
  dst="$2"

  if [[ ! -f "$src" ]]; then
    echo "ERROR: master source missing: $src" >&2
    drift=1
    continue
  fi
  if [[ ! -f "$dst" ]]; then
    echo "MISSING $dst (master: $src)"
    drift=1
    continue
  fi
  if ! cmp -s "$src" "$dst"; then
    echo "DRIFT  $dst differs from master $src"
    drift=1
  fi
done

if [[ "$MODE" == "--check" ]]; then
  if [[ $drift -ne 0 ]]; then
    echo "source/deploy are OUT OF SYNC. Run: ./deploy/sync-vault-image.sh --apply" >&2
    exit 1
  fi
  echo "source/ and deploy/vaultimage/ are in sync."
  exit 0
fi

if [[ "$MODE" == "--apply" ]]; then
  for entry in "${MANIFEST[@]}"; do
    # shellcheck disable=SC2086
    set -- $entry
    src="$1"
    dst="$2"
    install -m 644 "$src" "$dst"
    echo "synced $src -> $dst"
  done
  for f in "${EXECUTABLE[@]}"; do
    chmod +x "$f"
    echo "chmod +x $f"
  done
  echo "Applied sync from source/ to deploy/vaultimage/."
  exit 0
fi

echo "Usage: $0 [--check|--apply]" >&2
exit 2
