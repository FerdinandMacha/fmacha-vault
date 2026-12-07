# Runbook: Restoring a Client (Authenticator) After a Wipe

Use this when a phone or second machine that approves unlock requests has been wiped, reset, lost or replaced. A client holds only its own `age` private key. That key cannot be restored from the server or from ntfy, so a wiped client is a **new device that must be enrolled again**, not a restored one.

I have not run these commands. Rehearse this runbook with a dummy directory before you need it.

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

## What the client had and what survives

| Item | After the wipe |
| --- | --- |
| Device private key (`device.key`) | Gone, unless you made a deliberate encrypted backup |
| Its slot file (`slot-<device>.age`) on the server and in backups | Still exists, but now undecryptable by anyone who lacks the old key |
| ntfy topic UUID, scripts, server host name | Gone from the device, still on the server and your other devices |
| gocryptfs data and password | Untouched, since the client never held the password in the clear |

## Step 0: Decide what kind of wipe this was

- **Benign:** you reset your own device and it is back in your hands. The old key is simply gone.
- **Lost, stolen or possibly compromised:** the device or its key may be in someone else's hands. Anyone holding the old key and a copy of its slot file can recover the gocryptfs password.

Benign wipe: do Steps 1 to 6. Lost or suspect device: do Steps 1 to 6 and then the Revocation section, which is mandatory.

## Step 1: You need one working way in

To add the new client you must be able to read the password once, through one of:

1. **Another working authenticator** (the usual path).
2. **The paper master key**, using Path B in the server restore runbook.

If you have neither, the data cannot be recovered. This is why the second device and the paper key exist.

## Step 2: Prepare the new client

1. Reinstall the OS or app environment.
2. Install the tools. On a Fedora machine:

   ```bash
   sudo dnf install age curl jq
   ```

   On Android, install whatever runs your authenticator script (a Termux environment or your small app) and the ntfy app. I have not verified current Termux package names, so check before relying on them.
3. Set a screen lock with a PIN or biometric. The key is a bearer secret, so this is not optional.
4. Get the ntfy topic UUID (from `vault/meta-data/topic.txt` on the server), the server host name and the `authenticate` script from **another trusted device or your backup**. Do not send them through chat, email or a note app.

## Step 3: Generate a new device key

```bash
mkdir -p "$CROOT/keys" && chmod 700 "$CROOT/keys"
age-keygen | age -p -o "$CROOT/keys/device.key.age"     # asks for a passphrase
age -d "$CROOT/keys/device.key.age" | age-keygen -y      # prints the public key (age1...)
```

`CROOT` is the client's own directory root (it holds `bin/authenticate`, `client.conf` and `keys/`). Generate the key on the new device itself, never on another machine and then transferred. The last command prints the public key (`age1...`). Copy it somewhere you can transfer, since the public key is not secret.

Protect the private key as well as the platform allows:

- A passphrase-protected or Keystore-bound (unextractable) store is better than a plain file. A plain key plus any slot file gives the password with one command (see the top of this runbook).
- Never place it in cloud sync, a shared folder, or a backup that other people can read.
- If you keep a backup copy of the key, it is a second custodian: keep it encrypted and offline, and never on the same hard drive or SSD as any copy of the vault.

## Step 4: Create the new slot from another authenticator

Before you start, compare a short fingerprint of the new public key on both screens, because a swapped key would create a slot for someone else. Then, on a device that can still unlock (its key is `keys/device.key.age`, its slot for the safe is `vault/meta-data/slots/<safe>/slot-laptop.age`), run this once per safe the new device should open:

```bash
age -d -i <(age -d keys/device.key.age) slot-laptop.age | age -r NEW_DEVICE_PUBKEY -o slot-newdevice.age
```

The password passes through the pipe and is never written in the clear. The resulting file is ciphertext, so you can move it to the server over any channel (a USB stick, `scp`, a shared disk, ntfy).

If you are using the paper master key instead, mount each safe with the master key, create or rotate its password, and write all the slots as described in the server restore runbook, Path B.

## Step 5: Put the slot on the server and in backups

1. Copy `slot-newdevice.age` to `vault/meta-data/slots/<safe>/` on the server, once per safe.
2. Add it to the vault backup. A backup must hold both `vault/safes` and `vault/meta-data`.
3. Remove the **old** slot file of the wiped device from each safe's slot directory on the server and in the backup.
4. Create the new client's `client.conf` (topic, a device name that matches the slot file name, and the server host name).
5. Update your list of devices and public keys.

Deleting the old slot file only tidies up. It does not revoke the old key if copies of the slot exist elsewhere (backups, git history, a stolen device). Only rotating the password does that, as described below.

## Step 6: Verify end to end

1. On the server, run `bin/unlock <safe>`.
2. On the new client, run `bin/authenticate <safe>`. Confirm that exactly one request shows, that the host name is right, and that the code **computed by the client** matches the server's terminal.
3. Type the key passphrase (or approve with biometric, if the key is bound to the phone's Keystore).
4. Confirm that the safe mounts at `mnt/<safe>`, then run `bin/safe-lock <safe>` or let the idle timeout do it.
5. Repeat for each safe the device has a slot for, and once from a different device to prove that redundancy still works.

## Revocation: if the old device was lost, stolen or compromised

Do this immediately after Step 6, using the already-enrolled devices.

1. **Rotate the password of every safe the lost device had a slot for.** `gocryptfs -passwd` asks for the new password interactively and ignores external password sources for it, so you cannot hand it a new random password non-interactively. The known-safe method is a fresh safe with a new random password and a copy of the data (server restore runbook, Path B, step 3).
2. **Re-wrap the new password** for every remaining device only, excluding the lost one:

   ```bash
   printf %s "$PW" | age -r DEVICE_PUBKEY -o slot-device.age
   ```

   Do this for each remaining public key, then `unset PW`.
3. **Replace all slot files** of those safes on the server and in every backup, and delete the old ones.
4. **Change the ntfy topic UUID** in `vault/meta-data/topic.txt` on the server and in `client.conf` on every remaining device, since the lost device knew it.
5. **Write down the new master key** of every safe you recreated, and retire the old paper copy.
6. **Treat old copies of the vault as exposed.** The old password and old slots still open them, so anyone holding the lost device plus such a copy has your data. Rotation protects only the new state.

## Checklist for a restored client

- A new `keys/device.key.age` exists, is passphrase-protected (or Keystore-bound), and is not in cloud sync.
- The client's slot is in every relevant safe's slot directory on the server and in backups, and the old one is gone.
- No copy of the device key sits on the same drive as any copy of the vault.
- Unlock works from this client and from at least one other device.
- The client computes the short code itself and shows exactly one pending request at a time.
- The ntfy app is subscribed to the topic, and battery optimization will not delay notifications on a phone. Test it with the phone idle.
- If the old device was lost or suspect, the password of every affected safe, the slots and the topic UUID have been rotated.
- The device list and public keys are updated, and a rehearsal is scheduled.

## Security reminders

- Never copy a device private key between machines to "restore" it. A cloned key doubles your exposure. Enroll a new key instead.
- A device key plus a slot file recovers the password with one command, so keep clients behind screen locks, keep the master key on paper, and keep key copies and vault copies on different drives.
- Approve only requests you just started, and always compare the code.
- An unexpected request means the topic leaked. Deny it, change the UUID everywhere, and check the server.