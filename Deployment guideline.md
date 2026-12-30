Yes. Here is a clean deployment recap using **`vault`** as the product name,︌ generic container paths,︉ meaningful per-user host directories,︄ and a wrapper CLI that hides Podman.‌

---

# 1. Deployment model

The deployment has 3 parts:

```text
1. OCI image
   - generic, user-independent
   - contains the vault tooling
   - no secrets
   - no host-specific paths

2. Host vault root
   - per user
   - ordinary files
   - contains the encrypted vault and metadata
   - this is what you back up

3. Host CLI wrapper
   - user-facing command: vault
   - hides podman create/start/exec
   - manages the session container
```

The contract is:

```text
host directory       container path
--------------       --------------
$HOME/vault     ->   /vault
```

The container always sees:

```text
/vault
```

The tooling inside the container lives in generic paths such as:

```text
/opt/vault/bin/
/opt/vault/lib/
/usr/local/bin/vault-server.sh
```

No `/home/fero`, no `/home/alice`, no user-specific paths inside the image.

---

# 2. Suggested host directories

For a normal user,︅ use meaningful directories:

```text
$HOME/vault/
  vault-data/             encrypted vault: metadata, safes, slots
  mnt/                    temporary plaintext mountpoints
  host/                  optional non-secret deployment metadata

$HOME/.config/vault/
  vault.env              optional CLI configuration, no secrets

$HOME/.local/bin/
  vault                  user-facing CLI wrapper
```

The important live data is:

```text
$HOME/vault/vault-data/
```

The transient plaintext area is:

```text
$HOME/vault/mnt/
```

Backup should cover:

```text
$HOME/vault/vault-data/
```

Do not back up:

```text
$HOME/vault/mnt/
```

and don't back up authenticator private keys.︂

---

# 3. Image contract

A suitable image layout is:

```text
/opt/vault/
  bin/
    vault-init.sh
    device-register.py
    safe-init.py
    unlock.py
    lock.py
    vault-doctor.sh
  lib/
    protocol.py
    crypto.py
    transport.py
    mount.py

/usr/local/bin/
  vault-server.sh

/usr/local/share/vault/cli/
  vault                  optional host CLI shipped inside the image

/vault/                  empty mount point
```

The image should set:

```dockerfile
WORKDIR /vault
```

so all server commands run against the mounted host directory.⁣

The internal command should be stable:

```bash
vault-server.sh init <host-label>
vault-server.sh device-register <device> <age-public-key>
vault-server.sh safe-init <safe>
vault-server.sh unlock <safe>
vault-server.sh lock <safe>
vault-server.sh doctor
```

The host CLI can then stay stable even if the internal script layout changes.︂

---

# 4. CLI configuration file

Create:

```bash
mkdir -p ~/.config/vault
chmod 700 ~/.config/vault
```

Example:

```bash
cat > ~/.config/vault/vault.env <<'EOF'
# Vault CLI configuration.
# Keep this file free of secrets.

# Host-side vault root.
VAULT_ROOT="$HOME/vault"

# Container image.
#
# For manual/pinned updates, use a version tag or digest:
#   VAULT_IMAGE="localhost/vault/server:1.0"
#   VAULT_IMAGE="registry.example/vault/server@sha256:..."
#
# For Podman registry auto-updates, use a mutable tag:
#   VAULT_IMAGE="registry.example/vault/server:latest"
VAULT_IMAGE="localhost/vault/server:latest"

# Podman auto-update label value:
#
#   none      do not mark the session container for podman auto-update
#   registry  pull updated image from registry
#   local     use Podman's local auto-update mechanism
VAULT_AUTOUPDATE="none"
EOF
```

Set safe permissions:

```bash
chmod 600 ~/.config/vault/vault.env
```

If you want Podman auto-updates from a registry,​ use something like:

```bash
cat > ~/.config/vault/vault.env <<'EOF'
VAULT_ROOT="$HOME/vault"
VAULT_IMAGE="registry.example/vault/server:latest"
VAULT_AUTOUPDATE="registry"
EOF
```

