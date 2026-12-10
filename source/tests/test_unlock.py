"""unlock.py + approve.py together over a mock ntfy, with a stub in place of gocryptfs
(no FUSE needed). Run: python3 tests/test_unlock.py

The fingerprint typed into approve is the one unlock printed, so the whole human loop is tested.
"""
import atexit, io, json, os, re, subprocess, sys, tempfile, threading, time
from pathlib import Path

import common
from common import *
from mock_ntfy import MockNtfy

srv, auth = sandbox_root(SERVER_SRC, "server"), sandbox_root(AUTH_SRC, "auth")
mock = MockNtfy()
pub = make_device(auth, mock.url)

# ---- the server's vault, as vault-init / safe-init would leave it
meta = srv / "vault" / "meta-data"
(meta / "devices").mkdir(parents=True)
(meta / "devices" / f"{DEVICE}.pub").write_text(pub + "\n")
(meta / "slots" / "test-safe1").mkdir(parents=True)
(meta / "slots" / "test-safe1" / f"slot-{DEVICE}.age").write_bytes(make_slot(pub))
(meta / "unlock.conf").write_text(f"NTFY={mock.url}\nTOPIC={TOPIC}\nHOST_LABEL={LABEL}\nIDLE=2h\n# junk\n")
(srv / "vault" / "safes" / "test-safe1").mkdir(parents=True)
(srv / "vault" / "safes" / "test-safe1" / "gocryptfs.conf").write_text("stub")
MNT = srv / "mnt" / "test-safe1"
MNT.mkdir(parents=True)
MARK = MNT / ".stub-mounted"

# ---- a stand-in for gocryptfs: checks the password on stdin, exit 12 like the real one when wrong
stubdir = Path(tempfile.mkdtemp(prefix="stub-"))
(stubdir / "gocryptfs").write_text(f'''#!/bin/sh
echo "$@" >> "{stubdir}/calls"
pw=$(cat)
if [ -n "$STUB_EXIT" ]; then exit "$STUB_EXIT"; fi
if [ "$pw" = "{PASSWORD.decode()}" ]; then touch "$6/.stub-mounted"; exit 0; fi
echo "Password incorrect." >&2
exit 12
''')
(stubdir / "gocryptfs").chmod(0o755)
os.environ["PATH"] = f"{stubdir}:{os.environ['PATH']}"
CALLS = stubdir / "calls"

sys.path.insert(0, str(srv / "bin"))
import unlock, mount                       # unlock puts srv/lib on the path itself
import protocol as P, crypto as C, transport as T
mount.is_mounted = unlock.is_mounted = lambda p: (Path(p) / ".stub-mounted").exists()   # no real FUSE here
unlock.POLL_INTERVAL, unlock.CONFIRM_WAIT = 0.5, 3

ERR = io.StringIO()                         # what unlock prints on its terminal
sys.stderr = ERR
atexit.register(lambda: common.FAILED and print(ERR.getvalue(), file=sys.__stderr__))
n = T.Ntfy(mock.url, TOPIC)


def reset():
    mock.events.clear(); mock.drop_next = False
    ERR.seek(0); ERR.truncate(0)
    MARK.unlink(missing_ok=True); CALLS.unlink(missing_ok=True)


def start(safe="test-safe1"):
    result = {}
    def target():
        try: unlock.main(["unlock.py", safe]); result["code"] = 0
        except SystemExit as e: result["code"] = e.code
        except Exception as e: result["code"] = f"EXCEPTION {e!r}"
    t = threading.Thread(target=target); t.start()
    return t, result


def request_on_topic(timeout=15):
    end = time.time() + timeout
    while time.time() < end:
        for ev in list(mock.events):
            try: m = json.loads(ev["message"])
            except ValueError: continue
            if isinstance(m, dict) and "box" in m: return m, ev["message"]
        time.sleep(0.1)
    fail("a request appeared on the topic")


def printed_fingerprint():
    return re.findall(r"fingerprint:\s+([0-9a-f-]{19})", ERR.getvalue())[-1]


def finished(t, res, name, code, contains=None, timeout=30):
    t.join(timeout)
    check(not t.is_alive(), f"{name}: unlock finished")
    check(res.get("code") == code, f"{name}: exit code {code}", f"got {res.get('code')}\n{ERR.getvalue()}")
    if contains: check(contains in ERR.getvalue(), f"{name}: says {contains!r}", ERR.getvalue())


