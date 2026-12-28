"""mount: the only module that runs gocryptfs and fusermount3.

The password reaches gocryptfs through its stdin pipe, never through an argument or a file.
(A memory file would stay open inside the long-running gocryptfs process; a drained pipe
holds nothing.) gocryptfs prints its own messages straight to the terminal.
"""
import os
import subprocess
from pathlib import Path

from protocol import Refused, check_name

WRONG_PASSWORD = 12       # gocryptfs exit code for "Password incorrect" (verify on your version)


class WrongPassword(Refused):
    """gocryptfs refused the password. A caller waiting for the genuine reply keeps waiting."""


def is_mounted(path):
    return os.path.ismount(path)


def check_mount_point(path):
    """An empty directory that is not mounted: one request unlocks exactly one safe."""
    path = Path(path)
    if not path.is_dir():
        raise Refused(f"mount point {path} does not exist")
    if is_mounted(path):
        raise Refused(f"{path} is already mounted")
    if any(path.iterdir()):
        raise Refused(f"mount point {path} is not empty and is not mounted: gocryptfs would refuse it")


def mount(cipher_dir, mount_dir, password, idle):
    """Mount one safe. `password` is bytes. Raises WrongPassword, or Refused for any other failure."""
    check_name("idle", idle, "idle time")
    if not password:
        raise Refused("refusing to mount with an empty password")
    p = subprocess.run(["gocryptfs", "-idle", idle, "-passfile", "/dev/stdin",
                        str(cipher_dir), str(mount_dir)], input=password)
    if p.returncode == WRONG_PASSWORD:
        raise WrongPassword("gocryptfs says the password is incorrect")
    if p.returncode:
        raise Refused(f"gocryptfs failed with exit code {p.returncode} (its message is above)")


def unmount(mount_dir):
    p = subprocess.run(["fusermount3", "-u", str(mount_dir)], capture_output=True)
    if p.returncode:
        raise Refused(f"cannot unmount {mount_dir}: {p.stderr.decode(errors='replace').strip()} "
                      "(files still open?)")