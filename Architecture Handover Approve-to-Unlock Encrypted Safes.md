# Architecture Handover: Approve-to-Unlock Encrypted Safes

**Audience:** the implementation team.  **Author:** the architect.  **Purpose:** hand over the intent, constraints and acceptance criteria of the system. This document deliberately says what must be true and why, not how to build it. Where earlier prototype scripts exist, they are reference material only and are not binding (see Section 13).

## 1. The problem in one paragraph

An owner keeps directories of secrets on a machine (a Fedora host or a container). Commodity data-exfiltration malware may run on that machine under the same user account. The secrets must be unreadable to such malware at rest, and unlocking them must require a deliberate approval from a different device. The owner does not want to memorize or type a password, and does not want to plug in a USB stick (the ports are physically hard to reach).

## 2. Requirements

### Functional

| ID | Requirement |
| --- | --- |
| F1 | One directory of secrets becomes one encrypted **safe**. One **vault** per device holds many safes. |
| F2 | Unlocking is triggered manually by the owner. Nothing unlocks automatically or on a schedule. |
| F3 | Approval happens on a separate **authenticator** device (a phone or a second machine). The owner can approve from whichever is at hand. |
| F4 | The owner never memorizes or types a password for a safe, and no physical media must be attached. |
| F5 | Redundancy: several authenticators are enrolled at once, any one can unlock alone, and losing one never locks the owner out. Each can be revoked independently. |
| F6 | One request unlocks exactly one safe. Safes are unlocked one at a time. |
| F7 | A safe locks again on demand and automatically after an idle period. |
| F8 | The whole system lives under one directory root. Nothing is written to global system locations, so it runs the same on a host, in a toolbox or in a container. |
| F9 | Migration: original files are copied into an empty safe and verified before the originals are removed. |
| F10 | The owner is made aware of any unexpected unlock request and can act on it swiftly. |

### Non-functional

| ID | Requirement |
| --- | --- |
| N1 | Free and open source, self-hosted. A free public service is acceptable for transport only. |
| N2 | Portable: a vault is ordinary files and can be copied between machines. |
| N3 | Simple: fewest moving parts. Only storage scales (more safes). The workflow does not scale (no parallel unlocks, no multi-user). |
| N4 | Fail closed: every failure leaves the safe locked and says why. |
| N5 | Testable: every security claim has a repeatable check. |
| N6 | Ciphertext needs no cloud dependency. Unlocking needs a transport path between the server and an authenticator. |

## 3. Threat model

### The adversary we design against

One **commodity data-exfiltration program**, run once or periodically, with these properties:

- It executes as the **same OS user** as the owner on the machine that holds the vault. It does not have root.
- It is **non-interactive and non-targeted**. It sweeps what it can read (files, environment, process lists, temporary directories, clipboard) and uploads it.
- It may discover our layout, file names and the transport topic. We assume it does, and the design must not depend on it failing to.
- It can reach the network, including the transport service, and can publish messages to it.
- It cannot touch the authenticator devices and cannot give approvals on them.

### Assets

1. The plaintext secrets. 2. The safe password. 3. The safe master key. 4. The authenticator private keys. 5. The transport topic name (a weak secret only).

### Accepted risks and non-goals

- The owner explicitly accepts that **a fully compromised authenticator exposes every safe it can unlock** (single custodian).
- **While a safe is mounted, its plaintext is readable by same-user malware.** We bound this window; we do not claim to remove it.
- Root-level attackers, live targeted attackers and physical theft of an unencrypted disk are out of scope. Full-disk encryption on the host is assumed.
- Hiding the existence of the vault (obscure names, disguised files) was considered and **dropped**. It gives false confidence and is not a goal.
- Hiding access metadata from a public transport service is not a goal.

### Security goals

