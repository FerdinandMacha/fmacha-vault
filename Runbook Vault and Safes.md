# Runbook: Vault and Safes (corrected to the current scripts)

Status: draft. Written by reading the scripts in the project (`vault-init.sh`, `auth-init`, `device-register.py`, `pair`, `safe-init.py`, `unlock.py`, `approve.py`, `lock.py`, `safe-add-device.py` and `lib/*.py`). The owner has tested `device-register.py` and `safe-init.py`; I have not run the rest. Rehearse the whole runbook in a scratch directory before real secrets go in, and keep the originals until Section 12 says otherwise.

## 1. What this runbook replaces

The earlier runbook ("Directory Encryption with a Vault and Safes, Self-Contained Root") describes an older bash prototype. The scripts you have now differ from it. This version follows the scripts.

| Topic | Old runbook | Current scripts |
| --- | --- | --- |
| `vault-init.sh` | No arguments, validates a hand-written `unlock.conf` | `vault-init.sh <host-label>`: creates the vault and writes `unlock.conf` with a generated topic and `HOST_LABEL` |
| Device enrolment | Public key passed to `safe-init` | `auth-init`, then `device-register.py` with a deliberate `yes` after comparing fingerprints, then `pair` |
| Safe creation | `safe-init <safe> <device>=<pubkey> ...` | `safe-init.py <safe-name>`: shows the registered devices for confirmation, then wraps the password to **every** one of them. Extra arguments are refused |
| Master key | Printed by `safe-init`, written on paper | Never shown or stored. Recoverable only while an enrolled device key, its slot and `gocryptfs.conf` survive |
| Size limit | Found out at the first unlock | Checked by `safe-init.py` at creation. Nothing is created if the request would not fit |
| Names | `[A-Za-z0-9._-]+` | `[a-z0-9][a-z0-9-]{0,30}` for safes and devices |
| Unlock (server) | bash `unlock`, protocol v3, reply on `TOPIC-reply` | `unlock.py`, protocol v1, reply on the same topic, tagged with the request id |
| Approve (client) | `authenticate`, the owner reads a code by eye | `approve.py SAFE FINGERPRINT`, the owner **types** the fingerprint from the vault terminal |
| Device key | Passphrase-protected `device.key.age` | Plain `keys/device.key`. `approve.py` cannot read a `.age` key |
| Request lifetime | 120 s | 300 s |
| Lock | `safe-lock` | `lock.py` |

## 2. Roles and layout

Two directory roots, one per machine. Both contain `bin/` and `lib/`. The two `lib/` directories must be identical.

```
SERVER ROOT (the vault machine)
  bin/    vault-init.sh  device-register.py  safe-init.py  unlock.py  lock.py
  lib/    protocol.py  crypto.py  transport.py  mount.py
  vault/
    meta-data/unlock.conf              NTFY, TOPIC, IDLE, HOST_LABEL
    meta-data/devices/<device>.pub     registered public keys
    meta-data/slots/<safe>/slot-<device>.age
    safes/<safe>/                      gocryptfs ciphertext
  mnt/<safe>/                          plaintext appears here only while unlocked

AUTHENTICATOR ROOT (phone-side machine, called vault-auth)
  bin/    auth-init  pair  approve.py  safe-add-device.py
  lib/    the same four files
  keys/   device.key  device.name  device.pub
  conf/   <label>.conf               one pairing per vault
```

The server never holds a device private key. The authenticator never touches gocryptfs or the safes.

## 3. Prerequisites

Server (Fedora):

```bash
sudo dnf install gocryptfs age python3 fuse3
```

Authenticator:

```bash
sudo dnf install age python3
```

`curl` is optional: `pair` uses it only for a soft reachability check. The Python scripts use the standard library for HTTP. In a container the server also needs `/dev/fuse`, the `SYS_ADMIN` capability and `fusermount3`. Check this against your container runtime, since I have not verified it.

Install the scripts, copy `lib/` to both roots, and compare:

```bash
chmod 700 bin/* 
sha256sum lib/*.py        # run on both machines: the output must be identical
```

`lib/protocol.py` must be the version that contains `device_fingerprint()`: `device-register.py` and `safe-init.py` import it. Keep both `lib/` copies identical. Remove the old bash `device-register` and `safe-init` from `bin/` so they cannot be run by mistake.

## 4. Keep secrets out of Git

If the server root sits inside a repository:

