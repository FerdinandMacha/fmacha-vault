"""Rules, crypto (real age) and transport (mock ntfy). Run: python3 tests/test_lib.py"""
import base64, json, os, subprocess, sys, tempfile, time, threading
from pathlib import Path

from common import *
from mock_ntfy import MockNtfy

sys.path.insert(0, str(SERVER_SRC / "lib"))
import protocol as P, crypto as C, transport as T

# ---- rules
P.check_name("safe", "test-safe1"); ok("safe name accepted")
refused("hostile safe name", P.check_name, "safe", "s1\x1b[31m")
refused("path in safe name", P.check_name, "safe", "../etc")
refused("unknown rule", P.check_name, "nope", "x")
refused("idle rule", P.check_name, "idle", "2 hours")
P.check_name("idle", "2h"); ok("idle 2h accepted")

# ---- crypto: age slots and raw lockbox replies
box, other = C.Lockbox(), C.Lockbox()
assert "AGE-SECRET" not in repr(box)
identity = C.X25519PrivateKey.generate()
identity_raw = identity.private_bytes_raw()
device_raw = identity.public_key().public_bytes_raw()
request_id = os.urandom(16).hex()
ct = C.seal_lockbox(b"s3cret-password", box.public, identity_raw, request_id)
check(len(base64.b64decode(ct)) > 28, "reply is base64 nonce plus ciphertext")
check(box.open(ct, request_id, [device_raw]) == b"s3cret-password", "raw lockbox round trip")
for name, fn in (("wrong lockbox", lambda: other.open(ct, request_id, [device_raw])), ("junk", lambda: box.open("junk", request_id, [device_raw]))):
    try: fn()
    except C.DecryptError: ok(f"{name} -> DecryptError")
    else: fail(name)
refused("option-like recipient", C.encrypt, b"x", "-o/tmp/evil")
d = Path(tempfile.mkdtemp()); key = d / "device.key"
subprocess.run(["age-keygen", "-o", str(key)], capture_output=True, check=True)
pub = subprocess.run(["age-keygen", "-y", str(key)], capture_output=True, text=True).stdout.strip()
check(C.decrypt(C.encrypt(b"vault-password", pub), identity_file=key) == b"vault-password", "device key file decrypt")
binary_ct = C.encrypt_binary(b"vault-password", pub)
check(C.decrypt(binary_ct, identity_file=key) == b"vault-password", "binary slot round trip")
box.destroy(); refused("destroyed lockbox", box.open, ct, request_id, [device_raw])

# ---- safe-add-device
new_key = d / "new-device.key"
subprocess.run(["age-keygen", "-o", str(new_key)], capture_output=True, check=True)
new_pub = subprocess.run(["age-keygen", "-y", str(new_key)], capture_output=True, text=True).stdout.strip()
old_slot = d / "slot-old.age"
old_slot.write_bytes(make_slot(pub))
new_slot = d / "slot-phone.age"
safe_add_device = SERVER_SRC / "safe-add-device.py"
if not safe_add_device.is_file():
    safe_add_device = SERVER_SRC / "bin" / "safe-add-device.py"
r = subprocess.run([sys.executable, str(safe_add_device), str(old_slot), f"phone={new_pub}", str(key)],
                   capture_output=True, text=True)
check(r.returncode == 0, "safe-add-device creates a valid slot", r.stderr)
check(C.decrypt(new_slot.read_bytes(), identity_file=new_key) == PASSWORD, "new slot decrypts for new device")
r = subprocess.run([sys.executable, str(safe_add_device), str(old_slot), f"Bad_Name={new_pub}", str(key)],
                   capture_output=True, text=True)
check(r.returncode == 1 and "bad device" not in r.stdout.lower() and "REFUSED" in r.stderr,
      "safe-add-device refuses invalid device")

# ---- request, fingerprint
req = {"v": 2, "server": LABEL, "safe": "test-safe1", "id": os.urandom(16).hex(), "exp": int(time.time()) + 300,
       "box": other.public, "slots": {DEVICE: base64.b64encode(b"x" * 244).decode()}}
