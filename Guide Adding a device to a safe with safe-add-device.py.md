# Guide: Adding a device to a safe with safe-add-device.py

**Run on:** an already enrolled authenticator.  **Result:** one new slot file that lets a new device unlock one safe.

## 1. What the script does

A safe's password exists only inside slots, one per enrolled device. `safe-add-device.py` opens an existing slot with the private key of an enrolled device, then encrypts the password again to the public key of the new device. The output is a new slot file. The password is held in memory only and is never written to disk.

Run it on the authenticator, never on the server. The server must not hold a device private key (Architecture Principle 1).

## 2. Where everything lives

Paths below use your current layout. `SERVER_ROOT` is the server's directory root (the one containing `bin/`, `lib/`, `mnt/`, `vault/`). `AUTH_ROOT` is the authenticator's `vault-auth/`.

| Item | Location | Role |
| --- | --- | --- |
| Script | `AUTH_ROOT/bin/safe-add-device.py` | Must sit beside a `lib/` directory, or one level below a directory that has `lib/`. `AUTH_ROOT/lib/` is found automatically. |
| Libraries needed | `AUTH_ROOT/lib/crypto.py`, `AUTH_ROOT/lib/protocol.py` | Already present on your authenticator. |
| **Input: existing slot** | **`SERVER_ROOT/vault/meta-data/slots/<safe>/slot-<enrolled-device>.age`** | Source of the password. Bring a copy to the authenticator. It is ciphertext, so the copy is safe. The new slot is written into the same directory as this copy. |
| **Input: enrolled device private key** | **`AUTH_ROOT/keys/device.key`** or **`AUTH_ROOT/keys/device.key.age`** | Default: the script takes device.key, else device.key.age, from AUTH\_ROOT/keys. An optional third argument names another identity file. It must be the key of the device the input slot was made for. The `.age` variant is passphrase-protected, and age asks for the passphrase. |
| Enrolled device name | `AUTH_ROOT/keys/device.name` | Tells you which `slot-<name>.age` to take from the server. |
| **Input: new device public key** | The new device's `keys/device.pub` | Starts with `age1`. |
| Output (new slot) | The directory that holds your copy of the existing slot. It must be writable. | Written next to the existing slot, never overwritten. File name is fixed: `slot-<new-device>.age`. |
| **Final destination of the output** | **`SERVER_ROOT/vault/meta-data/slots/<safe>/slot-<new-device>.age`** | Where `unlock.py` finds it. |

Example with your names: for the safe `test-safe1` and an enrolled device `test-authenticator1`, the input slot is `vault/meta-data/slots/test-safe1/slot-test-authenticator1.age`, and a new device `phone2` ends up at `vault/meta-data/slots/test-safe1/slot-phone2.age`.

## 3. Before you start

- `age` and `age-keygen` are installed on the authenticator.
- You know the **safe name** (for example `test-safe1`).
- You have a copy of one existing slot of that safe on the authenticator (see Section 2).
- You know the **new device's name**: lowercase letters, digits and hyphens, starting with a letter or digit, at most 31 characters (`[a-z0-9][a-z0-9-]{0,30}`).
- You have the new device's public key.
- The directory that holds your copy of the existing slot is writable and does not already contain `slot-<new-device>.age`. The script never overwrites.

## 4. Run the script

Syntax:

```
safe-add-device.py <existing-slot.age> <device>=<age1pubkey> [<identity[.age]>]
```

Example, from `AUTH_ROOT`:

```
cd ~/vault-auth
python3 bin/safe-add-device.py \
    /tmp/newslot/slot-test-authenticator1.age \
    phone2="$(cat /path/to/new-device.pub)"
```

Notes:

