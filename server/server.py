"""
ReelBrake Companion Web App & Extension Sync Server.
Runs on http://127.0.0.1:4580 (or REELBRAKE_PORT env var).
"""

from __future__ import annotations

import json
import mimetypes
import os
import sys
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlparse

ROOT_DIR = Path(__file__).resolve().parent.parent
WEB_DIR = ROOT_DIR / "web"
DATA_FILE = ROOT_DIR / "data" / "state.json"

sys.path.insert(0, str(Path(__file__).resolve().parent))
from store import ReelBrakeStore  # noqa: E402


def create_handler(store: ReelBrakeStore, web_dir: Path):
    class ReelBrakeHandler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def log_message(self, format: str, *args) -> None:
            # Keep console logs concise
            if os.environ.get("REELBRAKE_QUIET") == "1":
                return
            sys.stdout.write(f"[ReelBrake] {self.address_string()} - {format % args}\n")
            sys.stdout.flush()

        def _send_cors(self) -> None:
            self.send_header("Access-Control-Allow-Origin", "*")
            self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
            self.send_header("Access-Control-Allow-Headers", "Content-Type")

        def _send_json(self, payload: dict, status: int = HTTPStatus.OK) -> None:
            body = json.dumps(payload).encode("utf-8")
            self.send_response(status)
            self._send_cors()
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(body)

        def _read_json_body(self) -> dict:
            length = int(self.headers.get("Content-Length", "0") or "0")
            if length <= 0:
                return {}
            raw = self.rfile.read(min(length, 1_048_576))
            try:
                data = json.loads(raw.decode("utf-8"))
                return data if isinstance(data, dict) else {}
            except (UnicodeDecodeError, json.JSONDecodeError):
                return {}

        def do_OPTIONS(self) -> None:
            self.send_response(HTTPStatus.NO_CONTENT)
            self._send_cors()
            self.send_header("Content-Length", "0")
            self.end_headers()

        def do_GET(self) -> None:
            parsed = urlparse(self.path)
            path = parsed.path

            if path == "/api/health":
                self._send_json({"ok": True, "service": "reelbrake"})
                return

            if path == "/api/state":
                self._send_json(store.get_snapshot())
                return

            # Static file serving for Companion Web App
            rel = "index.html" if path in ("/", "/index.html") else path.lstrip("/")
            # Prevent path traversal
            target = (web_dir / rel).resolve()
            if not str(target).startswith(str(web_dir.resolve())) or not target.is_file():
                # SPA fallback for top-level routes like /focus or /simulator
                if "." not in Path(rel).name:
                    target = web_dir / "index.html"
                else:
                    self._send_json({"error": "Not found"}, HTTPStatus.NOT_FOUND)
                    return

            mime, _ = mimetypes.guess_type(str(target))
            if target.suffix == ".js":
                mime = "application/javascript; charset=utf-8"
            elif target.suffix == ".css":
                mime = "text/css; charset=utf-8"
            elif target.suffix == ".html":
                mime = "text/html; charset=utf-8"
            elif target.suffix == ".svg":
                mime = "image/svg+xml"
            else:
                mime = mime or "application/octet-stream"

            data = target.read_bytes()
            self.send_response(HTTPStatus.OK)
            self._send_cors()
            self.send_header("Content-Type", mime)
            self.send_header("Content-Length", str(len(data)))
            self.send_header("Cache-Control", "no-cache")
            self.end_headers()
            self.wfile.write(data)

        def do_POST(self) -> None:
            parsed = urlparse(self.path)
            path = parsed.path
            body = self._read_json_body()

            if path == "/api/settings":
                source = str(body.pop("_source", "web"))
                snapshot = store.update_settings(body, source=source)
                self._send_json(snapshot)
                return

            if path == "/api/usage":
                snapshot = store.record_usage(
                    reels_delta=int(body.get("reelsDelta", 0)),
                    seconds_delta=int(body.get("secondsDelta", 0)),
                    reel_id=body.get("reelId"),
                    source=str(body.get("source", "web")),
                )
                self._send_json(snapshot)
                return

            if path == "/api/action":
                action = str(body.get("action", ""))
                detail = str(body.get("detail", ""))
                source = str(body.get("source", "web"))
                snapshot = store.record_action(action, detail=detail, source=source)
                self._send_json(snapshot)
                return

            if path == "/api/sync":
                snapshot = store.sync_from_extension(body)
                self._send_json(snapshot)
                return

            self._send_json({"error": "Unknown API endpoint"}, HTTPStatus.NOT_FOUND)

    return ReelBrakeHandler


def run_server(host: str = "127.0.0.1", port: int = 4580) -> None:
    store = ReelBrakeStore(DATA_FILE)
    handler = create_handler(store, WEB_DIR)
    server = ThreadingHTTPServer((host, port), handler)
    print(f"ReelBrake Companion Web App running at http://{host}:{port}")
    print(f"Extension folder: {ROOT_DIR / 'extension'}")
    print("Press Ctrl+C to stop.")
    sys.stdout.flush()
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nShutting down ReelBrake server...")
    finally:
        server.server_close()


if __name__ == "__main__":
    port_env = int(os.environ.get("REELBRAKE_PORT", "4580"))
    host_env = os.environ.get("REELBRAKE_HOST", "127.0.0.1")
    run_server(host=host_env, port=port_env)
