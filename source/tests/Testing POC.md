Your two test drivers exist, but they point at sandbox paths, and the end-to-end one writes keys and config into whatever root it runs from. In your playground that would clobber your real `vault-auth/`. I'll make them work in temporary copies and ship them with the sources. First, the main task: `mount.py`, `unlock.py` and `lock.py`, which I'll build and compile.

The libs didn't copy: this shell doesn't do brace expansion. Fixing that:

I left a stray line in `test_approve.py`. I'll clean it up and run the first two suites.

All three suites pass. Next I'll package the tests as downloadable files and get exact counts.

`mount.py`, `unlock.py` and `lock.py` are written, and they pass tests together with the real `approve.py`. The tests run against a mock ntfy and a stub standing in for `gocryptfs`, so no FUSE is involved. Anything that needs the real `gocryptfs` is listed at the end of this message.

## Steps, dependencies and references

| # | Step | Needs | Calls | Handover §6 |
|---|---|---|---|---|
| 0 | Safe name from the command line | the `safe` rule | `check_name` | 1 Initiate |
| 1 | Settings | `vault-data/meta-data/unlock.conf` with `NTFY`, `TOPIC`, `HOST_LABEL`, `IDLE` | `load_conf(SERVER_CONF_FIELDS)` | |
| 2 | The safe exists and can be opened | `vault-data/safes/<safe>/gocryptfs.conf`, at least one `slots/<safe>/slot-*.age`, `mnt/<safe>/` empty and not mounted | `check_safe`, `check_mount_point` | |
| 3 | Collect the slots | the slot files; the device name comes from each file name | `load_slots` | |
| 4 | One-time lockbox | `age-keygen` | `crypto.Lockbox` | |
| 5 | Build the request | `PROTOCOL_VERSION`, `TTL`, `MAX_MESSAGE` | `build_request`, `check_request`, `check_size` | |
| 6 | Show the fingerprint on this terminal | `FINGERPRINT_FIELDS`, `FINGERPRINT_LEN` | `show_request` | 4 (your side of the comparison) |
| 7 | Publish | network to ntfy | `Ntfy.publish` | 2 Publish |
| 8 | Confirm our own request is visible | `CONFIRM_WAIT` | `check_published`, `Ntfy.wait` | 2 Confirm |
| 9 | Wait for a reply and mount | `POLL_INTERVAL`, `gocryptfs` | `wait_and_mount`, `Lockbox.open`, `mount.mount` | 6 Mount |
| 10 | Verify the mount | | `verify_mounted` | |
| 11 | Destroy the lockbox, on every exit path | | `finally` | |

* **Authenticator side:** steps 3 to 5 of §6 (present, compare, release) happen in `approve.py`.
* **Close (§6 step 7):** `gocryptfs -idle` does it automatically, and `lock.py` does it on demand.
* **External programs:** `age`, `age-keygen`, `gocryptfs`, and `fusermount3` for `lock.py` only. Everything else is Python's standard library.

## `lib/mount.py`

```python
"""mount: the only module that runs gocryptfs and fusermount3.

The password reaches gocryptfs through its stdin pipe, never through an argument or a file.
(A memory file would stay open inside the long-running gocryptfs process; a drained pipe
holds nothing.) gocryptfs prints its own messages straight to the terminal.
"""
import os
import subprocess
from pathlib import Path

from protocol import Refused, check_name

WRONG_PASSWORD = 12       # gocryptfs exit code for "Password incorrect" (verify on your version)


class WrongPassword(Refused):
    """gocryptfs refused the password. A caller waiting for the genuine reply keeps waiting."""


def is_mounted(path):
    return os.path.ismount(path)


def check_mount_point(path):
    """An empty directory that is not mounted: one request unlocks exactly one safe."""
    path = Path(path)
    if not path.is_dir():
        raise Refused(f"mount point {path} does not exist")
    if is_mounted(path):
        raise Refused(f"{path} is already mounted")
    if any(path.iterdir()):
        raise Refused(f"mount point {path} is not empty and is not mounted: gocryptfs would refuse it")


def mount(cipher_dir, mount_dir, password, idle):
    """Mount one safe. `password` is bytes. Raises WrongPassword, or Refused for any other failure."""
    check_name("idle", idle, "idle time")
    if not password:
        raise Refused("refusing to mount with an empty password")
    p = subprocess.run(["gocryptfs", "-idle", idle, "-passfile", "/dev/stdin",
                        str(cipher_dir), str(mount_dir)], input=password)
    if p.returncode == WRONG_PASSWORD:
        raise WrongPassword("gocryptfs says the password is incorrect")
    if p.returncode:
        raise Refused(f"gocryptfs failed with exit code {p.returncode} (its message is above)")


def unmount(mount_dir):
    p = subprocess.run(["fusermount3", "-u", str(mount_dir)], capture_output=True)
    if p.returncode:
        raise Refused(f"cannot unmount {mount_dir}: {p.stderr.decode(errors='replace').strip()} "
                      "(files still open?)")
```

