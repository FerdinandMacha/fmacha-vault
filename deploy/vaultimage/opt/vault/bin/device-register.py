#!/usr/bin/env python3
"""device-register: server side. Usage: device-register.py <device-name> <age-public-key>

Accepts the public key of an authenticator into vault/meta-data/devices/<name>.pub.
Every safe created afterwards gets a slot for this device, so the owner must confirm,
at a terminal and with the word 'yes', that the fingerprint shown here is the one the
authenticator showed. The answer is read from /dev/tty, never from stdin or a pipe.

Every step is a pair: a check_* function that raises Refused with an explanation, and
the function that does the work. main() lists them in order; nothing is hidden elsewhere.
"""
import os, sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "lib"))

from crypto import encrypt  # noqa: E402
from protocol import Refused, check_name, device_fingerprint, show_fingerprint  # noqa: E402

DEVICES = ROOT / "vault-data" / "meta-data" / "devices"
RED, OFF = ("\033[1;31m", "\033[0m") if sys.stderr.isatty() else ("", "")


# ---- output and input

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
        raise Refused("no terminal to ask you on: registering a device needs a human at a terminal")


# ---- 1. the arguments and the vault

def parse_args(argv):
    if len(argv) != 3:
        raise Refused("usage: device-register.py <device-name> <age-public-key>")
    return (check_name("device", argv[1], "device name"),
            check_name("pubkey", argv[2], "public key"))


def check_vault():
    if not DEVICES.is_dir():
        raise Refused(f"{DEVICES} not found: run vault-init.sh first")


def check_not_registered(name, pubkey):
    target = DEVICES / f"{name}.pub"
    if target.exists() or target.is_symlink():
        raise Refused(f"device name already registered, refusing: {name}")
    for other in sorted(DEVICES.glob("*.pub")):
        if other.read_text().strip() == pubkey:
            raise Refused(f"this key is already registered under another name: {other.stem}")


def check_key_parses(pubkey):
    """Let age itself confirm that the recipient is usable."""
    encrypt(b"", pubkey)


# ---- 2. the owner's decision

def check_confirmed(name, pubkey):
    text = (f"\n  Device:       {name}\n"
            f"  Fingerprint:  {show_fingerprint(device_fingerprint(pubkey))}\n\n"
            "  CHECK THIS BY EYE. Open the authenticator and compare its fingerprint with\n"
            "  the one above, group by group. They must be identical.\n\n"
            "  Why it matters: this key will get a slot in every safe created from now on.\n"
            "  If the key was swapped on its way here, this comparison is the only thing\n"
            "  that catches it. Do not confirm because the command was prepared for you,\n"
            "  or because the output looks plausible.\n\n")
    if ask_human(text, "Type 'yes' only if the fingerprints match: ") != "yes":
        raise Refused("not confirmed, NOT registered")


# ---- 3. register

def register(name, pubkey):
    fd = os.open(DEVICES / f"{name}.pub", os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, "w") as stream:
        stream.write(pubkey + "\n")


def main(argv):
    try:
        name, pubkey = parse_args(argv)
        check_vault()
        check_not_registered(name, pubkey)
        check_key_parses(pubkey)
        check_confirmed(name, pubkey)
        register(name, pubkey)
    except Refused as e:
        die(str(e))
    except FileExistsError:
        die(f"device name already registered, refusing: {argv[1]}")
    print(f"registered {name!r} -> {DEVICES / (name + '.pub')}\n"
          f"Next: python3 bin/safe-init.py <safe-name>  (wraps each new safe's password "
          f"to every registered device)")


if __name__ == "__main__":
    main(sys.argv)