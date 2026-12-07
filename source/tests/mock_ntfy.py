"""A tiny stand-in for ntfy, running in a thread. POST stores a message; GET .../json?poll=1&since=...
returns the stored messages (since = 'all', a duration, or a message id)."""
import itertools, json, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


class MockNtfy:
    def __init__(self):
        self.events = []
        self.drop_next = False        # the next POST answers 200 but is never stored (silent publish failure)
        self.fail_polls = 0           # the next N GETs answer HTTP 503
        self._ids = itertools.count()
        mock = self

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def _send(self, text):
                data = text.encode()
                self.send_response(200)
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)

            def do_POST(self):
                body = self.rfile.read(int(self.headers["Content-Length"])).decode()
                tags = self.headers.get("Tags")
                event = {"id": f"id{next(mock._ids):06d}", "time": int(time.time()), "event": "message",
                         "topic": "t", "message": body, "tags": [tags] if tags else []}
                if mock.drop_next:
                    mock.drop_next = False
                else:
                    mock.events.append(event)
                self._send(json.dumps(event))

            def do_GET(self):
                if mock.fail_polls > 0:
                    mock.fail_polls -= 1
                    self.send_response(503)
                    self.end_headers()
                    return
                since = self.path.split("since=")[1]
                ids = [e["id"] for e in mock.events]
                chosen = mock.events[ids.index(since) + 1:] if since in ids else list(mock.events)
                lines = [json.dumps({"id": "open0", "event": "open"})] + [json.dumps(e) for e in chosen]
                self._send("".join(l + "\n" for l in lines))

        self.server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.server.daemon_threads = True
        threading.Thread(target=self.server.serve_forever, daemon=True).start()

    @property
    def url(self):
        return f"http://127.0.0.1:{self.server.server_port}"