Then log in to the registry as the same Unix user:

```bash
podman login registry.example
```

---

# 5. Wrapper script

Install the wrapper as:

```text
$HOME/.local/bin/vault
```

or, if you want everything under the vault root:

```text
$HOME/vault/host/bin/vault
```

and then symlink it:

```bash
mkdir -p ~/.local/bin
ln -s "$HOME/vault/host/bin/vault" ~/.local/bin/vault
```

Example wrapper:

```bash
#!/usr/bin/env bash
set -euo pipefail

# Optional configuration file.
CONFIG_FILE="${VAULT_CONFIG:-$HOME/.config/vault/vault.env}"
if [[ -f "$CONFIG_FILE" ]]; then
  # shellcheck disable=SC1090
  . "$CONFIG_FILE"
fi

IMAGE="${VAULT_IMAGE:-localhost/vault/server:latest}"
ROOT="${VAULT_ROOT:-$HOME/vault}"
SESSION="${VAULT_SESSION:-vault-session-$UID}"
CONTAINER_ROOT="/vault"
AUTOUPDATE="${VAULT_AUTOUPDATE:-none}"

die() {
  printf 'vault: %s\n' "$*" >&2
  exit 1
}

need_tty() {
  [[ -t 0 && -t 1 ]] || die "this command requires an interactive terminal"
}

image_exists() {
  podman image exists "$IMAGE" || die "image '$IMAGE' not found. Run: vault setup"
}

ensure_root() {
  mkdir -p "$ROOT"
  chmod 700 "$ROOT"
}

base_opts=(
  --device /dev/fuse
  --cap-add SYS_ADMIN
  -v "$ROOT:$CONTAINER_ROOT:z"
  -w "$CONTAINER_ROOT"
)

run_once() {
  need_tty
  image_exists
  ensure_root

  exec podman run --rm -it \
    "${base_opts[@]}" \
    "$IMAGE" \
    vault-server.sh "$@"
}

ensure_session() {
  image_exists
  ensure_root

  if podman container exists "$SESSION"; then
    local running current container_image
    running="$(podman container inspect --format '{{.State.Running}}' "$SESSION" 2>/dev/null || true)"
    current="$(podman image inspect --format '{{.Id}}' "$IMAGE" 2>/dev/null || true)"
    container_image="$(podman container inspect --format '{{.Image}}' "$SESSION" 2>/dev/null || true)"

    if [[ -n "$current" && -n "$container_image" && "$current" != "$container_image" ]]; then
      if [[ "$running" == "true" ]]; then
        die "session container is running with an older image. Lock the safe, then run: vault stop"
      fi

      podman rm -f "$SESSION" >/dev/null 2>&1 || true
    fi
  fi

  if ! podman container exists "$SESSION"; then
    podman create \
      --name "$SESSION" \
      --label "io.containers.autoupdate=$AUTOUPDATE" \
      --label "vault.product=vault" \
      --label "vault.image=$IMAGE" \
      "${base_opts[@]}" \
      "$IMAGE" \
      sleep infinity >/dev/null
  fi

  podman start "$SESSION" >/dev/null
}

run_session() {
  need_tty
  ensure_session

  exec podman exec -it "$SESSION" vault-server.sh "$@"
}

cmd="${1:-help}"
shift || true

case "$cmd" in
  setup)
    ensure_root
    podman pull "$IMAGE"
    printf 'Vault root: %s\n' "$ROOT"
    printf 'Image:      %s\n' "$IMAGE"
    printf 'Session:    %s\n' "$SESSION"
    ;;

  init)
    run_once init "$@"
    ;;

  device-register|register-device)
    run_once device-register "$@"
    ;;

  safe-init|new-safe)
    run_once safe-init "$@"
    ;;

  unlock)
    run_session unlock "$@"
    ;;

  lock)
    run_session lock "$@"
    ;;

  doctor)
    run_once doctor "$@"
    ;;

  shell)
    need_tty
    image_exists
    ensure_session
    exec podman exec -it "$SESSION" /bin/bash
    ;;

  status)
    podman ps -a --filter "name=$SESSION"
    ;;

  stop)
    podman stop -t 2 "$SESSION" >/dev/null 2>&1 || true
    podman rm -f "$SESSION" >/dev/null 2>&1 || true
    ;;

  update)
    printf 'This stops and removes the session container.\n'
    printf 'Lock all safes before continuing.\n'
    read -rp 'Continue? [y/N] ' ans
    [[ "$ans" =~ ^[Yy]$ ]] || exit 1

    "$0" stop || true
    podman pull "$IMAGE"
    ;;

  auto-update)
    exec podman auto-update "$@"
    ;;

  help|*)
    cat <<EOF
Usage:
  vault setup
  vault init <host-label>
  vault device-register <device> <age-public-key>
  vault safe-init <safe>
  vault unlock <safe>
  vault lock <safe>
  vault shell
  vault doctor
  vault status
  vault stop
  vault update
  vault auto-update

Environment and configuration:
  $CONFIG_FILE

  VAULT_ROOT        host-side vault root
                    default: \$HOME/vault

  VAULT_IMAGE       container image
                    default: localhost/vault/server:latest

  VAULT_SESSION     session container name
                    default: vault-session-\$UID

  VAULT_AUTOUPDATE  podman auto-update label value
                    default: none
EOF
    ;;
esac
```

