# Runbook: Directory Encryption with a Vault and Safes (Self-Contained Root)

This runbook sets up one vault on this device. The vault holds safes, and each safe is one gocryptfs-encrypted directory of secrets, unlocked through ntfy and one approving device. Everything lives under one directory root, so it works on a normal host, in a toolbox, or in a container. Nothing is written to `/etc` or any other global location.

I have not run these scripts. Treat the first run as a test, and keep the originals until Section 9 says otherwise.

## Design decisions this runbook follows

- **One vault per device.** The vault holds many safes. One directory of secrets becomes one safe, with its own random password, master key and slot set.
- **One topic serves all safes** in this vault. The safe name travels in the request and is part of the short code.
- **One request, one safe, one at a time.** There is no parallel unlocking.
- **One device key serves all safes.** If that device is compromised, every safe it has a slot for is compromised. This is accepted as the price of a single custodian.
- **The client may name the safe** (`authenticate sample`) as an integrity check. It is optional. When given, the client refuses requests for any other safe and warns about them.
- **Backup and restore are out of scope here.** They will be revisited separately.

## 1. Layout

```
local-safe/                           <- ROOT (one device, one vault)
  sample-dir/                         <- plaintext originals (to be migrated, then removed)
  vault/
    meta-data/
      unlock.conf                     <- NTFY base URL, TOPIC, IDLE, optional HOST_LABEL
      slots/<safe>/slot-<device>.age  <- the safe's password, wrapped per device
    safes/<safe>/                     <- one gocryptfs ciphertext directory per safe
  mnt/<safe>/                         <- mount point; plaintext appears here only while unlocked
  bin/                                <- scripts: vault-init, safe-init, safe-add-device, unlock, safe-lock, authenticate
  keys/ , client.conf                 <- client side only, see Section 5
```

A **safe** is one encrypted directory. The **vault** is the portable part: `vault/` holds every safe plus what is needed to unlock them with an approving device. `mnt/` sits outside the vault, so a copy of `vault/` never carries plaintext. The slots live in `meta-data` and not inside the safe, so each safe's ciphertext directory stays exactly as gocryptfs wrote it.

Set the root once per shell:

```bash
export ROOT=/home/fero/Github/Fedora-admin-tasks/local-safe
cd "$ROOT"
```

Every script finds its root from its own location (`bin/..`), so moving the whole directory root keeps everything working.

## 2. Prerequisites

On the server (Fedora):

```bash
sudo dnf install gocryptfs age curl jq rsync
```

In a container you also need FUSE access. Typically that means `/dev/fuse` passed into the container and an added `SYS_ADMIN` capability, and `fusermount3` installed inside. Check this against your container runtime's documentation, since I have not verified your setup. Also check that `/dev/shm` or `$XDG_RUNTIME_DIR` exists, because the scripts keep the password in RAM only and refuse to continue without such a directory.

## 3. Prepare the root and protect the repository

`local-safe` sits inside a Git repository (`Fedora-admin-tasks`). Plaintext secrets and the topic must never reach it.

```bash
mkdir -p "$ROOT/bin"
cat > "$ROOT/.gitignore" <<'EOF'
/sample-dir/
/mnt/
/keys/
/client.conf
/vault/
EOF
```

`/vault/` is ignored for now, which keeps the topic configuration and slots out of Git. Whether the safes (ciphertext) go to Git is a backup question for later.

Then check the current state of the originals:

```bash
git -C "$ROOT" ls-files sample-dir | head          # tracked? if anything prints, run: git -C "$ROOT" rm -r --cached sample-dir
git -C "$ROOT" log --oneline --all -- sample-dir | head   # was it ever committed?
```

If the originals were ever committed or pushed, they exist in the history. In that case, treat the secrets in them as exposed and plan to rotate them.

Also keep `mnt/` ignored and don't run `git add -A` while a vault is mounted. A mounted vault is plaintext.

## 4. Install the scripts

Create `unlock.conf`:

