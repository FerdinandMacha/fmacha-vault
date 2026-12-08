Here's what I'd do on a generic, non-rooted Android 12 phone.

## One-time setup

1. **Screen lock first.** Set a PIN or password, not a swipe or pattern. On Android 12 the lock is what ties the phone's storage encryption to you, and it's the only thing between a thief and the key file.
2. **Install Termux** from F-Droid or its GitHub releases. Then:
   ```bash
   pkg update && pkg install python age termux-api
   ```
   Install the matching Termux:API Android app as well, so the script can read the QR payload from the clipboard.
3. **Move the key into Termux's private storage** (the steps from my earlier answer). Afterwards `age-keygen -y ~/vault-auth/keys/device.key` must match the `.pub` in `authkeys`. Then delete every other copy: Downloads, the Files Safe folder, the USB stick and the podman machine. You don't need a backup of this key. Redundancy is your laptop authenticator (F5), and a lost phone key is replaced by enrolling a new one.
4. **Confirm the server side:** `slot-phone.age` exists in `vault/meta-data/slots/<safe>/` for every safe you want the phone to open, and `keys/device.name` on the phone matches the slot name.
5. **Add an alias** so approval is one short command:
   ```bash
   echo "alias approve='python3 ~/vault-auth/bin/approve-termux.py'" >> ~/.bashrc
   ```
   Keep `approve-termux.py` beside `approve.py` in `bin/`, with the shared `lib/` directory at the authenticator root.
6. **ntfy app:** subscribe to your topic and exempt it from battery optimization (Settings > Apps > ntfy > Battery > Unrestricted, names vary by brand). Many unnamed-brand Android builds kill background apps aggressively, so this setting matters more here than on Samsung. If you installed ntfy from Google Play, I believe it uses Google's push service. If it's the F-Droid build, it keeps its own connection, which is where aggressive battery management hurts.
7. **Keep Termux out of backups.** Check Settings > Google > Backup, and don't let a cloud or device-transfer backup include app data. I believe Termux opts out of Android's app backup, but I haven't verified that.

## Daily UX

1. On the server, you start `unlock.py <safe>`. The terminal shows the safe and a fingerprint such as `ab12-cd34-ef56-7890`.
2. The phone buzzes from ntfy. That notification is only your cue. It is also your alarm: **if it buzzes and you didn't just start an unlock, don't approve.** That's F10, and your runbook says to rotate the topic.
3. Scan the QR code shown in the server terminal and copy its decoded text. Open Termux and run `approve`; it reads the safe and fingerprint from the clipboard. If scanning or clipboard access is unavailable, enter them manually when prompted.
4. The script finds the request on the paired topic and recomputes its fingerprint. It refuses unless that matches the QR/manual value, then shows the server, safe, fingerprint and time left.
5. Press `y`. The server mounts the safe, and your own reply will also trigger a harmless ntfy notification.

The QR carries only the safe and fingerprint; the authenticator still finds the request itself and verifies the fingerprint before release. A full cycle from buzz to `y` should take well under a minute, against a 300-second window.

## Android 12 quirks

- Android 12 can kill background processes ("phantom process killer"), but approval is a short foreground script, so it shouldn't matter. If a session dies mid-run, run `termux-wake-lock` first and tell me.
- Starting Termux cold takes a few seconds. Leaving it in recents makes it quicker.
- If the prompts fail with "no terminal to ask you on", change `open("/dev/tty")` to `sys.stdin` in `ask()`.

## Tests before trusting it

Use `test-safe1` and run each test once:
1. **Normal path:** unlock, approve, safe mounts.
2. **Phone asleep:** lock the screen for a minute, start the unlock, and see how late the notification arrives.
3. **Wrong fingerprint:** change one character, and the script must refuse.
4. **Deny:** answer `n`, and the server must time out without mounting.
5. **Two unlocks in a row:** the phone should flag the older request in red.

## Key protection

The key is a plain file, protected by Termux's sandbox, the screen lock and Android's storage encryption. That is a documented Q1 downgrade, and it fits your threat model, where the adversary is malware on the server and not on the phone. The realistic risk is a lost or stolen phone, and your revocation runbook covers it (rotate the password, re-wrap, change the topic). If you want more protection later, generate a fresh key inside Termux and wrap it with the Keystore approach (route B). That needs Termux:API and the determinism test first.