```bash
cat > "$ROOT/.gitignore" <<'EOF'
/sample-dir/
/mnt/
/vault/
/keys/
/conf/
EOF
git -C "$ROOT" ls-files sample-dir | head
git -C "$ROOT" log --oneline --all -- sample-dir | head
```

If the originals were ever committed, treat their contents as exposed and plan to rotate them. Do not run `git add -A` while a safe is mounted.

## 5. Initialize the vault (server)

```bash
cd "$ROOT"
bin/vault-init.sh myserver
```

The argument is the host label: 1 to 24 characters from `A-Za-z0-9-`. The script refuses to run if `vault/` already exists and is not empty. It creates `vault/safes`, `vault/meta-data/slots`, `vault/meta-data/devices` and writes `vault/meta-data/unlock.conf`:

```
NTFY=https://ntfy.sh
TOPIC=fmacha-vault-<random uuid>
IDLE=5m
HOST_LABEL=myserver
```

Notes:

- The topic is a weak secret. Do not paste it into chat or email.
- `IDLE=5m` is what `vault-init.sh` writes. A comment in `protocol.py` says the default is `2h`, but that constant is not what the script uses. Edit `IDLE` in `unlock.conf` if you want something else. The format is `([0-9]+[hms])+`, for example `30m`.
- `HOST_LABEL` is required by the Python side and is shown to the owner on every request.

## 6. Enrol the first authenticator

There are three steps, in this order: create the key on the authenticator, register its public key on the server, pair the authenticator with the vault.

### 6.1 Create the device key (authenticator)

```bash
cd "$AUTH_ROOT"
bin/auth-init phone1
```

The device name follows `[a-z0-9][a-z0-9-]{0,30}`. It writes `keys/device.key`, `keys/device.name` and `keys/device.pub`, refuses to overwrite an existing key, and prints the public key and a **fingerprint** (the first 12 hex characters of the SHA-256 of the public key, in groups of four).

The key is a plain file with mode 600. That is the "plain file under the OS boundary" option of Q1: any malware running as this user can read it. It is acceptable only as a conscious downgrade. `gen-authkeys.sh` produces the same three files on a USB stick through a throwaway container if you prefer to generate the key off the machine.

### 6.2 Register the public key (server)

```bash
python3 bin/device-register.py phone1 age1...PUBLIC_KEY...
```

The script validates the name and the key, refuses duplicates (the same name, or the same key under another name), lets `age` parse the key, and then shows the device name and its fingerprint with a warning. Open the **authenticator's screen**, compare its fingerprint with the one shown, group by group, and type `yes` only if they match. Any other answer registers nothing.

The answer is read from the terminal itself (`/dev/tty`), so a script, a pipe or a process without a terminal cannot answer for you. A process that opens its own pseudo-terminal still can, so the check stops non-interactive malware and relies on you for everything else. This is the only moment where a swapped public key could get in silently, because the key arrives through a channel an attacker might influence. Do not confirm out of habit, or because the command was prepared for you. The key is written to `vault/meta-data/devices/<name>.pub` with mode 600.

Check:

```bash
ls "$ROOT/vault/meta-data/devices"        # phone1.pub
```

### 6.3 Pair (authenticator)

Copy the server's `vault/meta-data/unlock.conf` to the authenticator over a trusted channel, then:

```bash
bin/pair /path/to/unlock.conf
```

`pair` reads only `NTFY`, `TOPIC` and `HOST_LABEL` and writes `conf/<label>.conf`. It refuses a label that is already paired unless you pass `--force` (use it for a new topic after revocation), and refuses the same topic under another label. It then polls the topic once. A warning about reachability means you should fix the network before approving anything.

### 6.4 Register more devices now

Repeat 6.1 to 6.3 for every device that should get a slot in the first safe. `safe-init.py` wraps to every device registered at that moment, and a device registered later gets no slot until you add one (Section 13).

## 7. Device limit per safe

The transport limit is 4096 bytes per request, and every enrolled device adds one slot of about 340 to 350 bytes. `safe-init.py` builds the real request for the new safe and refuses to create it if it does not fit, naming the byte count and the slot count. Measured with the label `myserver` and short device names: **10 devices take 3601 bytes, 11 take 3943, 12 do not fit**. With the longest allowed label and names, 10 still fit. After creation `safe-init.py` prints the request size and how many more devices fit, and `unlock.py` repeats the check at every unlock. To see the count in advance:

