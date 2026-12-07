# Runbook: Restoring the gocryptfs Directory After a Server Wipe

Use this when the server has been wiped or replaced and you need the vault and its safes mounted and unlockable through the ntfy flow again. Everything here assumes the design: one vault (a directory root) holding safes, each safe with its own random gocryptfs password, master key and set of `age`-wrapped slots (one per device), a one-time lockbox over ntfy, and a paper master key per safe as the last resort.

I have not run these commands. Rehearse this runbook on a VM with a dummy directory before you need it for real.

## Read this first: copies, drives, and one command

**Simple copies must not share a drive.** A copy of the vault (the safes plus the slot files) and a copy of an authenticator's private key are both plain files. Never keep one of each on the same hard drive or SSD, and never in the same backup set or cloud account. Together they are the password: the vault copy supplies the slot, and the key opens it.

**How easy the extraction is.** Anyone holding an authenticator's private key and any slot file of a safe can print that safe's gocryptfs password with one command:

```bash
age -d -i device.key vault/meta-data/slots/<safe>/slot-<device>.age
```

If the key file is passphrase-protected, the extraction is:

```bash
age -d -i <(age -d keys/device.key.age) vault/meta-data/slots/<safe>/slot-<device>.age
```

The output is the password of that safe. With the password and the safe's `gocryptfs.conf`, the safe mounts, so nothing else is needed. The passphrase on the key file is then the only thing in the way.

Slot files are not hard to get. They sit in every backup of the vault, and they are carried inside every unlock request on the public ntfy topic, which keeps messages for a while. So the device private key is the only thing between a copy of the vault and the password. Guard it, keep it off every drive that holds vault copies, and treat any backup of it as a second custodian.

## What you need before starting

| Item | Where it should be | Secret? |
| --- | --- | --- |
| Safes: `vault/safes/<safe>`, each with its own `gocryptfs.conf` and `gocryptfs.diriv` | Any backup (GitHub, shared disk) | No, ciphertext |
| Slot files: `vault/meta-data/slots/<safe>/slot-<device>.age` | In the same backup, taken at the same point as the safes | No, ciphertext |
| `bin/` scripts, `unlock.conf` and the ntfy topic (`vault/meta-data/topic.txt`) | Backup or on your devices | The topic is a weak secret |
| Device private keys (`age`) | Only on the devices, never on a drive that holds vault copies | Yes |
| Master key of each safe (printed by `gocryptfs -init`) | Paper, stored away from the devices | Yes |

A safe's ciphertext is useless without its `gocryptfs.conf`: it holds the master key wrapped under the password. The slots live in `vault/meta-data`, not beside the ciphertext, so the backup must hold both `vault/safes` and `vault/meta-data`, taken at the same point in time. Check that both are in your backup now, not during a disaster.

## Step 1: Prepare the server

1. Reinstall the OS and create your user.
2. Install the tools (Fedora):

   ```bash
   sudo dnf install gocryptfs age curl jq rsync
   ```
3. Create the directory root (use the same path as before if you can) and its folders:

   ```bash
   export ROOT=/home/fero/Github/Fedora-admin-tasks/local-safe
   mkdir -p "$ROOT/bin" "$ROOT/vault/meta-data" "$ROOT/vault/safes" "$ROOT/mnt"
   ```

## Step 2: Restore the ciphertext and slots

1. Copy the vault backup into `$ROOT/vault/`, both `safes/` and `meta-data/`, from the same backup point (clone the repo, or `rsync -a` from the shared disk). Mixing a newer safe with older slots, or the other way round, breaks unlocking after a password rotation.
2. Confirm the key files exist for each safe:

   ```bash
   ls -a "$ROOT/vault/safes/<safe>" | grep -E 'gocryptfs.(conf|diriv)'
   ```

   Both must be present. If `gocryptfs.conf` is missing, skip to Recovery Path B.
3. Restore the scripts (`bin/`), `vault/meta-data/unlock.conf` and `vault/meta-data/topic.txt`, then check the slots and recreate the mount points:

   ```bash
   ls "$ROOT/vault/meta-data/slots/<safe>"
   mkdir -p "$ROOT/mnt/<safe>"
   ```
4. Make the scripts executable and the vault private:

   ```bash
   chmod 700 "$ROOT"/bin/*
   chmod -R go-rwx "$ROOT/vault"
   ```

## Step 3: Unlock through the normal flow (Path A)

