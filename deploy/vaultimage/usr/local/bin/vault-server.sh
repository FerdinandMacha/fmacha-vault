#!/bin/sh
# vault-server.sh: stable internal entry point for the vault container.
# Routes the subcommand to the implementation under /opt/vault/bin.
set -eu

BIN=/opt/vault/bin
cmd="${1:-help}"
shift || true

case "$cmd" in
  init)
    exec "$BIN/vault-init.sh" "$@"
    ;;
  device-register)
    exec uv run --directory /opt/vault python "$BIN/device-register.py" "$@"
    ;;
  safe-init)
    exec uv run --directory /opt/vault python "$BIN/safe-init.py" "$@"
    ;;
  unlock)
    exec uv run --directory /opt/vault python "$BIN/unlock.py" "$@"
    ;;
  lock)
    exec uv run --directory /opt/vault python "$BIN/lock.py" "$@"
    ;;
  doctor)
    exec "$BIN/vault-doctor.sh" "$@"
    ;;
  *)
    cat <<EOF
Usage: vault-server.sh <command> [args]

Commands:
  init <host-label>                  Create a new vault root
  device-register <device> <age-pub> Register an authenticator device
  safe-init <safe>                   Create an encrypted safe
  unlock <safe>                      Publish unlock request and mount safe
  lock <safe>                        Unmount a safe
  doctor                             Run diagnostics
EOF
    exit 1
    ;;
esac