msg = json.dumps(req, separators=(",", ":"))
check(P.parse_request("NOTIFICATION " + msg + " trailing") == req, "parse_request with junk around")
fp = P.fingerprint(req)
check(P.normalize_fingerprint(P.show_fingerprint(fp).upper()) == fp, "fingerprint typed in any case or grouping")
refused("protocol v3", P.parse_request, json.dumps({**req, "v": 3}), contains="protocol v3")
refused("missing box", P.parse_request, json.dumps({k: v for k, v in req.items() if k != "box"}), contains="'box'")
refused("bad slot key", P.parse_request, json.dumps({**req, "slots": {"../x": "AA"}}))
refused("oversized", P.check_size, "x" * 5000, req, contains="too many devices")
P.check_size(msg, req); ok("size ok")

# ---- config files
cd = d / "conf"; cd.mkdir()
(cd / "myserver.conf").write_text("NTFY=https://ntfy.sh\nTOPIC=abcdefgh-1234\nIDLE=2h\n# junk\nHOST_LABEL=myserver\nFOO=bar\n")
check(P.find_pairing(cd, "myserver")["TOPIC"] == "abcdefgh-1234", "find_pairing ignores junk lines")
refused("unknown server lists paired", P.find_pairing, cd, "other", contains="myserver")
check(P.load_conf(cd / "myserver.conf", P.SERVER_CONF_FIELDS)["IDLE"] == "2h", "server conf with IDLE")
(cd / "bad.conf").write_text("NTFY=http://insecure\nTOPIC=abcdefgh-1234\nHOST_LABEL=bad\n")
refused("insecure ntfy url", P.load_conf, cd / "bad.conf")

# ---- CLI for bash
run = lambda *a: subprocess.run([sys.executable, str(SERVER_SRC / "lib" / "protocol.py"), *a], capture_output=True, text=True)
check(run("check", "safe", "test-safe1").returncode == 0, "CLI check accepts")
r = run("check", "safe", "Bad Name"); check(r.returncode == 1 and "REFUSED" in r.stderr, "CLI check refuses", r.stderr)
check(run("const", "DEFAULT_IDLE").stdout.strip() == "2h", "CLI const DEFAULT_IDLE")

# ---- transport against the mock
mock = MockNtfy(); n = T.Ntfy(mock.url, "topic")
sent = n.publish(msg); check(sent["id"].startswith("id"), "publish returns the event id")
check([e["id"] for e in n.poll("15m")] == [sent["id"]], "poll ignores non-message events")
check(n.poll(sent["id"]) == [], "poll since=<id> returns only newer messages")

identity = C.X25519PrivateKey.generate()
identity_raw = identity.private_bytes_raw()
device_raw = identity.public_key().public_bytes_raw()


def late():
    time.sleep(1.2)
    n.publish("not-base64!", tags=req["id"])
    n.publish(C.seal_lockbox(b"wrong", req["box"], identity_raw, req["id"]), tags="otherid")
    n.publish(C.seal_lockbox(b"s3cret-password", req["box"], identity_raw, req["id"]), tags=req["id"])
threading.Thread(target=late).start()
def accept(ev):
    if req["id"] not in ev["tags"]: return None
    try:
        return other.open(ev["message"], req["id"], [device_raw])
    except C.DecryptError: return None
t0 = time.time()
pw = n.wait(sent["id"], accept, until=time.time() + 20, interval=0.5)
check(pw == b"s3cret-password", f"wait skipped junk and returned the password after {time.time() - t0:.1f}s")
try: n.wait(mock.events[-1]["id"], accept, until=time.time() + 1.2, interval=0.5)
except TimeoutError: ok("wait -> TimeoutError at the deadline")
else: fail("wait deadline")
mock.fail_polls = 2
check(n.wait("all", accept, until=time.time() + 20, interval=0.2, log=lambda m: None) == b"s3cret-password", "wait survives 2 failed polls")
mock.fail_polls = 99
try: n.wait(mock.events[-1]["id"], accept, until=time.time() + 20, interval=0.1, max_failures=3, log=lambda m: None)
except T.TransportError as e: ok("wait aborts after max failures", str(e))
else: fail("max failures")
try: T.Ntfy("http://127.0.0.1:1", "topic", timeout=2).poll("15m")
except T.TransportError as e: ok("unreachable host", str(e))
else: fail("unreachable")
print("\nALL PASSED")