1. Run `"$ROOT/bin/unlock" <safe>` on the server. It creates a one-time keypair, publishes the challenge, reads its own message back from the topic, and prints the short code.
2. On your phone (or second machine), run `authenticate <safe>`. Check that exactly one request is shown, that the host name is right, and that the code **computed by the device** matches the server's terminal.
3. Type the key passphrase (or approve with biometric, if the key is bound to the phone's Keystore). The device unwraps its slot and replies encrypted to the one-time key.
4. The server decrypts the reply, checks the nonce, and mounts the safe at `$ROOT/mnt/<safe>`.
5. Verify:

   ```bash
   ls "$ROOT/mnt/<safe>"
   ```

   Open a few files to confirm they read correctly. Repeat for every safe.

If this works, you are done with recovery. Continue with the final checklist.

## Recovery Path B: No device can approve (or slots are lost)

Use this if every device is lost or wiped, the slot files are missing, or `unlock` fails for a reason you cannot fix quickly. This is what the paper master key is for.

1. Mount the safe with its master key, passing it on stdin so it does not appear in the process list:

   ```bash
   gocryptfs -masterkey=stdin "$ROOT/vault/safes/<safe>" "$ROOT/mnt/<safe>"
   ```

   Type or paste the master key from paper, then press Enter.
2. Confirm the data is readable.
3. **Rebuild the safe around a new password.** The safe approach is a fresh safe and a copy of the data. `gocryptfs -passwd` is not used, because it asks for the new password interactively and ignores external password sources for it, so it cannot take a random password:

   ```bash
   TMP=${XDG_RUNTIME_DIR:-/dev/shm}
   PWF=$(mktemp -p "$TMP")
   head -c 32 /dev/urandom | base64 -w0 > "$PWF"
   mkdir -p "$ROOT/vault/safes/<safe>-new" "$ROOT/mnt/<safe>-new"
   gocryptfs -init -passfile "$PWF" "$ROOT/vault/safes/<safe>-new"
   gocryptfs -passfile "$PWF" "$ROOT/vault/safes/<safe>-new" "$ROOT/mnt/<safe>-new"
   rsync -a "$ROOT/mnt/<safe>"/ "$ROOT/mnt/<safe>-new"/
   ```

   Check the exact `-passfile` usage in the gocryptfs manual, since I have not run these lines.
4. Write the new slot for each device you still have, using the same password file while it exists:

   ```bash
   mkdir -p "$ROOT/vault/meta-data/slots/<safe>-new"
   age -r PHONE_PUBKEY  -o "$ROOT/vault/meta-data/slots/<safe>-new/slot-phone.age"  "$PWF"
   age -r LAPTOP_PUBKEY -o "$ROOT/vault/meta-data/slots/<safe>-new/slot-laptop.age" "$PWF"
   rm -f "$PWF"
   ```

   If you also need new device keys, generate them first on each device, as in the client restore runbook (`age-keygen | age -p -o keys/device.key.age`).
5. Record the **new master key** printed by `-init` on paper, and destroy or mark the old one as retired.
6. Unmount both mount points. Then rename the `<safe>-new` entries to `<safe>` in `vault/safes`, `vault/meta-data/slots` and `mnt` (after moving the old ones away), and update the backup (new safe, new slots).
7. Run Step 3 to prove the normal flow works with the new setup.

## If the wipe was caused by a compromise

Assume the attacker saw whatever the server could see.

1. Treat the old gocryptfs password of every safe as exposed, and use Path B for each safe to rebuild it with a new password and new slots.
2. Change the ntfy topic UUID in `vault/meta-data/topic.txt` and in `client.conf` on every device.
3. Regenerate the keys of any device you suspect was involved.
4. Treat any copy of an old safe that an attacker could have taken as exposed, since the old password and master key will still open it.
5. Do not reuse the old backup of the scripts without reading them for changes.

## Final checklist

- Normal unlock works from at least two different devices, for every safe.
- Each safe unmounts (`bin/safe-lock <safe>`) and the idle timeout (`IDLE` in `unlock.conf`) works.
- The backup is refreshed and holds both halves of the vault: `vault/safes` (each safe's `gocryptfs.conf`, `gocryptfs.diriv` and encrypted files) and `vault/meta-data` (slots, topic, config).
- No backup of a device key sits on the same drive as a backup of the vault.
- The paper master key of each safe matches the current setup, with an offline third slot available.
- No plaintext password, temp file or one-time key is left on disk (check `$XDG_RUNTIME_DIR` and `/dev/shm`).
- A rehearsal is scheduled: pretend the phone is gone, unlock from the second device, rotate, and confirm the old slot no longer works.

## Security reminders

- Never paste the master key into a command line argument, a chat, a note app or the password store.
- A copy of the vault and a copy of a device key must never share a hard drive, SSD, backup set or cloud account: together they give the safe password with one command.
- Approve unlock requests only when you started them, and always compare the code.
- Any unexpected request means the topic leaked: deny it, change the topic everywhere, and check the server.