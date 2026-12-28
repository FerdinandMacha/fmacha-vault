## The protocol

**Request (server to you, as the ntfy message).** One compact JSON object on one line:

```json
{"v":1,"server":"myserver","safe":"safe1","id":"<32 hex>","exp":1763730000,"box":"age1...","slots":{"fedora":"<base64 of the slot file>"}}
```

A request holds **one lockbox and many slots**. They are two different things that protect two different legs of the journey:

| | Slot | Lockbox (`box`) |
|---|---|---|
| **What it is** | The safe password, encrypted to one device's long-term public key | A throwaway public key made for this one request |
| **How many per request** | One per enrolled device (the `slots` dictionary) | Exactly one (the `box` field) |
| **Who made it** | The server, at `safe-init` time, stored on disk | The server, at unlock time, destroyed afterwards |
| **Who can open it** | Only that device, with its private key | Only the server, with the private half it kept |
| **What it protects** | The password at rest, and on the way **to** the authenticator | The password on the way **back** to the server |

The flow for one unlock:

1. The server publishes `{box, slots: {fedora: <slot>, phone: <slot>}}`.
2. Your authenticator picks its own entry (`slots["fedora"]`) and opens it with its device key. That gives the password.
3. It immediately re-encrypts the password to `box` and publishes that as the reply.
4. The server opens the reply with the lockbox's private half, mounts the safe, and destroys the lockbox.

The slots are not secret from the transport's point of view, but they are useless without a device key. They are the same files that sit in `vault/meta-data/slots/<safe>/` on the server, and each one only travels in the request. The lockbox is the part that makes the *reply* worthless to anyone who records the topic, because it is a fresh key each time and its private half no longer exists after the request is over.

So if two authenticators both see the request, either one can approve it, but only one reply is needed. Both would encrypt to the same `box`. If you approve on both, the server just uses the first reply that decrypts.

The naming does make this confusing, so a clearer annotation would help. `box` could be renamed `lockbox` with the note "one per request: public key the password is re-encrypted to for the reply", and `slots` annotated "one per enrolled device: the safe password encrypted to that device's key". Want me to update the rules block that way?


`approve` reads the fields straight out of it. Extra fields and surrounding junk are ignored. The only checks left are four short patterns for `server`, `safe`, `id` and `box`. They exist to protect your terminal, the filesystem and the `age` command line from hostile text, not to interpret anything.

**Reply (you to the server).** This is as small as it gets:

* The message body is the **age-armored ciphertext of the password**, encrypted to `box`. Nothing else is in it.
* The request `id` goes in the ntfy **`Tags` header**.
* The server subscribes with `.../json?tags=<id>`, takes `message`, and pipes it into `age -d -i lockbox.key`. If it decrypts, that is the password. If it doesn't, it's junk and gets ignored.

The lockbox is created per request. A reply for any other request can't be decrypted by this lockbox, and replies for other ids don't arrive because of the tag. The server should still check `id in event["tags"]` itself, in case ntfy's server-side filtering misbehaves. The JSON event always carries the tags.

**Fingerprint.** SHA-256 of `server`, `safe`, `id`, `exp` and `box`, each followed by a newline, first 16 hex characters. The server computes it with `printf '%s\n%s\n%s\n%s\n%s\n' "$SERVER" "$SAFE" "$ID" "$EXP" "$BOX" | sha256sum | cut -c1-16`. This is the same as before without the `VAULTREQ1` line.

## Technology

Python 3 (installed on Fedora by default) with only the standard library, plus the `age` binary through `subprocess`. JSON, HTTP and hashing are built in, so there's no `curl`, `jq`, `base64`, `sha256sum` or `awk`. The password is never in an argument or a file. It goes through stdin and stdout of `age` only. The server's mount flow (gocryptfs, fusermount) stays in bash, where it fits.

## `approve`

How to use it:

```bash
chmod 700 vault-auth/bin/approve
vault-auth/bin/approve              # paste the message from Firefox, press Enter
wl-paste | vault-auth/bin/approve   # or from the clipboard
vault-auth/bin/approve safe1        # refuse any other safe
```

The unreachable-topic case, the not-on-topic case, a second pending request, a far-future expiry and a replayed id all show as red alerts. After an alert you have to type `proceed`, and the fingerprint comparison still follows. Hard refusals are limited to cases where releasing is impossible or you told the script otherwise: malformed input, unknown server, no slot for this device, an expired request, and a safe other than the one you said you expect.

## Test without a server

The `approved-test.py` stand-in plays the server. It's close to what `unlock` will do, so it also tests the protocol. Run it from the `vault-auth` directory.

When Firefox notifies you, copy the message, run `approve`, and type the fingerprint the stand-in printed. The stand-in should then print `reply decrypted: test-password`. Run it twice before approving to see the "another request is pending" alert.

