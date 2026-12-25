#!/usr/bin/env python3
"""Tiny client for the okww engine IPC (docs/ipc.md), used from the Mac during development.

  tools/engine_client.py getState
  tools/engine_client.py debug.tap '{"x":1588,"y":1333}'
  tools/engine_client.py debug.frame --save /tmp/f.png
  tools/engine_client.py --events 10          # print events for 10 s
Env: OKWW_PORT (default 47392), OKWW_TOKEN (default devtoken)
"""

import base64
import json
import os
import socket
import sys
import time


def connect():
    port = int(os.environ.get("OKWW_PORT", "47392"))
    token = os.environ.get("OKWW_TOKEN", "devtoken")
    s = socket.create_connection(("127.0.0.1", port), timeout=60)
    f = s.makefile("rwb")
    f.write((json.dumps({"auth": token}) + "\n").encode())
    f.flush()
    hello = json.loads(f.readline())
    return s, f, hello


def call(f, cmd, args=None, rid=1):
    f.write((json.dumps({"id": rid, "cmd": cmd, "args": args or {}}) + "\n").encode())
    f.flush()
    while True:
        line = f.readline()
        if not line:
            raise SystemExit("connection closed")
        msg = json.loads(line)
        if msg.get("id") == rid:
            return msg


def main():
    argv = sys.argv[1:]
    save = None
    if "--save" in argv:
        i = argv.index("--save")
        save = argv[i + 1]
        del argv[i : i + 2]
    s, f, hello = connect()
    if argv and argv[0] == "--events":
        dur = float(argv[1]) if len(argv) > 1 else 10
        s.settimeout(1)
        end = time.time() + dur
        while time.time() < end:
            try:
                line = f.readline()
            except (socket.timeout, OSError):
                continue
            if line:
                print(line.decode().rstrip()[:400])
        return
    cmd = argv[0] if argv else "ping"
    args = json.loads(argv[1]) if len(argv) > 1 else {}
    t0 = time.time()
    r = call(f, cmd, args)
    dt = (time.time() - t0) * 1000
    data = r.get("data")
    if save and isinstance(data, dict):
        for k in ("png", "jpeg"):
            if k in data:
                with open(save, "wb") as out:
                    out.write(base64.b64decode(data[k]))
                data[k] = f"<{len(data[k])} b64 chars saved to {save}>"
    print(json.dumps(r, indent=1, ensure_ascii=False)[:20000])
    print(f"({dt:.0f} ms)", file=sys.stderr)


if __name__ == "__main__":
    main()
