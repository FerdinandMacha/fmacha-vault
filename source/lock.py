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