```bash
mkdir -p "$ROOT/vault/meta-data"
cat > "$ROOT/vault/meta-data/unlock.conf" <<'EOF'
NTFY=https://ntfy.sh
TOPIC=choose-a-unique-topic-name
IDLE=5m
# HOST_LABEL=myserver     # set a fixed name if the hostname changes (containers)
EOF
```

### `bin/vault-init`

Run this once for the vault, before initializing its first safe. It validates `unlock.conf` and creates the vault directories. The ntfy topic is configured in `unlock.conf`; `vault-init` does not generate a separate topic file.

`unlock` publishes to `$NTFY/$TOPIC` and listens for approvals at `$NTFY/$TOPIC-reply`. Each client's `TOPIC` in `client.conf` must match the server's `TOPIC`; copy it over a trusted channel. `NTFY` is the base server URL, such as `https://ntfy.sh`, not a URL that already includes the topic.

```bash
#!/bin/bash
# usage: vault-init
set -euo pipefail
umask 077
ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
VAULT=$ROOT/vault; META=$VAULT/meta-data
CONFIG=$META/unlock.conf

[ -r "$CONFIG" ] || { echo "Missing $CONFIG; configure NTFY and TOPIC first" >&2; exit 1; }
source "$CONFIG"
: "${TOPIC:?Set TOPIC in $CONFIG}"
[[ $TOPIC =~ ^[A-Za-z0-9_-]+$ ]] || { echo "Bad ntfy topic: $TOPIC" >&2; exit 1; }
NTFY=${NTFY:-https://ntfy.sh}
NTFY=${NTFY%/}
[[ $NTFY =~ ^https?://[^/]+$ ]] || { echo "NTFY must be a server base URL without a topic path" >&2; exit 1; }

mkdir -p "$META" "$VAULT/safes" "$ROOT/mnt"
echo "Vault initialized; TOPIC loaded from $CONFIG."
```

### `bin/safe-init`

```bash
#!/bin/bash
# usage: safe-init <safe> <device>=<age1pubkey> ...
set -euo pipefail
umask 077
ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
VAULT=$ROOT/vault; META=$VAULT/meta-data
S=${1:?usage: safe-init <safe> <device>=<age1pubkey> ...}; shift
[[ $S =~ ^[A-Za-z0-9._-]+$ ]] || { echo "Bad safe name" >&2; exit 1; }
[ "$#" -ge 1 ] || { echo "Give at least one device=pubkey" >&2; exit 1; }
declare -A DEVICES=()
for kv in "$@"; do
  DEVICE=${kv%%=*}; PUBKEY=${kv#*=}
  [[ $kv == *=* && $DEVICE =~ ^[A-Za-z0-9._-]+$ && $PUBKEY == age1* ]] || { echo "Bad argument: $kv" >&2; exit 1; }
  [[ -z ${DEVICES[$DEVICE]+x} ]] || { echo "Duplicate device: $DEVICE" >&2; exit 1; }
  DEVICES[$DEVICE]=1
done
CIPHER=$VAULT/safes/$S; SLOTS=$META/slots/$S; MOUNT=$ROOT/mnt/$S
[ -r "$META/unlock.conf" ] || { echo "Missing $META/unlock.conf; run vault-init first" >&2; exit 1; }
source "$META/unlock.conf"
: "${TOPIC:?Set TOPIC in $META/unlock.conf}"
[[ $TOPIC =~ ^[A-Za-z0-9_-]+$ ]] || { echo "Bad ntfy topic: $TOPIC" >&2; exit 1; }
NTFY=${NTFY:-https://ntfy.sh}
NTFY=${NTFY%/}
[[ $NTFY =~ ^https?://[^/]+$ ]] || { echo "NTFY must be a server base URL without a topic path" >&2; exit 1; }
[ ! -e "$CIPHER/gocryptfs.conf" ] || { echo "Safe '$S' is already initialized" >&2; exit 1; }
TMP=${XDG_RUNTIME_DIR:-/dev/shm}
[ -d "$TMP" ] && [ -w "$TMP" ] || { echo "No writable tmpfs directory" >&2; exit 1; }
mkdir -p "$CIPHER" "$SLOTS" "$MOUNT"
PW=$(mktemp -p "$TMP"); trap 'rm -f "$PW"' EXIT
head -c 32 /dev/urandom | base64 -w0 > "$PW"
gocryptfs -init -passfile "$PW" "$CIPHER"      # prints the MASTER KEY: write it on paper now
for kv in "$@"; do
  age -r "${kv#*=}" -o "$SLOTS/slot-${kv%%=*}.age" "$PW"
done
echo "Safe '$S' initialized. Password file wiped."
```

