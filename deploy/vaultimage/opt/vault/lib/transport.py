"""transport: the only place that knows about HTTP, URLs and timeouts.

A dumb pipe: it publishes text and returns what it finds. It decides nothing about
what a message means. Polling lives in one method (Ntfy.wait) so it can be tuned here.
"""
import json, sys, time, urllib.error, urllib.parse, urllib.request

from protocol import MAX_POLL_FAILURES, POLL_INTERVAL


class TransportError(Exception):
    """The transport failed (network, HTTP error, unexpected answer). Says what and where."""


def _log(message):
    print(message, file=sys.stderr)


class Ntfy:
    def __init__(self, base, topic, timeout=15):
        self.base = base                      # shown in errors; the topic is a weak secret, never shown
        self.url = f"{base}/{topic}"
        self.timeout = timeout

    def _open(self, request):
        try:
            with urllib.request.urlopen(request, timeout=self.timeout) as r:
                return r.read().decode()
        except urllib.error.HTTPError as e:
            raise TransportError(f"{self.base} answered HTTP {e.code} {e.reason}") from None
        except OSError as e:                  # URLError, timeouts, resets
            raise TransportError(f"cannot reach {self.base}: {e}") from None

    def publish(self, body, tags=None):
        """POST one message. Returns ntfy's event for it (its 'id' is the message id)."""
        headers = {"Tags": tags} if tags else {}
        answer = self._open(urllib.request.Request(self.url, data=body.encode(), headers=headers))
        try:
            return json.loads(answer)
        except ValueError:
            raise TransportError(f"{self.base} answered something that is not JSON: {answer[:80]!r}") from None

    def poll(self, since):
        """One look at the topic. `since` is a duration ('15m'), a unix time or a message id.
        Returns the message events after it, oldest first. Nothing is interpreted."""
        answer = self._open(f"{self.url}/json?poll=1&since={urllib.parse.quote(str(since), safe='')}")
        events = []
        for line in answer.splitlines():
            if not line.strip():
                continue
            try:
                event = json.loads(line)
            except ValueError:
                raise TransportError(f"{self.base} sent a line that is not JSON: {line[:80]!r}") from None
            if event.get("event") == "message":
                events.append(event)
        return events

    def wait(self, since, accept, until, interval=POLL_INTERVAL,
             max_failures=MAX_POLL_FAILURES, log=_log):
        """THE polling loop. Calls accept(event) for each new message, oldest first, and
        returns the first result that is not None. `since` moves forward with every message,
        so a message is offered once and no clock is involved.
        Raises TimeoutError at the deadline `until` (unix time on this machine's own clock),
        TransportError after `max_failures` failed polls in a row."""
        failures = 0
        while True:
            try:
                events = self.poll(since)
                failures = 0
            except TransportError as e:
                failures += 1
                log(f"poll failed ({failures}/{max_failures}): {e}")
                if failures >= max_failures:
                    raise
                events = []
            for event in events:
                since = event["id"]
                result = accept(event)
                if result is not None:
                    return result
            remaining = until - time.time()
            if remaining <= 0:
                raise TimeoutError("no acceptable message arrived before the deadline")
            time.sleep(min(interval, remaining))