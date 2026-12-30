## What runs where

| Command | Runs on | Needs |
|---|---|---|
| `vault-init.sh` | Server | nothing |
| `auth-init` (generate device keypair) | Authenticator | nothing |
| `device-register` (accept a public key) | Server | the device's public key |
| `pair` (learn topic and server ID) | Authenticator | the server's pairing info |
| `safe-init` | Server | public keys of all registered devices |
| `unlock` (send request, wait, mount) | Server | transport |
| `auth-listen` / `approve` | Authenticator | private key, transport |
| `safe-add-device` | Authenticator | safe's slot |

The server never touches a private key. The authenticator never touches gocryptfs or the safes. Creating a safe needs no authenticator, because wrapping a password to a device only needs its public key.

## What gets exchanged

**1. Authenticator → server (once per device, enrollment).** The device name and its public key (`age1...`). It isn't secret, but its integrity matters: if someone swaps it, the password gets wrapped to their key. So compare a short fingerprint on both screens when you register it.

**2. Server → authenticator (once, pairing).** The transport topic, the ntfy URL and a server ID or label. The device needs these to know where to listen and what to show you ("request from server X"). The topic is a weak secret, so treat it like one.

**3. Server → authenticator (per unlock, via transport).** A request containing:

* server ID, safe name, nonce, timestamp and expiry
* an ephemeral public key for the reply
* the safe's slot ciphertext, a few hundred bytes. This is why the ~4 KB message limit caps slots per safe.

This means the authenticator stores nothing per safe. It only needs its private key and the pairing info.

**4. Authenticator → server (per unlock, via transport).** The safe password, re-encrypted to the ephemeral key from the request. The server decrypts it, runs gocryptfs, and discards the key and password.

## Things worth deciding

* **Request authenticity.** The transport topic is not strong authentication. Anyone who knows it can send a fake request, and if you tap approve, they get a password encrypted to their own ephemeral key. Either the device shows you server ID, safe and time and you check them, or the server signs requests with a key the device learned during pairing (e.g. `ssh-keygen -Y sign`). Signing is stronger and still simple.
* **Adding a second device later.** The server can't wrap the password for the new device without having it. So the flow is: unlock the safe through an existing device, wrap for the new public key, write the new slot. The paper master key is the fallback.
* **Direction of trust at enrollment.** Step 1 is the only moment a wrong key can silently get in. Everything after it is cryptographically bound to that key.

## What is the difference between device-register and safe-add-device?

They do different jobs. `device-register` introduces a device to the vault, and `safe-add-device` gives that device access to one specific safe.

| | `device-register` | `safe-add-device` |
| --- | --- | --- |
| **Runs on** | Server | Enrolled authenticator |
| **Needs** | Device name and public key | An existing slot, an enrolled device's private key, and the new device's name and public key |
| **Touches the password?** | No, it never sees it | Yes, in memory only: it decrypts one slot and re-encrypts the password to the new device |
| **Writes** | `vault/meta-data/devices/<name>.pub` | `slot-<name>.age`, next to the existing slot you passed in |
| **Scope** | The whole vault | One safe, so it is repeated per safe |
| **Safety check** | You type the fingerprint shown on the authenticator's screen. A mismatch means nothing is registered, which guards against a swapped public key. | None of its own. It relies on you passing the right public key. |

`device-register` only records which public keys belong to your devices. It creates no access to any safe. `safe-init` later reads that list and wraps each new safe's password to every registered device.

Safes that already exist don't get slots for a newly registered device. That is where `safe-add-device` comes in: it creates the slot for the existing safes, and the server can't do that itself because it never holds the password.

Adding a new device to a vault with existing safes therefore usually takes these steps:

1. Run `auth-init` on the new device, which creates its key and shows its fingerprint.
2. Run `device-register` on the server, comparing the fingerprint with the new device's screen.
3. Run `safe-add-device` on an enrolled authenticator, once per safe, and copy each resulting slot to `vault/meta-data/slots/<safe>/`.
4. Run `pair` on the new device, so it knows the topic and server label.

Step 2 is the only moment a wrong public key can slip in silently, so `device-register` is where the fingerprint comparison matters most. `safe-add-device` encrypts to whatever key you pass it, so use the public key that step 2 verified. It is stored in `vault/meta-data/devices/<name>.pub`, so you can copy it from there instead of retyping.

