# Vault Deployment Runbook

This runbook covers deploying the `vault` server software using the files in
`deploy/`. It follows the deployment model in `Deployment guideline.md`:

1. **OCI image** — generic, user-independent, no secrets, no host paths.
2. **Host vault root** — per-user `$HOME/vault/`, contains encrypted data.
3. **Host CLI wrapper** — `vault` command that hides Podman.

---

## 0. Prerequisites

On the host (Fedora Workstation assumed):

```bash
sudo dnf install -y podman fuse3 fuse3-fuse
systemctl --user enable --now podman.socket
```

You also need `~/.local/bin` on your `PATH` (usually already the case on Fedora).

---

## 1. Install Host-Side Files

Run once per host user:

```bash
cd /home/fero/Github/fmacha-vault/deploy
./install-host.sh
```

What it does:

| Step | File | Destination | Purpose |
|---|---|---|---|
| 1 | `host/.local/bin/vault` | `$HOME/.local/bin/vault` | User-facing CLI wrapper |
| 2 | `host/.config/vault/vault.env` | `$HOME/.config/vault/vault.env` | CLI configuration (template) |
| 3 | — | `$HOME/vault/` | Vault root directory (mode 700) |

The wrapper is now available as:

```bash
vault --help
# or just
vault
```

Expected output lists all subcommands: `setup`, `init`, `device-register`,
`safe-init`, `unlock`, `lock`, `doctor`, `shell`, `status`, `stop`, `update`.

All operations are manual and on-demand. Nothing starts at boot, nothing
lingers after logout, and there are no timers.

---

## 2. Build the Container Image

Build the generic server image (no secrets baked in):

```bash
cd /home/fero/Github/fmacha-vault/deploy
./build-image.sh
# or with a custom tag:
./build-image.sh localhost/vault/server:1.0
```

This uses `deploy/Containerfile`, which:

- Starts from `alpine:3.21` (small base image)
- Installs `age`, `gocryptfs`, `fuse3`, `qrencode`, `python3`
- Copies the tooling into `/opt/vault/bin/` and `/opt/vault/lib/`
- Installs `vault-server.sh` at `/usr/local/bin/vault-server.sh`
- Installs the host CLI at `/usr/local/share/vault/cli/vault`
- Creates the empty mount point `/vault`
- Sets `WORKDIR /vault` and `ENTRYPOINT ["vault-server.sh"]`

Verify the image:

```bash
podman images | grep vault
```

---

## 3. One-Time Setup

```bash
vault setup
```

Expected output:

```
Vault root: /home/fero/vault
Image:      localhost/vault/server:latest
Session:    vault-session-1000
```

This pulls the image and confirms the configuration. Edit
`$HOME/.config/vault/vault.env` if you want a different image tag or registry.

### (Optional) Bootstrap CLI from the image instead of the deploy directory

If you prefer to extract the wrapper from the built image:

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
vault setup
```

---

## 4. Initialize the Vault

```bash
vault init myserver
```

This creates the server-side vault structure under `$HOME/vault/vault-data/`:

```
$HOME/vault/vault-data/
  meta-data/
    unlock.conf
    devices/
    slots/
  safes/
```

Edit `unlock.conf` if you want to change `NTFY`, `TOPIC`, `IDLE`, or
`HOST_LABEL`. The topic is randomly generated on init.

---

## 5. Register an Authenticator Device

On the **authenticator** (e.g. a phone or another machine), generate a device key:

```bash
# on the authenticator
source/auth-init phone1
```

This prints a public key. Copy it to the vault server and register it:

```bash
# on the vault server
vault device-register phone1 age1<public-key>
```

The command shows the fingerprint and asks you to type `yes` to confirm it
matches what the authenticator displayed. After registration, every new safe
gets a slot for this device.

---

## 6. Create a Safe

```bash
vault safe-init sample
```

This:

- Lists registered devices and asks for `yes` confirmation
- Generates a random safe password (never shown or stored)
- Creates a gocryptfs-encrypted directory under `$HOME/vault/vault-data/safes/sample/`
- Writes one encrypted slot per device under
  `$HOME/vault/vault-data/meta-data/slots/sample/`
- Creates the mount point `$HOME/vault/mnt/sample/`

Output includes the request size and how many more devices could be added
before exceeding the ntfy message limit.

---

## 7. Daily Operations

### Unlock a safe

```bash
vault unlock sample
```

This publishes an unlock request to ntfy, shows a fingerprint and QR code on
the terminal, and waits for approval. On the authenticator:

```bash
source/approve.py sample <fingerprint>
```

Compare the fingerprint on both sides, type `y` to approve. The server
decrypts the password, mounts the safe at `$HOME/vault/mnt/sample/`, and
forgets the password. The safe auto-locks after the `IDLE` period (default
`2h`).

### Lock a safe

```bash
vault lock sample
```

### Check status

```bash
vault status
```

### Run diagnostics

```bash
vault doctor
```

Checks that the vault root is mounted, required tools are present, `/dev/fuse`
exists, and reports device/safe counts.

### Open a shell in the container

```bash
vault shell
```

### Stop the session container

```bash
vault stop
```

---

## 8. Maintenance

### Update the image

Updates are manual and on-demand — just like `dnf update`. You run them when
you choose, and you are responsible for seeing them through:

```bash
vault lock sample        # lock all safes first
vault stop
vault update             # pulls the new image
```

If you are logged out while `vault update` is pulling the image, the pull
simply fails or completes on its own — nothing starts automatically either way.
There are no timers, no lingering services, and nothing starts at boot.

---

## 9. Backup

Back up only the encrypted vault data:

```bash
# what to back up
$HOME/vault/vault-data/          # meta-data (unlock.conf, devices, slots) + safes/

