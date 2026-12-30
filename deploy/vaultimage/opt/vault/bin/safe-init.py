#!/usr/bin/env python3
"""safe-init: server side. Usage: safe-init.py <safe-name>

Creates one empty safe with a random password and wraps that password to EVERY device in
vault/meta-data/devices/. There are no other arguments. The owner first sees the list of
registered devices and confirms it, at a terminal, with the word 'yes'.

The master key is never shown and never stored: gocryptfs runs with its output captured,
and the password exists only in memory, in the pipe to gocryptfs and in the slots.
Everything is built in a scratch directory inside vault/ and moved into place only when
every step has succeeded, so a failure leaves nothing behind.

Every step is a pair: a check_* function that raises Refused with an explanation, and
the function that does the work. main() lists them in order; nothing is hidden elsewhere.
"""
import base64, json, os, shutil, subprocess, sys, tempfile, time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "lib"))

from crypto import encrypt_binary  # noqa: E402
from protocol import (MAX_MESSAGE, PROTOCOL_VERSION, SERVER_CONF_FIELDS, TTL, Refused,  # noqa: E402
                      check_name, check_request, check_size, device_fingerprint, load_conf,
                      show_fingerprint)

VAULT = ROOT / "vault-data"
META = VAULT / "meta-data"
DEVICES, SLOTS, SAFES, MNT = META / "devices", META / "slots", VAULT / "safes", ROOT / "mnt"
RED, OFF = ("\033[1;31m", "\033[0m") if sys.stderr.isatty() else ("", "")


# ---- output and input

def say(text=""):
    print(text, file=sys.stderr)


def die(text):
    print(f"{RED}REFUSED: {text}{OFF}", file=sys.stderr)
    sys.exit(1)


def ask_human(text, prompt):
    """Show `text` and ask `prompt` on the controlling terminal only. A process without
    a terminal, or one fed through a pipe, cannot answer."""
    try:
        with open("/dev/tty", "w") as out, open("/dev/tty") as inp:
            out.write(text + prompt)
            out.flush()
            return inp.readline().strip()
    except OSError:
        raise Refused("no terminal to ask you on: creating a safe needs a human at a terminal")


# ---- 1. what is being created, and for whom

def parse_args(argv):
    if len(argv) != 2:
        raise Refused("usage: safe-init.py <safe-name>   (every registered device gets a slot; "
                      "there are no other arguments)")
    return check_name("safe", argv[1], "safe name")


def check_tools():
    for tool in ("gocryptfs", "age"):
        if shutil.which(tool) is None:
            raise Refused(f"{tool} is not installed: sudo dnf install {tool}")


def check_vault():
    for path in (META / "unlock.conf", DEVICES, SAFES, SLOTS):
        if not path.exists():
            raise Refused(f"{path} not found: run vault-init.sh first")


def check_new(safe):
    for path in (SAFES / safe, SLOTS / safe, MNT / safe):
        if path.exists() or path.is_symlink():
            raise Refused(f"safe already exists, refusing: {path}")


def load_devices():
    """[(name, public key, time registered)], one per vault/meta-data/devices/<name>.pub."""
    devices, seen = [], {}
    for f in sorted(DEVICES.glob("*.pub")):
        name = check_name("device", f.stem, f"device file {f.name}")
        pubkey = check_name("pubkey", f.read_text().strip(), f"public key in {f.name}")
        if pubkey in seen:
            raise Refused(f"devices {seen[pubkey]!r} and {name!r} have the same public key")
        seen[pubkey] = name
        devices.append((name, pubkey, f.stat().st_mtime))
    if not devices:
        raise Refused("no devices registered, run device-register first")
    return devices


def check_confirmed(safe, devices):
    lines = "".join(
        f"    {name:<31} {show_fingerprint(device_fingerprint(pubkey))}   "
        f"registered {time.strftime('%Y-%m-%d %H:%M', time.localtime(when))}\n"
        for name, pubkey, when in devices)
    text = (f"\n  New safe: {safe}\n"
            f"  Each device below will get a slot and can unlock this safe on its own:\n\n"
            f"{lines}\n"
            "  A device you do not recognise, or one registered when you did not register\n"
            "  anything, means STOP: answer anything but 'yes', delete its .pub file from\n"
            f"  {DEVICES} and find out how it got there.\n\n")
    if ask_human(text, "Type 'yes' if this is exactly the set of devices you want: ") != "yes":
        raise Refused("not confirmed, nothing was created")