### `bin/safe-add-device` (run on an already-enrolled client)

This creates another slot without changing the safe's password. Copy an existing ciphertext slot from the server to an enrolled client, then run:

```bash
safe-add-device <existing-slot.age> <identity[.age]> <device>=<age1pubkey> <output-slot.age>
```

### `bin/unlock`

```bash
#!/bin/bash
# usage: unlock <safe>
set -euo pipefail
umask 077
ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
META=$ROOT/vault/meta-data
[ -r "$META/unlock.conf" ] && source "$META/unlock.conf"
NTFY=${NTFY:-https://ntfy.sh}; IDLE=${IDLE:-5m}; MAXMSG=${MAXMSG:-4000}
: "${TOPIC:?Set TOPIC in $META/unlock.conf}"
[[ $TOPIC =~ ^[A-Za-z0-9_-]+$ ]] || { echo "Bad ntfy topic: $TOPIC" >&2; exit 1; }
NTFY=${NTFY%/}
[[ $NTFY =~ ^https?://[^/]+$ ]] || { echo "NTFY must be a server base URL without a topic path" >&2; exit 1; }
S=${1:?usage: unlock <safe>}
[[ $S =~ ^[A-Za-z0-9._-]+$ ]] || { echo "Bad safe name" >&2; exit 1; }
CIPHER=$ROOT/vault/safes/$S; SLOTS=$META/slots/$S; MOUNT=$ROOT/mnt/$S
[ -f "$CIPHER/gocryptfs.conf" ] || { echo "No such safe: $S" >&2; exit 1; }
TMP=${XDG_RUNTIME_DIR:-/dev/shm}
[ -d "$TMP" ] && [ -w "$TMP" ] || { echo "No writable tmpfs directory" >&2; exit 1; }
HOST=${HOST_LABEL:-$(hostname)}
WORK=$(mktemp -d -p "$TMP"); trap 'rm -rf "$WORK"' EXIT

mountpoint -q "$MOUNT" && { echo "Safe '$S' is already mounted."; exit 0; }
compgen -G "$SLOTS/slot-*.age" >/dev/null || { echo "No slots for '$S'" >&2; exit 1; }

# One-time lockbox
age-keygen -o "$WORK/eph.key" 2>/dev/null
EPH=$(age-keygen -y "$WORK/eph.key")
NONCE=$(head -c16 /dev/urandom | od -An -tx1 | tr -d '[:space:]')
EXP=$(( $(date +%s) + 120 ))
CODE=$(printf '%s|%s|%s|%s|%s' "$EPH" "$NONCE" "$HOST" "$S" "$EXP" \
  | sha256sum | cut -c1-16 | sed 's/..../& /g; s/ $//')

# Challenge, carrying this safe's wrapped slots only
SLOTJSON=$(for f in "$SLOTS"/slot-*.age; do
  n=${f##*/slot-}; n=${n%.age}
  jq -n --arg n "$n" --arg s "$(base64 -w0 "$f")" '{($n):$s}'
done | jq -s 'add')
MSG=$(jq -cn --arg host "$HOST" --arg safe "$S" --arg nonce "$NONCE" --arg eph "$EPH" \
  --argjson exp "$EXP" --argjson slots "$SLOTJSON" \
  '{v:3,host:$host,safe:$safe,nonce:$nonce,eph:$eph,exp:$exp,slots:$slots}')
SIZE=$(printf %s "$MSG" | wc -c)
[ "$SIZE" -le "$MAXMSG" ] || { echo "ABORT: challenge is $SIZE bytes; limit is $MAXMSG (ntfy's hard limit is 4096). Too many slots?" >&2; exit 1; }
curl -fsS -d "$MSG" "$NTFY/$TOPIC" >/dev/null

# Read our own message back, to catch a silent publish failure
sleep 1
curl -fsS "$NTFY/$TOPIC/json?poll=1&since=2m" \
  | jq -e --arg n "$NONCE" 'select(.event=="message") | .message | fromjson? | select(.nonce==$n)' >/dev/null \
  || { echo "ABORT: could not confirm my own challenge on the topic." >&2; exit 1; }

echo "Challenge sent: safe '$S' on $HOST (valid 120 s)."
echo "Code: $CODE"
echo "Approve on your device only if its code matches this one."

# Wait for a reply; try every candidate, since fake replies can exist
PASS=""
while [ "$(date +%s)" -lt "$EXP" ] && [ -z "$PASS" ]; do
  while read -r ct; do
    PLAIN=$(printf %s "$ct" | base64 -d 2>/dev/null | age -d -i "$WORK/eph.key" 2>/dev/null) || continue
    [ "$(head -n1 <<<"$PLAIN")" = "$NONCE" ] || continue
    PASS=$(tail -n +2 <<<"$PLAIN"); break
  done < <(curl -fsS "$NTFY/$TOPIC-reply/json?poll=1&since=3m" \
    | jq -r --arg n "$NONCE" 'select(.event=="message") | .message | fromjson? | select(.nonce==$n) | .ct')
  [ -n "$PASS" ] || sleep 2
done
[ -n "$PASS" ] || { echo "Timed out. Nothing mounted." >&2; exit 1; }

printf %s "$PASS" > "$WORK/pw"; unset PASS PLAIN
gocryptfs -passfile "$WORK/pw" -idle "$IDLE" "$CIPHER" "$MOUNT"
echo "Mounted safe '$S' at $MOUNT (idle unmount after $IDLE)."
```