## `bin/unlock.py`

```python
#!/usr/bin/env python3
"""unlock: server side. Starts ONE unlock request for ONE safe, waits for a human approval
on an authenticator, mounts the safe, and forgets everything.

Every step is a pair: a check_* function that raises Refused with an explanation, and the
function that does the work. main() lists them in order; nothing is hidden elsewhere.
There is no lock file: a second unlock simply makes a second request, and the authenticator
flags it in red.
"""
import base64, json, os, signal, sys, time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "lib"))

from crypto import DecryptError, Lockbox  # noqa: E402
from mount import WrongPassword, check_mount_point, is_mounted, mount  # noqa: E402
from protocol import (CONFIRM_WAIT, POLL_INTERVAL, PROTOCOL_VERSION, SERVER_CONF_FIELDS,  # noqa: E402
                      TTL, Refused, check_name, check_request, check_size, fingerprint,
                      load_conf, show_fingerprint)
from transport import Ntfy, TransportError  # noqa: E402

META = ROOT / "vault-data" / "meta-data"
SAFES, SLOTS, MNT = ROOT / "vault-data" / "safes", META / "slots", ROOT / "mnt"
RED, OFF = ("\033[1;31m", "\033[0m") if sys.stderr.isatty() else ("", "")


# ---- output

def say(text=""):
    print(text, file=sys.stderr)


def alarm(text):
    print(f"{RED}!!! {text}{OFF}", file=sys.stderr)


def die(text):
    print(f"{RED}REFUSED: {text}{OFF}", file=sys.stderr)
    sys.exit(1)


# ---- 1. what is being unlocked, and with what settings

def load_config():
    return load_conf(META / "unlock.conf", SERVER_CONF_FIELDS)


def check_safe(safe):
    check_name("safe", safe, "safe name")
    if not (SAFES / safe / "gocryptfs.conf").is_file():
        raise Refused(f"unknown safe {safe!r}: {SAFES / safe / 'gocryptfs.conf'} not found")
    if not any((SLOTS / safe).glob("slot-*.age")):
        raise Refused(f"safe {safe!r} has no slots in {SLOTS / safe}: no device could open it")
    check_mount_point(MNT / safe)


def load_slots(safe):
    """device name -> base64 of that device's slot file, one per enrolled device."""
    slots = {}
    for f in sorted((SLOTS / safe).glob("slot-*.age")):
        device = check_name("device", f.name[len("slot-"):-len(".age")], f"slot file {f.name}")
        slots[device] = base64.b64encode(f.read_bytes()).decode()
    return slots


# ---- 2. the request

def build_request(conf, safe, lockbox, slots):
    return {"v": PROTOCOL_VERSION, "server": conf["HOST_LABEL"], "safe": safe,
            "id": os.urandom(16).hex(), "exp": int(time.time()) + TTL,
            "box": lockbox.public, "slots": slots}


def encode_request(req):
    return json.dumps(req, separators=(",", ":"))


def show_request(req):
    """On THIS terminal, the channel an attacker cannot edit: what you compare with the authenticator."""
    until = time.strftime("%H:%M:%S", time.localtime(req["exp"]))
    say(f"\nUNLOCK REQUEST for safe {req['safe']!r}\n"
        f"  fingerprint:  {show_fingerprint(fingerprint(req))}   <- compare with the authenticator\n"
        f"  valid until:  ~{until} ({TTL // 60}m)\n"
        f"  request id:   {req['id'][:8]}...")


# ---- 3. publish, and confirm that our own request really appeared

def check_published(ntfy, sent, message):
    """A silent publish failure is exactly when someone else's request could stand alone."""
    try:
        event = ntfy.wait("1m", lambda ev: ev if ev["id"] == sent["id"] else None,
                          until=time.time() + CONFIRM_WAIT, interval=1)
    except TimeoutError:
        raise Refused(f"our request did not appear on the topic within {CONFIRM_WAIT}s; aborting")
    except TransportError as e:
        raise Refused(f"cannot read the topic back ({e}); aborting")
    if event["message"] != message:
        raise Refused("the transport returned a different message than the one we sent; aborting")


# ---- 4. wait for a reply that opens with our lockbox AND mounts the safe

def wait_and_mount(ntfy, req, lockbox, sent, conf):
    """Anyone can publish to the topic, even encrypt to our public lockbox key. So a reply
    only counts once its password really mounts the safe; anything else is ignored."""
    safe = req["safe"]

    def accept(event):
        if req["id"] not in (event.get("tags") or []):
            return None                                   # not a reply to this request
        try:
            password = lockbox.open(event.get("message", ""))
        except DecryptError:
            say("ignored a reply that does not open with our lockbox (junk)")
            return None
        try:
            mount(SAFES / safe, MNT / safe, password, conf["IDLE"])
        except WrongPassword:
            alarm("a reply opened with our lockbox but its password is WRONG (junk or an attack); still waiting")
            return None
        return True

    say("waiting for your approval on an authenticator (Ctrl-C to cancel)...")
    try:
        ntfy.wait(sent["id"], accept, until=req["exp"], interval=POLL_INTERVAL)
    except TimeoutError:
        raise Refused(f"no approval before the request ran out ({TTL}s); nothing was mounted")
    except TransportError as e:
        raise Refused(f"the transport failed while waiting ({e}); nothing was mounted")


def verify_mounted(path):
    if not is_mounted(path):
        raise Refused(f"gocryptfs reported success but {path} is not a mount point")


def main(argv):
    if len(argv) != 2:
        die("usage: unlock.py <safe-name>")
    safe = argv[1]
    lockbox = None
    try:
        conf = load_config()
        check_safe(safe)
        ntfy = Ntfy(conf["NTFY"], conf["TOPIC"])
        slots = load_slots(safe)

        lockbox = Lockbox()
        req = build_request(conf, safe, lockbox, slots)
        check_request(req)
        message = encode_request(req)
        check_size(message, req)

        show_request(req)
        sent = ntfy.publish(message)
        check_published(ntfy, sent, message)

        wait_and_mount(ntfy, req, lockbox, sent, conf)
        verify_mounted(MNT / safe)
    except Refused as e:
        die(str(e))
    except TransportError as e:
        die(f"could not publish the request ({e})")
    except KeyboardInterrupt:
        die("cancelled. The request stays on the topic, but its lockbox is gone, so a late reply is useless")
    finally:
        if lockbox:
            lockbox.destroy()
    say(f"\nunlocked {safe!r} at {MNT / safe}\n"
        f"  it locks itself after {conf['IDLE']} without access, or run: bin/lock.py {safe}")


if __name__ == "__main__":
    signal.signal(signal.SIGTERM, lambda *_: sys.exit(1))   # so the cleanup in `finally` runs
    main(sys.argv)
```