```bash
ls "$ROOT/vault/meta-data/devices"/*.pub | wc -l       # up to 10 always fit; 11 only with short names
```

## 8. Create a safe (server)

Before migrating, take a baseline of the originals. The manifest holds file names, so it goes to RAM:

```bash
TMP=${XDG_RUNTIME_DIR:-/dev/shm}
( cd "$ROOT/sample-dir" && find . -type f -print0 | sort -z | xargs -0 sha256sum ) > "$TMP/sample-manifest.txt"
find "$ROOT/sample-dir" -type f | wc -l
du -sh "$ROOT/sample-dir"
```

Then create the safe:

```bash
python3 bin/safe-init.py sample
```

Only the safe name is an argument. Any other argument is refused, and every registered device gets a slot.

The script first lists every registered device with its fingerprint and registration time, and asks for `yes` on the terminal. A device you do not recognise, or one registered when you did not register anything, means stop: answer anything else, delete its `.pub` file from `vault/meta-data/devices` and find out how it got there.

After your confirmation it builds the safe in a scratch directory inside `vault/`. A 32-byte random password (44 characters in base64) goes to `gocryptfs -init` through its stdin, and one `slot-<device>.age` is written for each registered device. It then builds the unlock request this safe would produce and refuses if it exceeds 4096 bytes. Only when every step has succeeded are the safe, its slots and its mount point moved into place. On any failure nothing is kept. It also refuses if the safe, its slot directory or its mount point already exists.

**No master key is shown or stored.** gocryptfs runs with its output captured and discarded, and the password exists only in memory, in the pipe to gocryptfs and inside the slots. Recovery therefore depends on three things surviving together: the key of at least one enrolled device, that device's slot, and `vault/safes/<safe>/gocryptfs.conf`. If every authenticator is lost, wiped or revoked at once, the data of that safe cannot be recovered.

Keep at least two authenticators in different places, and include `gocryptfs.conf` and the slots in every backup. While one device still works, the master key can be derived from the password in its slot and `gocryptfs.conf` with `gocryptfs-xray -dumpmasterkey` (tested with gocryptfs 2.4.0). That command prints the key, so use it only deliberately.

Check:

```bash
ls -A "$ROOT/vault/safes/sample"                  # gocryptfs.conf and gocryptfs.diriv
ls -l "$ROOT/vault/meta-data/slots/sample"        # one slot-<device>.age per device, about 244 bytes each
ls -A "$ROOT/mnt/sample"                          # empty
```

## 9. First unlock

On the server:

```bash
python3 bin/unlock.py sample
```

It builds a request for this one safe with a fresh one-time lockbox, publishes it, reads it back from the topic, and prints:

```
UNLOCK REQUEST for safe 'sample'
  fingerprint:  xxxx-xxxx-xxxx-xxxx   <- compare with the authenticator
  valid until:  ~HH:MM:SS (5m)
  request id:   xxxxxxxx...
```

If it aborts because the request did not appear on the topic, nothing is waiting for a reply. Fix the transport and run it again. If it aborts on size, you have too many slots (Section 7).

On the authenticator, type the safe name and the fingerprint exactly as the **server terminal** shows them. The order is safe first, fingerprint second:

```bash
bin/approve.py sample xxxx-xxxx-xxxx-xxxx
```

The fingerprint may be typed in any case, with or without hyphens or spaces. `approve.py` then:

1. reads the latest message of each paired topic;
2. selects the request whose locally computed fingerprint equals what you typed;
3. checks that its safe equals the name you typed;
4. finds this device's own slot in the request;
5. shows server, safe, fingerprint and time left, with red alerts if something is off;
6. asks `Release safe 'sample' to server 'myserver'? [y/N]` and releases only on `y`.

The server waits up to 300 seconds, ignores junk replies, and mounts only when a reply opens with its lockbox and the password is accepted by gocryptfs. It then prints the mount path.

If `approve.py` says that the latest message is not a valid request, or that no request has your fingerprint, something else was published after yours, or a value was mistyped. Treat it as a possible intrusion: check the topic, and run `unlock.py` again. Do not approve anything whose fingerprint you did not take from your own server terminal.

## 10. Copy the data in and verify