- `$(cat ...)` removes the trailing newline. The public key must be exactly `age1` plus 58 characters.
- By default the script uses `keys/device.key`, else `keys/device.key.age`. If the key is elsewhere, pass it as an optional third argument. For a `.age` key the script asks for the passphrase.
- The output file is named after the device before the `=`: `slot-<device>.age`, in the directory of the existing slot. There is no output argument.
- Success prints `Created <output>`, then a reminder to copy it to `<server root>/vault/meta-data/slots/<safe>/` on the server and to update the backup.

## 5. Put the result in place

Transfer the new file (any method you prefer) to:

**`SERVER_ROOT/vault/meta-data/slots/<safe>/`**

so that the final path is **`SERVER_ROOT/vault/meta-data/slots/<safe>/slot-<new-device>.age`**.

Then check on the server:

- The file name is exactly `slot-<new-device>.age`.
- Permissions match the rest of the vault: `chmod 600` on the file, and the directories stay `700`.
- Nothing else is needed on the server for the slot. `unlock.py` reads every `slot-*.age` in that directory.

Once the new slot is on the server, delete the scratch directory on the authenticator. It holds both the copied input slot and the new slot.

## 6. Check that it worked

1. On the server, run an unlock for the safe. The request now carries a slot for the new device, and the vault terminal shows the safe name and the fingerprint.
2. Approve it from the **new** device: run approve FINGERPRINT SAFE, typing the two values exactly as the vault terminal shows them. approve reads the request itself from the latest message on its paired topic, so nothing is pasted. Check the server, safe and expiry it shows, answer y, and confirm that the safe mounts.
3. Lock the safe again.

The new device also needs its own pairing (what `pair` does), so it knows the topic and server label. A slot alone is not enough: approve reads only the topics of the pairings in conf/, so without a pairing it finds no request.

If approve refuses because the latest message on a topic is not a valid request, or because no request has the fingerprint you typed, a different message was published after yours or a value was mistyped. Treat it as a possible intrusion, check the topic, and run the unlock again.

## 7. Repeat per safe

A slot belongs to one safe. To let the new device open several safes, repeat Sections 4 and 5 for each safe, using an input slot from that safe's directory.

## 8. Errors and what they mean

| Message | Cause and fix |
| --- | --- |
| `usage: safe-add-device.py ...` (exit code 2) | Wrong number of arguments. The script takes two or three. |
| `expected <device>=<age1pubkey>, got: ...` | Missing or extra `=`. Use exactly `name=age1...`. |
| `device name: ... breaks the rule` / `public key: ... breaks the rule` | Name or key has the wrong format. Check for a stray newline or space. |
| `cannot read the existing slot` / `cannot read the identity` | Wrong path or permissions. |
| `no device key in ...: run auth-init, or pass an identity file` | Neither `keys/device.key` nor `keys/device.key.age` exists, and no identity was given. |
| `... already exists; it is never overwritten` | Remove it deliberately, or copy the existing slot into another directory. The script refuses to overwrite. |
| `the directory is not writable: ...` | Copy the existing slot into a directory you can write to. |
| Decryption error from age | The identity is not the key the input slot was made for, or the slot is damaged. Use the slot named after this device's `keys/device.name`. |

Every failure leaves no output file behind.

## 9. Capacity and security notes

- Each slot adds about 330 bytes (base64) to the unlock request, and the transport limit is 4096 bytes. In practice that allows roughly 8 to 10 devices per safe. `unlock.py` refuses to send an oversized request with a clear message.
- Never copy an authenticator's private key to the server to run this script there. That puts the single custodian key on the machine that malware may read.
- Enrolling a device gives it the same power as every other enrolled device for that safe. If a device is lost, do not just delete its slot. Follow the revocation procedure (password rotation, new slots, new topic).
- Keep the backup in step. A backup must contain the slot metadata as well as the ciphertext.- Enrolling a device gives it the same power as every other enrolled device for that safe. If a device is lost, do not just delete its slot. Follow the revocation procedure (password rotation, new slots, new topic).
- Keep the backup in step. A backup must contain the slot metadata as well as the ciphertext.