### `bin/safe-lock`

```bash
#!/bin/bash
# usage: safe-lock <safe>
set -euo pipefail
ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
S=${1:?usage: safe-lock <safe>}
[[ $S =~ ^[A-Za-z0-9._-]+$ ]] || { echo "Bad safe name" >&2; exit 1; }
fusermount3 -u "$ROOT/mnt/$S"
```

### `bin/authenticate` (client)

The client uses the same layout under its own root. The one-shot implementation is in [`source/authenticate`](./source/authenticate); install it as `$CROOT/bin/authenticate`. Run it after the ntfy notification: it fetches active challenges once, displays the locally computed code, and requires you to enter the matching code from the server terminal before decrypting the device's slot and sending the encrypted reply. It does not wait in the background or approve automatically.

## 5. Client: device key and config

On the Fedora approving device, install `age curl jq` and set up a private client root. The `authenticate` source is in `vault-sources/source/`; `safe-add-device` is only needed when enrolling another device.

```bash
sudo dnf install age curl jq
CROOT="$HOME/.local/share/vault-auth"
mkdir -p "$CROOT/bin" "$CROOT/keys"
chmod 700 "$CROOT" "$CROOT/bin" "$CROOT/keys"
install -m 700 /path/to/vault-sources/source/authenticate "$CROOT/bin/authenticate"
```

Generate a passphrase-protected device identity and print its public key:

```bash
umask 077
age -p -o "$CROOT/keys/device.key.age" <(age-keygen)
age -d "$CROOT/keys/device.key.age" | age-keygen -y
```

The private identity stays on the client; give the printed `age1...` public key to the server. The passphrase protects the identity file at rest and is requested when `authenticate` decrypts it.

Copy the server's `TOPIC` value to the client over a trusted channel (not chat or email):

```bash
source "$ROOT/vault/meta-data/unlock.conf" && printf '%s\n' "$TOPIC" # on the server
```

Create the client config:

