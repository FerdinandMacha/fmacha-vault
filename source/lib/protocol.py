"""protocol: the single place for the rules shared by every script, from init to lock.

Python scripts:   from protocol import ...
Bash scripts:     python3 lib/protocol.py check <rule> <value>   exit 0, or explain and exit 1
                  python3 lib/protocol.py const <NAME>           print a shared constant

A rule is a LIMIT, not a parser: a value is accepted exactly as sent, or refused
with an explanation naming the field, the value, the rule and why it exists.
Time is only a hint: nothing here compares one machine's clock with another's.
"""
import hashlib, json, re, sys
from pathlib import Path

PROTOCOL_VERSION = 2      # request field "v". Anything else is refused with a clear message.

# =============================================================================
# NAME RULES: one definition per kind of value, used by every script.
#   rule name -> (regex the WHOLE value must match, what it is and why it is limited)
# =============================================================================
RULES = {
    "safe":   (r"[a-z0-9][a-z0-9-]{0,30}",            "safe name: directory name and request field"),
    "device": (r"[a-z0-9][a-z0-9-]{0,30}",            "device name: file name and key in 'slots'"),
    "label":  (r"[A-Za-z0-9-]{1,24}",                 "vault label (HOST_LABEL): shown to the owner"),
    "pubkey": (r"age1[a-z0-9]{58}",                   "age X25519 public key; goes to 'age -r', must not look like an option"),
    "boxkey": (r"[A-Za-z0-9+/]{43}=",               "raw 32-byte X25519 public key; base64-encoded"),
    "id":     (r"[a-f0-9]{32}",                       "request id: reply tag and file name"),
    "ntfy":   (r"https://[A-Za-z0-9.-]+(:[0-9]{1,5})?", "ntfy base URL: https, host[:port], no path"),
    "topic":  (r"[A-Za-z0-9-]{8,100}",                "ntfy topic: goes into a URL"),
    "idle":   (r"([0-9]+[hms])+",                     "gocryptfs -idle value, e.g. 2h or 30m"),
}

# =============================================================================
# FIELD TABLES: name -> (JSON/str type, rule name or None, why)
# Fields not listed are ignored, so the sender may add new ones freely.
# =============================================================================
REQUEST_FIELDS = {
    "server": (str,  "label",  "shown to you; must equal a paired HOST_LABEL"),
    "safe":   (str,  "safe",   "shown to you"),
    "id":     (str,  "id",     "this request; the reply is tagged with it"),
    "exp":    (int,  None,     "unix time the server stops waiting: a hint for the owner, never compared between machines"),
    "box":    (str,  "boxkey", "the one-time raw X25519 lockbox public key the password is re-encrypted to"),
    "slots":  (dict, None,     "device name -> base64 slot; a device reads only its own entry"),
}
CONF_FIELDS = {           # pairing file on the authenticator, and the part of unlock.conf both share
    "NTFY":       (str, "ntfy",  "where the transport is"),
    "TOPIC":      (str, "topic", "which topic carries requests and replies"),
    "HOST_LABEL": (str, "label", "identifies the vault"),
}
SERVER_CONF_FIELDS = {**CONF_FIELDS,
    "IDLE":       (str, "idle",  "gocryptfs unmounts after this long without access"),
}

# =============================================================================
# CONSTANTS
# =============================================================================
FINGERPRINT_FIELDS = ("server", "safe", "id", "exp", "box")   # order matters: both sides use it
FINGERPRINT_LEN = 16      # hex characters
DEVICE_FP_LEN = 12        # hex characters of a device public key's fingerprint (auth-init, device-register)
TTL = 300                 # seconds the server waits for a reply; a request's "exp" is now + TTL
MAX_MESSAGE = 4096        # ntfy message limit in bytes; checked before sending (Q6)
POLL_WINDOW = "15m"       # how far back the authenticator looks for other requests (ntfy's clock)
POLL_INTERVAL = 5         # seconds between polls while waiting
CONFIRM_WAIT = 5          # seconds the server waits before checking its own request is visible
MAX_POLL_FAILURES = 5     # consecutive failed polls before a clean abort
DEFAULT_IDLE = "2h"       # written by vault-init for new vaults
CLI_CONSTANTS = ("DEFAULT_IDLE", "TTL", "PROTOCOL_VERSION")   # what bash may ask for


class Refused(Exception):
    """A rule was broken. The message says what, where and why. Fail closed, loudly."""


# ---- validation: every method either returns quietly or raises Refused with an explanation

def check_name(rule, value, what=None):
    """The whole value must obey the named rule."""
    if rule not in RULES:
        raise Refused(f"unknown rule {rule!r}; known rules: {sorted(RULES)}")
    pattern, why = RULES[rule]
    if not isinstance(value, str) or not re.fullmatch(pattern, value):
        raise Refused(f"{what or rule}: {value!r:.60} breaks the rule {pattern}  ({why})")
    return value


