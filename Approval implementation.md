Your rules fit the design and none of them conflicts with it. Without `flock`, a second `unlock` just puts a second pending request on the topic, which `approve.py` already flags in red. That is the behaviour you want.

## Modules

Small files with one job each, and the scripts are thin:

| File | Holds | Used by |
|---|---|---|
| `lib/protocol.py` | the rules block (names, request fields, pairing keys, `IDLE`), `Refused`, `check()`, `fingerprint()`, config loader | everything |
| `lib/transport.py` | an `Ntfy` class: `publish()`, `poll(since)`. The only place that knows URLs and timeouts | `unlock.py`, `approve.py` |
| `lib/crypto.py` | thin `age` wrappers: `new_lockbox()`, `encrypt()`, `decrypt()` | `unlock.py`, `approve.py` |
| `lib/mount.py` | gocryptfs mount, unmount, "is it really mounted" | `unlock.py`, `lock.py` |
| `bin/unlock.py`, `bin/approve.py` | only the step sequence | |

* **Bash scripts get the same rules through a command line.** `protocol.py` doubles as a CLI, for example `python3 lib/protocol.py check safe "$NAME" || exit 1`. So `vault-init.sh`, `safe-init.sh`, `device-register.sh` and `auth-init.sh` use the same patterns as the Python code, and your "one common place, init to lock" holds.
* **One source.** In the playground both roots sit in one repo, so `lib/` can exist once and be symlinked from `local-safe/` and `vault-auth/`. For a real authenticator it is a copy, and `sha256sum lib/*` on both sides is the check.

## Check and do pairs

Validations are named methods that **raise `Refused` with an explanation** rather than returning `True` or `False`, because a boolean loses the explanation. The `if` stays implicit. `main()` catches `Refused`, prints it in red and exits 1. Anything unexpected propagates as a traceback, so it breaks loudly. A `check_` method runs before an action, and a `verify_` method runs after it to confirm the result.

| Step | Check | Action |
|---|---|---|
| config | `check_conf` | `load_conf` |
| safe | `check_safe(name)`: name rule, directory exists, has slots, not already mounted | `locate_safe` |
| lockbox | none | `new_lockbox` |
| request | `check_request(req)`: rules and size ≤ `MAX_MESSAGE` | `build_request` |
| fingerprint | none | `show_fingerprint` |
| publish | `verify_published`: our request is visible, and the clock agrees | `publish_request` |
| reply | `check_reply(event)`: our tag, armored, decrypts | `wait_for_reply` (loops `poll`) |
| mount | `verify_mounted` | `mount_safe` |
| cleanup | none | `finally`: drop the lockbox and password |

## Polling and time zones

The time zone never enters. ntfy timestamps are Unix epoch seconds, `date +%s` and `time.time()` are zone-independent, and Firefox converts the display (7:03 PM in your screenshot is only the card). What matters is **clock skew** between machines, and this exposes a mistake in my earlier plan.

I suggested `since=<unix time>` taken from the local clock. If the server's clock is even slightly ahead of ntfy's, a reply published just now carries an earlier `time` than `since`, and the poll never returns it. The robust version is to use the **message id** of our own published request, which ntfy returns in the publish response. `since=<id>` then returns only what came after it, and no clock is involved. `approve.py` can stay as it is, since `since=15m` is evaluated on ntfy's own clock.

Skew still matters for `exp`, because the two machines each compare it with their own clock (Q7). The `verify_published` step can compare the `time` in ntfy's publish response with the local clock and refuse beyond `CLOCK_TOLERANCE = 60`. Both ntfy behaviours (publish response, `since=<id>`) are from my memory of its documentation and unverified, so check with `curl -s "$NTFY/$TOPIC/json?poll=1&since=<id>"`.

## Idle timeout of 2 hours

It's defensible, but there are two distinct questions.

* **It widens the exposure window.** G5 wants plaintext exposure short, explicit and owner-controlled, and 2 hours after the last access is long compared with your current `IDLE=5m`. A manual `lock` should stay the normal way to close a safe.
* **It may not protect the copy.** As I understand it, the gocryptfs timer counts time without filesystem activity, so a running copy keeps resetting it. A plain `fusermount3 -u` also fails with "busy" while files are open and doesn't cut them off. I haven't verified either for your version. Test it with a short timeout:

  ```bash
  gocryptfs -idle 20s -passfile ... vault/safes/test-safe1 mnt/test-safe1
  ( cd mnt/test-safe1 && exec 3< "$(ls | head -1)" && sleep 60 )   # file held open
  mountpoint mnt/test-safe1    # still mounted after 60s means open files count
  ```

  Then do nothing for 20 seconds and check that it unmounts. If both behave, 30 to 60 minutes is enough. If open files don't count, your 2 hours is the right pragmatic choice.

Either way, `IDLE` becomes a rule in `protocol.py` (`([0-9]+[hms])+`, which covers `2h`). `vault-init.sh` writes the default, and your existing vault needs `IDLE=2h` edited by hand.