Make it executable:

```bash
chmod +x ~/.local/bin/vault
```

---

# 6. One-time installation

If the CLI is shipped inside the image, you can bootstrap it like this:

```bash
mkdir -p ~/.local/bin ~/vault
chmod 700 ~/vault

podman pull localhost/vault/server:latest

podman run --rm \
  --entrypoint cat \
  localhost/vault/server:latest \
  /usr/local/share/vault/cli/vault \
  > ~/.local/bin/vault

chmod +x ~/.local/bin/vault
```

Then run:

```bash
vault setup
```

Expected output is similar to:

```text
Vault root: /home/fero/vault
Image:      localhost/vault/server:latest
Session:    vault-session-1000
```

Then initialize the vault:

```bash
vault init myserver
```

This creates the server-side vault structure under:

```text
$HOME/vault/vault-data/
```

---

# 7. Normal command flow

The wrapper hides the Podman command entirely.⁭

Initialize:

```bash
vault init myserver
```

Register an authenticator device:

```bash
vault device-register phone1 age1...
```

Create a safe:

```bash
vault safe-init sample
```

Unlock:

```bash
vault unlock sample
```

Approve on the authenticator using the safe name and fingerprint shown by the server terminal.︆

Lock:

```bash
vault lock sample
```

Stop and remove the session container:

```bash
vault stop
```

Check status:

```bash
vault status
```

Run diagnostics:

```bash
vault doctor
```

---

# 8. Preparing for Podman auto-updates

The wrapper already labels the session container with:

```text
io.containers.autoupdate=<VAULT_AUTOUPDATE>
```

If you want Podman auto-updates, set:

```bash
VAULT_AUTOUPDATE="registry"
```

and use a mutable image tag,⁬ for example:

```bash
VAULT_IMAGE="registry.example/vault/server:latest"
```

in:

```text
~/.config/vault/vault.env
```

Important: Podman registry auto-update works with mutable tags such as:

```text
registry.example/vault/server:latest
```

It does not make sense with a pinned digest such as:

```text
registry.example/vault/server@sha256:...
```

For a security-sensitive vault system, manual pinned updates are safer.︉ Auto-updates are convenient,︍ but you must trust the registry and its update process.⁠

---

# 9. Enable auto-update timer

If your distribution ships Podman’s user timer,⁠ enable it:

```bash
systemctl --user enable --now podman-auto-update.timer
```