# ---- 2. build the safe in a scratch directory

def make_password():
    """44 characters, as before: 32 random bytes in base64, no newline."""
    return base64.b64encode(os.urandom(32))


def init_cipher(cipher_dir, password):
    """The password goes in through gocryptfs's stdin. Its output is captured and dropped,
    so the master key it may print is never shown or stored."""
    p = subprocess.run(["gocryptfs", "-init", "-q", "-passfile", "/dev/stdin", str(cipher_dir)],
                       input=password, capture_output=True)
    if p.returncode:
        raise Refused(f"gocryptfs -init failed with exit code {p.returncode}: "
                      f"{p.stderr.decode(errors='replace').strip()}")
    for name in ("gocryptfs.conf", "gocryptfs.diriv"):
        if not (cipher_dir / name).is_file():
            raise Refused(f"gocryptfs reported success but {name} is missing")


def write_slots(slots_dir, password, devices):
    """One slot per device. Returns device name -> base64 of its slot, as unlock.py sends it."""
    slots = {}
    for name, pubkey, _ in devices:
        data = encrypt_binary(password, pubkey)
        fd = os.open(slots_dir / f"slot-{name}.age", os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        with os.fdopen(fd, "wb") as stream:
            stream.write(data)
        slots[name] = base64.b64encode(data).decode()
    return slots


def request_size(conf, safe, slots):
    """Size of the request unlock.py would publish for this safe; raises Refused if it is
    too big for the transport."""
    req = {"v": PROTOCOL_VERSION, "server": conf["HOST_LABEL"], "safe": safe,
           "id": os.urandom(16).hex(), "exp": int(time.time()) + TTL,
           "box": "age1" + "q" * 58, "slots": slots}
    check_request(req)
    message = json.dumps(req, separators=(",", ":"))
    check_size(message, req)
    return len(message.encode())


# ---- 3. move it into place

def install(safe, cipher_dir, slots_dir):
    done = []
    try:
        os.rename(cipher_dir, SAFES / safe)
        done.append(SAFES / safe)
        os.rename(slots_dir, SLOTS / safe)
        done.append(SLOTS / safe)
        (MNT / safe).mkdir(parents=True)
        done.append(MNT / safe)
    except OSError as e:
        for path in done:
            shutil.rmtree(path, ignore_errors=True)
        raise Refused(f"could not move the new safe into place ({e}); nothing was kept")


def main(argv):
    os.umask(0o077)
    password, scratch = None, None
    try:
        safe = parse_args(argv)
        check_tools()
        check_vault()
        conf = load_conf(META / "unlock.conf", SERVER_CONF_FIELDS)
        check_new(safe)
        devices = load_devices()
        check_confirmed(safe, devices)

        scratch = Path(tempfile.mkdtemp(prefix=f".new-{safe}-", dir=VAULT))
        cipher_dir, slots_dir = scratch / "cipher", scratch / "slots"
        cipher_dir.mkdir()
        slots_dir.mkdir()
        password = make_password()
        init_cipher(cipher_dir, password)
        slots = write_slots(slots_dir, password, devices)
        size = request_size(conf, safe, slots)
        password = None
        install(safe, cipher_dir, slots_dir)
    except Refused as e:
        die(str(e))
    except KeyboardInterrupt:
        die("cancelled, nothing was created")
    finally:
        password = None
        if scratch is not None:
            shutil.rmtree(scratch, ignore_errors=True)
    base = request_size(conf, safe, {})
    room = (MAX_MESSAGE - size) // max(1, (size - base) // len(devices))
    say(f"\nsafe {safe!r} created: {SAFES / safe}\n"
        f"  mount point:   {MNT / safe}\n"
        f"  slots:         {len(devices)}\n"
        f"  request size:  {size} of {MAX_MESSAGE} bytes, room for about {room} more device(s)\n"
        f"  no master key was shown or stored: recovery needs an enrolled device key, its slot\n"
        f"  and {SAFES / safe / 'gocryptfs.conf'}")


if __name__ == "__main__":
    main(sys.argv)