## `bin/lock.py`

```python
#!/usr/bin/env python3
"""lock: unmount one safe on demand. Harmless when it is already locked."""
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "lib"))

from mount import is_mounted, unmount  # noqa: E402
from protocol import Refused, check_name  # noqa: E402


def main(argv):
    try:
        if len(argv) != 2:
            raise Refused("usage: lock.py <safe-name>")
        safe = check_name("safe", argv[1], "safe name")
        path = ROOT / "mnt" / safe
        if not path.is_dir():
            raise Refused(f"unknown safe {safe!r}: {path} does not exist")
        if not is_mounted(path):
            print(f"{safe!r} is already locked")
            return
        unmount(path)
        if is_mounted(path):
            raise Refused(f"{path} is still mounted after unmounting")
        print(f"locked {safe!r}")
    except Refused as e:
        print(f"REFUSED: {e}", file=sys.stderr)
        sys.exit(1)


if __name__ == "__main__":
    main(sys.argv)
```

## Design points

* **A reply counts only when it mounts the safe.** The lockbox key is public, so an attacker can encrypt a wrong password to it, and it will open. Decrypting is therefore not enough. The mount attempt happens inside the `accept` step, and a `WrongPassword` is reported in red and ignored while `unlock` keeps waiting. Junk that doesn't open at all is also ignored, as the handover requires.
* **The password goes to `gocryptfs` on its stdin pipe.** I had planned a memory file for this, but `gocryptfs` daemonizes, and a memory file would stay open inside the long-running process, readable by same-user malware through `/proc` during the whole mounted window. A pipe is drained after reading and holds nothing.
* **Nothing is published unless it is valid.** The size limit, the rules, the mount-point check and the slot check all run before the request goes out. The tests confirm that an oversized request, an unknown safe, a bad name and an already mounted safe leave the topic empty.
* **No `flock`, as you decided.** A second `unlock` just makes a second request, which `approve.py` flags.
* **`confirm` reuses the one polling loop.** `check_published` calls `Ntfy.wait` with a 5-second deadline (`CONFIRM_WAIT`) and checks that the returned message is identical to what was sent.
* **A cancelled run fails closed.** SIGTERM and Ctrl-C run the `finally` that destroys the lockbox, so a late reply can't open anything.

