import base64
import hashlib
import json
import os
import subprocess
import time
import urllib.request
from pathlib import Path

FILE_SYSTEM_LAYOUT = {
    "config_directory": Path("conf"),
    "device_name": Path("keys/device.name"),
    "device_public_key": Path("keys/device.pub"),
    "box_key": Path("/tmp/testbox.key"),
}
TEST_PASSWORD = b"test-password"
SAFE = "testsafe"
REPLY_TIMEOUT = 300
POLL_INTERVAL = 3


def set_project_working_directory():
    os.chdir(Path(__file__).resolve().parent)


def load_config():
    config = {}
    config_path = sorted(FILE_SYSTEM_LAYOUT["config_directory"].glob("*.conf"))[0]
    with config_path.open() as config_file:
        for line in config_file:
            if "=" in line and not line.startswith("#"):
                key, value = line.strip().split("=", 1)
                config[key] = value
    return config


def create_box_key():
    subprocess.run(
        ["age-keygen", "-o", str(FILE_SYSTEM_LAYOUT["box_key"])],
        capture_output=True,
        check=True,
    )


def read_box_public_key():
    return subprocess.run(
        ["age-keygen", "-y", str(FILE_SYSTEM_LAYOUT["box_key"])],
        capture_output=True,
        text=True,
        check=True,
    ).stdout.strip()


def encrypt_test_password(device_public_key):
    return subprocess.run(
        ["age", "-r", device_public_key],
        input=TEST_PASSWORD,
        capture_output=True,
        check=True,
    ).stdout


def build_request(config, device, box, encrypted_password):
    server = config["HOST_LABEL"]
    request_id = os.urandom(16).hex()
    expires_at = int(time.time()) + REPLY_TIMEOUT
    request = {
        "v": 1,
        "server": server,
        "safe": SAFE,
        "id": request_id,
        "exp": expires_at,
        "box": box,
        "slots": {device: base64.b64encode(encrypted_password).decode()},
    }
    fingerprint = hashlib.sha256(
        "".join(
            f"{value}\n"
            for value in (server, SAFE, request_id, expires_at, box)
        ).encode()
    ).hexdigest()[:16]
    return request, request_id, expires_at, fingerprint


def send_request(config, request):
    url = f'{config["NTFY"]}/{config["TOPIC"]}'
    data = json.dumps(request, separators=(",", ":")).encode()
    with urllib.request.urlopen(
        urllib.request.Request(url, data=data), timeout=15
    ):
        pass
    return url


def wait_for_reply(url, request_id, expires_at):
    while time.time() < expires_at:
        time.sleep(POLL_INTERVAL)
        with urllib.request.urlopen(
            f"{url}/json?poll=1&since=5m&tags={request_id}", timeout=15
        ) as response:
            for line in response.read().decode().splitlines():
                event = json.loads(line)
                message = event.get("message", "")
                if (
                    request_id in event.get("tags", [])
                    and message.startswith("-----BEGIN AGE")
                ):
                    return message
    return None


def decrypt_reply(message):
    result = subprocess.run(
        ["age", "-d", "-i", str(FILE_SYSTEM_LAYOUT["box_key"])],
        input=message.encode(),
        capture_output=True,
    )
    print("reply decrypted:", result.stdout.decode())


def main():
    set_project_working_directory()
    config = load_config()
    device = FILE_SYSTEM_LAYOUT["device_name"].read_text().strip()
    device_public_key = FILE_SYSTEM_LAYOUT["device_public_key"].read_text().strip()
    create_box_key()
    box = read_box_public_key()
    encrypted_password = encrypt_test_password(device_public_key)
    request, request_id, expires_at, fingerprint = build_request(
        config, device, box, encrypted_password
    )
    url = send_request(config, request)
    print(
        "fingerprint on the 'server':",
        fingerprint,
        "\nwaiting up to 5 min for the reply...",
    )
    reply = wait_for_reply(url, request_id, expires_at)
    if reply is not None:
        decrypt_reply(reply)


if __name__ == "__main__":
    main()