```bash
cat > "$CROOT/client.conf" <<EOF
TOPIC=PASTE-THE-SERVERS-TOPIC
NAME=laptop
KEYFILE="$CROOT/keys/device.key.age"
NTFY=https://ntfy.sh
EXPECT_HOST=myserver
EOF
chmod 600 "$CROOT/client.conf"
```

`NAME` must match the slot file name (`slot-laptop.age` means `NAME=laptop`). `TOPIC` and `NTFY` must match the server's `unlock.conf`. `EXPECT_HOST` should match the server's hostname or its `HOST_LABEL`.

## 6. Take a baseline of the originals

On the server. The manifest holds file names, so it goes to RAM and is deleted at the end.

```bash
TMP=${XDG_RUNTIME_DIR:-/dev/shm}
( cd "$ROOT/sample-dir" && find . -type f -print0 | sort -z | xargs -0 sha256sum ) > "$TMP/sample-manifest.txt"
find "$ROOT/sample-dir" -type f | wc -l
du -sh "$ROOT/sample-dir"
```

## 7. Initialize the safe

Initialize the vault once before its first safe. This validates the shared topic configuration and creates the vault directories:

```bash
"$ROOT/bin/vault-init"
```

Use the device public key(s) from Section 5. The name `sample` is the safe name. It becomes `vault/safes/sample`, and its slots go to `vault/meta-data/slots/sample`. Add more devices as extra `name=key` arguments.

```bash
"$ROOT/bin/safe-init" sample laptop=age1PASTE_PUBLIC_KEY_HERE
```

The command prints the **master key**. Write it on paper immediately and keep it away from your devices. Never paste it into the repository, a note app or chat, and clear your terminal scrollback afterwards.

Check the result:

```bash
ls -A "$ROOT/vault/safes/sample"            # gocryptfs.conf and gocryptfs.diriv must be present
ls "$ROOT/vault/meta-data/slots/sample"      # slot-laptop.age
```

### Add another device later

The new device generates its own keypair and sends its public key (`age1...`) to you over a trusted channel. Its configured `NAME` must match the new slot name. An already-enrolled client can make the new slot without exposing the password as a file:

1. Copy an existing slot, such as `slot-laptop.age`, from the server to the enrolled client. It is ciphertext.
2. On that client, run `safe-add-device` with the old slot, that client's private identity, and the new device's public key:

   ```bash
   "$CROOT/bin/safe-add-device" \
     /path/to/slot-laptop.age \
     "$CROOT/keys/device.key.age" \
     phone=age1PUBLIC_KEY_FROM_PHONE \
     /path/to/slot-phone.age
   ```

   For an unencrypted identity file, pass its path instead of `device.key.age`. The script decrypts the old slot and re-encrypts the password directly to the new device; the password is not written to a file.
3. Copy `slot-phone.age` to the server at `vault/meta-data/slots/sample/slot-phone.age` and include it in backups. Configure the new client's `NAME=phone`.

Do not run `safe-init` again to add a device; it is only for creating a new safe.

## 8. Unlock, copy the data in, and verify

1. Check the size guard without sending anything:

   ```bash
   MAXMSG=0 "$ROOT/bin/unlock" sample ; echo "exit=$?"     # expect ABORT: challenge is NNN bytes
   ```

   The number printed is the real challenge size for this safe. It must stay under 4000.
2. Start the unlock on the server:

   ```bash
   "$ROOT/bin/unlock" sample
   ```

   It prints a code and waits.
3. On the client:

   ```bash
   "$CROOT/bin/authenticate" sample
   ```

   Check the safe name, check that the code matches the server's, then type the request number and your key passphrase.
4. Confirm the mount, then copy:

   ```bash
   mountpoint "$ROOT/mnt/sample"
   rsync -aH "$ROOT/sample-dir"/ "$ROOT/mnt/sample"/
   ```

   The trailing slashes matter, since they copy the contents and not the folder.
5. Verify the content:

   ```bash
   ( cd "$ROOT/mnt/sample" && sha256sum -c "$TMP/sample-manifest.txt" --quiet ) && echo "CHECKSUMS OK"
   diff -r "$ROOT/sample-dir" "$ROOT/mnt/sample" && echo IDENTICAL
   find "$ROOT/mnt/sample" -type f | wc -l        # must equal the count from Section 6
   ```
