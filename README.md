# fmacha-vault

`fmacha-vault` is a self-contained, homelab-oriented system for keeping
directories of secrets encrypted and unlocking them only after approval from a
separate authenticator device.

Each vault can contain several **safes**. A safe is one gocryptfs-encrypted
directory protected by a random password, with a separate password slot for
every enrolled device. Unlock requests travel over ntfy, while the safe
password is released only after the owner approves the request on an
authenticator and confirms the displayed fingerprint.

The project is free and open source under the GNU GPL v3.

## How it works

1. The server initializes a vault and creates one encrypted safe at a time.
2. `safe-init` creates a random password and wraps it to the public keys of all
   enrolled devices.
3. `unlock` creates a single-use lockbox and publishes an ntfy request containing
   the safe name and the relevant password slots.
4. An authenticator derives and shows a short fingerprint, the server's identity,
   and the requested safe.
5. The owner compares the fingerprint shown by the authenticator with the one
   shown by the server, then approves or denies the request.
6. The approved authenticator opens its slot and encrypts the password to the
   request's lockbox. The server decrypts it, mounts the safe, and discards the
   password and lockbox private key.

Safes lock explicitly on demand and can also use an idle timeout. While a safe
is mounted, its plaintext is accessible to the OS account that performs the
unlock; the design limits this window rather than claiming to remove it.

## Repository layout

- `source/` - server and authenticator scripts plus shared protocol, transport,
  cryptography, and mount helpers.
- `source/tests/` - protocol, approval, unlock, and library tests using temporary
  roots and a mock ntfy server.
- `Architecture Handover Approve-to-Unlock Encrypted Safes.md` - requirements,
  threat model, trust boundaries, invariants, and architectural decisions.
- `Authenticator enrollment.md` - device enrollment and the difference between
  registering a device and adding it to a safe.
- `Approval step.md` - unlock protocol, ntfy message format, fingerprints, and
  approval behavior.
- `Approval implementation.md` - implementation modules and request/reply
  sequence.

## Setup and operation

Start with the [directory encryption runbook](<Runbook Directory Encryption with a Vault and Safes (Self-Contained Root).md>).
It describes prerequisites, the directory layout, vault and safe initialization,
daily unlock and lock operations, migration of existing files, and security
notes.

Other guides cover:

- [Adding a device to an existing safe](<Guide Adding a device to a safe with safe-add-device.py.md>)
- [Restoring a wiped authenticator](<Runbook Restoring a Client (Authenticator) After a Wipe.md>)
- [Restoring a wiped server vault](<Runbook Restoring the gocryptfs Directory After a Server Wipe.md>)

The principal commands include:

| Command | Purpose |
| --- | --- |
| `vault-init.sh` | Create a new vault and transport configuration |
| `auth-init` | Generate an authenticator's device key pair |
| `device-register` | Register an authenticator public key with the server |
| `pair` | Configure an authenticator for a server and ntfy topic |
| `safe-init` | Create an encrypted safe and per-device password slots |
| `safe-add-device` | Add a device slot to an existing safe |
| `unlock` | Publish an unlock request and mount a safe after approval |
| `lock` | Unmount a safe |
| `approve` | Review a request and release the password after owner approval |

Exact usage and file paths are defined in the runbooks and protocol documents.

## Testing

The test suite can run without real FUSE mounts or public ntfy access. It builds
temporary copies of the server and authenticator roots and replaces ntfy with a
mock transport.

```bash
python3 source/tests/test_lib.py
python3 source/tests/test_approve.py
python3 source/tests/test_unlock.py
```

The tests require Python 3, `age`, `age-keygen`, and `script` (`util-linux-script`
on Fedora). The test plan and real-world verification steps are documented in
[Testing POC](<source/tests/Testing POC.md>).

## Security notes

- Back up the vault ciphertext and slot metadata together, but keep authenticator
  private keys on different drives and in separate backups.
- A paper copy of each safe's gocryptfs master key is a recovery fallback.
- Losing or compromising a device requires revocation, safe-password rotation,
  replacement slots, and a new transport topic. Deleting one slot alone is not
  sufficient revocation.
- The public transport is untrusted. Fingerprint comparison and approval on a
  separate authenticator are required parts of the security design.
