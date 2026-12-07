#!/bin/bash
# usage: gen-authkeys.sh <usb-mount-dir> [device-name]
# Generates an age authenticator device key in a throwaway container, writing straight to a USB stick mounted on the host.
set -euo pipefail

STICK=${1:?usage: gen-authkeys.sh <usb-mount-dir> [device-name]}
NAME=${2:-phone}
OUT=$STICK/authkeys

[[ $NAME =~ ^[a-z0-9][a-z0-9-]{0,30}$ ]] || { echo "Bad device name: $NAME" >&2; exit 1; }
[ -d "$STICK" ] || { echo "Not a directory: $STICK" >&2; exit 1; }
[ ! -e "$OUT/device.key" ] || { echo "$OUT/device.key already exists; not overwriting" >&2; exit 1; }
mkdir -p "$OUT"

# Runs inside the container. $1 is the device name.
INNER='
set -euo pipefail
dnf install -y -q age
age-keygen -o /out/device.key
age-keygen -y /out/device.key > /out/device.pub
printf "%s\n" "$1" > /out/device.name
sync
'

podman run --rm --security-opt label=disable \
  -v "$OUT":/out \
  registry.fedoraproject.org/fedora:latest \
  bash -c "$INNER" _ "$NAME"

ls -la "$OUT"
echo "Public key (give this to the server):"
cat "$OUT/device.pub"