"""crypto: thin wrappers around the `age` and `age-keygen` programs. No crypto of our own.

Passwords and keys travel through stdin, stdout and memory file descriptors, never
through command-line arguments or files.
"""
import os, subprocess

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


class Lockbox:
    """The one-time key pair of one request. The public half is published, the secret half
    lives only here. Python cannot wipe memory, so destroy() drops the reference and the
    process is expected to exit soon after."""

    def __init__(self):
        out = _run("age-keygen", []).stdout.decode()     # comments plus one secret key line
        secrets = [l for l in out.splitlines() if l.startswith("AGE-SECRET-KEY-")]
        if len(secrets) != 1:
            raise Refused("age-keygen did not produce exactly one secret key")
        self._secret = secrets[0]
        self.public = _run("age-keygen", ["-y"], self._secret.encode()).stdout.decode().strip()
        check_name("pubkey", self.public, "generated lockbox key")

    def open(self, armored):
        if self._secret is None:
            raise Refused("this lockbox was already destroyed")
        return decrypt(armored, identity_secret=self._secret)

    def destroy(self):
        self._secret = None

    def __repr__(self):                                  # never print the secret by accident
        return f"Lockbox({self.public})"