| ID | Goal |
| --- | --- |
| G1 | A complete copy of everything on the server while all safes are locked (files, config, environment, history, memory snapshots taken while locked) is useless for decryption. |
| G2 | The same holds for any copy of the vault in a backup or a repository. |
| G3 | Reading or recording the transport yields nothing reusable. |
| G4 | Forged, replayed or substituted requests cannot extract a secret without the owner noticing, provided the owner performs the one required comparison. |
| G5 | The plaintext exposure window is short, explicit and controlled by the owner. |
| G6 | Replacing, wiping or revoking a device follows a defined procedure that restores the guarantees above. |

## 4. Architectural principles (invariants)

Every component and every change must preserve these.

1. **Nothing at rest on the server can decrypt anything.** The server stores ciphertext and per-device wrapped material only.
2. **The safe password is never persisted in the clear anywhere.** It exists only transiently, in memory, at the moment of unlock.
3. **The transport is public and hostile.** Anything that crosses it is either public by nature or encrypted to a key that exists only for that one transaction.
4. **An unlock is a single-use transaction:** owner-initiated, short-lived, bound to one named safe, and impossible to replay.
5. **The approver verifies independently.** The authenticator must derive what it shows the owner from the request itself. It must never display a value that the request merely claims.
6. **A human decision is the authentication.** Approval is a conscious act on a separate device. We do not automate it or add rules that approve or deny on the owner's behalf.
7. **The authenticator's private key must not be obtainable by the adversary in Section 3.** How strongly it is guarded is a decision for the team (Question Q1).
8. **No secret in the repository or in configuration committed anywhere.** The vault and its keys are kept out of version control unless a backup design explicitly says otherwise.
9. **Fail closed, and be loud about it.** A failure never leaves a safe mounted or a secret on disk.

## 5. Conceptual architecture

### Roles

| Role | Responsibility |
| --- | --- |
| **Server (requester)** | Holds the vault. Starts an unlock, prepares a one-time lockbox, receives the released password, mounts the safe, and forgets everything afterwards. |
| **Authenticator** | Holds a long-term device key. Shows the owner what is being asked, releases the password only after approval, and answers only to the lockbox of that request. |
| **Transport** | A dumb publish/subscribe pipe between the two. It carries public data and ciphertext only. It is trusted for availability, never for confidentiality or integrity. |
| **Owner** | Starts requests, compares what both devices show, approves or denies, and reacts to anything unexpected. |

### Key hierarchy (concept)

| Key | Purpose | Where it lives |
| --- | --- | --- |
| **Master key** | Encrypts the files of one safe. Created once by the encryption layer. | Inside the safe's own configuration, protected by the password. A paper copy is the last-resort recovery. |
| **Safe password** | Random, never memorized. Unlocks the master key. Changing it re-protects one small key and does not re-encrypt data. | Only inside slots. Never in the clear at rest. |
| **Slot** | The safe password, encrypted to one specific device's public key. One slot per device per safe. Gives redundancy and independent revocation. | Vault metadata. It is ciphertext and safe to copy. |
| **Device key** | Opens that device's slots. | On the authenticator only. Guarded as decided in Q1. |
| **One-time lockbox** | A throwaway key pair created per request. Only its public half is published, and it is destroyed after use. Protects the password in transit. | Private half in the server's memory for the life of one request. |

Why this chain exists: each layer solves one problem (encrypt data once, change the password cheaply, allow several devices, keep the password safe in transit). The chain ends where the secret is guarded by something that cannot be copied or that the owner supplies (Q1).

### Layout (decided)

One directory root per device. Inside it: the **vault** (a metadata area and a folder of safes), a separate **mount area** outside the vault, a place for the originals during migration, and the tooling. Slots and topic live in the vault's metadata area, not beside each safe's ciphertext. The mount area is outside the vault so that copying the vault never copies plaintext.

### Trust boundaries

