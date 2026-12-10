"""Shared helpers for the tests. The tests never touch a real vault or a real authenticator:
they copy lib/ and bin/*.py of each source tree into a temporary root and work there.

Needs on PATH: age, age-keygen, and `script` (util-linux) for the terminal-driven approve tests.
Source trees default to ../local-safe and ../vault-auth; override with LOCAL_SAFE / VAULT_AUTH.
"""
import base64, os, re, shutil, subprocess, sys, tempfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
SERVER_SRC = Path(os.environ.get("LOCAL_SAFE", HERE.parent / "local-safe"))
AUTH_SRC = Path(os.environ.get("VAULT_AUTH", HERE.parent / "vault-auth"))
TOPIC, DEVICE, LABEL = "abcdefgh-1234", "test-authenticator1", "myserver"
PASSWORD = b"real-vault-password"
FAILED = False


def ok(name, detail=""):
    print("PASS", name, ("-> " + detail[:100]) if detail else "")


def fail(name, why=""):
    global FAILED
    FAILED = True
    print("FAIL", name, why)
    sys.exit(1)


def check(cond, name, why=""):
    ok(name) if cond else fail(name, why)


def refused(name, fn, *args, contains=None):
    """fn must raise Refused (any exception named Refused or a subclass), and say why."""
    try:
        fn(*args)
    except Exception as e:
        if not any(c.__name__ == "Refused" for c in type(e).__mro__):
            fail(name, f"raised {e!r} instead of Refused")
        if contains and contains not in str(e):
            fail(name, f"message lacks {contains!r}: {e}")
        return ok(name, str(e))
    fail(name, "no refusal")


def sandbox_root(src, name):
    """Copy lib/ and bin/*.py into a temp root. The https-only rule for the ntfy URL is relaxed
    in the COPY so the tests can talk to a mock on http://127.0.0.1."""
    root = Path(tempfile.mkdtemp(prefix=f"{name}-"))
    shutil.copytree(src / "lib", root / "lib", ignore=shutil.ignore_patterns("__pycache__"))
    (root / "bin").mkdir()
    for f in (src / "bin").glob("*.py"):
        shutil.copy(f, root / "bin" / f.name)
    p = root / "lib" / "protocol.py"
    text = p.read_text()
    relaxed = text.replace('r"https://', 'r"https?://')
    assert relaxed != text, "could not relax the ntfy rule in the sandbox copy"
    p.write_text(relaxed)
    return root


def make_device(auth_root, ntfy_url):
    """Device key + pairing file in an authenticator sandbox. Returns the public key."""
    keys = auth_root / "keys"
    keys.mkdir(exist_ok=True)
    (auth_root / "conf").mkdir(exist_ok=True)
    subprocess.run(["age-keygen", "-o", str(keys / "device.key")], capture_output=True, check=True)
    (keys / "device.name").write_text(DEVICE + "\n")
    (keys / "device.pub").write_text(subprocess.run(
        ["age-keygen", "-y", str(keys / "device.key")], capture_output=True,
        text=True, check=True).stdout)
    (auth_root / "conf" / f"{LABEL}.conf").write_text(f"NTFY={ntfy_url}\nTOPIC={TOPIC}\nHOST_LABEL={LABEL}\n")
    return subprocess.run(["age-keygen", "-y", str(keys / "device.key")],
                          capture_output=True, text=True, check=True).stdout.strip()


def make_slot(pub):
    """What safe-init writes: the safe password encrypted to the device's public key (binary age)."""
    return subprocess.run(["age", "-r", pub], input=PASSWORD, capture_output=True, check=True).stdout


def run_approve(auth_root, request_text, answers, args=""):
    """Run approve.py in a pseudo-terminal, the request on stdin, the answers typed on the tty."""
    req_file = auth_root / "request.json"
    req_file.write_text(request_text)
    out = subprocess.run(["script", "-qec", f"python3 {auth_root}/bin/approve.py {args} < {req_file}", "/dev/null"],
                         input=answers, capture_output=True, text=True, timeout=60).stdout
    return re.sub(r"\x1b\[[0-9;]*m", "", out).replace("\r", "")