def check_fields(obj, fields, what):
    """Every listed field must be present, of the right type, and obey its rule."""
    for name, (typ, rule, why) in fields.items():
        if name not in obj:
            raise Refused(f"{what}: required field {name!r} is missing ({why})")
        if type(obj[name]) is not typ:
            raise Refused(f"{what}: field {name!r} should be {typ.__name__}, got {type(obj[name]).__name__}")
        if rule:
            check_name(rule, obj[name], f"{what}: field {name!r}")


def check_request(req):
    """The version first, so a changed protocol says so; then fields, then slots."""
    if not isinstance(req, dict):
        raise Refused("the JSON is not an object")
    if req.get("v") != PROTOCOL_VERSION:
        raise Refused(f"request speaks protocol v{req.get('v')!r:.40}, this code speaks "
                      f"v{PROTOCOL_VERSION}: update the authenticator or the server")
    check_fields(req, REQUEST_FIELDS, "request")
    for device, slot in req["slots"].items():
        check_name("device", device, "request: key in 'slots'")
        if not isinstance(slot, str):
            raise Refused(f"request: the slot of {device!r} should be a string")


def check_size(message, req):
    """The transport carries about MAX_MESSAGE bytes; refuse before sending (Q6)."""
    size = len(message.encode())
    if size > MAX_MESSAGE:
        raise Refused(f"request is {size} bytes, the transport limit is {MAX_MESSAGE}; "
                      f"it carries {len(req['slots'])} slot(s), so there are too many devices")


# ---- reading a request

def parse_request(text):
    """Take the JSON object out of pasted text, then check it."""
    # deliberate slice: from the first '{' to the last '}', so a copied notification
    # title or stray whitespace around the JSON does not matter
    a, b = text.find("{"), text.rfind("}")
    if a < 0 or b < a:
        raise Refused("no JSON object found in the input")
    try:
        req = json.loads(text[a:b + 1])
    except ValueError as e:
        raise Refused(f"input is not valid JSON: {e}")
    check_request(req)
    return req


# ---- fingerprint

def fingerprint(req):
    """Derived from the request itself; the authenticator never takes it from the message."""
    text = "".join(f"{req[f]}\n" for f in FINGERPRINT_FIELDS)
    return hashlib.sha256(text.encode()).hexdigest()[:FINGERPRINT_LEN]


def show_fingerprint(fp):
    return "-".join(fp[i:i + 4] for i in range(0, len(fp), 4))


def device_fingerprint(pubkey):
    """Fingerprint of a device public key: what auth-init prints on the authenticator and
    what the server recomputes when the device is registered (same value as the old
    `printf %s $PUB | sha256sum | cut -c1-12`)."""
    check_name("pubkey", pubkey, "public key")
    return hashlib.sha256(pubkey.encode()).hexdigest()[:DEVICE_FP_LEN]


def normalize_fingerprint(text):
    """What the owner typed: any case, with or without spaces and hyphens."""
    return re.sub(r"[ -]", "", text.lower())


# ---- configuration files (unlock.conf on the server, conf/<label>.conf on an authenticator)

def read_conf(path, keys):
    """Take only the listed keys; every other line (comments, other settings, junk) is ignored."""
    found = {}
    for line in Path(path).read_text().splitlines():
        key, sep, value = line.partition("=")
        if sep and key.strip() in keys:
            found[key.strip()] = value.strip()
    return found


def load_conf(path, fields=CONF_FIELDS):
    conf = read_conf(path, fields)
    check_fields(conf, fields, f"config {Path(path).name}")
    return conf


def find_pairing(conf_dir, label):
    """The pairing file whose HOST_LABEL is `label`; on failure, list what is paired."""
    paired = []
    for path in sorted(Path(conf_dir).glob("*.conf")):
        found = read_conf(path, ("HOST_LABEL",)).get("HOST_LABEL")
        paired.append(found)
        if found == label:
            return load_conf(path)
    raise Refused(f"unknown server {label!r}; this authenticator is paired with: {paired}")


# ---- command line, for bash scripts

def _cli(argv):
    try:
        if len(argv) == 3 and argv[0] == "check":
            check_name(argv[1], argv[2])
        elif len(argv) == 2 and argv[0] == "const" and argv[1] in CLI_CONSTANTS:
            print(globals()[argv[1]])
        else:
            raise Refused(f"usage: protocol.py check <rule> <value> | const <{'|'.join(CLI_CONSTANTS)}>")
    except Refused as e:
        print(f"REFUSED: {e}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(_cli(sys.argv[1:]))