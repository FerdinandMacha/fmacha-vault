"""approve.py end to end, in a pseudo-terminal, against a mock ntfy. Run: python3 tests/test_approve.py"""
import json, os, sys, time
from common import *
from mock_ntfy import MockNtfy

auth = sandbox_root(AUTH_SRC, "auth")
sys.path.insert(0, str(auth / "lib"))
import protocol as P, crypto as C, transport as T

mock = MockNtfy(); n = T.Ntfy(mock.url, TOPIC)
pub = make_device(auth, mock.url); slot = base64.b64encode(make_slot(pub)).decode()


def make(safe="test-safe1", server=LABEL, exp_delta=300, device=DEVICE, publish=True):
    lb = C.Lockbox()
    req = {"v": 1, "server": server, "safe": safe, "id": os.urandom(16).hex(), "exp": int(time.time()) + exp_delta,
           "box": lb.public, "slots": {device: slot}}
    msg = json.dumps(req, separators=(",", ":"))
    if publish: n.publish(msg)
    return req, msg, lb


def reply_for(req, lb):
    for ev in n.poll("15m"):
        if req["id"] in (ev.get("tags") or []): return lb.open(ev["message"])


fp = lambda req: P.show_fingerprint(P.fingerprint(req))

req, msg, lb = make()
out = run_approve(auth, msg, f"{fp(req)}\ny\n")
check(reply_for(req, lb) == PASSWORD, "happy path: the reply opens with the lockbox and holds the password")
check((auth / "done" / req["id"]).exists(), "happy path: done/<id> recorded")
check("approved. reply sent" in out, "happy path: says so")

mock.events.clear()
req, msg, lb = make(); out = run_approve(auth, msg, "0000-0000-0000-0000\n")
check("FINGERPRINT MISMATCH" in out and reply_for(req, lb) is None, "wrong fingerprint: refused, nothing published")

mock.events.clear()
req, msg, lb = make()
out = run_approve(auth, msg, f"{fp(req)}\nn\n")
check("denied by owner" in out and reply_for(req, lb) is None, "owner denies: nothing published")

mock.events.clear()
other, _, _ = make(safe="other-safe"); req, msg, lb = make()
out = run_approve(auth, msg, f"proceed\n{fp(req)}\ny\n")
check("another request is unanswered" in out and reply_for(req, lb) == PASSWORD, "second unanswered request: alert, proceed, released")

out = run_approve(auth, msg, "no\n")
check("already approved before" in out and "already exists on the topic" in out and "aborted by owner" in out, "replay of an answered request: alerts, owner declines")

mock.events.clear()
req, msg, lb = make(exp_delta=-30); out = run_approve(auth, msg, "no\n")
check("looks expired" in out and "aborted by owner" in out, "expired by the local clock: a soft alert, not a refusal")

mock.events.clear()
req, msg, lb = make(publish=False); out = run_approve(auth, msg, "no\n")
check("NOT on the topic" in out, "request missing from the topic: alert")

req, msg, lb = make(server="elsewhere"); check("unknown server 'elsewhere'" in run_approve(auth, msg, ""), "unknown server refused")
req, msg, lb = make(device="phone"); check("no slot for this device" in run_approve(auth, msg, ""), "no slot for this device refused")
req, msg, lb = make(); check("you said you expect 'safe1'" in run_approve(auth, msg, "", args="safe1"), "unexpected safe refused")
check("no JSON object found" in run_approve(auth, "hello there", ""), "junk instead of JSON refused")
print("\nALL PASSED")
