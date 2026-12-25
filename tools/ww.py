"""Helpers for interactive calibration scripts (run with the cv venv python).

import sys; sys.path.insert(0, 'tools'); from ww import *
e = Engine(); e.key('w', 1.0); img = e.frame(); small(img, 'x.jpg')
"""

import base64
import json
import os
import socket
import time

import cv2
import numpy as np

# frames saved by small()/save() go to $OKWW_SHOTS (default: devshots/ in the repo, git-ignored)
T = os.environ.get("OKWW_SHOTS", os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "devshots"))


class Engine:
    def __init__(self, port=None, token=None):
        port = port or int(os.environ.get("OKWW_PORT", "47392"))
        token = token or os.environ.get("OKWW_TOKEN", "devtoken")
        self.s = socket.create_connection(("127.0.0.1", port), timeout=120)
        self.f = self.s.makefile("rwb")
        self._send({"auth": token})
        self.hello = json.loads(self.f.readline())
        self.rid = 0

    def _send(self, obj):
        self.f.write((json.dumps(obj) + "\n").encode())
        self.f.flush()

    def call(self, cmd, **args):
        self.rid += 1
        rid = self.rid
        self._send({"id": rid, "cmd": cmd, "args": args})
        while True:
            line = self.f.readline()
            if not line:
                raise RuntimeError("closed")
            msg = json.loads(line)
            if msg.get("id") == rid:
                if not msg.get("ok"):
                    raise RuntimeError(msg.get("error"))
                return msg.get("data")

    # --- input (display coordinates 3168x1440)
    def tap(self, x, y, ms=80):
        return self.call("debug.tap", x=x, y=y, ms=ms)

    def swipe(self, x1, y1, x2, y2, ms=300):
        return self.call("debug.swipe", x1=x1, y1=y1, x2=x2, y2=y2, ms=ms)

    def key(self, key, down_time=0.08):
        return self.call("debug.key", key=key, downTime=down_time)

    def key_down(self, key):
        return self.call("debug.key", key=key, action="down")

    def key_up(self, key):
        return self.call("debug.key", key=key, action="up")

    def release(self):
        return self.call("debug.releaseAll")

    # --- vision
    def frame(self):
        d = self.call("debug.frame")
        buf = np.frombuffer(base64.b64decode(d["png"]), np.uint8)
        return cv2.imdecode(buf, cv2.IMREAD_COLOR)

    def ocr(self, x=0, y=0, to_x=1, to_y=1):
        return self.call("debug.ocr", x=x, y=y, toX=to_x, toY=to_y)

    def find(self, feature, threshold=0.0, box=None, hv=0.0, vv=0.0):
        a = dict(feature=feature, threshold=threshold, hv=hv, vv=vv)
        if box:
            a["box"] = box
        return self.call("debug.find", **a)["boxes"]

    def state(self):
        return self.call("getState")


def small(img, name, w=1188):
    h = int(img.shape[0] * w / img.shape[1])
    path = name if name.startswith("/") else os.path.join(T, name)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    cv2.imwrite(
        path,
        cv2.resize(img, (w, h), interpolation=cv2.INTER_AREA),
        [cv2.IMWRITE_JPEG_QUALITY, 82],
    )
    return path


def save(img, name):
    path = name if name.startswith("/") else os.path.join(T, name)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    cv2.imwrite(path, img)
    return path


def ocr_texts(res):
    return [
        (b["name"], round(b["confidence"], 2), b["x"], b["y"], b["width"], b["height"])
        for b in res["boxes"]
    ]