# do NOT back up
$HOME/vault/mnt/            # transient plaintext mountpoints
```

Also back up each authenticator's private device key separately, on different
media. Losing a device key means losing access to any safe whose slot was
wrapped to that key.

---

## 10. File Reference

### Container image content (`deploy/vaultimage/`)

| Path | Description |
|---|---|
| `vaultimage/opt/vault/bin/vault-init.sh` | Bash script: create a new vault root |
| `vaultimage/opt/vault/bin/device-register.py` | Register an authenticator device public key |
| `vaultimage/opt/vault/bin/safe-init.py` | Create an encrypted safe with per-device slots |
| `vaultimage/opt/vault/bin/unlock.py` | Publish unlock request, mount after approval |
| `vaultimage/opt/vault/bin/lock.py` | Unmount a safe |
| `vaultimage/opt/vault/bin/vault-doctor.sh` | Run diagnostics |
| `vaultimage/opt/vault/lib/protocol.py` | Shared rules, constants, config parsing |
| `vaultimage/opt/vault/lib/crypto.py` | age/age-keygen wrappers |
| `vaultimage/opt/vault/lib/mount.py` | gocryptfs / fusermount3 mount/unmount |
| `vaultimage/opt/vault/lib/transport.py` | ntfy HTTP transport |
| `vaultimage/opt/vault/vault-data` → `/vault` | Symlink so scripts reach host-mounted data |
| `vaultimage/opt/vault/mnt` → `/vault/mnt` | Symlink for mount points |
| `vaultimage/usr/local/bin/vault-server.sh` | Stable dispatch entry point |
| `vaultimage/usr/local/share/vault/cli/vault` | Host CLI (shipped inside image) |
| `vaultimage/vault/` | Empty mount point placeholder |

### Host-side files (`deploy/host/`)

| Path | Description |
|---|---|
| `host/.local/bin/vault` | CLI wrapper — install to `$HOME/.local/bin/vault` |
| `host/.config/vault/vault.env` | Configuration template — install to `$HOME/.config/vault/vault.env` |

### Scripts (`deploy/`)

| Script | Purpose |
|---|---|
| `build-image.sh` | Build the OCI image with Podman |
| `install-host.sh` | Install host-side wrapper, config, vault root |

---

## 10. Troubleshooting

| Problem | Likely cause | Fix |
|---|---|---|
| `image '...' not found. Run: vault setup` | Image not built or not pulled | `vault setup` or `podman pull localhost/vault/server:latest` |
| `gocryptfs is not installed` | Missing dependency in image | Rebuild image; Containerfile installs `gocryptfs` |
| `/dev/fuse missing` | Container lacks fuse device | Wrapper passes `--device /dev/fuse`; ensure host has fuse3 |
| `session container is running with an older image` | Image was rebuilt while container running | `vault stop`, then retry |
| Safe won't mount | Wrong password or device has no slot | Ensure device was registered **before** `safe-init` |
| Fingerprint mismatch on authenticator | Different request or mistyped code | Re-read fingerprint from server terminal; re-run approve |

For deeper operational details, see the documents in the repository root:
`Runbook Vault and Safes.md`, `Architecture Handover Approve-to-Unlock Encrypted Safes.md`,
and `Authenticator enrollment.md`.