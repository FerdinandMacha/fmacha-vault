#!/usr/bin/env python3
"""Termux entry point: read the unlock QR payload, then use approve.py."""
import json
import subprocess
import sys
from pathlib import Path

SCRIPT_DIR = Path(__file__).resolve().parent
ROOT = SCRIPT_DIR.parent.parent
LIB_DIR = ROOT / "lib"
if not LIB_DIR.is_dir():
    LIB_DIR = SCRIPT_DIR / "lib"

sys.path.insert(0, str(SCRIPT_DIR))
sys.path.insert(0, str(LIB_DIR))

from approve import main as approve_main  # noqa: E402


def get_clipboard_data():
    try:
        result = subprocess.run(
            ["termux-clipboard-get"],
            capture_output=True,
            text=True,
            check=True,
        )
        return result.stdout.strip()
    except (FileNotFoundError, subprocess.CalledProcessError):
        print(
            "Could not read the Termux clipboard; enter the values manually.",
            file=sys.stderr,
        )
        return None


def parse_request(clipboard_text):
    if not clipboard_text:
        return None
    try:
        data = json.loads(clipboard_text)
    except json.JSONDecodeError:
        return None
    if not isinstance(data, dict):
        return None
    safe = data.get("safe")
    fingerprint = data.get("fingerprint")
    if isinstance(safe, str) and isinstance(fingerprint, str):
        return safe, fingerprint
    return None


def main():
    parsed = parse_request(get_clipboard_data())
    if parsed:
        safe_name, fingerprint = parsed
        print("Detected from clipboard:")
        print(f"  Safe: {safe_name}")
        print(f"  Fingerprint: {fingerprint}")
    else:
        print("Clipboard does not contain a valid request. Please enter manually:")
        safe_name = input("Safe name: ").strip()
        fingerprint = input("Fingerprint: ").strip()

    approve_main([str(SCRIPT_DIR / "approve.py"), safe_name, fingerprint])


if __name__ == "__main__":
    main()