1. **Server user space:** untrusted for confidentiality while a safe is mounted. At rest it holds nothing decisive.
2. **Transport:** untrusted.
3. **Authenticator device:** the root of trust. It is the one place whose compromise ends the guarantees.
4. **Owner's attention:** a security component. Principle 5 and 6 depend on it, and the design makes the required check cheap.

## 6. The unlock transaction

The security purpose of each phase is what matters. Mechanics are yours to choose.

1. **Initiate.** The owner starts a request for one named safe. The server creates the one-time lockbox and a fresh random request identifier, and fixes a short expiry (minutes at most).
2. **Publish and confirm.** The server publishes the request: the lockbox's public half, the identifier, the expiry, the server's identity, the safe name, and that safe's wrapped slots. It then confirms from the transport that its own request really appeared. If it cannot confirm, it aborts and tells the owner, because a silent publish failure is exactly when an attacker's request could stand alone.
3. **Present.** Each authenticator that sees the request shows the owner the safe name, the server identity and a short fingerprint, **computed by the authenticator itself** from the request. A single request is expected. More than one pending request, or one for an unexpected safe, must be made conspicuous so the owner can treat it as an alarm.
4. **Compare and approve.** The owner compares the fingerprint with the one the server shows on its own terminal (a channel the attacker cannot edit), then approves. The comparison is mandatory. It is the only defense against a substituted request that arrives alone.
5. **Release.** The approving authenticator opens its own slot, then encrypts the password to the request’s one-time lockbox, binding the reply to the request ID, and sends it back.
6. **Mount.** The server opens the lockbox, checks that the identifier matches, hands the password to the encryption layer, mounts the safe, and destroys the lockbox, the password and any temporary file.
7. **Close.** The safe locks on demand or after idle, and everything returns to the state that satisfies G1.

Expected failures that must be handled cleanly: expiry, no reply, replies that fail to open or carry the wrong identifier (ignored, since anyone can publish junk), oversized requests, an already mounted safe, an unknown safe, and an authenticator without a slot for that safe.

## 7. Lifecycles

| Lifecycle | Intent |
| --- | --- |
| **Initialize a safe** | Create an empty safe with a random password, wrap it for every enrolled device, and record the master key on paper once. The password is wiped immediately. Validate inputs strictly. Never overwrite an existing safe. |
| **Prove the flow** | Before real data goes in, prove the whole transaction with a throwaway file, including lock, relock and the paper master key path. |
| **Migrate originals** | Take a baseline of the originals, copy them into the empty safe, verify content and counts, verify that names and content are unreadable in the ciphertext, and only then retire the originals. Secure erasure of plaintext is not guaranteed on modern filesystems, so disk-level encryption is the real answer. |
| **Daily use** | Initiate, compare, approve, work, lock. |
| **Enrol a device** | A new device gets its own key and its own slots, created by an already-enrolled device so the password is never exposed. |
| **Revoke or lose a device** | The password is rotated, slots are re-created for the remaining devices only, the transport topic is changed, and old copies of the vault are treated as exposed. Revocation without rotation is cosmetic. |
| **Recover and back up** | Deferred to separate runbooks. Constraint for them: a backup must cover both the ciphertext and the slot metadata, and the master key stays on paper. |

## 8. Decisions taken and alternatives rejected