```bash
mountpoint "$ROOT/mnt/sample"
rsync -aH "$ROOT/sample-dir"/ "$ROOT/mnt/sample"/
( cd "$ROOT/mnt/sample" && sha256sum -c "$TMP/sample-manifest.txt" --quiet ) && echo "CHECKSUMS OK"
diff -r "$ROOT/sample-dir" "$ROOT/mnt/sample" && echo IDENTICAL
find "$ROOT/mnt/sample" -type f | wc -l            # must equal the count from Section 8
```

Then confirm that the ciphertext is unreadable:

```bash
ls "$ROOT/vault/safes/sample" | head                 # names look scrambled
grep -rlF "SOME_KNOWN_TEXT" "$ROOT/vault/safes/sample" ; echo "exit=$?"     # expect exit=1
```

Lock, check that it is empty, then unlock again from a **second** device. There is no paper master key, so a second working authenticator is your recovery path: do not skip this.

```bash
python3 bin/lock.py sample
ls -A "$ROOT/mnt/sample"                             # expect nothing
```

`lock.py` says `already locked` if nothing is mounted. A failed unmount usually means files are still open.

Check that your backup contains `vault/safes/sample/gocryptfs.conf`, `gocryptfs.diriv` and every slot in `vault/meta-data/slots/sample`. Then delete the manifest:

```bash
rm -f "$TMP/sample-manifest.txt"
```

## 11. Daily use

```bash
python3 bin/unlock.py sample          # server: prints a fingerprint and waits
bin/approve.py sample FINGERPRINT     # authenticator: type the values from the server terminal, answer y
python3 bin/lock.py sample            # optional; the idle timeout also locks
```

Work only inside `mnt/sample`. Ctrl-C on the server cancels the wait. The request stays on the topic, but its lockbox is gone, so a late reply is useless.

## 12. Dealing with the plaintext originals

Do not delete `sample-dir` until all of these hold: Section 10 passed in full including the unlock from a second device, at least two authenticators are enrolled and kept in different places, and the ciphertext and slots are backed up. A backup must cover both `vault/safes` (with `gocryptfs.conf`) and `vault/meta-data`.

`rm -r` does not securely erase anything. Btrfs is copy-on-write and SSDs remap blocks, so `shred` is unreliable. Full-disk encryption is the real protection. Check the Git history once more: deleting the working copy changes nothing there.

## 13. Add a device later

A device added after `safe-init.py` needs a slot for each safe it should open, created by an already enrolled device so the password is never exposed.

1. On the new device run `auth-init` (6.1).
2. On the server run `device-register.py` and confirm the fingerprint (6.2). Do this first, so later `safe-init.py` runs include it.
3. On the new device run `pair` (6.3).
4. Copy one existing slot of the safe, for example `vault/meta-data/slots/sample/slot-phone1.age`, to a scratch directory on an enrolled authenticator. It is ciphertext.
5. On the enrolled authenticator:

```bash
cd "$AUTH_ROOT"
python3 bin/safe-add-device.py /tmp/newslot/slot-phone1.age phone2="$(cat /path/to/phone2.pub)"
```

The arguments are the existing slot and `<device>=<pubkey>`. An identity file is an optional third argument and defaults to `keys/device.key`. The output is named `slot-phone2.age` and written **next to the input slot**. It is never overwritten.

6. Copy the new slot to the server as `vault/meta-data/slots/sample/slot-phone2.age`, then `chmod 600` it.
7. Delete the scratch directory. Update the backup.
8. Repeat steps 4 to 7 for every safe the device should open.
9. Test: run `unlock.py sample` and approve from the **new** device.

If the new slot pushes the request over 4096 bytes, `unlock.py` refuses with a message. That is your device limit.

## 14. Errors and what they mean