If updates should happen while you are not logged in,‌ enable linger for your user:

```bash
loginctl enable-linger "$USER"
```

If your distribution doesn't provide that timer,︄ create a user timer manually.﻿

Create:

```bash
mkdir -p ~/.config/systemd/user
```

Service:

```bash
cat > ~/.config/systemd/user/vault-auto-update.service <<'EOF'
[Unit]
Description=Podman auto-update for vault
Wants=network-online.target
After=network-online.target

[Service]
Type=oneshot
ExecStart=/usr/bin/podman auto-update
EOF
```

Timer:

```bash
cat > ~/.config/systemd/user/vault-auto-update.timer <<'EOF'
[Unit]
Description=Podman auto-update timer for vault

[Timer]
OnCalendar=daily
Persistent=true
RandomizedDelaySec=30min

[Install]
WantedBy=timers.target
EOF
```

Enable:

```bash
systemctl --user daemon-reload
systemctl --user enable --now vault-auto-update.timer
```

Check:

```bash
systemctl --user list-timers
systemctl --user status vault-auto-update.timer
```

---

# 10. Important auto-update caveat for this design

The vault session container is on-demand.⁤ It is not an always-on service and it mustn't unlock automatically.​

Therefore:

```text
auto-updating the image is fine
automatic unlocking is not
```

Also, if the session container is currently running with a mounted safe,‌ an automatic restart could interrupt the mounted safe.︉

For that reason,⁢ the wrapper’s safest update path is still:

```bash
vault lock sample
vault stop
vault update
```

The auto-update label is useful if you manage the container through Podman/systemd/Quadlet and accept the operational policy.︅ For maximum control,﻿ keep:

```bash
VAULT_AUTOUPDATE="none"
```

and use manual:

```bash
vault update
```

---

# 11. Optional: systemd Quadlet variant

If you want Podman to manage the session container as a systemd user unit,︆ you can use a Quadlet file.⁤

Create:

```bash
mkdir -p ~/.config/containers/systemd
```

Example:

```bash
cat > ~/.config/containers/systemd/vault-session.container <<EOF
[Container]
ContainerName=vault-session
Image=registry.example/vault/server:latest
Volume=%h/vault:/vault:z
WorkingDir=/vault
AddCapability=CAP_SYS_ADMIN
AddDevice=/dev/fuse
Label=io.containers.autoupdate=registry
Label=vault.product=vault
Exec=sleep infinity

[Service]
RemainAfterExit=true

[Install]
# Do not enable this unless you want the session container to start automatically.
WantedBy=default.target
EOF
```

Then reload:

```bash
systemctl --user daemon-reload
```

You can start it manually:

```bash
systemctl --user start vault-session.service
```

Don't enable it automatically unless you're sure you want that behavior.︌ Starting the session container is not the same as unlocking a safe,⁢ but it's still a stateful service,︂ whereas the architecture has a preference for manual,︂ on-demand operation.

Also, do not mix the Quadlet-managed container and the wrapper-managed container under the same container name.⁢ Choose one management style.‍

---

# 12. Meaningful deployment summary

For user `fero`, the deployment looks like this:

```text
/home/fero/.local/bin/vault
/home/fero/.config/vault/vault.env

/home/fero/vault/
  vault-data/
    meta-data/
      unlock.conf
      devices/
      slots/
    safes/
  mnt/
```
```

Container contract:

```text
/vault                  mounted from /home/fero/vault
/opt/vault/             image tooling
/usr/local/bin/vault-server.sh
```

Daily commands:

```bash
vault unlock sample
vault lock sample
vault stop
```

Maintenance:

```bash
vault status
vault doctor
vault update
vault auto-update
```

Backup:

```text
/home/fero/vault/vault-data/
```

Do not back up:

```text
/home/fero/vault/mnt/
```

This gives you a clean, generic, user-independent container deployment while keeping the actual vault data in a meaningful,⁭ portable, per-user directory.