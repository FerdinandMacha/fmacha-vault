#!/usr/bin/env python3
"""safe-add-device: give a newly registered device its own slot for a safe.

Run it on an enrolled authenticator, from its bin/ directory. The new slot is written next
to the existing slot (the landing zone) as slot-<device>.age. Unless an identity file is
given, the device key is taken from ../keys (device.key, else device.key.age), like approve.py.
"""
import os, sys, tempfile
from pathlib import Path

SCRIPT_DIR = Path(__file__).resolve().parent
LIB_DIR = SCRIPT_DIR / "lib"
if not LIB_DIR.is_dir():
    LIB_DIR = SCRIPT_DIR.parent / "lib"
sys.path.insert(0, str(LIB_DIR))

from crypto import (DecryptError, decrypt, decrypt_identity_file,  # noqa: E402
                    encrypt_binary)
from protocol import Refused, check_name  # noqa: E402

KEYS = SCRIPT_DIR.parent / "keys"

USAGE = """\
usage: safe-add-device.py <existing-slot.age> <device>=<age1pubkey> [<identity[.age]>]

  existing-slot.age  a copy of any slot of the safe, made for an enrolled device.
                     The new slot is written into the same directory.
  device=age1pubkey  name and public key of the new device
  identity           private key of the enrolled device that the existing slot is made for;
                     default: the key in {keys}

example:
  safe-add-device.py /tmp/newslot/slot-laptop.age phone2="$(cat phone2.pub)"
"""


def default_identity():
    for name in ("device.key", "device.key.age"):
        if (KEYS / name).is_file():
            return KEYS / name
    raise Refused(f"no device key in {KEYS}: run auth-init, or pass an identity file")


def main(argv):
    if len(argv) not in (3, 4):
        print(USAGE.format(keys=KEYS), file=sys.stderr)
        sys.exit(2)

    temporary = None
    identity = None
    try:
        source = Path(argv[1])
        device_spec = argv[2]
        identity_file = Path(argv[3]) if len(argv) == 4 else default_identity()

        if device_spec.count("=") != 1:
            raise Refused(f"expected <device>=<age1pubkey>, got: {device_spec}")
        device, recipient = device_spec.split("=", 1)
        check_name("device", device, "device name")
        check_name("pubkey", recipient, "public key")

        if not source.is_file() or not os.access(source, os.R_OK):
            raise Refused(f"cannot read the existing slot: {source}")
        if not identity_file.is_file() or not os.access(identity_file, os.R_OK):
            raise Refused(f"cannot read the identity: {identity_file}")

        output = source.resolve().parent / f"slot-{device}.age"
        if output.exists() or output.is_symlink():
            raise Refused(f"{output} already exists; it is never overwritten")
        if not os.access(output.parent, os.W_OK):
            raise Refused(f"the directory is not writable: {output.parent}")

        print(f"Device key:    {identity_file}")
        print(f"Existing slot: {source}")
        print(f"New device:    {device}")
        if identity_file.suffix == ".age":
            print("Enter the passphrase of the device key.")
            identity = decrypt_identity_file(identity_file)
        else:
            identity = identity_file.read_bytes()

        plaintext = decrypt(source.read_bytes(), identity_secret=identity)
        ciphertext = encrypt_binary(plaintext, recipient)
        identity = None

        fd, temporary_name = tempfile.mkstemp(
            prefix=f".slot-{device}.", suffix=".tmp", dir=output.parent)
        temporary = Path(temporary_name)
        try:
            with os.fdopen(fd, "wb") as stream:
                stream.write(ciphertext)
            os.link(temporary, output)
        finally:
            temporary.unlink(missing_ok=True)
            temporary = None

        print(f"\nCreated {output}\n"
              f"Next: copy it to the safe's slot directory on the server\n"
              f"      <server root>/vault-data/meta-data/slots/<safe>/\n"
              f"and update the backup.")
    except (Refused, DecryptError, OSError) as error:
        if temporary is not None:
            temporary.unlink(missing_ok=True)
        identity = None
        print(f"REFUSED: {error}", file=sys.stderr)
        sys.exit(1)


if __name__ == "__main__":
    main(sys.argv)