| Message | Meaning and fix |
| --- | --- |
| `vault already exists, refusing` | `vault-init.sh` found a non-empty `vault/`. Never re-run it on a live vault |
| `no terminal to ask you on` | `device-register.py` or `safe-init.py` ran without a terminal (a script, a pipe, a scheduled job). Run it yourself in a terminal. Do not work around it |
| `not confirmed, NOT registered` / `not confirmed, nothing was created` | Any answer other than `yes`. If the fingerprints did not match, stop and find out why |
| `this key is already registered under another name` | The same public key exists in `devices/` under a different name |
| `no devices registered, run device-register first` | `safe-init.py` found no `.pub` files |
| `devices 'a' and 'b' have the same public key` | Two `.pub` files hold the same key. Remove one deliberately |
| `usage: safe-init.py <safe-name>` | An extra argument was given. There are no device arguments: every registered device gets a slot |
| `safe already exists, refusing` | Safe, slot directory or mount point exists. Remove deliberately or choose another name |
| `request is N bytes, the transport limit is 4096` | Too many slots. `safe-init.py` creates nothing; `unlock.py` sends nothing. Use fewer devices for that safe |
| `gocryptfs -init failed` | gocryptfs refused; its message follows. Check that it is installed and that the vault directory is writable |
| `unknown safe ... not found` | The safe name has no `gocryptfs.conf` in `vault/safes/` |
| `has no slots` | The slot directory is empty |
| `mount point ... is not empty` / `already mounted` | One request unlocks exactly one safe. Lock it, or empty the directory |
| `our request did not appear on the topic` | Transport problem. Nothing is waiting. Run again |
| `no paired server in conf/` | Run `pair` on this authenticator |
| `none has the fingerprint you typed` | Stale, substituted or mistyped. Treat as possible intrusion |
| `the request is for safe X, you named Y` | Values came from different requests. Treat as possible intrusion |
| `this request has no slot for this device` | The device has no slot for that safe (Section 13) |
| `this device's key cannot open its slot` | Wrong key or damaged slot |
| `reply ... password is WRONG` (red, on the server) | A reply opened with the lockbox but the password is wrong. Junk or an attack. The server keeps waiting |
| `no approval before the request ran out` | Nothing was mounted. Run `unlock.py` again |

## 15. Security reminders

- Compare the fingerprint **every time**, and take it from the server terminal. Never copy it from the topic.
- At every registration, read the fingerprint on the authenticator's screen and answer `yes` only after comparing. Same-user malware can compute the expected value itself, so only your comparison catches a swapped key.
- Read the device list that `safe-init.py` shows before every `yes`. A device you did not register means stop.
- An unexpected request means the topic leaked. Deny it, change the topic (a new `TOPIC` in `unlock.conf`, then `pair --force` on every device), and check the server.
- While a safe is mounted, its plaintext is readable by any process running as your user. Keep sessions short.
- `keys/device.key` is a plain file. It is the single custodian of every safe it has a slot for. Keep it out of cloud sync and backups.
- Never copy a device private key to the server, and never copy it between machines to restore it. Enrol a new device instead.
- There is no paper master key. Keep at least two enrolled authenticators in different places, and back up `gocryptfs.conf` together with the slots.
- Treat `bin/`, `lib/` and `unlock.conf` as code: writable only by your account.

## 16. Open items found while writing this

Differences and gaps found while writing and testing this runbook. I have not changed any of them.

- The architecture handover (Section 7, "Initialize a safe", and Section 12) and both restore runbooks (Path B) still assume a paper master key. Dropping it is a design decision that those documents need to reflect.
- The device confirmation stops non-interactive malware only. A process that opens its own pseudo-terminal can answer `yes`. The registration time that `safe-init.py` shows comes from the file's modification time, which same-user malware can set.
- `vault-init.sh`, `auth-init` and `pair` are still bash and repeat the name patterns inline, so the "one common place" rule from the architecture holds only for the Python scripts. `auth-init` hard-codes the 12-character fingerprint, so `DEVICE_FP_LEN` in `protocol.py` must stay at 12 until it is ported.
- `pair` strips a trailing `# comment` from a value, but `protocol.read_conf` does not. A line such as `HOST_LABEL=x  # note` pairs successfully and is then refused by `unlock.py`.
- `protocol.py` says `DEFAULT_IDLE = "2h"` is written by `vault-init.sh`, but `vault-init.sh` writes `5m`.
- The guide for `safe-add-device.py` says to run `approve FINGERPRINT SAFE`. The code takes `SAFE FINGERPRINT`.
- `approve.py` accepts only a plain `keys/device.key`. Passphrase protection (Q1) needs a change in `approve.py`, not only in the runbook.
- `mount.py` assumes gocryptfs exit code 12 means a wrong password. Its own comment says to verify this on your version.
- In `safe-init.py` the password exists briefly in Python memory and cannot be wiped. A hard crash during creation could leave a scratch directory `vault/.new-<safe>-*` behind. It holds ciphertext only.
- Idle behaviour with files held open, the Btrfs erasure caveat and the container FUSE setup are untested.
- Backup, restore, revocation with password rotation (Q5) and the verification suite still need runbooks written against these scripts. The two restore runbooks and the revocation steps in them still use the old bash flow and file names.
