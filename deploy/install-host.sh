#!/usr/bin/env bash
# install-host.sh: install host-side vault files for the current user.
# Usage: ./install-host.sh
# Everything is manual and on-demand: no timers, no lingering services,
# no auto-start. Updates are run by the user, just like `dnf update`.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
HOST_DIR="$SCRIPT_DIR/host"

echo "Installing host-side vault files..."

# 1. CLI wrapper
mkdir -p "$HOME/.local/bin"
install -m 755 "$HOST_DIR/.local/bin/vault" "$HOME/.local/bin/vault"
echo "  installed $HOME/.local/bin/vault"

# 2. CLI configuration (template; do not overwrite if it exists)
mkdir -p "$HOME/.config/vault"
chmod 700 "$HOME/.config/vault"
if [[ ! -f "$HOME/.config/vault/vault.env" ]]; then
  install -m 600 "$HOST_DIR/.config/vault/vault.env" "$HOME/.config/vault/vault.env"
  echo "  installed $HOME/.config/vault/vault.env"
else
  echo "  $HOME/.config/vault/vault.env already exists (kept)"
fi

# 3. Vault root directory
mkdir -p "$HOME/vault"
chmod 700 "$HOME/vault"
echo "  ensured $HOME/vault"

echo ""
echo "Host-side installation complete."
echo ""
echo "Next steps:"
echo "  1. Build the image:   ./build-image.sh"
echo "  2. Run:               vault setup"
echo "  3. Run:               vault init <host-label>"
echo ""
echo "All operations are manual and on-demand. There are no timers, no"
echo "lingering services, and nothing starts at boot. To update the image,"
echo "lock your safes, stop the session, then run:  vault update"