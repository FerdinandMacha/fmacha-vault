"""Termux QR clipboard adapter checks. Run: python3 tests/test_approve_termux.py"""
import importlib.util
import json
import sys
from pathlib import Path
from unittest.mock import patch

SOURCE = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(SOURCE))
spec = importlib.util.spec_from_file_location(
    "approve_termux", SOURCE / "approve-termux.py")
approve_termux = importlib.util.module_from_spec(spec)
spec.loader.exec_module(approve_termux)

payload = {"safe": "test-safe1", "fingerprint": "abcd-1234-ef56-7890"}
encoded = json.dumps(payload)

assert approve_termux.parse_request(encoded) == (
    payload["safe"], payload["fingerprint"])
assert approve_termux.parse_request("not JSON") is None
assert approve_termux.parse_request("[]") is None
assert approve_termux.parse_request('{"safe": [], "fingerprint": "abcd"}') is None
print("PASS QR clipboard payload parsing")

with patch.object(approve_termux, "get_clipboard_data", return_value=encoded):
    with patch.object(approve_termux, "approve_main") as run_approve:
        approve_termux.main()
        run_approve.assert_called_once_with(
            [str(SOURCE / "approve.py"), payload["safe"], payload["fingerprint"]])
print("PASS clipboard values are passed to approve.py")

with patch.object(approve_termux, "get_clipboard_data", return_value=None):
    with patch("builtins.input", side_effect=["test-safe1", "abcd-1234"]):
        with patch.object(approve_termux, "approve_main") as run_approve:
            approve_termux.main()
            run_approve.assert_called_once_with(
                [str(SOURCE / "approve.py"), "test-safe1", "abcd-1234"])
print("PASS manual entry fallback")