| Decision | Reason | Rejected alternative and why |
| --- | --- | --- |
| Encrypt whole directories as safes | Fits the requirement, fully offline at rest | A password manager store: solves a different problem and its key sits in the same session |
| Secret released by the authenticator (secret carrier) | Protects data at rest | Approval as a gate only, with the password stored on the server: nothing protected if the server is copied |
| One-time lockbox per request | Makes transport capture and replay useless | Sending the password directly over the topic |
| Per-device slots | Redundancy and independent revocation | Copying one shared secret to every device |
| Public free pub/sub transport | Design does not rely on the topic being secret | Self-hosted transport: allowed later, not required |
| One topic for all safes, safe name in the request and the fingerprint | Simplicity, one subscription | A topic per safe: more config, small gain here |
| Mandatory fingerprint comparison | The one defense against substituted requests | Automatic denial rules (owner wants to be alerted and act), or relying on 'I would notice' |
| Image-hash key on a USB stick | Simple, but a bearer secret copyable in one brief infection, and the ports are inconvenient | Kept only as history |
| Second stick holding a LUKS keyfile | Same convenience problem | Same |
| Remote key machine over SSH | A standing credential on the infected machine can be reused any time | Only worthwhile with touch-bound credentials |
| The requester runs as the owner's normal OS account | The authenticator is already the boundary that matters against same-user malware, and no extra account management is needed. The risk of readable plaintext while a safe is mounted stays accepted (G5) and is bounded by short idle timeouts. | A dedicated OS account or service for the requester: it would hide the topic, slots, memory and mounted plaintext from same-user malware, but only if entry into that account has no passwordless path, needs a proof of presence, and all plaintext work happens inside it. The account and entry-procedure burden outweighs the gain. It also conflicts with F8 (nothing in global locations). Considered and rejected. |

## 9. Open questions for the team

| ID | Question | Architect's position |
| --- | --- | --- |
| **Q1** | **What finally guards the device key?** The chain must end in something the adversary cannot copy. Options: a passphrase the owner remembers, a plain file under the OS boundary, or a hardware- or biometric-bound key that cannot be extracted. | The owner does not want a new secret to remember. Prefer an **unextractable key** (hardware token, or phone secure storage behind a screen lock or biometric). A plain file is acceptable only as a conscious, documented downgrade. A passphrase mostly defends against file theft, not against live same-user malware. |
| Q2 | Build or adopt? An existing open-source project (Revaulter) already does request, approve on a phone with a passkey, and key release with end-to-end encryption. | Evaluate it first against our principles, especially how it handles forged requests. Adopt if it satisfies Section 4. Keep our protocol as the fallback. |
| Q3 | What assurance does the phone authenticator need, and what form does it take? | Decide after Q1. It is the most expensive work item. |
| Q4 | Public or self-hosted transport? | Public is acceptable under G3. Revisit if metadata exposure bothers the owner. |
| Q5 | How is the safe password rotated, given that the encryption layer's password-change command ignores external password sources for the new password? | The rotation procedure must be designed and tested, not assumed. Creating a fresh safe and copying is the known-safe fallback. |
| Q6 | The transport limits message size (about 4 KB). How many slots per safe does that allow? | Treat the limit as a design constraint, guard it, and report it. |
| Q7 | Clock handling for expiry. | Short expiries need a sane clock on both sides. Decide tolerances. |
| Q8 | How is the owner alerted to an unexpected request? | At minimum, the authenticator makes it visible. Consider a persistent record. |

## 10. Work packages and acceptance criteria

**WP1: Vault and safe lifecycle.** Delivers creation, enrolment of devices, locking and unlocking of safes within one directory root. Accepted when: nothing is written outside the root; no password or key ever touches persistent storage in the clear; initialization refuses to overwrite; names are validated; every failure leaves safes locked.

**WP2: Requester (server side).** Delivers the unlock transaction from the server's view. Accepted when: a request is bound to one safe and expires; the server confirms its own publication before waiting; replies are accepted only if they open with the request's lockbox and carry the request's identifier; junk replies are ignored without crashing; oversized requests abort with a clear message; the lockbox, password and temporary files are destroyed on every exit path.

**WP3: Authenticator.** Delivers the owner-facing side on at least one Linux client, then the phone (after Q1 and Q3). Accepted when: the fingerprint is derived locally; multiple or unexpected requests are conspicuous; an optional safe name given by the owner rejects other safes; the device key never leaves its guard (Q1); the password never touches disk or logs; releasing is impossible without an explicit approval.

**WP4: Transport integration.** Accepted when: nothing but public data and ciphertext is ever sent; delivery delays and failures degrade to a clean abort, not a hang; the topic is held as a weak secret and is replaceable without touching the data.

