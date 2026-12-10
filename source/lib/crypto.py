"""crypto: age for slots and raw X25519/ChaCha20-Poly1305 for lockbox replies.

Passwords and keys travel through stdin, stdout and memory file descriptors, never
through command-line arguments or files.
"""
import base64, os, subprocess
from pathlib import Path

from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.asymmetric.x25519 import X25519PrivateKey, X25519PublicKey
from cryptography.hazmat.primitives.ciphers.aead import ChaCha20Poly1305
from cryptography.hazmat.primitives.kdf.hkdf import HKDF

from protocol import Refused, check_name


class DecryptError(Refused):
    """age could not open this ciphertext (wrong key, junk, damaged). Callers waiting for a
    reply treat it as junk and keep waiting."""


def _run(cmd, args, data=b"", pass_fds=()):
    return subprocess.run([cmd, *args], input=data, capture_output=True, pass_fds=pass_fds)


def _text(data):
    return data.encode() if isinstance(data, str) else data


def encrypt(data, recipient):
    """Armored (ASCII) ciphertext for one recipient public key."""
    check_name("pubkey", recipient, "recipient")
    p = _run("age", ["-a", "-r", recipient], _text(data))
    if p.returncode:
        raise Refused("age could not encrypt: " + p.stderr.decode(errors="replace").strip())
    return p.stdout.decode()


def encrypt_binary(data, recipient):
    """Binary age ciphertext for one recipient public key."""
    check_name("pubkey", recipient, "recipient")
    p = _run("age", ["-r", recipient], _text(data))
    if p.returncode:
        raise Refused("age could not encrypt: " + p.stderr.decode(errors="replace").strip())
    return p.stdout


def decrypt_identity_file(path):
    """Decrypt an encrypted age identity file, returning the secret key text."""
    p = _run("age", ["-d", str(path)])
    if p.returncode:
        raise DecryptError(p.stderr.decode(errors="replace").strip())
    return p.stdout


def decrypt(data, identity_file=None, identity_secret=None):
    """Plaintext bytes. Give exactly one identity: a key file, or a secret key held in memory."""
    if (identity_file is None) == (identity_secret is None):
        raise Refused("decrypt needs exactly one of identity_file / identity_secret")
    if identity_file is not None:
        p = _run("age", ["-d", "-i", str(identity_file)], _text(data))
    else:
        fd = os.memfd_create("identity")      # memory only, never a file on disk
        try:
            os.write(fd, _text(identity_secret))
            p = _run("age", ["-d", "-i", f"/dev/fd/{fd}"], _text(data), pass_fds=(fd,))
        finally:
            os.close(fd)
    if p.returncode:
        raise DecryptError(p.stderr.decode(errors="replace").strip())
    return p.stdout


_BECH32_CHARSET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"


def _bech32_polymod(values):
    generators = (0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3)
    chk = 1
    for value in values:
        top = chk >> 25
        chk = ((chk & 0x1ffffff) << 5) ^ value
        for i, generator in enumerate(generators):
            if (top >> i) & 1:
                chk ^= generator
    return chk


def _bech32_hrp_expand(hrp):
    return [ord(c) >> 5 for c in hrp] + [0] + [ord(c) & 31 for c in hrp]


def _bech32_convert(data, from_bits, to_bits, pad=False):
    acc, bits = 0, 0
    result = []
    max_value = (1 << to_bits) - 1
    for value in data:
        acc = (acc << from_bits) | value
        bits += from_bits
        while bits >= to_bits:
            bits -= to_bits
            result.append((acc >> bits) & max_value)
    if pad and bits:
        result.append((acc << (to_bits - bits)) & max_value)
    return result


def decode_age_key(key, expected_hrp):
    """Decode an age Bech32 public or secret key to its raw 32 X25519 bytes."""
    text = key.strip()
    lowered = text.lower()
    if lowered.rfind("1") < 1:
        raise Refused("invalid age X25519 key")
    hrp = lowered[:lowered.rfind("1")]
    if hrp != expected_hrp:
        raise Refused(f"invalid age X25519 key HRP {hrp!r}")
    data_part = lowered[lowered.rfind("1") + 1:]
    if len(data_part) < 6:
        raise Refused("invalid age X25519 key")
    values = [_BECH32_CHARSET.find(c) for c in data_part]
    if any(value < 0 for value in values):
        raise Refused("invalid age X25519 key")
    if _bech32_polymod(_bech32_hrp_expand(hrp) + values) != 1:
        raise Refused("invalid age X25519 key checksum")
    raw = bytes(_bech32_convert(values[:-6], 5, 8))
    if len(raw) != 32:
        raise Refused("age X25519 key does not contain 32 bytes")
    return raw


def read_age_secret(path):
    secrets = [line for line in Path(path).read_text().splitlines()
               if line.startswith("AGE-SECRET-KEY-")]
    if len(secrets) != 1:
        raise Refused("device identity does not contain exactly one age secret key")
    return decode_age_key(secrets[0], "age-secret-key-")


def age_public_raw(public_key):
    return decode_age_key(public_key, "age")


def _lockbox_hkdf(shared_secret, request_id):
    info = b"fmacha-vault-lockbox-v1:" + request_id.encode("ascii")
    return HKDF(algorithm=hashes.SHA256(), length=32, salt=None, info=info).derive(shared_secret)


def seal_lockbox(data, ephemeral_public_b64, identity_secret, request_id):
    """Encrypt for the server's raw ephemeral lockbox public key."""
    try:
        ephemeral_raw = base64.b64decode(ephemeral_public_b64, validate=True)
    except (ValueError, base64.binascii.Error):
        raise Refused("request lockbox public key is not valid base64")
    if len(ephemeral_raw) != 32:
        raise Refused("request lockbox public key is not 32 bytes")
    try:
        shared = X25519PrivateKey.from_private_bytes(identity_secret).exchange(
            X25519PublicKey.from_public_bytes(ephemeral_raw)
        )
    except ValueError as e:
        raise Refused(f"cannot perform raw X25519 lockbox exchange: {e}")
    nonce = os.urandom(12)
    key = _lockbox_hkdf(shared, request_id)
    ciphertext = ChaCha20Poly1305(key).encrypt(nonce, _text(data), None)
    return base64.b64encode(nonce + ciphertext).decode()


class Lockbox:
    """The one-time raw X25519 key pair of one request."""

    def __init__(self):
        self._private = X25519PrivateKey.generate()
        raw = self._private.public_key().public_bytes_raw()
        self.public = base64.b64encode(raw).decode()

    def open(self, encoded, request_id, device_public_keys):
        if self._private is None:
            raise Refused("this lockbox was already destroyed")
        try:
            packet = base64.b64decode(encoded, validate=True)
        except (ValueError, base64.binascii.Error):
            raise DecryptError("reply is not valid base64")
        if len(packet) < 28:
            raise DecryptError("raw lockbox reply is too short")
        nonce, ciphertext = packet[:12], packet[12:]
        for public_raw in device_public_keys:
            try:
                shared = self._private.exchange(X25519PublicKey.from_public_bytes(public_raw))
                key = _lockbox_hkdf(shared, request_id)
                return ChaCha20Poly1305(key).decrypt(nonce, ciphertext, None)
            except Exception:
                continue
        raise DecryptError("no device key could open the raw lockbox reply")

    def destroy(self):
        self._private = None

    def __repr__(self):
        return f"Lockbox({self.public})"