# ---- 1. the real flow, with hostile traffic on the topic first
reset(); t, res = start()
req, msg = request_on_topic()
check(len(req["slots"]) == 1 and req["server"] == LABEL and req["safe"] == "test-safe1", "request carries the right fields")
check(req["exp"] - time.time() > 290, "request is valid for about TTL")
identity_raw = C.read_age_secret(auth / "keys" / "device.key")
n.publish("not-base64!", tags=req["id"])                                      # junk with our tag
n.publish(C.seal_lockbox(b"wrong-password", req["box"], identity_raw, req["id"]), tags=req["id"])
n.publish(C.seal_lockbox(PASSWORD, req["box"], identity_raw, req["id"]), tags="f" * 32)
time.sleep(2.5)
check(t.is_alive() and not MARK.exists(), "hostile replies did not mount anything; unlock keeps waiting")
n.publish(msg)  # Keep the request latest; approve.py intentionally examines each topic's latest message.
out = run_approve(auth, msg, "y\n", args=f"{req['safe']} {printed_fingerprint()}")
check("approved. reply sent" in out, "approve released after the fingerprint from unlock's terminal")
finished(t, res, "happy path", 0, "unlocked 'test-safe1'")
check(MARK.exists(), "the safe is mounted")
log = ERR.getvalue()
check("does not open with our lockbox" in log and "password is WRONG" in log, "junk and wrong password were reported, not accepted")
calls = CALLS.read_text().splitlines()
check(len(calls) == 2 and all("-idle 2h -passfile /dev/stdin" in c for c in calls), "gocryptfs was tried only for replies that opened (wrong, then right)", str(calls))

# ---- 2. nobody approves
reset(); unlock.TTL = 3; t, res = start()
finished(t, res, "no approval", 1, "no approval before the request ran out"); unlock.TTL = 300
check(not MARK.exists() and not CALLS.exists(), "no approval: nothing mounted, gocryptfs never called")

# ---- 3. our own request never appears on the topic (silent publish failure)
reset(); unlock.CONFIRM_WAIT = 2; mock.drop_next = True; t, res = start()
finished(t, res, "silent publish failure", 1, "did not appear on the topic"); unlock.CONFIRM_WAIT = 3
check(mock.events == [], "silent publish failure: nothing on the topic")

# ---- 4. refusals that must publish nothing
reset(); MARK.touch(); t, res = start()
finished(t, res, "already mounted", 1, "already mounted"); check(mock.events == [], "already mounted: nothing published")
reset(); t, res = start("nope"); finished(t, res, "unknown safe", 1, "unknown safe"); check(mock.events == [], "unknown safe: nothing published")
reset(); t, res = start("../etc"); finished(t, res, "bad safe name", 1, "breaks the rule"); check(mock.events == [], "bad safe name: nothing published")
extra = [meta / "slots" / "test-safe1" / f"slot-dev{i:02d}.age" for i in range(25)]
for f in extra: f.write_bytes(make_slot(pub))
reset(); t, res = start(); finished(t, res, "too many devices", 1, "too many devices")
check(mock.events == [], "oversized request: refused before anything was sent")
for f in extra: f.unlink()
conf_text = (meta / "unlock.conf").read_text()
(meta / "unlock.conf").write_text(conf_text.replace("IDLE=2h\n", ""))
reset(); t, res = start(); finished(t, res, "conf without IDLE", 1, "required field 'IDLE' is missing")
(meta / "unlock.conf").write_text(conf_text)

# ---- 5. other gocryptfs failures are loud, and are not mistaken for a wrong password
os.environ["STUB_EXIT"] = "5"
refused("gocryptfs failing for another reason", mount.mount, srv / "vault/safes/test-safe1", MNT, b"x", "2h", contains="exit code 5")
del os.environ["STUB_EXIT"]
refused("empty password", mount.mount, srv / "vault/safes/test-safe1", MNT, b"", "2h")
refused("hostile idle value", mount.mount, srv / "vault/safes/test-safe1", MNT, b"x", "2h; rm -rf /")

# ---- 6. lock.py
run = lambda *a: subprocess.run([sys.executable, str(srv / "bin" / "lock.py"), *a], capture_output=True, text=True)
r = run("test-safe1"); check(r.returncode == 0 and "already locked" in r.stdout, "lock.py: already locked is harmless")
r = run("../x"); check(r.returncode == 1 and "breaks the rule" in r.stderr, "lock.py: bad name refused")
r = run("nope"); check(r.returncode == 1 and "unknown safe" in r.stderr, "lock.py: unknown safe refused")
sys.stderr = sys.__stderr__
print("\nALL PASSED")