**WP5: Verification suite.** Delivers a repeatable suite covering Section 11, runnable in a sandbox that never touches real data.

**WP6: Runbooks.** Delivers initialization, migration, daily use, enrolment, and later backup, restore and revocation. Accepted when someone other than the author can follow them cold.

**WP7: Independent security review.** A colleague who did not write the code reviews it against Section 4 and Section 11 before any real secret is stored.

## 11. Verification strategy

Every item is a test with a pass or fail result.

**Adversary simulation (the central test).** Run a harness as the same user that copies every readable file, the environment, process listings and temporary directories, then analyze the loot offline:

- With all safes **locked**: the loot must not allow decryption of anything (G1). The password, master key and device private key must not be present in any form.
- With a safe **mounted**: record exactly what is exposed, to document the residual risk (G5).
- After **lock and after a crash or reboot**: no password, key or plaintext remains in memory-backed or disk locations.

**Protocol tests.**

- A forged request with another key produces a different fingerprint on the authenticator.
- A request that arrives alone while the server's own publication failed is detected by the server's abort.
- A replayed old reply is useless. An expired request is rejected. A reply for another request identifier is rejected.
- A flood of junk on the topic cannot cause a mount or leak anything, and only denies service.
- An authenticator with no slot for the safe fails clearly. Two pending requests and a wrong safe name are made conspicuous.
- An oversized request is refused with a clear message before anything is sent.

**Functional tests.** Round trips from two different authenticators; lock and relock; idle lock; the paper master key path; content and count checks after migration; ciphertext names and content unreadable.

**Lifecycle tests.** Enrol a device and confirm that the old device cannot do what the new one can without a slot; revoke a device and confirm that its old slot no longer opens anything after rotation; run each runbook from scratch on a clean machine or container.

## 12. Residual risks to keep visible

- Mounted safes are plaintext to same-user malware. Mitigation: short idle timeout and short sessions.
- The device key is the single custodian. Its strength is the strength of the whole system (Q1).
- If the owner approves without comparing the fingerprint, a substituted request succeeds.
- Malware on the machine where the owner starts requests can start its own request with a matching fingerprint. Only the owner's awareness of having started it distinguishes it.
- Public transport exposes metadata (when, from where, how big), and may retain ciphertext for a while.
- A single password per safe means the paper master key is the only device-independent fallback.
- Synced passkeys, if used, trade strict non-extractability for convenience.
- Approval fatigue erodes principle 6. Keep requests rare and prompts specific.
- Secure deletion of plaintext originals is not guaranteed by the filesystem. Disk encryption is the real mitigation.

## 13. Existing material and prior art

- **Prototype and runbooks:** earlier documents in this workspace describe the layout and a first set of scripts. They are untested. Treat them as a sketch to learn from, not a specification. Several details (message format, file names, config locations) are expected to change.
- **Revaulter** (open source): closest prior art. Evaluate under Q2.
- **Other approaches, from memory and unverified:** network-bound disk unlock (Clevis with Tang) has no per-request human approval; Mandos is closer to our model. Review before dismissing either.
- **Hardware-token approaches** (hardware-derived secrets from a FIDO2 token or an OpenPGP card) remain the upgrade path if Q1 lands on hardware.

## 14. Glossary

- **Safe:** one encrypted directory of secrets.
- **Vault:** the portable collection of safes plus the metadata needed to unlock them.
- **Slot:** the safe's password encrypted to one device's public key.
- **Authenticator:** a device that holds a device key and approves unlocks.
- **One-time lockbox:** a throwaway key pair that protects one transaction.
- **Fingerprint (short code):** a short value derived from the request, shown on both devices for the owner to compare.
- **Master key:** the key that encrypts a safe's files. Its paper copy is the last-resort recovery.
- **Custodian:** the device whose key can unlock every safe.