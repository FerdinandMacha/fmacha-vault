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
    req = {"v": 2, "server": server, "safe": safe, "id": os.urandom(16).hex(), "exp": int(time.time()) + exp_delta,
           "box": lb.public, "slots": {device: slot}}
    msg = json.dumps(req, separators=(",", ":"))
    if publish: n.publish(msg)
    return req, msg, lb


def reply_for(req, lb):
    for ev in n.poll("15m"):
        if req["id"] in (ev.get("tags") or []):
            device_raw = C.age_public_raw(pub)
            return lb.open(ev["message"], req["id"], [device_raw])


fp = lambda req: P.show_fingerprint(P.fingerprint(req))

req, msg, lb = make()
out = run_approve(auth, msg, "y\n", args=f"{req['safe']} {fp(req)}")
check(reply_for(req, lb) == PASSWORD, "happy path: the reply opens with the lockbox and holds the password")
check("approved. reply sent" in out, "happy path: says so")

mock.events.clear()
req, msg, lb = make()
out = run_approve(auth, msg, "", args=f"{req['safe']} 0000-0000-0000-0000")
check("fingerprint you typed" in out and reply_for(req, lb) is None, "wrong fingerprint: refused, nothing published")

mock.events.clear()
req, msg, lb = make()
out = run_approve(auth, msg, "n\n", args=f"{req['safe']} {fp(req)}")
check("denied by owner" in out and reply_for(req, lb) is None, "owner denies: nothing published")

mock.events.clear()
other, _, _ = make(safe="other-safe"); req, msg, lb = make()
out = run_approve(auth, msg, "y\n", args=f"{req['safe']} {fp(req)}")
check("approved. reply sent" in out and reply_for(req, lb) == PASSWORD, "latest request can be approved")

out = run_approve(auth, msg, "", args=f"{req['safe']} {fp(req)}")
check("not a valid request" in out, "replay of answered request is not selected")

mock.events.clear()
req, msg, lb = make(exp_delta=-30)
out = run_approve(auth, msg, "no\n", args=f"{req['safe']} {fp(req)}")
check("looks expired" in out and "aborted by owner" in out, "expired by the local clock: a soft alert, not a refusal")

mock.events.clear()
req, msg, lb = make(publish=False)
out = run_approve(auth, msg, "", args=f"{req['safe']} {fp(req)}")
check("not a valid request" in out, "request missing from the topic is refused")

req, msg, lb = make(server="elsewhere")
out = run_approve(auth, msg, "", args=f"{req['safe']} {fp(req)}")
check("not a valid request" in out, "unknown server refused")
req, msg, lb = make(device="phone")
out = run_approve(auth, msg, "", args=f"{req['safe']} {fp(req)}")
check("no slot for this device" in out, "no slot for this device refused")
req, msg, lb = make()
out = run_approve(auth, msg, "", args=f"safe1 {fp(req)}")
check("you named 'safe1'" in out, "unexpected safe refused")
mock.events.clear(); n.publish("hello there")
out = run_approve(auth, "hello there", "", args="test-safe1 0000000000000000")
check("not a valid request" in out, "junk instead of JSON refused")
print("\nALL PASSED")