6. Verify that the data is encrypted at rest:

   ```bash
   ls "$ROOT/vault/safes/sample" | head          # names should look scrambled
   grep -rlF "SOME_KNOWN_TEXT" "$ROOT/vault/safes/sample" ; echo "exit=$?"    # expect exit=1
   ```

   Replace `SOME_KNOWN_TEXT` with a phrase that appears in one of your files.
7. Lock, then confirm it is empty and that unlocking again works:

   ```bash
   "$ROOT/bin/safe-lock" sample
   ls -A "$ROOT/mnt/sample"                         # expect nothing
   "$ROOT/bin/unlock" sample                        # approve again, then check the files are back
   ```
8. Test the paper master key on a spare mount point:

   ```bash
   mkdir -p "$ROOT/mnt/sample-mk"
   gocryptfs -masterkey=stdin "$ROOT/vault/safes/sample" "$ROOT/mnt/sample-mk"    # type or paste the master key
   ls "$ROOT/mnt/sample-mk" | head
   fusermount3 -u "$ROOT/mnt/sample-mk" && rmdir "$ROOT/mnt/sample-mk"
   ```
9. Lock the safe again and delete the manifest:

   ```bash
   "$ROOT/bin/safe-lock" sample
   rm -f "$TMP/sample-manifest.txt"
   ```

The `-idle 5m` timeout locks the safe by itself after five idle minutes. The setting lives in `vault/meta-data/unlock.conf`.

## 9. Dealing with the plaintext originals

Do not delete `sample-dir` until all of these hold:

- Section 8 passed in full, including the master key test.
- The master key is on paper, away from your devices.
- The ciphertext and slots are backed up. The backup procedure comes in a separate runbook, so until then, keep the originals.

When you do delete it:

- `rm -r` does not securely erase anything. Fedora Workstation uses Btrfs by default, which writes copy-on-write, and SSDs remap blocks, so `shred` is unreliable on both. Old plaintext may remain recoverable. The dependable protection is full-disk encryption on the disk.
- Check the Git history again (Section 3). If the originals were ever committed, deleting the working copy changes nothing there.

## 10. Daily use

```bash
"$ROOT/bin/unlock" sample          # on the server: prints a code and waits
"$CROOT/bin/authenticate" sample   # on the client: compare the code, approve
"$ROOT/bin/safe-lock" sample       # optional; the idle timeout does it anyway
```

Work only inside `$ROOT/mnt/sample`.

## 11. Security notes

- **Compare the code every time.** The client computes it itself from the request, including the safe name. A mismatch means the request is not the one your server made. Deny it.
- **Any unexpected request** means the topic leaked. Deny it, change `TOPIC` in `vault/meta-data/unlock.conf` and `client.conf` on every device, and check the server.
- **The safe name is an integrity check.** Naming it on the command line makes the client reject requests for other safes and warn about them.
- **The challenge size limit is 4096 bytes** on ntfy. The guard aborts at 4000 and reports the real size. The slot count per safe is the budget.
- **While a safe is mounted, it is plaintext** for anything running as your user. Keep the unlocked window short, and keep `mnt/` out of Git.
- **The device key is the single custodian.** Losing control of it exposes every safe it has a slot for. Keep it passphrase-protected, never in cloud sync.
- **The scripts and the config are code.** Keep `bin/`, `vault/meta-data/unlock.conf` and `client.conf` writable only by your account, because they are executed or sourced.

## 12. Not covered here

- Backup, restore after a wipe, and device replacement or revocation will be revisited separately. The slots live in `vault/meta-data/slots`, not beside the ciphertext, so a backup has to cover both `vault/safes` and `vault/meta-data`.
- The earlier verification suite assumed the older layout and config files. It needs an update for this layout and the safe naming before it will run.
- Adding a second safe needs only `safe-init <name> ...` and its own migration, reusing the same devices and topic. I have not walked through that case here.