The test should run on the authenticator side and will use the config and key files.

**Server side (`local-safe/`):**
* `vault/meta-data/devices/test-authenticator1.pub` is 63 bytes, which fits a 62-character age key plus a newline. So the **device name is `test-authenticator1`**.
* `vault/meta-data/slots/test-safe1/slot-test-authenticator1.age` is the real slot, 244 bytes. The name is `slot-<device>.age`.
* `vault/safes/test-safe1/` holds `gocryptfs.conf`, `gocryptfs.diriv` and four large files with encrypted names, about 69 MB. The original timestamps are kept, so the data has already been copied in. `mnt/test-safe1/` is empty, so it is locked.
* The topic in your screenshot is `fmacha-vault-3922642b-807e-410f-83e1-a3ed0adaa3d1`.

## Which data lives where

**Request**, published by the server and shown by Firefox. Two layers are involved. ntfy wraps the message in its own envelope, with fields like `id`, `time`, `topic` and `tags`. That `id` is ntfy's own, so don't confuse it with ours. Our data is the `message` text, a single JSON object:

| Field | Meaning | Where the real value comes from |
|---|---|---|
| `v` | protocol version | the constant `1` |
| `server` | which vault is asking | `HOST_LABEL` in `vault/meta-data/unlock.conf`. It must equal `HOST_LABEL` in the authenticator's `conf/<label>.conf` |
| `safe` | which safe | the directory name `test-safe1` under `vault/safes/` |
| `id` | this request | 32 random hex characters made per request (`os.urandom(16).hex()`) |
| `exp` | expiry | the current unix time plus 300 seconds |
| `box` | the lockbox public key | the `age1...` output of a fresh `age-keygen`. Its private half stays with `test.py` |
| `slots` | one slot per device | `{"test-authenticator1": base64(<slot file>)}` |

For the real slot, replace the dummy one in `approved-test.py` with:

```python
f = Path("vault/meta-data/slots/test-safe1/slot-test-authenticator1.age")
slots = {f.stem.removeprefix("slot-"): base64.b64encode(f.read_bytes()).decode()}
```

**Reply**, published by `approve`:

| Part | Content |
|---|---|
| ntfy `message` | armored ciphertext (`-----BEGIN AGE ENCRYPTED FILE-----` ... `END`), made by `age -d -i device.key <slot> \| age -a -r <box>` |
| ntfy `tags` | the request `id` |

The Firefox card shows the tag as `Tags: <id>`, which is how you can recognise a reply.

**On the authenticator**, `approve` reads three things on its own: `keys/device.name`, `keys/device.key` and `conf/*.conf`. It creates `done/<id>` after a successful release.

## Breakpoints that help in VS Code

* **After `req = json.loads(...)`:** inspect `req`. Every field in the table should be there.
* **After `slot = base64.b64decode(...)`:** `len(slot)` should be **244**, the file size on disk. If it isn't, the slot in the request isn't the file's content.
* **After `pw = run_age(...)`:** `len(pw)` should be **44**, if `safe-init` made the password as `head -c 32 /dev/urandom | base64 -w0`. A real password means the slot and the device key match.
* **After `reply = ...`:** it should start with `-----BEGIN AGE`.

Two practical things:

* **Terminal.** `approve` asks its questions through `/dev/tty`, so set `"console": "integratedTerminal"` in `launch.json`. The debug console can't answer those prompts.
* **Skipping the paste.** Put a breakpoint on the line `a, b = raw.find("{"), raw.rfind("}")`, press Enter at the paste prompt, and then set `raw` in the debug console, for example `raw = open("/tmp/req.json").read()`.

## Quick checks before you run the full chain

```bash
age-keygen -y vault-auth/keys/device.key ; cat vault/meta-data/devices/test-authenticator1.pub   # identical lines
cat vault-auth/keys/device.name                                                                # must print test-authenticator1
age -d -i vault-auth/keys/device.key vault/meta-data/slots/test-safe1/slot-test-authenticator1.age | wc -c   # 44
```

If the second line prints something else, the slot lookup in `approve` fails with "no slot for this device".


## Things to know

* **Pasting:** a terminal line holds about 4 KB when you paste it. That is also close to ntfy's message limit, and each slot adds about 350 characters, so a request fits roughly ten devices. Use the `wl-paste |` form if a request ever gets cut off.
* **Memory:** the password exists in the Python process for a moment. Python can't reliably wipe it, so that is a slightly weaker guarantee than a cleared shell variable. The process exits right after, and G1 is about data at rest, so it's fine for this threat model.
* **Your own reply** will also show up as a message in your Firefox tab and trigger a notification. That is harmless, and it makes a handy confirmation that the reply was published.