## Tests

The five files are attached: `common.py`, `mock_ntfy.py`, `test_lib.py`, `test_approve.py` and `test_unlock.py`. Put the `tests/` directory next to `local-safe/` and `vault-auth/`, or set `LOCAL_SAFE` and `VAULT_AUTH`. They need `age`, `age-keygen` and `script` (rpm package util-linux-script) on the `PATH`. Run each with `python3 tests/test_lib.py` and so on. They build temporary copies of both roots, so your real vault and `vault-auth/` are never touched.

* **`test_lib.py` (35 checks):** the rules, a real `age` round trip, the CLI, and the transport against the mock.
* **`test_approve.py` (13 checks):** `approve.py` in a pseudo-terminal.
* **`test_unlock.py` (43 checks):** `unlock.py` and `approve.py` together. The fingerprint typed into `approve.py` is the one `unlock.py` printed. It also covers hostile replies (junk, a wrong password, a wrong tag), no approval, a silent publish failure and the refusals that must publish nothing.

## Verify on your machine

My sandbox has no FUSE or real ntfy, so these are not covered:

1. **The exit code for a wrong password.** I believe `gocryptfs` returns 12, but check it:

   ```bash
   echo wrong | gocryptfs -passfile /dev/stdin vault-data/safes/test-safe1 mnt/test-safe1; echo "exit: $?"
   ```

   If it prints something other than 12, change `WRONG_PASSWORD` in `mount.py`. Otherwise a wrong password aborts `unlock` instead of being ignored.
2. **`IDLE` in `unlock.conf`.** Set `IDLE=2h`, which the `idle` rule accepts. The mount test you proposed (a file held open past a short `-idle`) is still worth running.
3. **`os.path.ismount` on the FUSE mount.** It should report true. If it doesn't, `verify_mounted` fails with a clear message.
4. **ntfy.sh behaviour,** unchanged from before: the `Tags` header comes back in `tags`, and `since=<message id>` returns only newer messages.

## Housekeeping

* **The `lib/` copies:** `mount.py` is in both roots to keep them identical, although `approve.py` doesn't use it.
* **Duplicated helpers:** `say`, `alarm` and `die` exist in both `approve.py` and `unlock.py`. They could move into a small `lib/terminal.py` if you want to remove that duplication.
* **The bash scripts:** `vault-init.sh` could write `IDLE=` from `python3 lib/protocol.py const DEFAULT_IDLE`, and the name checks in the other scripts could call `python3 lib/protocol.py check`. Should I adapt them?