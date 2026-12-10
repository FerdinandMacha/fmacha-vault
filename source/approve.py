#!/usr/bin/env python3
"""approve: authenticator side. Usage: approve SAFE FINGERPRINT

Both values are copied by the owner from the VAULT terminal. The request itself is read
from the latest message of every paired topic. The owner's typed fingerprint selects the
request: it is compared with the code derived locally from each request. Anything else
(latest message is not a valid request, fingerprint differs, safe differs) is refused
as a possible intrusion.

Every step is a pair: a check_* function that raises Refused with an explanation, and
the function that does the work. main() lists them in order; nothing is hidden elsewhere.
Time is only a hint here: nothing compares this machine's clock with another one.
"""
import base64, re, sys, time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "lib"))

from crypto import DecryptError, decrypt, read_age_secret, seal_lockbox  # noqa: E402
from protocol import (FINGERPRINT_LEN, Refused, check_name, fingerprint, load_conf,  # noqa: E402
                      normalize_fingerprint, parse_request, show_fingerprint)
from transport import Ntfy, TransportError  # noqa: E402

KEYS, CONF = ROOT / "keys", ROOT / "conf"
RED, OFF = ("\033[1;31m", "\033[0m") if sys.stderr.isatty() else ("", "")
INTRUSION = "Treat this as a possible intrusion: consider rotating the topic."


# ---- output and input

def say(text=""):
    print(text, file=sys.stderr)


def alarm(text):
    print(f"{RED}!!! {text}{OFF}", file=sys.stderr)


def die(text):
    print(f"{RED}REFUSED: {text}{OFF}", file=sys.stderr)
    sys.exit(1)


def ask(prompt):
    print(prompt, end="", file=sys.stderr, flush=True)
    try:
        return open("/dev/tty").readline().strip()
    except OSError:
        raise Refused("no terminal to ask you on")


# ---- 1. this device and the two values from the vault terminal

def load_device():
    if not (KEYS / "device.key").is_file() or not (KEYS / "device.name").is_file():
        raise Refused("not initialized, run auth-init first")
    return check_name("device", (KEYS / "device.name").read_text().strip(), "keys/device.name")


def parse_args(argv):
    """Returns (safe, fingerprint), both as typed from the vault terminal."""
    if len(argv) != 3:
        raise Refused("usage: approve SAFE FINGERPRINT   (both shown on the vault terminal)")
    safe = check_name("safe", argv[1], "safe name")
    typed = normalize_fingerprint(argv[2])
    if not re.fullmatch(f"[a-f0-9]{{{FINGERPRINT_LEN}}}", typed):
        raise Refused(f"fingerprint {argv[2]!r:.40} is not {FINGERPRINT_LEN} hex characters")
    return safe, typed


# ---- 2. the request: the latest message of each paired topic

def pairings():
    paired = [load_conf(path) for path in sorted(CONF.glob("*.conf"))]
    if not paired:
        raise Refused(f"no paired server in {CONF}: run pair first")
    return paired


def latest_requests(paired):
    """One look at each paired topic. Returns ([(request, pairing)], number of topics whose
    latest message is not a valid request for that pairing's own server)."""
    found, other = [], 0
    for conf in paired:
        try:
            events = Ntfy(conf["NTFY"], conf["TOPIC"]).poll("latest")
        except TransportError as e:
            raise Refused(f"cannot read the topic of server {conf['HOST_LABEL']!r} ({e})")
        try:
            req = parse_request(events[-1].get("message", "")) if events else None
        except Refused:
            req = None
        if req is not None and req["server"] == conf["HOST_LABEL"]:
            found.append((req, conf))
        else:
            other += 1
    return found, other


def select_by_fingerprint(found, other, typed):
    """The code typed from the vault terminal picks the request; the owner never picks by eye."""
    for req, conf in found:
        if fingerprint(req) == typed:
            return req, conf
    if not found:
        raise Refused("the latest message on every paired topic is not a valid request "
                      f"(already answered, junk or attack). {INTRUSION}")
    raise Refused(f"{len(found)} valid request(s) found ({other} topic(s) without one), but none has "
                  f"the fingerprint you typed (stale, substituted or mistyped). {INTRUSION}")


def check_safe_matches(req, typed_safe):
    if req["safe"] != typed_safe:
        raise Refused(f"the request is for safe {req['safe']!r}, you named {typed_safe!r}: the two "
                      f"values come from different requests. {INTRUSION}")


def own_slot(req, device):
    """This device's slot, decoded. Raises if the request has none for this device."""
    slots = req["slots"]
    if device not in slots:
        raise Refused(f"this request has no slot for this device ({device!r}); "
                      f"it has slots for {sorted(slots)[:10]!r}")
    try:
        return base64.b64decode(slots[device], validate=True)
    except ValueError:
        raise Refused("this device's slot is not valid base64")


# ---- 3. alerts: shown in red, you decide

def local_alerts(req):
    if req["exp"] <= time.time():
        return ["the request looks expired by this machine's clock: the server has "
                "probably stopped waiting, or the clocks differ"]
    return []


def present(req, alerts):
    left = req["exp"] - int(time.time())
    hint = f"~{left // 60}m {left % 60}s (by this clock)" if left > 0 else "already past (see below)"
    say(f"\n=============== UNLOCK REQUEST ===============\n"
        f"  server:       {req['server']}\n  safe:         {req['safe']}\n"
        f"  fingerprint:  {show_fingerprint(fingerprint(req))}\n"
        f"  expires in:   {hint}\n"
        f"==============================================")
    for a in alerts:
        alarm(a)


def check_alerts_accepted(alerts):
    if alerts and ask("Type 'proceed' to continue anyway: ") != "proceed":
        raise Refused("aborted by owner")


# ---- 4. your decision

def check_release_approved(req):
    if ask(f"Release safe {req['safe']!r} to server {req['server']!r}? [y/N] ") != "y":
        raise Refused("denied by owner")


# ---- 5. release: open my slot, re-encrypt to the lockbox, publish the armored ciphertext

def release(req, slot, conf):
    try:
        password = decrypt(slot, identity_file=KEYS / "device.key")
    except DecryptError as e:
        raise Refused(f"this device's key cannot open its slot in the request ({e})")
    identity_secret = read_age_secret(KEYS / "device.key")
    reply = seal_lockbox(password, req["box"], identity_secret, req["id"])
    try:
        Ntfy(conf["NTFY"], conf["TOPIC"]).publish(reply, tags=req["id"])
    except TransportError as e:
        raise Refused(f"publishing the reply failed, nothing was sent ({e})")


def main(argv):
    try:
        device = load_device()
        safe, typed = parse_args(argv)

        found, other = latest_requests(pairings())
        req, conf = select_by_fingerprint(found, other, typed)
        check_safe_matches(req, safe)
        slot = own_slot(req, device)

        alerts = local_alerts(req)
        present(req, alerts)
        check_alerts_accepted(alerts)

        check_release_approved(req)
        release(req, slot, conf)
    except Refused as e:
        die(str(e))
    say(f"approved. reply sent for {req['safe']!r} on {req['server']!r}.")


if __name__ == "__main__":
    main(sys.argv)