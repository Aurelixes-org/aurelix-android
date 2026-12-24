#!/usr/bin/env python3
"""Lightweight LAN HTTP receiver for copying Aurelix Android diagnostic logs from a phone."""

from __future__ import annotations

import argparse
import os
import socket
import subprocess
import sys
import urllib.parse
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

HTML_PAGE = """<!doctype html>
<html>
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width,initial-scale=1">
  <title>Aurelix Diagnostic Log Receiver</title>
  <style>
    body { font-family: -apple-system, sans-serif; padding: 16px; background: #111; color: #eee; }
    textarea { width: 100%; height: 65vh; font-size: 13px; background: #1c1c1e; color: #eee;
               border: 1px solid #3a3a3c; border-radius: 10px; padding: 10px; box-sizing: border-box; }
    button { margin-top: 12px; width: 100%; padding: 14px; font-size: 16px; font-weight: 600;
             background: #2563eb; color: #fff; border: 0; border-radius: 10px; }
  </style>
</head>
<body>
  <h3>粘贴 Aurelix 诊断日志</h3>
  <form method="POST" action="/">
    <textarea name="log" placeholder="长按此处粘贴"></textarea>
    <button type="submit">提交日志</button>
  </form>
</body>
</html>
"""

DONE_PAGE = """<!doctype html>
<html>
<head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"></head>
<body style="font-family:-apple-system,sans-serif;padding:24px;background:#111;color:#eee">
  <h2>已收到日志，可以关闭此页面。</h2>
</body>
</html>
"""


def detect_lan_ip() -> str:
    for iface in ("en0", "en1"):
        try:
            ip = subprocess.check_output(["ipconfig", "getifaddr", iface], stderr=subprocess.DEVNULL).decode().strip()
            if ip:
                return ip
        except Exception:
            pass
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
            s.connect(("192.0.2.1", 80))
            return s.getsockname()[0]
    except Exception:
        return "127.0.0.1"


def main() -> int:
    parser = argparse.ArgumentParser(description="Receive Aurelix Android diagnostic logs over LAN.")
    parser.add_argument("--port", type=int, default=8765, help="Listening TCP port (default: 8765)")
    parser.add_argument("--out", type=str, default="/tmp/aurelix-phone-diag.log", help="Output file path")
    parser.add_argument("--keep-open", action="store_true", help="Keep server running after receiving a log")
    args = parser.parse_args()

    out_path = Path(args.out)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    lan_ip = detect_lan_ip()
    print(f"LAN_URL=http://{lan_ip}:{args.port}", flush=True)
    print(f"OUT_FILE={out_path}", flush=True)

    class Handler(BaseHTTPRequestHandler):
        def do_GET(self) -> None:
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.end_headers()
            self.wfile.write(HTML_PAGE.encode("utf-8"))

        def do_POST(self) -> None:
            length = int(self.headers.get("Content-Length", "0"))
            raw = self.rfile.read(length).decode("utf-8", errors="replace")
            form = urllib.parse.parse_qs(raw)
            text = form.get("log", [raw])[0]
            out_path.write_text(text, encoding="utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.end_headers()
            self.wfile.write(DONE_PAGE.encode("utf-8"))
            print(f"RECEIVED_BYTES={len(text)} -> {out_path}", flush=True)
            if not args.keep_open:
                os._exit(0)

        def log_message(self, format: str, *log_args: object) -> None:
            return

    server = HTTPServer(("0.0.0.0", args.port), Handler)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    return 0


if __name__ == "__main__":
    sys.exit(main())
