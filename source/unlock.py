#!/usr/bin/env python3
"""unlock: server side. Starts ONE unlock request for ONE safe, waits for a human approval
on an authenticator, mounts the safe, and forgets everything.

Every step is a pair: a check_* function that raises Refused with an explanation, and the
function that does the work. main() lists them in order; nothing is hidden elsewhere.
There is no lock file: a second unlock simply makes a second request, and the authenticator
flags it in red.
"""
import base64, json, os, signal, subprocess, sys, time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "lib"))

from crypto import DecryptError, Lockbox, age_public_raw  # noqa: E402
from mount import WrongPassword, check_mount_point, is_mounted, mount  # noqa: E402
from protocol import (CONFIRM_WAIT, POLL_INTERVAL, PROTOCOL_VERSION, SERVER_CONF_FIELDS,  # noqa: E402
                      TTL, Refused, check_name, check_request, check_size, fingerprint,
                      load_conf, show_fingerprint)
from transport import Ntfy, TransportError  # noqa: E402

META = ROOT / "vault" / "meta-data"
SAFES, SLOTS, MNT = ROOT / "vault" / "safes", META / "slots", ROOT / "mnt"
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


def load_device_public_keys(safe):
    """Raw X25519 public keys for the devices that have slots for this safe."""
    public_keys = []
    for f in sorted((SLOTS / safe).glob("slot-*.age")):
        device = f.name[len("slot-"):-len(".age")]
        public_file = META / "devices" / f"{device}.pub"
        if not public_file.is_file():
            raise Refused(f"registered device {device!r} has no public key at {public_file}")
        public_keys.append(age_public_raw(public_file.read_text().strip()))
    return public_keys


# ---- 2. the request

def build_request(conf, safe, lockbox, slots):
    return {"v": PROTOCOL_VERSION, "server": conf["HOST_LABEL"], "safe": safe,
            "id": os.urandom(16).hex(), "exp": int(time.time()) + TTL,
            "box": lockbox.public, "slots": slots}


def encode_request(req):
    return json.dumps(req, separators=(",", ":"))


def show_request(req):
    """On THIS terminal, the channel an attacker cannot edit: what you compare with the authenticator."""
    fp = show_fingerprint(fingerprint(req))
    until = time.strftime("%H:%M:%S", time.localtime(req["exp"]))

    say(f"\nUNLOCK REQUEST for safe {req['safe']!r}\n"
        f"  fingerprint:  {fp}   <- compare with the authenticator\n"
        f"  valid until:  ~{until} ({TTL // 60}m)\n"
        f"  request id:   {req['id'][:8]}...")

    payload = json.dumps(
        {"safe": req["safe"], "fingerprint": fp},
        separators=(",", ":")
    )

    qr = subprocess.run(
        ["qrencode", "-t", "ANSIUTF8"],
        input=payload,
        text=True,
        capture_output=True,
        check=True
    )

    say(qr.stdout)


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
    device_public_keys = load_device_public_keys(safe)

    def accept(event):
        if req["id"] not in (event.get("tags") or []):
            return None                                   # not a reply to this request
        try:
            password = lockbox.open(event.get("message", ""), req["id"], device_public_keys)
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